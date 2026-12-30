package io.jimble.web.server;

import io.jimble.util.data.Data;
import io.jimble.web.auth.Auth;
import io.jimble.web.router.AttributeKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 組み立て終わったアプリの情報（要件 D-324）
 */
class AppInfoTest {

	private static final AttributeKey<String> WEBHOOK = new AttributeKey<>("webhook_secret", "");

	private static final class App extends JimbleApp {

		private App () {

			path("/admin", () -> {
				before(Auth::guard);
				attribute(Auth.ROLE, "admin");
				get("/users", context -> context.response().text("x")).tag("users");
			});
			post("/hook", context -> context.response().text("x")).attribute(WEBHOOK, "s3cr3t-token").attribute(Auth.PUBLIC, true);

		}

	}

	@Test
	@DisplayName("引き継いだ属性とフィルタまで出す。知らない属性の値は出さない")
	void describes () {

		Data info = AppInfo.of(new App());
		String json = info.getJsonString();

		assertEquals(AppInfo.FORMAT_VERSION, info.getInt("format"));
		Data users = info.getDataList("routes").getFirst();
		assertEquals("/admin/users", users.getString("path"));
		assertEquals("auth_role", users.getDataList("attributes").getFirst().getString("name"));
		assertEquals("admin", users.getDataList("attributes").getFirst().getString("value"));
		assertEquals(java.util.List.of(App.class.getName() + " (lambda)"), users.getStringList("before"));

		assertFalse(json.contains("s3cr3t-token"), json);
		assertTrue(json.contains("\"webhook_secret\"") && json.contains("\"omitted\":true"), json);
		assertTrue(json.contains("\"notDescribed\":[\"authentication\",\"input\",\"output\"]"), json);

	}

	@Test
	@DisplayName("言われたときだけファイルに書く")
	void publishes (@TempDir Path dir) throws Exception {

		Path file = dir.resolve("run/app.json");

		JimbleServer silent = JimbleServer.start(new App(), 0);
		silent.stop();
		assertFalse(Files.exists(file));

		System.setProperty(AppInfo.PROPERTY_FILE, file.toString());
		JimbleServer server = JimbleServer.start(new App(), 0);

		try {
			assertTrue(Files.readString(file).contains("\"port\":" + server.port()));
		} finally {
			server.stop();
			System.clearProperty(AppInfo.PROPERTY_FILE);
		}

	}

}
