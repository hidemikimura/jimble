package io.jimble.web.server;

import com.typesafe.config.ConfigFactory;

import io.jimble.util.conf.Conf;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * メモリに読み込む本文（JSON・フォーム・文字列）が {@code server.max_request_size} まで読めるか
 *
 * <p>
 * helidon 4.5.7 で、メモリに読み込む本文に別の上限（{@code max-buffered-entity-size}。既定 1 MiB）が増えた。
 * jimble 3.0.3 はこれを渡していなかったので、{@code max_request_size} を 1 MiB より大きくしても、
 * JSON・フォーム・文字列の本文は 1 MiB を超えた所で 413 になっていた。
 * </p>
 */
class BufferedEntitySizeIntegrationTest {

	/** 1 MiB（helidon の既定の上限） */
	private static final int MIB = 1024 * 1024;

	/** 本文の上限（helidon の既定より大きくする） */
	private static final int MAX_REQUEST_SIZE = 3 * MIB;

	/** helidon の既定は超え、本文の上限には収まる大きさ */
	private static final int WITHIN_LIMIT = 2 * MIB;

	/** 本文の上限を超える大きさ */
	private static final int OVER_LIMIT = 4 * MIB;

	/** 境界文字列 */
	private static final String BOUNDARY = "----jimbleBufferedEntity";

	/* サーバー */
	private static JimbleServer server;

	@BeforeAll
	static void startServer () {

		Conf.reload();
		Conf.replace(ConfigFactory.parseString("""
			server { max_request_size = %dB }
			upload { max_total_size = %dB, max_file_size = %dB }
			""".formatted(MAX_REQUEST_SIZE, MAX_REQUEST_SIZE, MAX_REQUEST_SIZE))
			.withFallback(Conf.conf().config()));

		JimbleApp app = new JimbleApp() {
			{
				post("/json", context -> context.response().send(
					"length=" + context.request().bodyJson().getString("text").length()));
				post("/all", context -> context.response().send(
					"length=" + context.request().bodyAll().getString("text").length()));
				post("/form", context -> context.response().send(
					"length=" + context.request().bodyForm().getString("text").length()));
				post("/text", context -> context.response().send(
					"length=" + context.request().bodyText().length()));
				post("/upload", context -> context.response().send(
					"files=" + context.request().bodyFile().size()
						+ " length=" + context.request().bodyForm().getString("text").length()));
			}
		};

		server = JimbleServer.start(app, 0);

	}

	@AfterAll
	static void stopServer () {

		if (server != null) {
			server.stop();
		}

		Conf.reload();

	}

	// region 上限の内側

	@Test
	@DisplayName("1 MiB を超え max_request_size 以下の JSON の本文は bodyJson で読める")
	void jsonWithinLimit () throws Exception {

		assertRead(send("/json", "application/json", json(WITHIN_LIMIT), false), WITHIN_LIMIT);

	}

	@Test
	@DisplayName("1 MiB を超え max_request_size 以下の JSON の本文は bodyAll で読める")
	void bodyAllWithinLimit () throws Exception {

		assertRead(send("/all", "application/json", json(WITHIN_LIMIT), false), WITHIN_LIMIT);

	}

	@Test
	@DisplayName("1 MiB を超え max_request_size 以下のフォームの本文は bodyForm で読める")
	void formWithinLimit () throws Exception {

		assertRead(send("/form", "application/x-www-form-urlencoded", form(WITHIN_LIMIT), false), WITHIN_LIMIT);

	}

	@Test
	@DisplayName("1 MiB を超え max_request_size 以下の文字列の本文は bodyText で読める")
	void textWithinLimit () throws Exception {

		assertRead(send("/text", "text/plain", text(WITHIN_LIMIT), false), WITHIN_LIMIT);

	}

	@Test
	@DisplayName("大きさを名乗らない（chunked）JSON の本文も、1 MiB を超え max_request_size 以下なら読める")
	void chunkedJsonWithinLimit () throws Exception {

		assertRead(send("/json", "application/json", json(WITHIN_LIMIT), true), WITHIN_LIMIT);

	}

	@Test
	@DisplayName("大きさを名乗らない（chunked）フォームの本文も、1 MiB を超え max_request_size 以下なら読める")
	void chunkedFormWithinLimit () throws Exception {

		assertRead(send("/form", "application/x-www-form-urlencoded", form(WITHIN_LIMIT), true), WITHIN_LIMIT);

	}

	@Test
	@DisplayName("大きさを名乗らない（chunked）文字列の本文も、1 MiB を超え max_request_size 以下なら読める")
	void chunkedTextWithinLimit () throws Exception {

		assertRead(send("/text", "text/plain", text(WITHIN_LIMIT), true), WITHIN_LIMIT);

	}

