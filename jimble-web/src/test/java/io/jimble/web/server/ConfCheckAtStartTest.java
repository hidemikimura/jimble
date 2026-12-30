package io.jimble.web.server;

import io.jimble.util.conf.Conf;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * サーバーを立てるときに、設定の書き間違いを見る（R06 / D-320）
 */
class ConfCheckAtStartTest {

	private Config before;

	@BeforeEach
	void remember () {
		before = Conf.conf().config();
	}

	@AfterEach
	void restore () {
		Conf.replace(before);
	}

	@Test
	@DisplayName("error なら、server.prt と書いたアプリは立たない")
	void refuses () {

		Conf.replace(ConfigFactory.parseString("jimble.conf_check = error, server.prt = 12345"));

		IllegalStateException ex = assertThrows(IllegalStateException.class, () -> JimbleServer.start(new JimbleApp() {}, 0));

		assertTrue(ex.getMessage().contains("server.prt"), ex.getMessage());

	}

	@Test
	@DisplayName("書かなければ（warn）、今までどおり立つ")
	void warnsByDefault () {

		Conf.replace(ConfigFactory.parseString("server.prt = 12345"));

		JimbleServer server = JimbleServer.start(new JimbleApp() {}, 0);

		try {
			assertTrue(server.port() > 0);
		} finally {
			server.stop();
		}

	}

}
