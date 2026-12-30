package io.jimble.util.thread;

import io.jimble.util.log.Log;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * {@link ThreadManager} と {@link VirtualThreadManager} の共通部分（D-317）
 *
 * <p>
 * 違うのはスレッドの作り方だけで、投入・待ち合わせ・失敗の集め方・後始末は同じである。
 * </p>
 */
abstract class TaskThreads implements AutoCloseable {

	/** 覚えておく失敗の数の上限（回し続けるワーカーで溜まり続けないように） */
	static final int MAX_FAILURES = 100;

	/* 取り消したあと、終わるのを待つ時間 */
	private static final long CANCEL_GRACE_MILLIS = 100;

	/* 途中で止めた理由 */
	private enum Stop { timeout, interrupted, canceled }

	/* スレッドプール */
	private final ExecutorService executor;

	/* 流量制御（無ければ null） */
	private final Semaphore semaphore;

	/* 投入した順の番号 */
	private final AtomicLong sequence = new AtomicLong();

	/* 終わっていない処理（投入した順） */
	private final Map<Long, TrackedTask<?>> unfinished = new ConcurrentSkipListMap<>();

	/* failures・failureCount を守る */
	private final ReentrantLock lock = new ReentrantLock();

	/* 失敗した処理（投入した順） */
	private final TreeMap<Long, TrackedTask<?>> failures = new TreeMap<>();

	/* 失敗した数 */
	private long failureCount = 0;

	/* 途中で止めた理由（止めていなければ null） */
	private volatile Stop stop;

	/* 止めたときの割り込み（割り込みで止めたのでなければ null） */
	private volatile InterruptedException interruption;

	/* 止めたときに取り消した数 */
	private volatile int canceledCount = 0;

	/* 失敗を joinOrThrow で呼び出し側に渡したか */
	private volatile boolean joined = false;

	/* cancelAll で、途中でやめると言われたか */
	private volatile boolean abandoned = false;

	/**
	 * コンストラクタ
	 *
	 * @param executor	スレッドプール
	 * @param semaphore	流量制御（無ければ null）
	 */
	TaskThreads (ExecutorService executor, Semaphore semaphore) {

		this.executor = executor;
		this.semaphore = semaphore;

	}

	// region 投入する

	/**
	 * 処理を追加する（結果を受け取らない）
	 *
	 * <p>
	 * 投げた例外はそのスレッドの {@code UncaughtExceptionHandler}（既定では標準エラー）へ出るだけで、ここには返らない。
	 * <b>失敗を知るには {@link #joinOrThrow(Duration)} で待つ</b>（{@code execute} の失敗も集める）。
	 * {@link #waitThread()} / {@link #awaitTermination(int, TimeUnit)} は、失敗していても正常に戻る。
	 * </p>
	 *
	 * <p>{@code Context} や {@code ScopedValue} は引き継がない（{@link #submit(Callable)} を見る）。</p>
	 *
	 * @param runnable	処理
	 * @throws RejectedExecutionException	待ち始めたあと・閉じたあと
	 */
	public void execute (Runnable runnable) {

		Objects.requireNonNull(runnable, "runnable");

		TrackedTask<?> task = track(Executors.callable(runnable), false);

		start(task, () -> {
			task.run();
			// これまでどおり UncaughtExceptionHandler へ届ける
			Throwable failure = task.failure();
			if (failure != null) {
				throw TaskThreads.<RuntimeException>sneaky(failure);
			}
		});

	}

	/**
	 * 処理を追加して、結果を受け取る口を返す
	 *
	 * <p>
	 * 失敗は {@link Future#get()} が {@code ExecutionException} で返し、{@link #joinOrThrow(Duration)} も集めて投げる。
	 * どちらでも受け取らずに {@link #close()} すると、close が投げる。
	 * </p>
	 *
	 * <p>
	 * <b>{@code Context.current()} や {@code ScopedValue} は引き継がない。</b>リクエストの Context は
	 * そのリクエストのスレッドのもので、並べて触る作りではないため。要る値は<b>投入する前に取り出して</b>渡す。
	 * </p>
	 *
	 * @param callable	処理
	 * @param <T>		結果の型
	 * @return	結果を受け取る口。{@code cancel} したものは、{@link #joinOrThrow(Duration)} では失敗に数えない
	 * @throws RejectedExecutionException	待ち始めたあと・閉じたあと
	 * @since 3.6.0
	 */
	public <T> Future<T> submit (Callable<T> callable) {

		Objects.requireNonNull(callable, "callable");

		TrackedTask<T> task = track(callable, true);

		start(task, task);

		return task;

	}

	private <T> TrackedTask<T> track (Callable<T> callable, boolean submitted) {

		TrackedTask<T> task = new TrackedTask<>(sequence.getAndIncrement(), submitted, callable, semaphore, this::finished);
		unfinished.put(task.sequence(), task);
		return task;

	}

