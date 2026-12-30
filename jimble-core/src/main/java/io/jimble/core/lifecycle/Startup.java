package io.jimble.core.lifecycle;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 起動の手順（要件 D-325）
 *
 * <pre>
 * public static final Startup STARTUP = Startup.named("blog")
 *     .step("設定", () -&gt; ConfCheck.enforce(WebConfSchema.schema(), MqConfSchema.schema()))
 *     .step("マイグレーション", Migration::install)
 *     .step("DB", () -&gt; DBUtil.load(Conf.conf().config(), Bootstrap.class), DBUtil::stop).after("マイグレーション")
 *     .step("キュー", () -&gt; new MqQueue("notice").install()).after("DB")
 *     .build();
 *
 * STARTUP.run();
 * </pre>
 *
 * <p>
 * <b>書いた順に走る。</b>並べ替えも、探して足すこともしない。{@link Builder#after} は順番を<b>変える</b>のではなく、
 * 「これより前に要る」という決まりを書くもので、守られていなければ<b>1つも走らせずに</b>例外にする。
 * </p>
 *
 * <ul>
 *   <li>順番違い・要る段階の書き忘れ・同じ名前：{@link #preflight()} で分かる。{@link #run()} も始める前に見る</li>
 *   <li>まだ走っていない：{@link #require(String...)} が例外にする</li>
 *   <li>2度走らせた：{@link #run()} が例外にする（{@link Running#close()} したあとなら、もう一度走らせられる）</li>
 *   <li>途中で失敗した：済んだ段階を逆の順に片付けてから、元の例外を投げる</li>
 * </ul>
 *
 * @since 3.6.0
 */
public final class Startup {

	/** 段階の様子 */
	public enum State {

		/** まだ走っていない */
		pending,

		/** 走っている */
		running,

		/** 済んだ */
		done,

		/** 失敗した */
		failed

	}

	/**
	 * 段階
	 *
	 * @param name		名前
	 * @param after		これより前に要る段階
	 * @param run		処理
	 * @param stop		片付け（無ければ null）
	 */
	private record Step (String name, List<String> after, Runnable run, Runnable stop) {}

	private final String name;

	private final List<Step> steps;

	/* 守るもの：states・current。処理のあいだは持たない（処理の中から require を呼べるように） */
	private final ReentrantLock lock = new ReentrantLock();

	private final Map<String, State> states = new LinkedHashMap<>();

	/* いま動いているもの（無ければ null） */
	private Running current;

	private Startup (String name, List<Step> steps) {

		this.name = name;
		this.steps = List.copyOf(steps);
		reset();

	}

	/**
	 * 手順を書き始める
	 *
	 * @param name	名前（例外の文に出す）
	 * @return	書くもの
	 */
	public static Builder named (String name) {

		return new Builder(name);

	}

	/**
	 * 走らせる前に、書き方の間違いを見る（<b>何も走らせない</b>）
	 *
	 * @return	間違い。無ければ空
	 */
	public List<String> preflight () {

		List<String> problems = new ArrayList<>();
		Set<String> all = new HashSet<>();
		steps.forEach(step -> all.add(step.name()));
		Set<String> seen = new HashSet<>();

		for (Step step : steps) {

			for (String needed : step.after()) {
				if (!all.contains(needed)) {
					problems.add("\"%s\" には \"%s\" が要りますが、その段階がありません".formatted(step.name(), needed));
				} else if (!seen.contains(needed)) {
					problems.add("\"%s\" は \"%s\" より後に書いてください".formatted(step.name(), needed));
				}
			}

			if (!seen.add(step.name())) {
				problems.add("\"%s\" が2つあります".formatted(step.name()));
			}

		}

		return List.copyOf(problems);

	}

	/**
	 * 書いた順に走らせる
	 *
	 * @return	動いているもの。閉じると、片付けを逆の順に走らせる（サーバーなど、動かし続けるなら閉じなくてよい）
	 * @throws IllegalStateException	書き方の間違いがあるとき。もう走らせてあるとき
	 */
	public Running run () {

		List<String> problems = preflight();
		if (!problems.isEmpty()) {
			throw new IllegalStateException("起動の手順 %s に間違いがあります。1つも走らせていません:\n  - %s"
				.formatted(name, String.join("\n  - ", problems)));
		}

		Running running = begin();

		for (Step step : steps) {

			mark(step, State.running);

			try {
				step.run().run();
			} catch (RuntimeException | Error ex) {
				mark(step, State.failed);
				running.abandon(ex);
				throw ex;
			}

			mark(step, State.done);
			running.finished.add(step);

		}

		return running;

	}

	private Running begin () {

		lock.lock();
		try {
			if (current != null) {
				throw new IllegalStateException("起動の手順 %s は、もう走らせてあります。最初に走らせたところは原因（Caused by）にあります".formatted(name), current.startedAt);
			}
			reset();
			current = new Running();
			return current;
		} finally {
			lock.unlock();
		}

	}

	/**
	 * 段階が済んでいることを確かめる
	 *
	 * @param names	段階の名前
	 * @throws IllegalStateException	済んでいないものがあるとき。その名前の段階が無いとき
	 */
	public void require (String...names) {

		Map<String, State> now = states();
		List<String> missing = new ArrayList<>();

		for (String required : names) {
			State state = now.get(required);
			if (state != State.done) {
				missing.add("%s（%s）".formatted(required, state == null ? "そういう段階は無い" : state));
			}
		}

		if (!missing.isEmpty()) {
			throw new IllegalStateException("起動の手順 %s の、済んでいない段階があります: %s".formatted(name, String.join(", ", missing)));
		}

	}

	/**
	 * 段階ごとの様子
	 *
	 * <p>途中で失敗したときも、次に走らせるまで残る（どこまで進んだかを見られる）。</p>
	 *
	 * @return	名前 → 様子（書いた順）
	 */
	public Map<String, State> states () {

		lock.lock();
		try {
			return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(states));
		} finally {
			lock.unlock();
		}

	}

	private void mark (Step step, State state) {

		lock.lock();
		try {
			states.put(step.name(), state);
		} finally {
			lock.unlock();
		}

	}

	private void reset () {

		states.clear();
		steps.forEach(step -> states.put(step.name(), State.pending));

	}

	/**
	 * 走らせたもの。閉じると片付ける
	 */
	public final class Running implements AutoCloseable {

		private final Throwable startedAt = new Throwable("この手順を走らせたところ");

		/* 済んだ段階（走った順）。走らせるスレッドと、閉じるスレッドだけが触る */
		private final List<Step> finished = new java.util.concurrent.CopyOnWriteArrayList<>();

		private final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();

		private Running () {
		}

		/**
		 * 片付けを、走った順の逆に走らせる（2回呼んでもよい）
		 *
		 * <p>1つ失敗しても残りを片付け、最初の失敗を投げる（残りの失敗は suppressed）。</p>
		 */
		@Override
		public void close () {

			if (!closed.compareAndSet(false, true)) {
				return;
			}

			Throwable failure = stopAll(null);
			release(true);

			if (failure != null) {
				throw Startup.<RuntimeException>sneaky(failure);
			}

		}

		/* 途中で失敗した。済んだものを片付け、片付けの失敗は元の例外に添える */
		private void abandon (Throwable cause) {

			closed.set(true);
			stopAll(cause);
			release(false);

		}

		private Throwable stopAll (Throwable first) {

			Throwable failure = first;

			for (Step step : finished.reversed()) {

				if (step.stop() == null) {
					continue;
				}

				try {
					step.stop().run();
				} catch (RuntimeException | Error ex) {
					if (failure == null) {
						failure = ex;
					} else if (failure != ex) {
						failure.addSuppressed(ex);
					}
				}

			}

			return failure;

		}

		private void release (boolean clear) {

			lock.lock();
			try {
				current = null;
				if (clear) {
					reset();
				}
			} finally {
				lock.unlock();
			}

		}

	}

	@SuppressWarnings("unchecked")
	private static <E extends Throwable> E sneaky (Throwable failure) throws E {

		throw (E) failure;

	}

	/**
	 * 手順を書くもの
	 */
	public static final class Builder {

		private final String name;

		private final List<Step> steps = new ArrayList<>();

		private Builder (String name) {

			this.name = Objects.requireNonNull(name, "name");

		}

		/**
		 * 段階を足す
		 *
		 * @param stepName	名前
		 * @param run		処理
		 * @return	自分
		 */
		public Builder step (String stepName, Runnable run) {

			return add(stepName, run, null);

		}

		/**
		 * 片付けのある段階を足す
		 *
		 * @param stepName	名前
		 * @param run		処理
		 * @param stop		片付け（処理が済んでいるときだけ走る）
		 * @return	自分
		 */
		public Builder step (String stepName, Runnable run, Runnable stop) {

			return add(stepName, run, Objects.requireNonNull(stop, "stop"));

		}

		private Builder add (String stepName, Runnable run, Runnable stop) {

			steps.add(new Step(Objects.requireNonNull(stepName, "stepName"), List.of(), Objects.requireNonNull(run, "run"), stop));

			return this;

		}

		/**
		 * 直前の段階より前に要る段階を書く
		 *
		 * @param names	段階の名前
		 * @return	自分
		 */
		public Builder after (String...names) {

			if (steps.isEmpty()) {
				throw new IllegalStateException("after は step のあとに書いてください");
			}

			Step last = steps.removeLast();
			List<String> after = new ArrayList<>(last.after());
			after.addAll(List.of(names));
			steps.add(new Step(last.name(), List.copyOf(after), last.run(), last.stop()));

			return this;

		}

		/**
		 * できあがり
		 *
		 * @return	手順
		 */
		public Startup build () {

			return new Startup(name, steps);

		}

	}

}
