package io.jimble.test;

import io.jimble.core.lifecycle.Startup;
import io.jimble.core.trace.Tracer;
import io.jimble.core.trace.Tracing;
import io.jimble.util.mail.MailMessage;
import io.jimble.util.mail.MailTransport;
import io.jimble.util.mail.Mailer;
import io.jimble.web.server.JimbleApp;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * テストで用意したものを、まとめて片付ける（要件 D-325）
 *
 * <pre>{@code
 * @AutoClose
 * static TestFixture fixture;
 *
 * static TestServer server;
 *
 * @BeforeAll
 * static void start () {
 *     fixture = TestFixture.open(it -> {
 *         it.conf("upload.max_file_size = 10");
 *         it.startup(Bootstrap.STARTUP);
 *         server = it.server(new App());
 *     });
 * }
 * }</pre>
 *
 * <p>
 * <b>片付けるのは、ここから用意したものだけ。</b>用意した順の逆に片付け、差し替えたものは差し替える前のものに戻す。
 * もとからあるもの（よそで繋いだ DB・よそで登録したキューなど）には触らない。表も空にしない（{@link TestDb} を自分で呼ぶ）。
 * </p>
 *
 * <ul>
 *   <li>用意の途中で失敗したら、そこまでを片付けて、元の例外を投げる（片付けの失敗は suppressed）</li>
 *   <li>片付けが1つ失敗しても、残りを片付ける。最初の失敗を投げ、残りは suppressed</li>
 *   <li><b>同時に開けるのは1つ。</b>どれもプロセス全体に効くので、入れ子や並べたテストからの2つ目は例外にする</li>
 *   <li>JUnit には依存しない（{@code AutoCloseable}）</li>
 * </ul>
 */
public final class TestFixture implements AutoCloseable {

	/** 用意したもの1つ */
	private record Owned (String name, Runnable release) {}

	/* いま開いているもの（TestFixture.class で守る） */
	private static TestFixture opened;

	private final Throwable openedAt = new Throwable("この TestFixture を開いたところ");

	private final Deque<Owned> owned = new ArrayDeque<>();

	private boolean closed;

	private TestFixture () {
	}

	/**
	 * 開いて、用意する
	 *
	 * @param setup	用意
	 * @return	閉じると片付けるもの
	 * @throws IllegalStateException  環境が本番のとき。前のものが閉じていないとき
	 */
	public static TestFixture open (Consumer<TestFixture> setup) {

		Objects.requireNonNull(setup, "setup");
		TestFixture fixture = open();

		try {
			setup.accept(fixture);
			return fixture;
		} catch (RuntimeException | Error ex) {
			fixture.closeAfter(ex);
			throw ex;
		}

	}

	/**
	 * 開く（用意は、返ってきたものにする）
	 *
	 * <p>用意の途中で失敗しても片付くように、{@code try} の中で使うこと。{@link #open(Consumer)} なら要らない。</p>
	 *
	 * @return	閉じると片付けるもの
	 * @throws IllegalStateException  環境が本番のとき。前のものが閉じていないとき
	 */
	public static TestFixture open () {

		TestEnv.refuseProduction("TestFixture を開くの");

		synchronized (TestFixture.class) {

			if (opened != null) {
				throw new IllegalStateException("前の TestFixture が閉じていません。設定やサーバーはプロセス全体に効くので、入れ子にも並べても使えません。開いたところは原因（Caused by）にあります"
					+ TestEnv.SEE, opened.openedAt);
			}

			opened = new TestFixture();

			return opened;

		}

	}

	/**
	 * 設定を重ねる（{@link TestConf} と同じ）
	 *
	 * @param hocon	重ねる設定
	 */
	public void conf (String hocon) {

		acquire("設定", () -> TestConf.with(hocon), TestConf::close);

	}

	/**
	 * 起動の手順を走らせる。閉じるとき、手順に書いた片付けも走る
	 *
	 * @param startup	手順（本番の入口と同じもの）
	 */
	public void startup (Startup startup) {

		acquire("起動の手順", startup::run, Startup.Running::close);

	}

	/**
	 * サーバーを空いたポートで立てる（{@link TestServer} と同じ）
	 *
	 * @param app	アプリ
	 * @return	サーバー
	 */
	public TestServer server (JimbleApp app) {

		return acquire("サーバー", () -> TestServer.start(app), TestServer::close);

	}