	private void start (TrackedTask<?> task, Runnable body) {

		try {
			executor.execute(body);
		} catch (RejectedExecutionException ex) {
			unfinished.remove(task.sequence());
			throw new RejectedExecutionException(
				"もう処理を追加できません（待ち始めたか、閉じています）。続けて投入するなら新しく作ってください", ex);
		}

	}

	/* 1つ終わった（成功・失敗・取り消しのどれでも呼ばれる） */
	private void finished (TrackedTask<?> task) {

		if (task.failure() != null) {
			lock.lock();
			try {
				failureCount++;
				failures.put(task.sequence(), task);
				if (failures.size() > MAX_FAILURES) {
					failures.pollLastEntry();
				}
			} finally {
				lock.unlock();
			}
		}

		// 失敗を書いてから外す（外れたのに失敗が見えない、を作らない）
		unfinished.remove(task.sequence());

	}

	@SuppressWarnings("unchecked")
	private static <E extends Throwable> E sneaky (Throwable failure) throws E {

		throw (E) failure;

	}

	// endregion

	// region 待つ

	/**
	 * 全部終わるのを待ち、<b>1つでも成功しなかったら例外を投げる</b>
	 *
	 * <p>
	 * <b>正常に戻ったら、投入した処理は全部成功している</b>（自分で {@code Future.cancel} したものを除く）。
	 * {@link #execute(Runnable)} と {@link #submit(Callable)} のどちらの失敗も集める。{@code Future.get()} で受け取った失敗も含む。
	 * </p>
	 *
	 * <ul>
	 *   <li>1つ失敗しても、残りは最後まで走らせる。全部終わってから {@link TaskFailedException}
	 *       （投入した順で先頭の失敗が cause、残りは suppressed）</li>
	 *   <li>時間内に終わらなければ、残りを取り消して {@link TaskTimeoutException}</li>
	 *   <li>待っているあいだに割り込まれたら、残りを取り消し、割り込みの印を戻して {@link TaskInterruptedException}</li>
	 * </ul>
	 *
	 * <p>呼んだあとは処理を追加できない。もう一度呼ぶと同じ結果になる。</p>
	 *
	 * @param timeout	待つ時間の上限
	 * @throws TaskFailedException		失敗した処理があった
	 * @throws TaskTimeoutException		時間内に終わらなかった
	 * @throws TaskInterruptedException	待っているあいだに割り込まれた
	 * @throws CancellationException	{@link #cancelAll()} で取り消していた
	 * @since 3.6.0
	 */
	public void joinOrThrow (Duration timeout) {

		Objects.requireNonNull(timeout, "timeout");

		executor.shutdown();

		if (stop == null && !executor.isTerminated()) {
			try {
				if (!executor.awaitTermination(TimeUnit.NANOSECONDS.convert(timeout), TimeUnit.NANOSECONDS)) {
					stop(Stop.timeout);
				}
			} catch (InterruptedException ex) {
				interruption = ex;
				stop(Stop.interrupted);
				Thread.currentThread().interrupt();
			}
		}

		joined = true;

		List<Throwable> thrown = failures();
		long count = failureCount();

		if (stop != null) {
			throw switch (stop) {
				case timeout -> new TaskTimeoutException(canceledCount, thrown, count);
				case interrupted -> new TaskInterruptedException(interruption, thrown, count);
				case canceled -> canceled(thrown);
			};
		}

		if (!thrown.isEmpty()) {
			throw new TaskFailedException(thrown, count);
		}

	}

	/**
	 * スレッドの終了を待機する
	 *
	 * <p>
	 * <b>終わったことだけを待つ。失敗した処理があっても正常に戻る。</b>
	 * 成功を確かめてから先へ進むなら {@link #joinOrThrow(Duration)}。
	 * </p>
	 *
	 * <p>時間の上限は無い。割り込まれても待ち続け、戻るときに割り込みの印を戻す（3.6.0。それまでは印が消えていた）。</p>
	 */
	public void waitThread () {

		executor.shutdown();

		boolean interrupted = false;

		while (!executor.isTerminated()) {
			try {
				executor.awaitTermination(1, TimeUnit.DAYS);
			} catch (InterruptedException ex) {
				interrupted = true;
			}
		}

		logUnobserved();

		if (interrupted) {
			Thread.currentThread().interrupt();
		}

	}

	/**
	 * スレッドを終了する
	 *
	 * <p>
	 * 時間内に終わらなければ残りを取り消す。<b>終わったかどうかだけを返し、失敗した処理があっても true になる。</b>
	 * 成功を確かめてから先へ進むなら {@link #joinOrThrow(Duration)}。
	 * </p>
	 *
	 * @param time		待機時間
	 * @param timeUnit	時間単位
	 * @return	時間内に全部終わった場合 = true。待っているあいだに割り込まれたら、残りを取り消し、
	 * 			割り込みの印を戻して false（3.6.0。それまでは印を消して true だった）
	 */
	public boolean awaitTermination (int time, TimeUnit timeUnit) {

		executor.shutdown();

		boolean result = executor.isTerminated();

		if (!result) {
			try {
				result = executor.awaitTermination(time, timeUnit);
				if (!result) {
					stop(Stop.timeout);
				}
			} catch (InterruptedException ex) {
				interruption = ex;
				stop(Stop.interrupted);
				Thread.currentThread().interrupt();
			}
		}

		logUnobserved();

		return result;

	}

