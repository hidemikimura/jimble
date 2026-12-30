package io.jimble.test;

import io.jimble.web.auth.Principal;
import io.jimble.web.session.SessionStores;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("D-310 テストのクライアント")
class TestClientTest {

	private static final String KEY = "0123456789012345678901234567890123456789";

	private TestConf conf;

	private TestServer server;

	/* cookie.secure は既定（true）のままにする。http の相手でも Cookie を持ち回れることも一緒に見る */
	private TestServer start (String more) {

		conf = TestConf.with("""
			session { store = cookie, secret = "%s" }
			cookie.secret = "%s"
			%s
			""".formatted(KEY, KEY, more));
		SessionStores.reset();
		server = TestServer.start(new KitApp());

		return server;

	}

	@AfterEach
	void close () {

		if (server != null) {
			server.close();
		}

		if (conf != null) {
			conf.close();
		}

		SessionStores.reset();

	}

	@Test
	@DisplayName("リダイレクトを追わず、302 と行き先が見える")
	void doesNotFollowRedirects () {

		TestResponse res = start("").client().get("/away");

		assertEquals(302, res.status());
		assertEquals("/hello", res.location());

	}

	@Test
	@DisplayName("日本語のクエリとヘッダを扱える")
	void sendsAndReads () {

		TestClient client = start("").client();

		assertEquals("東京", client.get("/query?q=東京").body());
		assertEquals("Bearer x", client.header("Authorization", "Bearer x").get("/header").body());
		assertEquals("", client.header("Authorization", null).get("/header").body());

	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@DisplayName("CSRF のトークンを画面から読んで送れる。読むまでは 403")
	void csrf (boolean bindSession) {

		TestClient client = start("csrf.bind_session = " + bindSession).client();

		client.get("/form");
		assertEquals(403, client.postForm("/echo", "a", "1").status(), "トークンを勝手に付けている");

		client.csrfFrom("/form");

		TestResponse form = client.postForm("/echo", "名前", "a&b=c", "items[0][name]", "宿");
		assertEquals(200, form.status(), form::toString);
		assertTrue(form.body().contains("a&b=c") && form.body().contains("宿"), form::toString);

		assertEquals("本", client.postJson("/echo", Map.of("kind", "本")).json().getString("kind"));
		assertEquals("3", client.send("PUT", "/echo", "application/json", "{\"n\":\"3\"}").json().getString("n"));

		assertEquals(200, server.client().csrfFrom("/meta").postForm("/echo").status());

	}

	@Test
	@DisplayName("トークンの無い画面から読もうとすると、画面の中身つきで落ちる")
	void csrfMissing () {

		TestClient client = start("").client();

		AssertionError error = assertThrows(AssertionError.class, () -> client.csrfFrom("/hello"));

		assertTrue(error.getMessage().contains("こんにちは"), error.getMessage());

	}

	@Test
	@DisplayName("サーバーが消した Cookie は送らない。クライアントどうしは Cookie を共有しない")
	void cookiesAreIsolated () {

		TestClient client = start("").client().csrfFrom("/form");

		assertEquals(403, server.client().csrfToken("よその人のトークン".replaceAll(".", "x")).postForm("/echo").status());

		client.get("/forget");
		assertEquals(403, client.postForm("/echo").status());

	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@DisplayName("ログイン済みで始められる。種別と役割が効き、ほかのクライアントには効かない")
	void loginAs (boolean bindSession) {

		TestClient client = start("csrf.bind_session = " + bindSession).client();

		assertEquals(401, client.get("/me").status());

		client.loginAs(Principal.of(7, "申請 太郎", "member"));

		assertEquals("7:申請 太郎", client.get("/me").body());
		assertEquals(403, client.get("/boss").status());
		assertEquals(401, client.get("/op").status());
		assertEquals(401, server.client().get("/me").status());

		// 種別を足しても、先のログインは残る
		client.loginAs(Principal.of(9, "運用", "boss"), "operator");
		assertEquals("op:9", client.get("/op").body());
		assertEquals("7:申請 太郎", client.get("/me").body());

		// 本物のセッションなので、ログアウトも効く
		assertEquals("bye", client.csrfFrom("/form").postForm("/logout").body());
		assertEquals(401, client.get("/me").status());

	}

	@Test
	@DisplayName("セッションの置き場が無いなら、黙って未ログインにせず例外にする")
	void loginNeedsSessionStore () {

		TestClient client = start("session.store = none").client();

		IllegalStateException ex = assertThrows(IllegalStateException.class, () -> client.loginAs(Principal.of(1, "a", "")));

		assertTrue(ex.getMessage().contains("session.store"), ex.getMessage());

	}

	@Test
	@DisplayName("本番の環境ではログイン済みにできない")
	void loginRefusedInProduction () {

		// 差し替えた設定は reload で消えるので、設定なしで立てる
		server = TestServer.start(new KitApp());
		TestClient client = server.client();

		Envs.during("production", () -> {
			IllegalStateException ex = assertThrows(IllegalStateException.class, () -> client.loginAs(Principal.of(1, "a", "")));
			assertTrue(ex.getMessage().contains("production"), ex.getMessage());
		});

	}

	@Test
	@DisplayName("書き方の誤りは、送る前に例外になる")
	void rejectsMistakes () {

		TestClient client = start("").client();

		assertThrows(IllegalArgumentException.class, () -> client.get("hello"));
		assertThrows(IllegalArgumentException.class, () -> client.postForm("/echo", "名前だけ"));
		assertTrue(assertThrows(AssertionError.class, () -> client.get("/hello").json()).getMessage().contains("HTTP 200 こんにちは"));
		assertThrows(AssertionError.class, () -> client.get("/list").json());

	}

}
