package io.jimble.gradle.ai;

import io.jimble.gradle.ai.check.CheckInput;
import io.jimble.gradle.ai.check.CheckResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 構文木と型で見る規則（要件 D-309）
 *
 * <p>
 * <b>正規表現では誤検知か見落としになった例</b>を、規則ごとに固める。
 * jimble の型は {@code check-stubs} の雛形で渡す（このビルドは本体に依存できない）。
 * </p>
 */
class JimbleTypedCheckTest {

	private static final String IMPORTS = """
		package app;
		import io.jimble.batch.*; import io.jimble.db.*; import io.jimble.db.migration.*; import io.jimble.db.sql.*;
		import io.jimble.util.data.*; import io.jimble.util.log.*; import io.jimble.web.auth.*; import io.jimble.web.context.*;
		import io.jimble.web.request.*; import io.jimble.web.router.*; import io.jimble.web.server.*; import java.io.*; import java.util.function.*;
		""";

	private static final int HEADER_LINES = 4;

	@TempDir
	private Path root;

	private Path stubs;

	@BeforeEach
	void stubs () throws URISyntaxException {

		stubs = Path.of(Objects.requireNonNull(getClass().getResource("/check-stubs")).toURI());

	}

	private void write (String path, String text) throws IOException {

		Path file = root.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);

	}

	private CheckResult run () {

		return JimbleChecker.run(new CheckInput(root, root, "3.0.0", List.of(), List.of(stubs), false));

	}

	/** 本文を A.java に書いて見る（行は本文の中で数える。型が全部分かることも確かめる） */
	private List<String> check (String body) throws IOException {

		write("src/main/java/app/A.java", IMPORTS + body);
		CheckResult result = run();
		assertEquals(List.of(), result.unverified(), "例はコンパイルが通るように書く");
		return result.findings().stream().map(f -> f.rule() + ":" + (f.line() - HEADER_LINES)).toList();

	}

	// region 規則ごと

	@Test
	@DisplayName("J101 変数に入れた Request も見つける（型の分からない呼び出しとしても出す）。Request のメソッドと、別のクラスの request() は見つけない")
	void requestVariable () throws IOException {

		write("src/main/java/app/A.java", IMPORTS + """
			class A {
				interface Exchange { java.net.http.HttpResponse<String> request (); }
				void a (WebContext context, Exchange exchange) {
					Request r = context.request();
					String x = r.getString("x");
					Class<?> c = r.getClass();
					Object u = exchange.request().getClass();
					String other = exchange.request().getString("x");
				}
			}
			""");
		CheckResult result = run();

		assertEquals(List.of("J101:" + (HEADER_LINES + 5)), result.findings().stream().map(f -> f.rule() + ":" + f.line()).toList());
		assertEquals(2, result.unresolvedCalls(), "無いメソッドは、型の分からない呼び出しでもある");

	}

	@Test
	@DisplayName("J102 別のクラスの path / before は見つけない。ブロックの中の map.get() はルートに数えない。同じクラスのメソッドで足したルートは数える")
	void filterOnlyBlock () throws IOException {

		assertEquals(List.of("J102:8"), check("""
			class A extends JimbleApp {
				interface Job { void before (Runnable r); }
				static class Files2 { static void path (String p, Runnable r) {} }
				Job job;
				java.util.Map<String, String> map;
				{
					Files2.path("/x", () -> job.before(null));
					path("/mcp", () -> { before(Auth::guard); map.get("k"); });
					path("/ok", () -> { before(Auth::guard); routes(); });
				}
				void routes () { get("/r", c -> {}); }
			}
			"""));

	}

	@Test
	@DisplayName("J301 呼ばれる順で見る。別のメソッドの load は見つけず、改行を挟んだ呼び出しと、同じクラスのメソッド越しは見つける")
	void migrationOrder () throws IOException {

		assertEquals(List.of("J301:3", "J301:7"), check("""
			class A {
				static void bad () { DBUtil
					.load(null, A.class); Migration
					.install(); }
				static void only () { DBUtil.load(null, A.class); }
				static void good () { Migration.install(); DBUtil.load(null, A.class); }
				static void helper () { only(); Migration.install(); }
			}
			"""));

	}

	@Test
	@DisplayName("J301 起動の手順（step にメソッド参照で書いたもの）も、書いた順で見る")
	void migrationOrderInSteps () throws IOException {

		assertEquals(List.of("J301:5"), check("""
			class A {
				A step (Runnable run) { return this; }
				static final A GOOD = new A().step(Migration::install).step(() -> DBUtil.load(null, A.class));
				static final A BAD = new A().step(() -> DBUtil.load(null, A.class))
					.step(Migration::install);
			}
			"""));

	}

	@Test
	@DisplayName("J302 static import でも見つける。J303 は呼ばれる順で見る（登録のメソッドが下に書いてあってもよい）")
	void batch () throws IOException {

		write("src/main/java/app/B.java", """
			package app;
			import static io.jimble.batch.BatchRegistry.*;
			class B { static void run (io.jimble.db.DB db) { sync(db); } }
			""");
		assertEquals(List.of("J302:" + (3 - HEADER_LINES)), check("class A {}\n"));

		assertEquals(List.of("J303:4"), check("""
			class A {
				static void good (DB db) { BatchTables.install(db); register(); BatchRegistry.sync(db); }
				static void register () { BatchRegistry.add(Object::new); }
				static void bad (DB db) { BatchRegistry.sync(db); register(); }
			}
			"""));

	}

	@Test
	@DisplayName("J304 定数で書いたキューの名前も見る")
	void queueConstant () throws IOException {

		write("conf/application.conf", "codegen { exclude_tables = [] }\n");
		assertEquals(List.of("J304:" + -HEADER_LINES), check("""
			class A { static final String PREFIX = "mq_"; public String queueName () { return PREFIX + "notice"; } }
			"""));

	}

	@Test
	@DisplayName("J401 ラムダの guard も見る。となりのブロックの深いところの guard は外側ではない")
	void guardOrder () throws IOException {

		assertEquals(List.of("J401:4"), check("""
			class A extends JimbleApp {{
				before(context -> Auth.guard(context));
				path("/ops", () -> { attribute(Auth.REALM, "o");
					before(Remember.restore("o", id -> null)); get("/h", c -> {}); });
			}}
			"""));

		assertEquals(List.of(), check("""
			class A extends JimbleApp {{
				path("/web", () -> { before(Auth::guard); get("/h", c -> {}); });
				path("/api", () -> path("/ops", () -> { attribute(Auth.REALM, "o");
					before(Remember.restore("o", id -> null)); before(Auth::guard); get("/h", c -> {}); }));
			}}
			"""));

	}

	@Test
	@DisplayName("J402 別の Remember は見つけない。別のメソッドの revoke では見逃さず、呼ぶ側が revoke していれば出さない")
	void forgetAll () throws IOException {

		write("src/main/java/my/Remember.java", "package my; public class Remember { public static void forgetAll (long id) {} }\n");

		assertEquals(List.of("J402:4"), check("""
			class A {
				void other () { my.Remember.forgetAll(1); }
				void logout (WebContext c) { Auth.revokeOthers(c); }
				void bad () { Remember.forgetAll(1); }
				void all (long id) { forget(id); Auth.revoke(id); }
				void forget (long id) { Remember.forgetAll(id); }
			}
			"""));

	}

	@Test
	@DisplayName("J403 別のメソッドで attempt を使っていても、waitSeconds → fail は見つける")
	void lockout () throws IOException {

		assertEquals(List.of("J403:3"), check("""
			class A {
				void good (String k) { if (Lockout.attempt(k) > 0) { return; } }
				void bad (String k) { if (Lockout.waitSeconds(k) > 0) { return; } Lockout.fail(k); }
			}
			"""));

	}

	@Test
	@DisplayName("J601 ログに書くだけなら見つけない。500 と比べていなければ、ほかの数字や code(500) があっても見つける")
	void errorMessage () throws IOException {

		assertEquals(List.of("J601:4", "J601:5"), check("""
			class A extends JimbleApp {{
				error((c, e, s) -> { Log.warn("失敗: " + e.getMessage()); c.response().json("error", "x"); });
				error((c, e, s) -> c.response().json("error", s >= 500 ? "x" : e.getMessage()));
				error((c, e, s) -> { Thread.sleep(1500); c.response().json("error", e.getMessage()); });
				error((c, e, s) -> c.response().code(500).json("error", e.getMessage()));
				error((c, e, s) -> c.response().json("error", s / 100 == 5 ? "x" : e.getMessage()));
			}}
			"""));

	}

	@Test
	@DisplayName("J602 Function.apply・別のメソッドの同じ名前・項目を選んで作った Data は見つけない。詰め替えた変数は見つける")
	void wholeRow () throws IOException {

		assertEquals(List.of("J602:5", "J602:6"), check("""
			class A {
				UpdateBuilder q;
				void function (WebContext c, Function<Data, String> f) { f.apply(c.request().bodyAll()); }
				void other () { Data form = new Data(); q.setRow(form); }
				void alias (WebContext c) { Data form = c.request().bodyAll(); Data row = form; q.setRow(row); }
				void nested (WebContext c) { q.apply(c.request().bodyAll().getData("user")); }
				void picked (WebContext c) { Data row = new Data().putData("name", c.request().bodyAll().getString("name")); q.setRow(row); }
			}
			"""));

	}

	@Test
	@DisplayName("J701 トランザクションと関係のない空の catch は見つけない。中の SQL の失敗・外の TransactionException を捨てるものは見つける")
	void emptyCatch () throws IOException {

		assertEquals(List.of("J701:5", "J701:6", "J701:7", "J701:13"), check("""
			class A {
				DB db;
				void close (InputStream in) { try { in.close(); } catch (IOException e) {} }
				void inside (InputStream in) { db.transaction(tx -> {
					try { db.execute(""); } catch (Exception e) {}
					try { save(); } catch (RuntimeException e) { }
					try { save(); } catch (SqlExecuteException e) { /* 捨てる */ }
					try { in.close(); } catch (Exception e) {}
					try { Integer.parseInt("x"); db.execute(""); } catch (NumberFormatException e) {}
				}); }
				void save () { db.execute(""); }
				void unrelated (java.util.regex.Matcher m) { try { m.group(); } catch (Exception e) {} }
				void outside () { try (Tx tx = db.begin()) { tx.commit(); } catch (Exception e) {} }
			}
			"""));

	}

	@Test
	@DisplayName("J102 自分で定義した path / before は見つけない。ルーターを別のクラスへ渡していれば、そこで足しているかもしれないので出さない")
	void routesElsewhere () throws IOException {

		write("src/main/java/app/Admin.java", """
			package app;
			class Admin {
				static void install (io.jimble.web.router.Router r) { r.get("/a", c -> {}); }
			}
			abstract class Base extends io.jimble.web.server.JimbleApp { void shared () { get("/s", c -> {}); } }
			""");

		assertEquals(List.of("J102:4", "J102:7"), check("""
			class A extends Base {
				static void router (Router router) {
					router.path("/admin", r -> { r.before(Auth::guard); Admin.install(r); });
					router.path("/none", r -> { r.before(c -> Admin.install(null)); });
				}
				{ path("/s", () -> { before(Auth::guard); shared(); }); }
				{ path("/t", () -> before(c -> shared())); }
			}
			class Own { void path (String p, Runnable r) {} void before (Handler h) {} { path("/x", () -> before(null)); } }
			class Mixed extends JimbleApp { static class F { static void path (String p, Runnable r) {} } { F.path("/x", () -> before(Auth::guard)); } }
			"""));

	}

	@Test
	@DisplayName("J401 種別の無いブロックと、同じブロックの中の並びは見つけない")
	void guardWithoutRealm () throws IOException {

		String app = """
			class A extends JimbleApp {{
				%s
				path("/ops", () -> { %s before(Remember.restore("o", id -> null)); get("/h", c -> {}); });
			}}
			""";

		assertEquals(List.of(), check(app.formatted("before(Auth::guard);", "")));
		assertEquals(List.of(), check(app.formatted("", "attribute(Auth.REALM, \"o\"); before(Auth::guard);")));

	}

	@Test
	@DisplayName("J403 fail が attempt と同じ流れにしか無ければ、待ち時間を読むだけのメソッドは見つけない")
	void lockoutReadOnly () throws IOException {

		assertEquals(List.of(), check("""
			class A {
				void login (String k) { if (Lockout.attempt(k) == 0) { Lockout.fail(k); } }
				long left (String k) { return Lockout.waitSeconds(k); }
			}
			"""));

	}

	@Test
	@DisplayName("J601 switch で 500 番台を分けていれば見つけない。500 を足すだけの式は比べたことにならない")
	void errorSwitch () throws IOException {

		assertEquals(List.of("J601:3"), check("""
			class A extends JimbleApp {{
				error((c, e, s) -> { String m = switch (s) { case 500, 503 -> "NG"; default -> e.getMessage(); }; c.response().json("m", m); });
				error((c, e, s) -> c.response().code(s + 500).json("m", e.getMessage()));
			}}
			"""));

	}

	@Test
	@DisplayName("J602 真偽値・日付・Object で1つずつ取り出して組んだ行は見つけない。Optional や Map 越しの行は見つける")
	void singleValues () throws IOException {

		assertEquals(List.of("J602:8", "J602:9"), check("""
			class A {
				void a (WebContext c, UpdateBuilder q) {
					Data b = c.request().bodyAll();
					q.setRow(new Data().putData("a", b.getBooleanObject("a")));
					q.setRow(new Data().putData("a", b.getDate("a")));
					q.setRow(new Data().putData("a", b.getObject("a")));
					q.setRow(new Data().putData("a", b.isEmpty()));
					q.setRow(java.util.Optional.of(b).orElseThrow());
					q.setRow((Data) b.get("user"));
				}
			}
			"""));

	}

	@Test
	@DisplayName("J701 ラムダの中で変数に入れた begin・メソッド参照・トランザクションから呼ぶメソッド・別のクラスの TransactionException")
	void emptyCatchReach () throws IOException {

		write("src/main/java/app/Save.java", "package app;\nclass Save { static void run () {} }\n");

		// 4 行目は閉じない begin() なので、J703 も出る
		assertEquals(List.of("J701:5", "J701:9", "J701:10", "J701:14", "J701:15", "J703:4"), check("""
			class A extends JimbleApp {
				DB db;
				java.util.List<String> rows;
				{ get("/x", c -> { Tx tx = db.begin();
					try { db.execute("a"); } catch (Exception e) {}
					tx.commit(); }); get("/y", c -> { try { db.execute("b"); } catch (Exception e) {} }); }
				void refs () { db.transaction(tx -> {
					// メソッド参照
					try { rows.forEach(db::execute); } catch (Exception e) {}
					try { rows.forEach(this::save); } catch (Exception e) {}
					step();
				}); }
				void save (String row) { db.execute(row); }
				void step () { try { db.execute("a"); } catch (Exception e) {} }
				void other () { try { Save.run(); } catch (TransactionException e) {} }
				void unrelated () { try { Save.run(); } catch (Exception e) {} }
			}
			"""));

	}

	// endregion

	// region 確かめられなかったこと

	@Test
	@DisplayName("型が分からなくても、var の Tx と、引数の数が合うメソッドは分かる")
	void namesOnly () throws IOException {

		write("src/main/java/app/A.java", """
			package app;
			class A {
				void a () { try (var tx = db.begin()) { try { db.execute("a"); } catch (Exception e) {} tx.commit(); } }
				void b () { load(unknown(), 1); Migration.install(); }
				void load () { DBUtil.load(null, A.class); }
				void load (Object x) { }
			}
			""");
		CheckResult result = JimbleChecker.run(new CheckInput(root, root, "3.0.0", List.of(), List.of(), false));

		assertEquals(List.of("J701:3"), result.findings().stream().map(f -> f.rule() + ":" + f.line()).toList());

	}

	@Test
	@DisplayName("同じ名前のクラスが2つあれば、2つ目も名前で見て、2つあることを言う")
	void duplicateClass () throws IOException {

		String body = IMPORTS + """
			class A extends JimbleApp {
				void a (WebContext c) { Data form = c.request().bodyAll(); new UpdateBuilder().setRow(form); }
				void other () { Data form = new Data(); new UpdateBuilder().setRow(form); }
				void boot () { load(); Migration.install(); }
				void load () { DBUtil.load(null, A.class); }
				{ path("/a", () -> { before(Auth::guard); routes(); }); }
				void routes () { get("/r", c -> {}); }
			}
			""";
		write("src/main/java/app/A.java", body);
		write("src/test/java/app/A.java", body);
		CheckResult result = run();

		for (String set : List.of("main", "test")) {
			assertEquals(List.of("J301:" + (HEADER_LINES + 4), "J602:" + (HEADER_LINES + 2)), result.findings().stream()
				.filter(f -> f.file().startsWith("src/" + set)).map(f -> f.rule() + ":" + f.line()).toList(), set);
		}
		assertTrue(result.unverified().stream().anyMatch(it -> it.file().equals("src/test/java/app/A.java") && it.reason().contains("同じ名前のクラス"))
			, result.unverified().toString());

	}

	@Test
	@DisplayName("構文の誤りがあっても、残りは見る。誤りの場所を「確かめられなかったこと」に出す")
	void syntaxError () throws IOException {

		write("src/main/java/app/A.java", IMPORTS + """
			class A {
				void a () { int x = 1 }
				void b () { DBUtil.load(null, A.class); Migration.install(); }
			}
			""");
		CheckResult result = run();

		assertEquals(List.of("J301"), result.findings().stream().map(JimbleChecker.Finding::rule).toList());
		assertEquals(HEADER_LINES + 2, result.unverified().get(0).line());
		assertTrue(result.unverified().get(0).reason().contains("構文"), result.unverified().toString());

	}

	@Test
	@DisplayName("型が分からなくても名前で見つけ、分からなかった呼び出しの数を出す。import が別のクラスを指していれば見つけない")
	void unresolved () throws IOException {

		write("src/main/java/app/A.java", """
			package app;
			import other.Remember;
			class A { void a () { Remember.forgetAll(1); io.jimble.db.DBUtil.load(null, A.class); io.jimble.db.migration.Migration.install(); } }
			""");
		CheckResult result = JimbleChecker.run(new CheckInput(root, root, "3.0.0", List.of(), List.of(), false));

		assertEquals(List.of("J301"), result.findings().stream().map(JimbleChecker.Finding::rule).toList());
		assertEquals(3, result.unverified().get(0).calls());
		assertEquals(3, result.calls());

	}

	@Test
	@DisplayName("module-info.java があっても、型の分かり方は変わらない")
	void moduleInfo () throws IOException {

		write("src/main/java/module-info.java", "module app { requires io.jimble.web; }\n");
		assertEquals(List.of(), check("class A { void a () { Migration.install(); } }\n"));

	}

	@Test
	@DisplayName("ソースが無ければ、何も見つけず、確かめられなかったことも無い")
	void noSources () {

		CheckResult result = run();
		assertTrue(result.findings().isEmpty());
		assertTrue(result.unverified().isEmpty());
		assertEquals(0, result.files());

	}

	// endregion

	// region JSON

	@Test
	@DisplayName("JSON に、規則・重さ・ファイル・行・文・直し方・引き先と、確かめられなかったことを書く")
	void json () throws IOException {

		write("src/main/java/app/A.java", IMPORTS + "class A { void a () { DBUtil.load(null, A.class); Migration.install(); no(); } }\n");
		String json = run().toJson(":app", "3.0.0");

		for (String part : List.of("\"project\": \":app\"", "\"rule\": \"J301\"", "\"level\": \"ERROR\"", "\"file\": \"src/main/java/app/A.java\""
			, "\"line\": 5", "\"message\": \"Migration", "\"fix\": \"", "\"url\": \"https://jimble.io/ja/codegen.md\"", "\"unverified\": [", "\"calls\": 1")) {
			assertTrue(json.contains(part), part + "\n" + json);
		}
		assertFalse(json.contains("\t"), "制御文字はエスケープする");
		assertEquals("\"a\\\"b\\\\c\\n\\u0001\"", CheckResult.quote("a\"b\\c\n\u0001"));

	}

	// endregion

}