	// endregion

	// region 止める

	/**
	 * 終わっていない処理を全部取り消す
	 *
	 * <p>
	 * 走っているものには割り込みをかけ、始まっていないものは走らせない。割り込みを見ない処理は止まらない。
	 * このあとは処理を追加できない。取り消したものがあれば、{@link #joinOrThrow(Duration)} は {@code CancellationException} になる。
	 * </p>
	 *
	 * @since 3.6.0
	 */
	public void cancelAll () {

		abandoned = true;

		if (stop == null) {
			stop(Stop.canceled);
		}

	}

	/**
	 * 閉じる
	 *
	 * <p>
	 * 待ち終えていれば何もしない。<b>結果を見ないまま閉じようとしたら例外を投げる</b>——
	 * {@link #joinOrThrow(Duration)} の書き忘れを、成功したことにしないため。
	 * </p>
	 *
	 * <ul>
	 *   <li>終わっていない処理が残っていたら、取り消して {@code IllegalStateException}</li>
	 *   <li>誰も受け取っていない失敗があったら {@link TaskFailedException}</li>
	 * </ul>
	 *
	 * <p>途中でやめるつもりで閉じるなら、先に {@link #cancelAll()} を呼ぶ。</p>
	 *
	 * @since 3.6.0
	 */
	@Override
	public void close () {

		boolean stopped = stop != null;

		if (!stopped && !executor.isTerminated()) {
			stop(Stop.canceled);
		}

		if (joined || abandoned || stopped) {
			return;
		}

		List<Throwable> thrown = unobserved();

		if (canceledCount > 0) {
			IllegalStateException ex = new IllegalStateException(
				"joinOrThrow を呼ばずに閉じました。終わっていなかった %d 件は取り消しました（途中でやめるなら、先に cancelAll を呼んでください）"
					.formatted(canceledCount));
			thrown.forEach(ex::addSuppressed);
			throw ex;
		}

		if (!thrown.isEmpty()) {
			throw new TaskFailedException(thrown, thrown.size());
		}

	}

	/* 残りを取り消して畳む */
	private void stop (Stop reason) {

		// 先に受付を止める。このあとに unfinished へ入ったものは、必ず断られて外れる
		executor.shutdown();

		int canceled = 0;
		for (TrackedTask<?> task : unfinished.values()) {
			if (task.cancel(true)) {
				canceled++;
			}
		}

		executor.shutdownNow();

		boolean terminated = false;
		if (reason != Stop.interrupted) {
			try {
				terminated = executor.awaitTermination(CANCEL_GRACE_MILLIS, TimeUnit.MILLISECONDS);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}

		// 取り消す直前に全部終わっていた。止めたことにはならない
		if (reason != Stop.interrupted && canceled == 0 && terminated) {
			return;
		}

		canceledCount = canceled;
		stop = reason;

	}

	private static CancellationException canceled (List<Throwable> failures) {

		CancellationException ex = new CancellationException("cancelAll で取り消しました");
		failures.forEach(ex::addSuppressed);
		return ex;

	}

	// endregion

	// region 失敗を集める

	private List<Throwable> failures () {

		return failures(false);

	}

	/* Future.get() でも joinOrThrow でも受け取っていない失敗 */
	private List<Throwable> unobserved () {

		return failures(true);

	}

	private List<Throwable> failures (boolean unobservedOnly) {

		lock.lock();
		try {
			List<Throwable> res = new ArrayList<>(failures.size());
			for (TrackedTask<?> task : failures.values()) {
				if (!unobservedOnly || task.isUnobserved()) {
					res.add(task.failure());
				}
			}
			return res;
		} finally {
			lock.unlock();
		}

	}

	private long failureCount () {

		lock.lock();
		try {
			return failureCount;
		} finally {
			lock.unlock();
		}

	}

	/*
	 * 終了だけを待つ口では、submit の失敗がどこにも出ない（execute と違い、標準エラーにも出ない）。
	 * 誰も受け取っていなければログに出す。
	 */
	private void logUnobserved () {

		List<TrackedTask<?>> tasks;

		lock.lock();
		try {
			tasks = failures.values().stream().filter(task -> task.isSubmitted() && task.isUnobserved()).toList();
		} finally {
			lock.unlock();
		}

		if (!tasks.isEmpty()) {
			Log.error(tasks.getFirst().failure()
				, "submit した処理が %d 件失敗しましたが、結果を受け取っていません（joinOrThrow で待ってください）".formatted(tasks.size()));
		}

	}

	// endregion

}