	/**
	 * メールを送らずに溜める。閉じると、前の送り先に戻す
	 *
	 * @return	送ったメール（送るたびに増える。変更できない）
	 */
	public List<MailMessage> mail () {

		List<MailMessage> sent = new CopyOnWriteArrayList<>();
		MailTransport memory = sent::add;
		swap("メールの送り先", Mailer::replace, memory);

		return Collections.unmodifiableList(sent);

	}

	/**
	 * トレースの出す先を差し替える。閉じると、前のものに戻す
	 *
	 * <p>差し替えているあいだは {@link SqlCount} を使えない（同じ口を借りるため。使うと例外になる）。</p>
	 *
	 * @param tracer	出す先
	 */
	public void tracer (Tracer tracer) {

		swap("トレース", Tracing::replace, Objects.requireNonNull(tracer, "tracer"));

	}

	/**
	 * ほかのものを差し替える。閉じると、前のものに戻す
	 *
	 * <pre>{@code
	 * fixture.swap("時計", AppClock::replace, fixedClock);     // replace は、前のものを返すメソッド
	 * }</pre>
	 *
	 * @param name		名前（例外の文に出す）
	 * @param replace	差し替えて、前のものを返すもの
	 * @param value		差し替えるもの
	 * @param <T>		型
	 */
	public <T> void swap (String name, Function<T, T> replace, T value) {

		acquire(name, () -> new Swapped<>(replace.apply(value)), previous -> restore(name, replace, value, previous.value()));

	}

	/* 前のものは null のことがある */
	private record Swapped<T> (T value) {}

	private static <T> void restore (String name, Function<T, T> replace, T value, T previous) {

		T current = replace.apply(previous);

		if (current != value) {
			// ほかが差し替えたもの。消さずに、そのまま残す
			replace.apply(current);
			throw new IllegalStateException("%s が、閉じる前に別のものに差し替えられています。あとから差し替えたほうを先に戻してください%s".formatted(name, TestEnv.SEE));
		}

	}

	/**
	 * 自分で用意したものの片付けを預ける
	 *
	 * <pre>{@code
	 * MqRegistry.add(NoticeExecutor::new);
	 * fixture.own("キューの登録", MqRegistry::clear);
	 * }</pre>
	 *
	 * @param name		名前（例外の文に出す）
	 * @param release	片付け
	 */
	public void own (String name, Runnable release) {

		synchronized (this) {
			requireOpen();
			owned.push(new Owned(Objects.requireNonNull(name, "name"), Objects.requireNonNull(release, "release")));
		}

	}

	private <T> T acquire (String name, java.util.function.Supplier<T> open, Consumer<T> release) {

		synchronized (this) {
			requireOpen();
			T resource = open.get();
			owned.push(new Owned(name, () -> release.accept(resource)));
			return resource;
		}

	}

	private void requireOpen () {

		if (closed) {
			throw new IllegalStateException("この TestFixture は、もう閉じています" + TestEnv.SEE);
		}

	}

	/**
	 * 用意した順の逆に片付ける（2回呼んでもよい）
	 *
	 * @throws IllegalStateException  片付けられなかったものがあるとき（最初の失敗が原因、残りは suppressed）
	 */
	@Override
	public void close () {

		Throwable failure = releaseAll(null);

		if (failure != null) {
			throw (IllegalStateException) failure;
		}

	}

	private void closeAfter (Throwable cause) {

		releaseAll(cause);

	}

	private Throwable releaseAll (Throwable first) {

		Throwable failure = first;

		synchronized (this) {

			if (closed) {
				return failure;
			}

			closed = true;

			while (!owned.isEmpty()) {

				Owned next = owned.pop();

				try {
					next.release().run();
				} catch (RuntimeException | Error ex) {
					IllegalStateException wrapped = new IllegalStateException("片付けられませんでした: " + next.name(), ex);
					if (failure == null) {
						failure = wrapped;
					} else {
						failure.addSuppressed(wrapped);
					}
				}

			}

		}

		synchronized (TestFixture.class) {
			opened = null;
		}

		return failure;

	}

}
