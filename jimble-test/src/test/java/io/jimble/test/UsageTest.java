package io.jimble.test;

import io.jimble.util.conf.Conf;
import io.jimble.web.auth.Auth;
import io.jimble.web.auth.Principal;
import io.jimble.web.csrf.Csrf;
import io.jimble.web.server.JimbleApp;
import io.jimble.web.session.SessionStores;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 使い方（{@code docs/site} のテストのページに、ここのコードがそのまま載る）
 */
@DisplayName("D-310 使い方")
class UsageTest {

	/** 例のアプリ */
	private static final class App extends JimbleApp {

		{
			before(Auth::guard);
			before(Csrf::verify);

			get("/hello", context -> context.response().text("hello")).attribute(Auth.PUBLIC, true);
			get("/requests/new", context -> context.response().text(
				"<input type=\"hidden\" name=\"csrf_token\" value=\"%s\">".formatted(Csrf.token(context)))).attribute(Auth.PUBLIC, true);
			post("/requests", context -> context.response().code(201).json(context.request().bodyAll())).attribute(Auth.PUBLIC, true);
			get("/me", context -> context.response().text(Auth.principal(context).name()));
			get("/approvals", context -> context.response().text("ok")).attribute(Auth.ROLE, "approver");
			get("/admin", context -> context.response().text("ok")).attribute(Auth.REALM, "operator");
		}

	}

	private static TestConf conf;

	@BeforeAll
	static void configure () {

		conf = TestConf.with("""
			session { store = cookie, secret = "0123456789012345678901234567890123456789" }
			cookie.secret = "0123456789012345678901234567890123456789"
			""");
		SessionStores.reset();

	}

	@AfterAll
	static void restore () {

		conf.close();
		SessionStores.reset();

	}

	// docs:begin testkit-server
	@AutoClose                        // テストのクラスが終わると止まる（JUnit 5.11 以降）
	static TestServer server;

	@BeforeAll
	static void start () {
		server = TestServer.start(new App());
	}

	@Test
	void hello () {

		TestResponse res = server.client().get("/hello");

		assertEquals(200, res.status(), res::toString);   // 落ちたら、返ってきた本文が見える
		assertEquals("hello", res.body());

	}
	// docs:end

	@Test
	void form () {

		// docs:begin testkit-form
		TestClient client = server.client();     // 呼ぶたびに別のブラウザ（Cookie を共有しない）

		client.csrfFrom("/requests/new");        // 画面を開き、hidden の csrf_token を読む

		TestResponse res = client.postForm("/requests", "kind", "travel", "items[0][name]", "新幹線");

		assertEquals(201, res.status(), res::toString);
		assertEquals("travel", res.json().getString("kind"));
		// docs:end

	}

	@Test
	void login () {

		// docs:begin testkit-login
		TestClient member = server.client().loginAs(Principal.of(1, "申請 太郎", "member"));

		assertEquals("申請 太郎", member.get("/me").body());
		assertEquals(403, member.get("/approvals").status());      // 役割が足りない

		// ログインの種別（Auth.REALM）があるなら2つ目に渡す
		TestClient operator = server.client().loginAs(Principal.of(9, "運用", ""), "operator");

		assertEquals(200, operator.get("/admin").status());
		// docs:end

	}

	@Test
	void replaceConf () {

		// docs:begin testkit-conf
		try (TestConf _ = TestConf.with("upload.max_file_size = 10")) {
			assertEquals(10, Conf.conf().getInt("upload.max_file_size"));
		}
		// 抜けたら戻っている（例外で抜けても）
		// docs:end

		assertEquals(false, Conf.conf().has("upload.max_file_size"));

	}

}
