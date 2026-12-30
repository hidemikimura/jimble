package io.jimble.test;

import io.jimble.web.server.JimbleApp;
import io.jimble.web.server.JimbleServer;
import io.jimble.web.server.ServerConf;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;

/**
 * テストのために立てたサーバー
 *
 * <p>
 * 空いたポートで本物のサーバーを立てる。<b>必ず閉じること。</b>
 * JUnit なら {@code @AutoClose} を付けた static フィールドに入れると、テストのクラスの終わりに閉じる。
 * </p>
 *
 * <pre>{@code
 * @AutoClose
 * static TestServer server;
 *
 * @BeforeAll
 * static void start () {
 *     server = TestServer.start(new App());
 * }
 * }</pre>
 *
 * <p>
 * <b>同時に立てられるのは1つ。</b>前のものが閉じていなければ例外にする（止め忘れを黙って通さない）。
 * DB の接続と設定には触らない。
 * </p>
 */
public final class TestServer implements AutoCloseable {

	/** 繋がるまで待つ時間 */
	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

	/** どこからの接続も受ける書き方の頭（自分の機械へは 127.0.0.1 で繋ぐ） */
	private static final String ANY_ADDRESS = "0.0.0.0";

	/* いま立っているもの（TestServer.class で守る） */
	private static TestServer running;

	private final JimbleServer server;

	private final HttpClient http;

	private final String host;

	/* どこで立てたか（止め忘れの例外の原因に付ける） */
	private final Throwable startedAt = new Throwable("このサーバーを立てたところ");

	private TestServer (JimbleServer server, HttpClient http, String host) {

		this.server = server;
		this.http = http;
		this.host = host;

	}

	/**
	 * 空いたポートで立てる
	 *
	 * @param app	アプリ
	 * @return	サーバー
	 * @throws IllegalStateException  環境が本番のとき。前の {@code TestServer} が閉じていないとき
	 */
	public static TestServer start (JimbleApp app) {

		Objects.requireNonNull(app, "app");
		TestEnv.refuseProduction("テスト用のサーバーを立てるの");

		synchronized (TestServer.class) {

			if (running != null) {
				throw new IllegalStateException("前の TestServer が閉じていません（ポート %d）。@AutoClose か try で閉じてください。立てたところは原因（Caused by）にあります%s"
					.formatted(running.port(), TestEnv.SEE), running.startedAt);
			}

			JimbleServer server = JimbleServer.start(app, 0);

			HttpClient http = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(CONNECT_TIMEOUT)
				.followRedirects(HttpClient.Redirect.NEVER)
				.build();

			running = new TestServer(server, http, connectHost());

			return running;

		}

	}

	/* 待ち受けの設定から、繋ぐ先を決める */
	private static String connectHost () {

		String host = ServerConf.host();

		return host.isEmpty() || host.equals(ANY_ADDRESS) ? "127.0.0.1" : host;

	}

	/**
	 * ポート
	 *
	 * @return	ポート
	 */
	public int port () {

		return server.port();

	}

	/**
	 * URL の頭（{@code http://127.0.0.1:12345}。終わりに {@code /} は付かない）
	 *
	 * @return	URL の頭
	 */
	public String url () {

		return "http://" + host + ":" + port();

	}

	/**
	 * クライアントを1つ作る
	 *
	 * <p><b>呼ぶたびに別のブラウザになる</b>（Cookie を共有しない）。</p>
	 *
	 * @return	クライアント
	 */
	public TestClient client () {

		return new TestClient(http, url());

	}

	/**
	 * 止める（2回呼んでもよい）
	 */
	@Override
	public void close () {

		synchronized (TestServer.class) {

			if (running != this) {
				return;
			}

			try {
				http.shutdownNow();
				server.stop();
			} finally {
				running = null;
			}

		}

	}

}
