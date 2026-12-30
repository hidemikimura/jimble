package io.jimble.test;

import io.jimble.web.auth.Auth;
import io.jimble.web.csrf.Csrf;
import io.jimble.web.server.JimbleApp;

/** 部品を確かめるための小さなアプリ */
final class KitApp extends JimbleApp {

	{
		before(Auth::guard);
		before(Csrf::verify);

		get("/hello", context -> context.response().text("こんにちは")).attribute(Auth.PUBLIC, true);
		get("/away", context -> context.response().redirect("/hello")).attribute(Auth.PUBLIC, true);
		get("/query", context -> context.response().text(context.request().bodyAll().getString("q"))).attribute(Auth.PUBLIC, true);
		get("/list", context -> context.response().text("[]")).attribute(Auth.PUBLIC, true);
		get("/form", context -> context.response().text(
			"<form><input type=\"hidden\" value=\"%s\" name=\"csrf_token\"></form>".formatted(Csrf.token(context)))).attribute(Auth.PUBLIC, true);
		get("/meta", context -> context.response().text(
			"<meta name='csrf-token' content='%s'>".formatted(Csrf.token(context)))).attribute(Auth.PUBLIC, true);
		post("/echo", context -> context.response().json(context.request().bodyAll())).attribute(Auth.PUBLIC, true);
		put("/echo", context -> context.response().json(context.request().bodyAll())).attribute(Auth.PUBLIC, true);
		get("/forget", context -> {
			context.cookies().remove(Csrf.COOKIE_NAME);
			context.response().text("ok");
		}).attribute(Auth.PUBLIC, true);
		get("/header", context -> context.response().text(
			String.valueOf(context.request().header().getStringOptional("authorization")))).attribute(Auth.PUBLIC, true);

		get("/me", context -> context.response().text(Auth.principal(context).id() + ":" + Auth.principal(context).name()));
		get("/boss", context -> context.response().text("boss")).attribute(Auth.ROLE, "boss");
		get("/op", context -> context.response().text("op:" + Auth.principal(context).id())).attribute(Auth.REALM, "operator");
		post("/logout", context -> {
			Auth.logout(context);
			context.response().text("bye");
		});
	}

}
