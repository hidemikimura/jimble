package io.jimble.web.server;

import com.typesafe.config.ConfigFactory;

import io.jimble.util.conf.Conf;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本文を読み残して断っても、応答が相手に届くか
 *
 * <p>
 * 読み残したままソケットを閉じると、OS は RST を送る。相手がまだ読んでいない応答は、それで捨てられる。
 * <b>本文を全部送ってから応答を読む相手</b>（素朴なクライアントやプロキシ）で確かめる。
 * 送りながら読む相手では、間に合ったときは届いてしまい、たまにしか落ちない。
 * </p>
 */
class UnreadBodyCloseIntegrationTest {

	/** 本文の上限 */
	private static final int MAX_REQUEST_SIZE = 64 * 1024;

	/** 送る本文の大きさ（ソケットのバッファに収まらない大きさ） */
	private static final int BODY_SIZE = 8 * 1024 * 1024;

	/** 1 回に送る大きさ */
	private static final int CHUNK_SIZE = 16 * 1024;

	/** 読み捨てが終わるのを待つ上限に足す余裕 */
	private static final Duration MARGIN = Duration.ofSeconds(5);

	/* サーバー */
	private static JimbleServer server;

	@BeforeAll
	static void startServer () {

		Conf.reload();
		Conf.replace(ConfigFactory.parseString("""
			server { max_request_size = %dB }
			upload { max_total_size = %dB }
			""".formatted(MAX_REQUEST_SIZE, MAX_REQUEST_SIZE))
			.withFallback(Conf.conf().config()));

		JimbleApp app = new JimbleApp() {
			{
				post("/text", context -> context.response().send("length=" + context.request().bodyText().length()));
				post("/unread", context -> context.response().code(401).send("unread"));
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

	@Test
	@DisplayName("chunked の本文が上限を超えたとき、送り終えてから読む相手にも 413 が届く")
	void chunkedTooLargeReachesClient () throws Exception {

		try (Socket socket = connect()) {
			sendChunked(socket, "/text", BODY_SIZE);
			assertStatus(413, readHead(socket));
		}

	}

	@Test
	@DisplayName("大きさを名乗った本文が上限を超えたとき、送り終えてから読む相手にも 413 が届く")
	void contentLengthTooLargeReachesClient () throws Exception {

		try (Socket socket = connect()) {
			OutputStream out = socket.getOutputStream();
			out.write(head("/text", "Content-Length: " + BODY_SIZE));
			out.write(body(BODY_SIZE));
			assertStatus(413, readHead(socket));
		}

	}

	@Test
	@DisplayName("ルートが本文を読まずに返した応答も、上限を超えた chunked を送り終えてから読む相手に届く")
	void unreadResponseReachesClient () throws Exception {

		try (Socket socket = connect()) {
			sendChunked(socket, "/unread", BODY_SIZE);
			assertStatus(401, readHead(socket));
		}

	}

	@Test
	@DisplayName("読み残して閉じる応答は Connection: close を名乗る。使い回した相手の次のリクエストを読み捨てないため")
	void tellsConnectionClose () throws Exception {

		try (Socket socket = connect()) {
			sendChunked(socket, "/text", BODY_SIZE);
			assertTrue(closes(readHead(socket)));
		}

	}

	@Test
	@DisplayName("本文を読み終えた chunked のリクエストは、これまでどおり接続を使い回せる")
	void keepsAliveWhenBodyIsRead () throws Exception {

		try (Socket socket = connect()) {
			for (int i = 0; i < 2; i++) {
				sendChunked(socket, "/text", CHUNK_SIZE);
				String head = readHead(socket);
				assertStatus(200, head);
				assertFalse(closes(head), head);
				socket.getInputStream().readNBytes(("length=" + CHUNK_SIZE).length());
			}
		}

	}

	@Test
	@DisplayName("相手が黙って接続を閉じなくても、サーバーは待ち続けずに閉じる")
	void closesWhenClientStaysSilent () throws Exception {

		try (Socket socket = connect()) {
			socket.setSoTimeout((int) LingeringClose.IDLE_TIMEOUT.plus(MARGIN).toMillis());
			socket.getOutputStream().write(head("/text", "Content-Length: " + BODY_SIZE));

			// 本文を送らず、応答のあとが EOF になるまで読む（閉じなければ SocketTimeoutException）
			String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);

			assertStatus(413, response);
		}

	}

	@Test
	@DisplayName("読み捨てている最中でも、サーバーの停止は読み捨てが終わるのを待たない")
	void stopDoesNotWaitForLingering () throws Exception {

		JimbleServer other = JimbleServer.start(new JimbleApp() {
			{
				post("/text", context -> context.response().send("length=" + context.request().bodyText().length()));
			}
		}, 0);

		try (Socket socket = new Socket("localhost", other.port())) {
			socket.setSoTimeout(20_000);
			socket.getOutputStream().write(head("/text", "Content-Length: " + BODY_SIZE));
			assertStatus(413, readHead(socket));

			long start = System.nanoTime();
			other.stop();
			Duration stopping = Duration.ofNanos(System.nanoTime() - start);

			assertTrue(stopping.compareTo(LingeringClose.IDLE_TIMEOUT) < 0, "停止に掛かった時間: " + stopping);
		} finally {
			other.stop();
		}

	}

	// region ヘルパー

	/**
	 * 繋ぐ
	 *
	 * @return	ソケット
	 * @throws IOException	繋げない場合
	 */
	private static Socket connect () throws IOException {

		Socket socket = new Socket("localhost", server.port());
		socket.setSoTimeout(20_000);
		return socket;

	}

	/**
	 * リクエストの先頭
	 *
	 * @param path		パス
	 * @param framing	本文の区切り方のヘッダ
	 * @return	先頭
	 */
	private static byte[] head (String path, String framing) {

		return ("POST " + path + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: text/plain\r\n" + framing + "\r\n\r\n")
			.getBytes(StandardCharsets.US_ASCII);

	}

	/**
	 * 本文
	 *
	 * @param size	大きさ
	 * @return	本文
	 */
	private static byte[] body (int size) {

		byte[] body = new byte[size];
		Arrays.fill(body, (byte) 'a');
		return body;

	}

	/**
	 * chunked で、応答を読まずに最後まで送る
	 *
	 * @param socket	ソケット
	 * @param path		パス
	 * @param size		本文の大きさ（{@link #CHUNK_SIZE} の倍数）
	 * @throws IOException	送れない場合
	 */
	private static void sendChunked (Socket socket, String path, int size) throws IOException {

		OutputStream out = socket.getOutputStream();
		byte[] chunk = (Integer.toHexString(CHUNK_SIZE) + "\r\n" + "a".repeat(CHUNK_SIZE) + "\r\n")
			.getBytes(StandardCharsets.US_ASCII);

		out.write(head(path, "Transfer-Encoding: chunked"));
		for (int sent = 0; sent < size; sent += CHUNK_SIZE) {
			out.write(chunk);
		}
		out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));

	}

	/**
	 * 応答のヘッダの終わりまで読む
	 *
	 * @param socket	ソケット
	 * @return	ステータス行とヘッダ
	 * @throws IOException	読めない場合
	 */
	private static String readHead (Socket socket) throws IOException {

		InputStream in = socket.getInputStream();
		StringBuilder head = new StringBuilder();

		while (head.indexOf("\r\n\r\n") < 0) {
			int read = in.read();
			if (read < 0) {
				break;
			}
			head.append((char) read);
		}

		return head.toString();

	}

	/**
	 * ステータスが合っているか
	 *
	 * @param expected	ステータスコード
	 * @param response	応答
	 */
	private static void assertStatus (int expected, String response) {

		assertEquals("HTTP/1.1 " + expected, response.substring(0, Math.min(12, response.length())), response);

	}

	/**
	 * Connection: close があるか
	 *
	 * @param head	ステータス行とヘッダ
	 * @return	ある場合 = true
	 */
	private static boolean closes (String head) {

		return head.toLowerCase().contains("connection: close");

	}

	// endregion

}