	@Test
	@DisplayName("multipart の 1 MiB を超えるファイルと項目は読める（流して読むので helidon の既定の上限に当たらない）")
	void multipartWithinLimit () throws Exception {

		// 項目もファイルも 1 MiB を超え、合わせても max_request_size に収まる大きさ
		int length = MIB + MIB / 4;
		HttpResponse<String> response = send("/upload", "multipart/form-data; boundary=" + BOUNDARY,
			multipart(length, length), false);

		assertEquals(200, response.statusCode(), response.body());
		assertEquals("files=1 length=" + length, response.body());

	}

	// endregion

	// region 上限の外側

	@Test
	@DisplayName("max_request_size を超える JSON の本文は、これまでどおり 413")
	void jsonOverLimit () throws Exception {

		assertTooLarge(send("/json", "application/json", json(OVER_LIMIT), false));

	}

	@Test
	@DisplayName("max_request_size を超えるフォームの本文は、これまでどおり 413")
	void formOverLimit () throws Exception {

		assertTooLarge(send("/form", "application/x-www-form-urlencoded", form(OVER_LIMIT), false));

	}

	@Test
	@DisplayName("max_request_size を超える大きさを名乗らない（chunked）JSON の本文は 413")
	void chunkedJsonOverLimit () throws Exception {

		assertTooLarge(send("/json", "application/json", json(OVER_LIMIT), true));

	}

	@Test
	@DisplayName("max_request_size を超える大きさを名乗らない（chunked）フォームの本文は 413")
	void chunkedFormOverLimit () throws Exception {

		assertTooLarge(send("/form", "application/x-www-form-urlencoded", form(OVER_LIMIT), true));

	}

	@Test
	@DisplayName("max_request_size を超える大きさを名乗らない（chunked）文字列の本文は 413")
	void chunkedTextOverLimit () throws Exception {

		assertTooLarge(send("/text", "text/plain", text(OVER_LIMIT), true));

	}

	// endregion

	// region ヘルパー

	/**
	 * 読めて、長さが合っているか
	 *
	 * @param response	レスポンス
	 * @param length	送った値の長さ
	 */
	private static void assertRead (HttpResponse<String> response, int length) {

		assertEquals(200, response.statusCode(), response.body());
		assertEquals("length=" + length, response.body());

	}

	/**
	 * 413 か（文言は HelidonTooLargeTest で見る。応答の本文には出さない）
	 *
	 * @param response	レスポンス
	 */
	private static void assertTooLarge (HttpResponse<String> response) {

		assertEquals(413, response.statusCode(), response.body());

	}

	/**
	 * 投げる
	 *
	 * @param path			パス
	 * @param contentType	Content-Type
	 * @param body			本体
	 * @param chunked		大きさを名乗らずに送る場合 = true
	 * @return	レスポンス
	 * @throws Exception	通信に失敗した場合
	 */
	private static HttpResponse<String> send (String path, String contentType, byte[] body, boolean chunked)
		throws Exception {

		HttpRequest.BodyPublisher publisher = chunked
			? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))
			: HttpRequest.BodyPublishers.ofByteArray(body);

		try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
			return client.send(
				HttpRequest.newBuilder(URI.create("http://localhost:%d%s".formatted(server.port(), path)))
					/*
					 * 本文を送る前に断られるのを待つ。
					 * 大きさを名乗って上限を超えると、helidon は本文を読まずに 413 を返して接続を閉じる。
					 * 待たずに送ると、送り終える前に閉じられて応答を受け取れないことがある。
					 */
					.expectContinue(body.length > MAX_REQUEST_SIZE && !chunked)
					.header("Content-Type", contentType)
					.POST(publisher)
					.build()
				, HttpResponse.BodyHandlers.ofString());
		}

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
	 * {@code text=aaa…} の本体
	 *
	 * @param length	値の長さ
	 * @return	本体
	 */
	private static byte[] form (int length) {

		return ("text=" + URLEncoder.encode("a".repeat(length), StandardCharsets.US_ASCII))
			.getBytes(StandardCharsets.US_ASCII);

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

	/**
	 * 項目 1 つとファイル 1 つの multipart の本体
	 *
	 * @param fieldLength	項目の値の長さ
	 * @param fileLength	ファイルの大きさ
	 * @return	本体
	 * @throws Exception	組み立てに失敗した場合
	 */
	private static byte[] multipart (int fieldLength, int fileLength) throws Exception {

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(("--" + BOUNDARY + "\r\n"
			+ "Content-Disposition: form-data; name=\"text\"\r\n"
			+ "\r\n"
			+ "a".repeat(fieldLength) + "\r\n").getBytes(StandardCharsets.UTF_8));
		out.write(("--" + BOUNDARY + "\r\n"
			+ "Content-Disposition: form-data; name=\"file\"; filename=\"big.txt\"\r\n"
			+ "Content-Type: text/plain\r\n"
			+ "\r\n"
			+ "b".repeat(fileLength) + "\r\n").getBytes(StandardCharsets.UTF_8));
		out.write(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));

		return out.toByteArray();

	}

	// endregion

}
