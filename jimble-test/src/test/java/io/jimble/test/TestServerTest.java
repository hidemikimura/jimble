package io.jimble.test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("D-310 テストのサーバー")
class TestServerTest {

	@Test
	@DisplayName("空いたポートで立ち、閉じるとポートを離す")
	void startsAndReleasesThePort () {

		int port;

		try (TestServer server = TestServer.start(new KitApp())) {
			port = server.port();
			assertEquals("こんにちは", server.client().get("/hello").body());
		}

		assertThrows(ConnectException.class, () -> {
			try (Socket socket = new Socket()) {
				socket.connect(new InetSocketAddress("127.0.0.1", port), 1000);
			}
		});

	}

	@Test
	@DisplayName("止め忘れたまま次を立てると例外になり、立てたところが分かる")
	void refusesWhenThePreviousOneIsStillOpen () {

		try (TestServer leaked = TestServer.start(new KitApp())) {

			IllegalStateException ex = assertThrows(IllegalStateException.class, () -> TestServer.start(new KitApp()));

			assertTrue(ex.getMessage().contains("閉じていません"), ex.getMessage());
			assertTrue(ex.getMessage().contains(String.valueOf(leaked.port())), ex.getMessage());
			assertEquals(getClass().getName(), java.util.Arrays.stream(ex.getCause().getStackTrace())
				.map(StackTraceElement::getClassName).filter(name -> !name.equals(TestServer.class.getName())).findFirst().orElse(""));

		}

		// 閉じたあとは立てられる
		assertDoesNotThrow(() -> TestServer.start(new KitApp()).close());

	}

	@Test
	@DisplayName("2回閉じても、あとから立てたものを巻き込まない")
	void closingTwiceIsHarmless () {

		TestServer first = TestServer.start(new KitApp());
		first.close();

		try (TestServer second = TestServer.start(new KitApp())) {
			first.close();
			assertEquals(200, second.client().get("/hello").status());
		}

	}

	@Test
	@DisplayName("本番の環境では立てない（略記の prod でも）")
	void refusesInProduction () {

		for (String env : new String[] { "production", "prod" }) {
			Envs.during(env, () -> {
				IllegalStateException ex = assertThrows(IllegalStateException.class, () -> TestServer.start(new KitApp()));
				assertTrue(ex.getMessage().contains(env), ex.getMessage());
			});
		}

	}

}
