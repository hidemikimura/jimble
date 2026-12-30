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
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 動かしても黙って間違える・件数が増えてから壊れる書き方の規則（要件 D-311）
 *
 * <p>規則ごとに、当たる例・当たらない例・{@code jimble-check:ignore} で消える例を固める。</p>
 */
class JimblePitfallCheckTest {

	private static final String IMPORTS = """
		package app;
		import io.jimble.batch.*; import io.jimble.db.*; import io.jimble.db.sql.*; import io.jimble.db.sql.definition.column.*; import io.jimble.db.sql.definition.table.*;
		import io.jimble.db.sql.query.dsl.*; import io.jimble.db.sql.query.where.*; import io.jimble.mq.*; import io.jimble.util.data.*;
		import io.jimble.util.mail.*; import io.jimble.web.auth.*; import io.jimble.web.context.*; import io.jimble.web.ratelimit.*; import io.jimble.web.router.*;
		import io.jimble.web.server.*; import io.jimble.web.validation.*; import java.net.http.*; import java.time.*; import java.util.*; import java.util.stream.*;
		""";

	private static final int HEADER_LINES = 5;

	@TempDir
	private Path root;

	private Path stubs;

	@BeforeEach
	void prepare () throws URISyntaxException, IOException {

		stubs = Path.of(Objects.requireNonNull(getClass().getResource("/check-stubs")).toURI());

		// 生成されるテーブルのクラスの形
		for (String table : List.of("Post", "Comment")) {
			write("src/main/java/app/" + table + ".java", """
				package app;
				import io.jimble.db.sql.definition.column.Column;
				import io.jimble.db.sql.definition.table.Table;
				public class %s extends Table {
					public static final Column id = new Column();
					public static final Column post_id = new Column();
					public static final Column title = new Column();
					public static %s instance () { return null; }
				}
				""".formatted(table, table));
		}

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

	/** 1つ当たる例に、抑止の印を付けると消えること。当たった文に、直し方と引き先があること */
	private void ignorable (String rule, String body) throws IOException {

		assertEquals(1, check(body.replace("/*here*/", "")).size(), rule);

		JimbleChecker.Finding finding = run().findings().get(0);
		assertEquals(rule, finding.rule());
		assertFalse(finding.fix().isBlank());
		assertTrue(finding.url().startsWith("https://jimble.io/ja/"), finding.url());

		assertEquals(List.of(), check(body.replace("/*here*/", "// jimble-check:ignore " + rule + "\n")));

	}

	// region J103

	@Test
	@DisplayName("J103 after の中の Cookie とヘッダを見つける（同じクラスのメソッド越しも）。before・読むだけ・isSent を見ているものは見つけない")
	void afterWrites () throws IOException {

		assertEquals(List.of("J103:2", "J103:3", "J103:9"), check("""
			class A extends JimbleApp {{
				after(c -> c.cookies().put("a", "b"));
				after(c -> { c.response().setResponseHeader("X", "1"); });
				before(c -> c.cookies().put("a", "b"));
				after(c -> c.cookies().get("a"));
				after(c -> { if (!c.response().isSent()) { c.cookies().put("a", "b"); } });
				after(this::late);
			}
				void late (WebContext c) { c.cookies().remove("a"); }
			}
			"""));

		ignorable("J103", """
			class A extends JimbleApp {{
				/*here*/after(c -> c.cookies().put("a", "b"));
			}}
			""");

	}

	// endregion

	// region J305

	@Test
	@DisplayName("J305 終了コードを isExecuted で決めているものを見つける（変数越しも）。completed と比べているもの・ログに出すだけのものは見つけない")
	void exitCode () throws IOException {

		assertEquals(List.of("J305:2", "J305:3", "J305:7", "J305:8"), check("""
			class A {
				static void a (BatchResult r) { System.exit(r.isExecuted() ? 0 : 1); }
				static void b (BatchResult r) { int code = r.isExecuted() ? 0 : 1; System.exit(code); }
				static void c (BatchResult r) { System.exit(r == BatchResult.completed ? 0 : 1); }
				static void d (BatchResult r) { System.out.println(r.isExecuted()); System.exit(1); }
				static void e (BatchResult r) { System.exit(r.isExecuted() && r == BatchResult.completed ? 0 : 1); }
				static void f (BatchResult r) { boolean ok = r.isExecuted(); System.exit(ok ? 0 : 1); }
				static void g (BatchResult r) { if (r.isExecuted()) { System.exit(0); } System.err.println("x"); System.exit(1); }
				static void h (BatchResult r) { System.exit(r == BatchResult.error ? 1 : r.isExecuted() ? 0 : 2); }
				static void i (BatchResult r) { int code = r.isExecuted() ? 0 : 2; if (r == BatchResult.error) { code = 1; } System.exit(code); }
				static void j (BatchResult r) { if (r != BatchResult.completed) { System.exit(1); } System.exit(r.isExecuted() ? 0 : 2); }
				static void k (BatchResult r) { switch (r) { case error: System.exit(1); default: System.exit(r.isExecuted() ? 0 : 2); } }
				static void l (BatchResult r, boolean bad) { int code = r.isExecuted() ? 0 : 2; if (bad) { code = 1; } System.exit(code); }
			}
			"""));

		ignorable("J305", """
			class A {
				/*here*/static void a (BatchResult r) { System.exit(r.isExecuted() ? 0 : 1); }
			}
			""");

	}

	@Test
	@DisplayName("J305 exitCode(...) と isSuccess() で決めているものは見つけない。ログに出しているだけなら、isExecuted() で決めているのを見つける")
	void exitCodePolicy () throws IOException {

		assertEquals(List.of("J305:10", "J305:11", "J305:12"), check("""
			class A {
				static void a (BatchResult r) { System.exit(r.exitCode(ExitCodePolicy.completed_only)); }
				static void b (BatchResult r) { System.out.println(r.isExecuted()); int code = r.exitCode(ExitCodePolicy.allow_skipped); System.exit(code); }
				static void c (BatchResult r) { System.exit(r.isSuccess() ? 0 : 1); }
				static void d (BatchResult r) { System.exit(r.isExecuted() ? r.exitCode(ExitCodePolicy.completed_only) : 0); }
				static void e (BatchResult r) { if (!r.isSuccess()) { System.exit(1); } System.exit(r.isExecuted() ? 0 : 2); }
				static void f (BatchResult r) { boolean ok = r.isSuccess(); System.exit(ok ? 0 : r.isExecuted() ? 1 : 2); }
				static void g (BatchResult r) { int code = r.isExecuted() ? 0 : 2; if (r.isExecuted() && !r.isSuccess()) { code = 1; } System.exit(code); }

				static void x (BatchResult r) { System.out.println(r.isSuccess()); System.exit(r.isExecuted() ? 0 : 1); }
				static void y (BatchResult r) { System.out.println(r.isSuccess() ? "ok" : "ng"); System.exit(r.isExecuted() ? 0 : 1); }
				static void z (BatchResult r) { if (!r.isSuccess()) { System.out.println("ng"); } if (r.isExecuted()) { System.exit(0); } System.exit(1); }
			}
			"""));

	}

	// endregion

	// region J404

	@Test
	@DisplayName("J404 置き場を直に数えるものを見つける（変数越しも）。tryConsume と、置き場を包むクラスの中は見つけない。落ちたとき通すことを文に書く")
	void storeConsume () throws IOException {

		assertEquals(List.of("J404:2", "J404:3"), check("""
			class A {
				void a () throws Exception { RateLimits.store().consume("k", 1, Duration.ofMinutes(1)); }
				void b (RateLimitStore s) throws Exception { Object r = s.consume("k", 1, Duration.ofMinutes(1)); }
				void c () { Object r = RateLimits.tryConsume("k", 1, Duration.ofMinutes(1)); }
				static class Wrap implements RateLimitStore {
					RateLimitStore inner;
					public Object consume (String k, long l, Duration d) throws Exception { return inner.consume(k, l, d); }
				}
			}
			"""));
		assertTrue(run().findings().get(0).fix().contains("落ちたとき"), run().findings().get(0).fix());

		ignorable("J404", """
			class A {
				/*here*/void a () throws Exception { RateLimits.store().consume("k", 1, Duration.ofMinutes(1)); }
			}
			""");

	}

	// endregion

	// region J702

	@Test
	@DisplayName("J702 書いているのに確定しない Tx を見つける（同じクラスのメソッド越し・MQ も）")
	void neverCommitted () throws IOException {

		assertEquals(List.of("J702:3", "J702:4", "J702:6", "J702:7", "J702:8"), check("""
			class A {
				DB db; MqExecutor mq;
				void a () { try (Tx tx = db.begin()) { db.execute("a"); } }
				void b () { try (Tx tx = db.begin()) { save(); } }
				void save () { db.update(SQL.update(Post.instance())); }
				void c () { try (var tx = db.begin()) { mq.put(db, null); } }
				void d () { Tx tx = db.begin(); try (tx) { db.execute("a"); } }
				void e () { try (Tx tx = db.begin()) { into(db); } }
				void into (DB to) { to.execute("a"); }
			}
			"""));

		ignorable("J702", """
			class A {
				/*here*/void a (DB db) { try (Tx tx = db.begin()) { db.execute("a"); } }
			}
			""");

	}

	@Test
	@DisplayName("J702 commit / checkpoint / rollback があるもの・読むだけのもの・tx を渡すもの・テストの後始末は見つけない")
	void committed () throws IOException {

		String test = "class T { void a (DB db) { try (Tx tx = db.begin()) { db.execute(\"a\"); } } }\n";
		write("src/test/java/app/T.java", IMPORTS + test);

		assertEquals(List.of(), check("""
			class A {
				DB db;
				void a () { try (Tx tx = db.begin()) { db.execute("a"); tx.commit(); } }
				void b () { try (Tx tx = db.begin()) { db.execute("a"); tx.checkpoint(); } }
				void c () { try (Tx tx = db.begin()) { db.execute("a"); tx.rollback(); } }
				void d () { try (Tx tx = db.begin()) { db.select("a"); } }
				void e () { try (Tx tx = db.begin()) { db.execute("a"); finish(tx); } }
				void f () { try (Tx tx = db.begin()) { db.execute("a"); Runnable r = () -> tx.commit(); r.run(); } }
				void g () { db.transaction(tx -> db.execute("a")); }
				void finish (Tx tx) { tx.commit(); }
				void h () { try (Tx tx = db.begin()) { db.execute("SET TRANSACTION READ ONLY"); db.execute(" select pg_advisory_xact_lock(1)"); db.select("a"); } }
				void i (DB audit) { try (Tx tx = db.begin()) { db.select("a FOR UPDATE"); audit.execute("a"); into(audit); } }
				void into (DB to) { to.execute("a"); }
				void j (DB other) { try (Tx tx = db.begin()) { db.select("a"); other.transaction(t -> other.execute("a")); } }
				void k (List<Runnable> later, java.util.concurrent.ExecutorService pool) { try (Tx tx = db.begin()) { db.select("a"); later.add(() -> db.execute("a")); pool.submit(() -> db.execute("a")); } }
				record Scope (Tx tx) implements AutoCloseable { public void close () { tx.commit(); } }
				void l () { try (Tx tx = db.begin(); Scope s = new Scope(tx)) { db.execute("a"); } }
				void m () { Tx tx = db.begin(); try (tx) { db.execute("a"); tx.commit(); } }
			}
			"""));

	}

	// endregion

	// region J703

	@Test
	@DisplayName("J703 閉じていない begin を見つける。finally・あとの try・返すもの・フィールドに持つもの・別のクラスの begin は見つけない")
	void notClosed () throws IOException {

		assertEquals(List.of("J703:3", "J703:4"), check("""
			class A {
				DB db; Tx held;
				void a () { Tx tx = db.begin(); db.execute("a"); tx.commit(); }
				void b () { db.begin(); }
				void c () { Tx tx = db.begin(); try { tx.commit(); } finally { tx.close(); } }
				void d () { Tx tx = db.begin(); try (tx) { tx.commit(); } }
				Tx e () { return db.begin(); }
				Tx f () { Tx tx = db.begin(); return tx; }
				void g () { held = db.begin(); }
				void h () { try (Tx tx = db.begin()) { tx.commit(); } }
				void i () { java.util.function.Supplier<Tx> s = () -> db.begin(); }
				static class Work { void begin () {} }
				void j (Work work) { work.begin(); }
				void k () { Tx tx = db.begin(); this.held = tx; }
				record Scope (Tx tx) {}
				Scope l () { Tx tx = db.begin(); return new Scope(tx); }
				void m () { Tx tx = db.begin(); try { db.execute("a"); tx.commit(); } catch (RuntimeException e) { tx.rollback(); throw e; } }
			}
			"""));

		ignorable("J703", """
			class A {
				/*here*/void a (DB db) { Tx tx = db.begin(); tx.commit(); }
			}
			""");

	}

	// endregion

	// region J704

	@Test
	@DisplayName("J704 トランザクションの中の外部通信を、別のクラス2段まで見つけ、呼び出し元の行に経路つきで出す")
	void externalInTransaction () throws IOException {

		write("src/main/java/app/Notice.java", "package app;\nclass Notice { static void order () { Gateway.post(); } static void deep () { Middle.go(); } }\n");
		write("src/main/java/app/Middle.java", "package app;\nclass Middle { static void go () { Gateway.post(); } }\n");
		write("src/main/java/app/Gateway.java", """
			package app;
			class Gateway { static void post () { try { java.net.http.HttpClient.newHttpClient().send(null, null); } catch (Exception e) { throw new RuntimeException(e); } } }
			""");

		// 7 行目は3段先なので出さない
		assertEquals(List.of("J704:3", "J704:4", "J704:5", "J704:6", "J704:9"), check("""
			class A {
				DB db; HttpClient http;
				void a () { db.transaction(tx -> http.send(null, null)); }
				void b () { try (Tx tx = db.begin()) { mail(); tx.commit(); } }
				void c () { db.transaction(tx -> Notice.order()); }
				void d () { db.transaction(tx -> List.of(1).forEach(i -> mail())); }
				void e () { db.transaction(tx -> Notice.deep()); }
				void mail () { Mailer.send(null); }
				void f () { db.transaction(this::inside); }
				void inside (Tx tx) { mail(); }
			}
			"""));

		String message = run().findings().get(2).message();
		assertTrue(message.contains("Notice.order → Gateway.post → HttpClient.send"), message);

		ignorable("J704", """
			class A {
				/*here*/void a (DB db) { db.transaction(tx -> Mailer.send(null)); }
			}
			""");

	}

	@Test
	@DisplayName("J704 確定したあと・外・あとで動くラムダ・MQ に積むだけ・名前が同じ別のメソッドは見つけない")
	void externalOutside () throws IOException {

		write("src/test/java/app/T.java", IMPORTS + "class T { void a (DB db) { db.transaction(tx -> Mailer.send(null)); } }\n");

		assertEquals(List.of(), check("""
			class A {
				DB db; MqExecutor mq; List<Runnable> later;
				interface Bus { void send (Object o); }
				void a () { db.transaction(tx -> db.execute("a")); Mailer.send(null); }
				void b () { try (Tx tx = db.begin()) { db.execute("a"); tx.commit(); Mailer.send(null); } }
				void c () { Tx tx = db.begin(); try { tx.commit(); } finally { tx.close(); } Mailer.send(null); }
				void d () { db.transaction(tx -> { Runnable r = () -> Mailer.send(null); later.add(() -> Mailer.send(null)); }); }
				void e () { db.transaction(tx -> mq.put(db, null)); }
				void f (Bus bus) { db.transaction(tx -> bus.send("a")); }
				void g () { Mailer.send(null); try (Tx tx = db.begin()) { tx.commit(); } }
				void h (boolean x) { if (x) { Tx tx = db.begin(); try { tx.commit(); } finally { tx.close(); } } Mailer.send(null); }
				void i (boolean x) { try (Tx tx = db.begin()) { if (x) { tx.commit(); } else { tx.rollback(); } Mailer.send(null); } }
				void j () { Tx tx = db.begin(); try { db.execute("a"); } finally { tx.close(); } Mailer.send(null); }
				void k () { db.transaction(tx -> A.class.getResource("/t.html").openStream()); }
				void l () { db.transaction(tx -> java.util.concurrent.CompletableFuture.runAsync(() -> Mailer.send(null))); }
			}
			"""));

		// 片方の分岐で確定しても、もう片方はまだ中
		assertEquals(List.of("J704:4"), check("""
			class A {
				void a (DB db, boolean x) { try (Tx tx = db.begin()) {
					if (x) { tx.commit(); Mailer.send(null); return; }
					Mailer.send(null);
					tx.commit(); } }
			}
			"""));

	}

	// endregion

	// region J705

	@Test
	@DisplayName("J705 1件ごとの SELECT を見つける（for・stream・メソッド参照・変数越し・別のクラス）")
	void selectInLoop () throws IOException {

		write("src/main/java/app/PostRepository.java", IMPORTS + """
			class PostRepository {
				static DB db;
				static Optional<Data> find (Object id) { SelectBuilder q = SQL.select().from(Post.instance()).where(Post.id.eq(id)); return db.select(q); }
				static List<Data> all (List<Long> ids) { return db.selectList(SQL.select().from(Post.instance()).where(Post.id.in(ids))); }
			}
			""");

		assertEquals(List.of("J705:3", "J705:4", "J705:5", "J705:6", "J705:7", "J705:8", "J705:9"), check("""
			class A {
				DB db;
				void a (List<Data> rows) { for (Data r : rows) { long id = r.getLong("id"); db.select("SELECT 1 FROM a WHERE id = ?", id); } }
				void b (List<Long> ids) { ids.forEach(id -> db.selectList(SQL.select().from(Post.instance()).where(Post.id.eq(id)).limit(1))); }
				void c (List<Long> ids) { for (int i = 0; i < ids.size(); i++) { PostRepository.find(ids.get(i)); } }
				Object d (List<Long> ids) { return ids.stream().map(PostRepository::find).toList(); }
				Object e (List<Long> ids) { return ids.stream().filter(x -> x > 0).map(id -> own(id)).toList(); }
				void f (List<Long> ids) { for (Long id : ids) { SelectBuilder q = SQL.select(); q.where(Post.id.eq(id)); db.select(q); } }
				void g (List<List<Long>> g) { for (List<Long> ids : g) for (Long id : ids) { PostRepository.find(id); } }
				Object own (Long id) { return PostRepository.find(id); }
			}
			"""));

		ignorable("J705", """
			class A {
				/*here*/void a (DB db, List<Long> ids) { for (Long id : ids) { db.select("SELECT 1 FROM a WHERE id = ?", id); } }
			}
			""");

	}

	@Test
	@DisplayName("J705 まとめて読む分割・ページ送り・DB を順に回す・行のロック・更新・ループの変数と関係のない SELECT・Optional は見つけない")
	void batchedLoop () throws IOException {

		write("src/main/java/app/Shop.java", IMPORTS + """
			class Shop {
				static List<Data> all (DB db, List<Long> ids) { return db.selectList(SQL.select().where(Post.id.in(ids))); }
				static void run (DB db, Data shop) { db.select("SELECT 1 FROM a WHERE id = ?", shop.getLong("id")); }
			}
			""");

		write("src/integrationTest/java/app/T.java", IMPORTS + "class T { void a (DB db, List<Long> ids) { for (Long id : ids) { db.select(\"SELECT ?\", id); } } }\n");

		assertEquals(List.of(), check("""
			class A {
				DB db;
				void a (List<List<Long>> chunks) { for (List<Long> ids : chunks) { db.selectList(SQL.select().where(Post.id.in(ids))); Shop.all(db, ids); } }
				void b () { for (int page = 0; page < 9; page++) { db.selectList(SQL.select().limit(100).offset(page * 100)); } }
				void b2 () { for (int page = 0; page < 9; page++) { db.selectList("SELECT * FROM a ORDER BY id LIMIT 100 OFFSET ?", page * 100); } }
				void c (List<String> names) { for (String name : names) { DB each = DBUtil.getDB(name); each.selectList("SELECT ?", name); } }
				void c2 (List<Data> shops) { for (Data shop : shops) { Shop.run(DBUtil.getDB(shop.getString("db")), shop); } }
				void d (List<Long> ids) { for (Long id : ids) { db.transaction(tx -> db.select(SQL.select().where(Post.id.eq(id)).forUpdate())); } }
				void d2 (List<Long> ids) { for (Long id : ids) { db.select("SELECT * FROM a WHERE id = ? FOR UPDATE", id); } }
				void e (List<Long> ids) { for (Long id : ids) { db.update(SQL.update(Post.instance()).where(Post.id.eq(id))); } }
				void f (List<Long> ids) { for (Long id : ids) { db.selectList("SELECT * FROM setting"); } }
				Object g (Optional<Long> id) { return id.map(x -> db.select("SELECT ?", x)); }
				void h () { long last = 0; while (true) { List<Data> rows = db.selectList(SQL.select().where(Post.id.gt(last)).limit(100)); if (rows.isEmpty()) { return; } last = 1; } }
				void i () { for (int retry = 0; retry < 3; retry++) { db.select("SELECT 1"); } }
				void k (java.util.concurrent.ExecutorService pool, List<Long> ids) { for (Long id : ids) { pool.execute(() -> db.select("SELECT ?", id)); } }
				void j (List<Long> ids) { for (Long id : ids) { db.selectCached(SQL.select().where(Post.id.eq(id))); } }
				void l (List<String> tables) { for (String t : tables) { db.select("SELECT count(*) FROM " + t); } }
				void m (List<Data> rows) { for (Data r : rows) { if (r.getLong("a") == 1) { db.select("SELECT ?", r.getLong("id")); return; } } }
				Object n (List<Long> ids) { for (Long id : ids) { if (id > 1) return db.select("SELECT ?", id); } return null; }
				void o (List<Long> ids) { for (Long id : ids) { if (id > 1) { db.select("SELECT ?", id); break; } } }
			}
			"""));

	}

	// endregion

	@Test
	@DisplayName("J705 ラムダの return・switch や内側のループの break は、ループを終わらせない")
	void breakInside () throws IOException {

		assertEquals(List.of("J705:3", "J705:4", "J705:5"), check("""
			class A {
				DB db;
				Object a (List<Long> ids) { return ids.stream().map(id -> { return db.select("SELECT ?", id); }).toList(); }
				void b (List<Long> ids) { for (Long id : ids) { switch (id.intValue()) { case 1: { db.select("SELECT ?", id); break; } } } }
				void c (List<Long> ids) { for (Long id : ids) { while (true) { db.select("SELECT ?", id); break; } } }
			}
			"""));

	}

	@Test
	@DisplayName("互いに呼び合うメソッドが多くても、すぐ終わる")
	void mutualCalls () throws IOException {

		int count = 25;
		String calls = IntStream.range(0, count).mapToObj(i -> "v" + i + "(x);").collect(Collectors.joining(" "));
		String methods = IntStream.range(0, count).mapToObj(i -> "void v" + i + " (Object x) { " + calls + " }\n").collect(Collectors.joining());

		assertTimeoutPreemptively(Duration.ofSeconds(20), () -> assertEquals(List.of()
			, check("class A { void a (List<Object> l) { for (Object x : l) { v0(x); } }\n" + methods + "}\n")));

	}

	// region J706

	@Test
	@DisplayName("J706 捨てた結果を見つける。実行しているもの・受けているもの・select を捨てるものは見つけない")
	void discarded () throws IOException {

		assertEquals(List.of("J706:2", "J706:3", "J706:4", "J706:5"), check("""
			class A {
				void a () { SQL.update(Post.instance()).set(Post.title, "x"); }
				void b () { RateLimits.tryConsume("k", 1, Duration.ofMinutes(1)); }
				void c () { Lockout.attempt("k"); }
				void e (ValidationRules rules, DB db, Data in) { rules.errors(db, in); }
				void f (DB db) { db.update(SQL.update(Post.instance())); db.select("SELECT 1"); }
				void g (SelectBuilder q) { q.where(Post.id.eq(1)); long w = Lockout.attempt("k"); }
				void h (ValidationRules rules, DB db, Data in) { rules.validate(db, in); }
			}
			"""));

		ignorable("J706", """
			class A {
				/*here*/void a () { SQL.update(Post.instance()).set(Post.title, "x"); }
			}
			""");

	}

	// endregion

	// region J707

	@Test
	@DisplayName("J707 外の表と結びついていない exists を見つける。結びついているもの・中が見えないもの・別名のものは見つけない")
	void existsWithoutLink () throws IOException {

		assertEquals(List.of("J707:2", "J707:3", "J707:4"), check("""
			class A {
				Object a () { return SQL.select().from(Post.instance()).where(Dsl.exists(SQL.select(Comment.id).from(Comment.instance()).where(Comment.title.eq("x")))); }
				Object b () { return Dsl.notExists(SQL.select().from(Comment.instance())); }
				Object b2 (long id) { return Dsl.exists(SQL.select().from(Comment.instance().forceIndex("i")).where(Comment.post_id.eq(id))); }
				Object c () { return Dsl.exists(SQL.select().from(Comment.instance()).where(Comment.post_id.eq(Post.id), Comment.title.eq("x"))); }
				Object d (IWhere link) { return Dsl.exists(SQL.select().from(Comment.instance()).where(link)); }
				Object e () { return Dsl.exists(SQL.select().from(Comment.instance()).where(link())); }
				Object f (SelectBuilder q) { return Dsl.exists(q); }
				Object g (Column outer) { return Dsl.exists(SQL.select().from(Comment.instance()).where(Comment.post_id.eq(outer))); }
				Object h () { return Dsl.exists(SQL.select().from(Comment.instance().as("c2")).where(Comment.id.eq(1))); }
				Object i () { return Dsl.exists(SQL.select().from(Comment.instance()).where(Dsl.lower(Comment.title).eq(Dsl.lower(Post.title)))); }
				IWhere link () { return Comment.post_id.eq(Post.id); }
			}
			"""));

		ignorable("J707", """
			class A {
				/*here*/Object b () { return Dsl.exists(SQL.select().from(Comment.instance())); }
			}
			""");

	}

	// endregion

	// region J708

	@Test
	@DisplayName("J708 ビルダーの結果を、列の名前の文字で読むものを見つける（一覧・ラムダ・別のクラスでも同じ列の名前）")
	void flatRead () throws IOException {

		assertEquals(List.of("J708:3", "J708:4", "J708:5", "J708:6"), check("""
			class A {
				DB db;
				String a () { Data row = db.select(SQL.select().from(Post.instance())).orElseThrow(); return row.getString("title"); }
				void b () { List<Data> rows = db.selectList(SQL.select().from(Post.instance())); for (Data r : rows) { r.getLong("id"); } }
				Object c () { return db.select(SQL.select().from(Post.instance())).map(r -> r.getString("title")); }
				Object d () { return db.selectList(SQL.select().from(Post.instance())).stream().map(r -> r.getString("title")).toList(); }
			}
			"""));

		ignorable("J708", """
			class A {
				/*here*/Object c (DB db) { return db.select(SQL.select().from(Post.instance())).map(r -> r.getString("title")); }
			}
			""");

	}

	@Test
	@DisplayName("J708 列で読む・getData で平らにした・文字列の SQL・別名・列に無い名前・自分で足したキー・入れ直した変数は見つけない")
	void nestedRead () throws IOException {

		assertEquals(List.of(), check("""
			class A {
				DB db;
				Object a () { Data row = db.select(SQL.select().from(Post.instance())).orElseThrow(); return row.getString(Post.title); }
				Object b () { Data row = db.select(SQL.select().from(Post.instance())).orElseThrow(); return row.getData(Post.instance()).getString("title"); }
				Object c () { Data row = db.select("SELECT title FROM post").orElseThrow(); return row.getString("title"); }
				Object d () { Data row = db.select(SQL.select(Post.title.as("title")).from(Post.instance())).orElseThrow(); return row.getString("title"); }
				Object e () { Data row = db.select(SQL.select(Dsl.count()).from(Post.instance())).orElseThrow(); return row.getLong("cnt"); }
				Object f () { Data row = db.select(SQL.select().from(Post.instance())).orElseThrow(); row.put("title", "x"); return row.getString("title"); }
				Object g () { Data row = db.select(SQL.select().from(Post.instance())).orElseThrow(); row = row.getData("post"); return row.getString("title"); }
				Object h () { Data row = db.select(SQL.select().from(Post.instance())).map(r -> r.getData(Post.instance())).orElseThrow(); return row.getString("title"); }
				Object i (SelectBuilder q) { Data row = db.select(q).orElseThrow(); return row.getString("title"); }
				void j (List<Data> in) { { Data row = db.select(SQL.select().from(Post.instance())).orElse(null); Data copy = row; } for (Data copy : in) { Data row = copy; row.getString("title"); } }
			}
			"""));

	}

	// endregion

	@Test
	@DisplayName("型が分からなくても、名前で見つける")
	void namesOnly () throws IOException {

		write("src/main/java/app/A.java", """
			package app;
			import io.jimble.util.mail.Mailer;
			import io.jimble.db.sql.SQL;
			class A {
				void a () { try (Tx tx = db.begin()) { db.update(1); } }
				void b () { Tx tx = db.begin(); }
				void c () { try (Tx tx = db.begin()) { Mailer.send(m); tx.commit(); } }
				void d () { for (var id : ids) { db.select("SELECT ?", id); } }
				void e () { SQL.update(Post.instance()).set(Post.title, "x"); }
			}
			""");
		CheckResult result = JimbleChecker.run(new CheckInput(root, root, "3.0.0", List.of(), List.of(), false));

		assertEquals(List.of("J702:5", "J703:6", "J704:7", "J705:8", "J706:9")
			, result.findings().stream().map(f -> f.rule() + ":" + f.line()).sorted().toList());

	}

}
