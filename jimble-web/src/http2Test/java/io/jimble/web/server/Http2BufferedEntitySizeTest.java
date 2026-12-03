package io.jimble.web.server;

import com.typesafe.config.ConfigFactory;

import io.jimble.util.conf.Conf;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * HTTP/2（h2c）でも、メモリに読み込む本文が {@code server.max_request_size} まで読めるか
 *
 * <p>
 * jimble は helidon-webserver-http2 に依存しない。アプリが足すと helidon が見つけて HTTP/2 を受ける。
 * そのとき helidon は {@code Http2Config} の {@code max-buffered-entity-size}（既定 1 MiB）を見るので、
 * HTTP/1 の設定だけ渡しても HTTP/2 では 1 MiB で 413 になる。
 * </p>
 */
class Http2BufferedEntitySizeTest {

	/** 1 MiB（helidon の既定の上限） */
	private static final int MIB = 1024 * 1024;

	/** 本文の上限（helidon の既定より大きくする） */
	private static final int MAX_REQUEST_SIZE = 3 * MIB;

	/** helidon の既定は超え、本文の上限には収まる大きさ */
	private static final int WITHIN_LIMIT = 2 * MIB;

	/** 本文の上限を超える大きさ */
	private static final int OVER_LIMIT = 4 * MIB;

	/* サーバー */
	private static JimbleServer server;

	/* h2c に切り替えたクライアント */
	private static HttpClient client;

	@BeforeAll
	static void startServer () throws Exception {

		Conf.reload();
		Conf.replace(ConfigFactory.parseString("""
			server { max_request_size = %dB }
			upload { max_total_size = %dB }
			""".formatted(MAX_REQUEST_SIZE, MAX_REQUEST_SIZE))
			.withFallback(Conf.conf().config()));

		JimbleApp app = new JimbleApp() {
			{
				get("/", context -> context.response().send("ok"));
				post("/json", context -> context.response().send(
					"length=" + context.request().bodyJson().getString("text").length()));
				post("/text", context -> context.response().send(
					"length=" + context.request().bodyText().length()));
			}
		};

		server = JimbleServer.start(app, 0);

		/*
		 * 本文の無い GET で h2c に切り替えておく。
		 * JDK の HttpClient は、切り替えた接続をそのあとの POST にも使う。
		 */
		client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).build();
		HttpResponse<String> upgrade = client.send(
			HttpRequest.newBuilder(uri("/")).GET().build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(HttpClient.Version.HTTP_2, upgrade.version(), "h2c に切り替わっていない");

	}

	@AfterAll
	static void stopServer () {

		if (client != null) {
			client.close();
		}

		if (server != null) {
			server.stop();
		}

		Conf.reload();

	}

	@Test
	@DisplayName("HTTP/2 で、1 MiB を超え max_request_size 以下の JSON の本文が読める")
	void jsonWithinLimit () throws Exception {

		HttpResponse<String> response = post("/json", "application/json", json(WITHIN_LIMIT), false);

		assertEquals(HttpClient.Version.HTTP_2, response.version());
		assertEquals(200, response.statusCode(), response.body());
		assertEquals("length=" + WITHIN_LIMIT, response.body());

	}

	@Test
	@DisplayName("HTTP/2 で、大きさを名乗らない 1 MiB を超え max_request_size 以下の文字列の本文が読める")
	void streamedTextWithinLimit () throws Exception {

		HttpResponse<String> response = post("/text", "text/plain", text(WITHIN_LIMIT), true);

		assertEquals(HttpClient.Version.HTTP_2, response.version());
		assertEquals(200, response.statusCode(), response.body());
		assertEquals("length=" + WITHIN_LIMIT, response.body());

	}

	@Test
	@DisplayName("HTTP/2 で、大きさを名乗らない max_request_size を超える JSON の本文は 413")
	void streamedJsonOverLimit () throws Exception {

		HttpResponse<String> response = post("/json", "application/json", json(OVER_LIMIT), true);

		assertEquals(413, response.statusCode(), response.body());

	}

	// region ヘルパー

	/**
	 * 投げる
	 *
	 * @param path			パス
	 * @param contentType	Content-Type
	 * @param body			本体
	 * @param streamed		大きさを名乗らずに送る場合 = true
	 * @return	レスポンス
	 * @throws Exception	通信に失敗した場合
	 */
	private static HttpResponse<String> post (String path, String contentType, byte[] body, boolean streamed)
		throws Exception {

		HttpRequest.BodyPublisher publisher = streamed
			? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))
			: HttpRequest.BodyPublishers.ofByteArray(body);

		return client.send(
			HttpRequest.newBuilder(uri(path))
				.header("Content-Type", contentType)
				.POST(publisher)
				.build()
			, HttpResponse.BodyHandlers.ofString());

	}

	/**
	 * URI
	 *
	 * @param path	パス
	 * @return	URI
	 */
	private static URI uri (String path) {

		return URI.create("http://localhost:%d%s".formatted(server.port(), path));

	}

	/**
	 * {@code {"text":"aaa…"}} の本体
	 *
	 * @param length	値の長さ
	 * @return	本体
	 */
	private static byte[] json (int length) {

		return ("{\"text\":\"" + "a".repeat(length) + "\"}").getBytes(StandardCharsets.US_ASCII);

	}

	/**
	 * {@code aaa…} の本体
	 *
	 * @param length	長さ
	 * @return	本体
	 */
	private static byte[] text (int length) {

		return "a".repeat(length).getBytes(StandardCharsets.US_ASCII);

	}

	// endregion

}
