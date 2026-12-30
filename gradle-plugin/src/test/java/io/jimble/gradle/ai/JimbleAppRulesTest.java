package io.jimble.gradle.ai;

import io.jimble.gradle.ai.check.CheckInput;
import io.jimble.gradle.ai.check.CheckResult;
import io.jimble.gradle.ai.check.app.AppRules;
import io.jimble.gradle.ai.check.app.ForbiddenCall;
import io.jimble.gradle.ai.check.app.RequiredColumn;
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
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * アプリが宣言する規則（要件 D-312）
 *
 * <p>指摘は {@code !行}、確かめられないものは {@code ?行} で表す（行は本文の中で数える）。</p>
 */
class JimbleAppRulesTest {

	private static final String IMPORTS = """
		package app;
		import db.demo.table.author.Author; import db.demo.table.comment.Comment; import db.demo.table.plan.Plan; import db.demo.table.post.Post;
		import io.jimble.db.*; import io.jimble.db.sql.*; import io.jimble.db.sql.definition.column.*; import io.jimble.db.sql.definition.table.*;
		import io.jimble.db.sql.query.dsl.*; import io.jimble.db.sql.query.where.*; import io.jimble.util.data.*; import io.jimble.util.mail.*; import java.util.*;
		""";

	private static final int HEADER_LINES = 4;

	private static final RequiredColumn TENANT = new RequiredColumn("tenant", "tenant_id", List.of("plan"), List.of(), JimbleChecker.Level.ERROR);

	private static final ForbiddenCall MAIL = new ForbiddenCall("mail", "io.jimble.util.mail.Mailer", "send", "MailService.send を使う", List.of(), List.of(), JimbleChecker.Level.WARN);

	@TempDir
	private Path root;

	private Path stubs;

	@BeforeEach
	void prepare () throws URISyntaxException, IOException {

		stubs = Path.of(Objects.requireNonNull(getClass().getResource("/check-stubs")).toURI());

		table("Post", "id", "tenant_id", "title", "deleted_at");
		table("Comment", "id", "tenant_id", "post_id", "deleted_at");
		table("Author", "id", "name");
		table("Plan", "id", "tenant_id");

	}

	private void table (String name, String... columns) throws IOException {

		String fields = Stream.of(columns).map("	public static final Column %s = new Column();\n"::formatted).reduce("", String::concat);
		write("src/main/java/db/demo/table/%s/%s.java".formatted(name.toLowerCase(), name), """
			package db.demo.table.%s;
			import io.jimble.db.sql.definition.column.Column;
			import io.jimble.db.sql.definition.table.Table;
			public class %s extends Table {
			%s	public static %s instance () { return null; }
			}
			""".formatted(name.toLowerCase(), name, fields, name));

	}

	private void write (String path, String text) throws IOException {

		Path file = root.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);

	}

	private CheckResult run (AppRules rules) {

		return JimbleChecker.run(new CheckInput(root, root, "3.0.0", List.of(), List.of(stubs), false, rules));

	}

	private static AppRules rules (RequiredColumn... columns) {

		return new AppRules(List.of(columns), List.of());

	}

	private static AppRules rules (ForbiddenCall... calls) {

		return new AppRules(List.of(), List.of(calls));

	}

	private static List<String> marks (CheckResult result) {

		assertEquals(0, result.unresolvedCalls(), () -> "例はコンパイルが通るように書く: " + result.unverified());
		assertEquals(List.of(), result.declarationErrors());

		return Stream.concat(
			result.findings().stream().filter(it -> it.rule().startsWith("app:")).map(it -> "!" + (it.line() - HEADER_LINES))
			, result.unverified().stream().map(it -> "?" + (it.line() - HEADER_LINES))).toList();

	}

	/** メソッドの中身を A.java に書いて見る */
	private List<String> check (AppRules rules, String body) throws IOException {

		return checkClass(rules, "class A { void a (DB db, long t, boolean x, IWhere given, SelectBuilder passed, Table some) {\n" + body + "}\n}\n", 1);

	}

	private List<String> tenant (String body) throws IOException {

		return check(rules(TENANT), body);

	}

	private List<String> checkClass (AppRules rules, String source, int skip) throws IOException {

		write("src/main/java/app/A.java", IMPORTS + source);
		return marks(run(rules)).stream().map(it -> it.charAt(0) + String.valueOf(Integer.parseInt(it.substring(1)) - skip)).toList();

	}

	// region 必須の列

	@Test
	@DisplayName("SELECT・UPDATE・DELETE に条件が無ければ指摘し、あれば指摘しない。列の無い表・除く表は見ない")
	void statements () throws IOException {

		assertEquals(List.of("!1", "!2", "!3", "!4"), tenant("""
			db.selectList(SQL.select().from(Post.instance()));
			db.select(SQL.select().from(Post.instance()).where(Post.id.eq(1)));
			db.update(SQL.update(Post.instance()).set(Post.tenant_id, t).where(Post.id.eq(1)));
			db.delete(SQL.delete(Post.instance()).allRows());
			db.selectList(SQL.select().from(Post.instance()).where(Post.id.eq(1), Post.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance()).where(Post.id.eq(1)).where(Post.tenant_id.in(List.of(t))));
			db.update(SQL.update(Post.instance()).set(Post.title, "a").where(Post.id.eq(1).and(Post.tenant_id.eq(t))));
			db.delete(SQL.delete(Post.instance()).where(Dsl.allOf(Post.id.eq(1), Post.tenant_id.eq(t))));
			db.selectList(SQL.select().from(Author.instance()));
			db.selectList(SQL.select().from(Plan.instance()));
			"""));

	}

	@Test
	@DisplayName("OR の片方だけの条件は、絞れていないので指摘する。両方にあれば通す")
	void or () throws IOException {

		assertEquals(List.of("!1", "!2", "!5"), tenant("""
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t).or(Post.id.eq(1))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.anyOf(Post.tenant_id.eq(t), Post.id.eq(1))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.id.eq(1).or(Post.id.eq(2)).and(Post.tenant_id.eq(t))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.anyOf(Post.id.eq(1), Post.id.eq(2)).and(Post.tenant_id.eq(t))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.id.eq(1).and(Post.tenant_id.eq(t)).or(Post.id.eq(2))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.anyOf(Post.tenant_id.eq(t), Post.tenant_id.is_null())));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.anyOf(Post.id.eq(1), Post.id.eq(2)), Post.tenant_id.eq(t)));
			"""));

	}

	@Test
	@DisplayName("結合は、列を持つ表ごとに条件が要る。条件のある表と同じ列で結んでいれば通す")
	void joins () throws IOException {

		assertEquals(List.of("!2", "!3", "!3", "!4"), tenant("""
			db.selectList(SQL.select().from(Post.instance()).inner(Comment.instance()).on(Comment.post_id.eq(Post.id)).where(Post.tenant_id.eq(t), Comment.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance()).inner(Comment.instance()).on(Comment.post_id.eq(Post.id)).where(Post.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance()).inner(Comment.instance()).on(Comment.post_id.eq(Post.id).and(Comment.tenant_id.eq(Post.tenant_id))));
			db.selectList(SQL.select().from(Post.instance()).left(Comment.instance()).on(Comment.tenant_id.eq(t).and(Post.tenant_id.eq(t))));
			db.selectList(SQL.select().from(Post.instance()).inner(Comment.instance()).on(Post.tenant_id.eq(Comment.tenant_id)).where(Post.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance()).left(Comment.instance()).on(Comment.tenant_id.eq(Post.tenant_id)).where(Post.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance().inner(Comment.instance()).on(Comment.tenant_id.eq(Post.tenant_id))).where(Post.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance().forceIndex("a")).inner(Author.instance()).on(Author.id.eq(Post.id)).where(Post.tenant_id.eq(t)));
			"""));

		assertEquals(List.of("!1"), tenant("""
			db.selectList(SQL.select().from(Post.instance()).left(Comment.instance()).on(Comment.tenant_id.eq(Post.tenant_id)).where(Comment.tenant_id.eq(t)));
			"""), "LEFT JOIN の on では、元の表の行は減らない");

	}

	@Test
	@DisplayName("副問い合わせと EXISTS の中の表も、1つずつ見る。外の表の列と結んでいれば通す")
	void subqueries () throws IOException {

		assertEquals(List.of("!1", "!2", "!3"), tenant("""
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t), Post.id.in(SQL.select(Comment.post_id).from(Comment.instance()))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t), Dsl.exists(SQL.select().from(Comment.instance()).where(Comment.post_id.eq(Post.id)))));
			db.selectList(SQL.select().from(SQL.sub(SQL.select().from(Post.instance()), "hits")));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t), Dsl.exists(SQL.select().from(Comment.instance()).where(Comment.tenant_id.eq(Post.tenant_id)))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t), Post.id.in(SQL.select(Comment.post_id).from(Comment.instance()).where(Comment.tenant_id.eq(t)))));
			db.selectList(SQL.select().from(SQL.sub(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t)), "hits")));
			"""));

	}

	@Test
	@DisplayName("変数に入れたビルダーは、あとから足した条件も見る。分岐の中だけなら、確かめられない")
	void builderVariables () throws IOException {

		assertEquals(List.of("!2", "?6", "?16"), tenant("""
			SelectBuilder a = SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t));
			SelectBuilder b = SQL.select().from(Post.instance());
			b.where(Post.id.eq(1));
			db.selectList(a);
			db.selectList(b);
			SelectBuilder c = SQL.select().from(Post.instance());
			if (x) { c.where(Post.tenant_id.eq(t)); }
			db.selectList(c);
			SelectBuilder d = SQL.select().from(Post.instance());
			d.where(Post.tenant_id.eq(t));
			if (x) { d = d.where(Post.id.eq(1)); }
			db.selectList(d);
			SelectBuilder e = SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t));
			if (x) { e.inner(Comment.instance()).on(Comment.tenant_id.eq(Post.tenant_id)); }
			db.selectList(e);
			SelectBuilder f = SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t));
			f.clearWhere();
			db.selectList(f);
			SelectBuilder g;
			if (x) { g = SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t)); } else { g = SQL.select().from(Comment.instance()).where(Comment.tenant_id.eq(t)); }
			db.selectList(g);
			"""));

	}

	@Test
	@DisplayName("中の見えない条件・表・ビルダーは「確かめられない」。必須の列の条件が直接見えていれば通す")
	void unverified () throws IOException {

		assertEquals(List.of("?1", "?2", "?3", "?4", "?5", "?7", "?8"), tenant("""
			db.selectList(SQL.select().from(Post.instance()).where(given));
			db.selectList(SQL.select().from(Post.instance()).where(new Data()));
			db.selectList(SQL.select().from(some));
			db.selectList(passed.inner(Comment.instance()).on(Comment.post_id.eq(Post.id)));
			List<IWhere> list = new ArrayList<>(); db.selectList(SQL.select().from(Post.instance()).where(list.toArray(new IWhere[0])));
			list.add(Post.tenant_id.eq(t));
			db.selectList(SQL.select().from(Post.instance()).where(x ? given : Post.tenant_id.eq(t)));
			passed.clearWhere();
			db.selectList(SQL.select().from(Post.instance()).where(given, Post.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance()).where(given).where(Post.tenant_id.eq(t)));
			"""));

	}

	@Test
	@DisplayName("その場の変数と、return だけのメソッド（別のクラスでも）は中まで追う。ビルダーを返すものは確かめられない")
	void followed () throws IOException {

		write("src/main/java/app/Scope.java", """
			package app;
			import db.demo.table.post.Post;
			import io.jimble.db.sql.query.where.IWhere;
			class Scope {
				static final IWhere ALIVE = Post.deleted_at.is_null();
				static IWhere of (long t) { return Post.tenant_id.eq(t); }
				static IWhere title () { return Post.title.eq("a"); }
				static IWhere either (long t) { return Post.tenant_id.eq(t).or(Post.id.eq(1)); }
				static IWhere built (long t) { if (t > 0) { return Post.tenant_id.eq(t); } return Post.id.eq(1); }
			}
			""");

		assertEquals(List.of("!7", "!8", "!10", "?9", "?14"), checkClass(rules(TENANT), """
			class A {
				private static final long T = 1;
				void a (DB db, long t) {
					IWhere mine = Post.tenant_id.eq(t);
					db.selectList(SQL.select().from(Post.instance()).where(mine));
					db.selectList(SQL.select().from(Post.instance()).where(Scope.of(t)));
					db.selectList(SQL.select().from(Post.instance()).where(Scope.title()));
					db.selectList(SQL.select().from(Post.instance()).where(Scope.either(t)));
					db.selectList(SQL.select().from(Post.instance()).where(Scope.built(t)));
					db.selectList(SQL.select().from(Post.instance()).where(Scope.ALIVE));
					Post post = Post.instance();
					db.selectList(SQL.select().from(post).where(Post.tenant_id.eq(t)));
				}
				SelectBuilder open () { return SQL.select().from(Post.instance()); }
				static final SelectTemplate BY_TENANT = SQL.template(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(T)));
			}
			""", 0));

	}

	@Test
	@DisplayName("copy() で使うひな形は、写した先で見る。入れ直した引数・or で書き換えた変数・継承した表も取り違えない")
	void copiesAndAliases () throws IOException {

		write("src/main/java/app/MyPost.java", """
			package app;
			public class MyPost extends db.demo.table.post.Post { public static MyPost instance () { return null; } }
			""");

		assertEquals(List.of("!6", "!10", "?8", "?12"), checkClass(rules(TENANT), """
			class A {
				private static final SelectBuilder BASE = SQL.select().from(Post.instance());
				private static final SelectBuilder SAFE = SQL.select().from(Post.instance()).where(Post.tenant_id.eq(1));
				void a (DB db, long t, IWhere given) {
					db.selectList(BASE.copy().where(Post.tenant_id.eq(t)));
					db.selectList(SAFE.copy().inner(Comment.instance()).on(Comment.post_id.eq(Post.id)));
					given = Post.tenant_id.eq(t);
					db.selectList(SQL.select().from(Post.instance()).where(given));
					db.selectList(SQL.select().from(MyPost.instance()).where(MyPost.tenant_id.eq(t)));
					db.selectList(SQL.select().from(MyPost.instance()).inner(Comment.instance()).on(Comment.tenant_id.eq(Post.tenant_id)).where(Comment.id.eq(Post.id), Comment.tenant_id.eq(t)).where()); db.selectList(SQL.select().from(MyPost.instance()).left(Comment.instance()).on(Post.tenant_id.eq(t)).where(Comment.tenant_id.eq(t)));
					IWhere mine = Post.tenant_id.eq(t); mine.or(Post.id.eq(1));
					db.selectList(SQL.select().from(Post.instance()).where(mine));
				}
			}
			""", 0));

	}

	@Test
	@DisplayName("実行した所ごとに、そこまでに付いた条件だけで判断する")
	void eachUse () throws IOException {

		assertEquals(List.of("!1", "!5", "!16"), tenant("""
			SelectBuilder a = SQL.select().from(Post.instance());
			if (x) { db.selectList(a); return; }
			a.where(Post.tenant_id.eq(t));
			db.selectList(a);
			SelectBuilder b = SQL.select().from(Post.instance());
			db.selectList(b);
			b.where(Post.tenant_id.eq(t));
			SelectBuilder c = SQL.select().from(Post.instance());
			if (x) { c.where(Post.tenant_id.eq(t)); db.selectList(c); }
			SelectBuilder d = SQL.select().from(Post.instance());
			helper(d);
			d.where(Post.tenant_id.eq(t));
			db.selectList(d);
			SelectBuilder e = SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t));
			db.selectList(e);
			e = SQL.select().from(Post.instance());
			db.selectList(e);
			} static void helper (SelectBuilder it) {
			""").stream().filter(it -> !it.equals("?8")).toList());

		assertEquals(List.of("?1", "?4", "?7"), tenant("""
			SelectBuilder a = SQL.select().from(Post.instance());
			try { a.where(Post.tenant_id.eq(Long.parseLong("1"))); } catch (NumberFormatException e) { }
			db.selectList(a);
			SelectBuilder b = SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t));
			if (x) { b.clearWhere(); db.selectList(b); return; }
			b.where(Post.tenant_id.eq(t)); db.selectList(b);
			SelectBuilder c = SQL.select().from(Post.instance());
			do { if (x) { break; } c.where(Post.tenant_id.eq(t)); } while (false);
			db.selectList(c);
			"""));

	}

	@Test
	@DisplayName("フィールドのビルダーに付けた条件は、ほかのメソッドでは数えない。除くかどうかと出す場所は、使っている所で決める")
	void sharedBuilders () throws IOException {

		write("src/main/java/app/admin/Q.java", """
			package app.admin;
			import db.demo.table.post.Post; import io.jimble.db.sql.*;
			public class Q { public static final SelectBuilder BASE = SQL.select().from(Post.instance()); }
			""");
		RequiredColumn tenant = new RequiredColumn("tenant", "tenant_id", List.of(), List.of("app.admin"), JimbleChecker.Level.ERROR);

		assertEquals(List.of("!7", "!8", "?2"), checkClass(rules(tenant), """
			class A {
				private final SelectBuilder shared = SQL.select().from(Post.instance());
				void a (DB db, long t, boolean x) {
					db.selectList(shared.where(Post.tenant_id.eq(t)));
					if (x) { db.selectList(app.admin.Q.BASE.copy().where(Post.tenant_id.eq(t))); }
					db.transaction(tx -> db.selectList(app.admin.Q.BASE.copy().where(Post.tenant_id.eq(t))));
					db.selectList(app.admin.Q.BASE.copy().where(Post.id.eq(1)));
					db.selectList(app.admin.Q.BASE);
				}
				void b (DB db) { db.selectList(shared); }
			}
			""", 0));

	}

	@Test
	@DisplayName("メソッドで受けたビルダーに結合しても落ちない。ビルダーを継承したクラスも読む")
	void unqualifiedCalls () throws IOException {

		assertEquals(List.of("?6", "?8"), checkClass(rules(TENANT), """
			class A {
				static SelectBuilder base (long t) { return SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t)); }
				static class Cond { static IWhere in (long t) { return Post.tenant_id.eq(t); } }
				void a (DB db, long t) {
					db.selectList(base(t).inner(Comment.instance()).on(Comment.tenant_id.eq(Post.tenant_id)));
					db.selectList(base(t).inner(Comment.instance()).on(Comment.post_id.eq(Post.id)));
					db.selectList(SQL.select().from(Post.instance()).where(Cond.in(t))); }
				static class Q extends SelectBuilder { Q () { from(Post.instance()); } }
			}
			""", 0));

	}

	@Test
	@DisplayName("書き換えた条件の変数・上書きできるメソッド・列との比較・親の表は、確かめられない")
	void uncertainConditions () throws IOException {

		write("src/main/java/app/Tenanted.java", "package app;\npublic abstract class Tenanted extends io.jimble.db.sql.definition.table.Table { }\n");

		assertEquals(List.of("!16", "?6", "?8", "?10", "?11", "?12", "?13", "?14", "?15"), checkClass(rules(TENANT), """
			class A {
				static void relax (IWhere w) { w.or(Post.id.eq(1)); }
				protected IWhere scope (long t) { return Post.tenant_id.eq(t); }
				void a (DB db, long t, Column any, Tenanted some) {
					IWhere a = Post.tenant_id.eq(t); a.and(Post.id.gt(1)).or(Post.id.eq(1));
					db.selectList(SQL.select().from(Post.instance()).where(a));
					IWhere b = Post.tenant_id.eq(t); relax(b);
					db.selectList(SQL.select().from(Post.instance()).where(b));
					IWhere c = Post.tenant_id.eq(t); IWhere d = c; d.or(Post.id.eq(1));
					db.selectList(SQL.select().from(Post.instance()).where(c));
					db.selectList(SQL.select().from(Post.instance()).where(scope(t)));
					db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(any)));
					db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(Dsl.lower(Post.tenant_id))));
					db.selectList(SQL.select().from(Post.instance()).inner(Comment.instance()).on(Comment.tenant_id.not(Post.tenant_id)).where(Post.tenant_id.eq(t)));
					db.selectList(SQL.select().from(some));
					db.selectList(SQL.select().from(Post.instance()).left(Comment.instance().inner(Author.instance())).on(Post.tenant_id.eq(t).and(Comment.tenant_id.eq(t))));
				}
			}
			class B extends A { @Override protected IWhere scope (long t) { return Post.id.gt(0); } }
			""", 0));

	}

	@Test
	@DisplayName("D-314 比べる値がメソッドの戻り値でも、列が分かれば判断する。ビルダーをほかへ渡したものは確かめられないまま")
	void valueOfMethod () throws IOException {

		assertEquals(List.of("!3", "!4", "?6"), checkClass(rules(TENANT), """
			class A {
				static void a (DB db, long id, Data row) {
					db.update(SQL.update(Post.instance()).set(Post.title, 1).where(Post.id.eq(id)));
					db.update(SQL.update(Post.instance()).set(Post.title, 1).where(Post.id.eq(row.getLong(Post.id))));
					db.update(SQL.update(Post.instance()).set(Post.title, 1).where(Post.id.eq(row.getLong(Post.id)), Post.tenant_id.eq(row.getLong(Post.tenant_id))));
					var update = SQL.update(Post.instance()).set(Post.title, 1).where(Post.id.eq(id));
					more(update);
					db.update(update);
				}
				static void more (UpdateBuilder update) { update.set(Post.title, "x"); }
			}
			""", 0));

	}

	@Test
	@DisplayName("D-314 値の式の形（計算・三項・キャスト・ラムダ・まとめた一覧・アプリのメソッド）と、比較の種類に依らない")
	void valueShapes () throws IOException {

		String values = """
			Data row = new Data(); List<Data> rows = List.of(row); Optional<Data> found = Optional.of(row);
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.eq(row.getObject(Post.id))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.eq(row.getLong(Post.id) + 1)));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.eq(x ? row.getLong(Post.id) : (long) row.getObject(Post.id))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.eq(found.map(it -> it.getObject(Post.id)).orElse(null))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.eq(pick(row, Post.id))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.eq(this.<Long>typed(row, Post.id))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.not(row.getLong(Post.id))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.gt(row.getLong(Post.id))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.in(rows.stream().map(it -> it.getLong(Post.id)).toList())));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.in(List.of(row.getLong(Post.id), row.getObject(Post.id)))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.@.eq(Dsl.coalesce(row.getLong(Post.id), 0))));
			} static Object pick (Data row, Column column) { return null; } <T> T typed (Data row, Column column) { return null; } void b () {
			""";

		assertEquals(Stream.iterate(2, it -> it + 1).limit(11).map(it -> "!" + it).toList(), tenant(values.replace("@", "id")));
		assertEquals(List.of(), tenant(values.replace("@", "tenant_id")));

	}

	@Test
	@DisplayName("D-314 OR の片方だけの条件は、値がメソッドの戻り値でも絞れていないので指摘する")
	void valueOfMethodInOr () throws IOException {

		assertEquals(List.of("!2", "!3"), tenant("""
			Data row = new Data();
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(row.getLong(Post.tenant_id)).or(Post.id.eq(row.getLong(Post.id)))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.anyOf(Post.tenant_id.eq(t), Post.id.eq(row.getLong(Post.id)))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.anyOf(Post.id.eq(1), Post.id.eq(row.getLong(Post.id))), Post.tenant_id.eq(t)));
			"""));

	}

	@Test
	@DisplayName("D-314 条件そのものをメソッドが返すもの・列を含む式との比較・一覧に入れた列は、確かめられないまま")
	void stillUnverified () throws IOException {

		assertEquals(List.of("?2", "?3", "?4", "?5", "?6", "?7", "?8"), tenant("""
			Data row = new Data();
			db.selectList(SQL.select().from(Post.instance()).where(build(row.getLong(Post.id))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.id.eq(row.getLong(Post.id)), given));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(Dsl.coalesce(Post.tenant_id, 0))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(x ? Post.tenant_id : (Object) t)));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.in(List.of(Post.tenant_id, t))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(Objects.requireNonNullElse((Object) Post.tenant_id, t))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(wrap(Post.tenant_id))));
			} static IWhere build (long id) { if (id > 0) { return Post.id.eq(id); } return Post.tenant_id.eq(id); }
			static io.jimble.db.sql.query.select.ISelect wrap (Column column) { return null; } void b () {
			"""));

	}

	@Test
	@DisplayName("D-314 左辺が Dsl の式でも、列や列を含む式と比べていれば絞れているか分からない。値と比べていれば通す")
	void expressionOnTheLeft () throws IOException {

		assertEquals(List.of("!7", "!8", "!9", "!10", "?1", "?2", "?3", "?4", "?5", "?6", "?6"), tenant("""
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(Post.tenant_id, 0).eq(Post.tenant_id)));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(Post.tenant_id, 0).not(Dsl.coalesce(Post.id, 0))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.anyOf(Dsl.coalesce(Post.tenant_id, 0).eq(Post.id), Post.tenant_id.eq(t))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.anyOf(Dsl.coalesce(Post.tenant_id, 0).eq(Post.id), given)));
			db.selectList(SQL.select().from(Post.instance()).inner(Comment.instance()).on(Dsl.coalesce(Comment.tenant_id, 0).eq(Post.tenant_id)).where(Post.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance()).inner(Comment.instance()).on(Comment.tenant_id.eq(Post.tenant_id)).where(Dsl.coalesce(Post.tenant_id, 0).eq(Post.id)));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(Post.title, "").eq(Post.title)));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(Post.tenant_id, 0).eq(Post.id).or(Post.id.eq(1))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(1, 0).eq(Post.id)));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(Post.id, 0).eq(new Data().getLong(Post.tenant_id))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(Post.tenant_id, 0).eq(t)));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(Post.tenant_id, 0).eq(new Data().getLong(Post.tenant_id))));
			db.selectList(SQL.select().from(Post.instance()).where(Dsl.coalesce(Post.tenant_id, 0).eq(Post.id), Post.tenant_id.eq(t)));
			"""));

	}

	@Test
	@DisplayName("D-314 値の中の副問い合わせは、外の条件と分けて1つずつ見る。外の列と結んだ副問い合わせだけでは、外は絞れているか分からない")
	void statementsInValues () throws IOException {

		assertEquals(List.of("!1", "!3", "!4", "!6", "?7"), tenant("""
			db.selectList(SQL.select().from(Post.instance()).where(Post.id.in(SQL.select(Comment.post_id).from(Comment.instance()).where(Comment.tenant_id.eq(t)))));
			db.selectList(SQL.select().from(Post.instance()).where(
				Post.tenant_id.eq(db.select(SQL.select().from(Comment.instance()).where(Comment.id.eq(1))).get().getLong(Comment.tenant_id))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.id.eq(db.select(SQL.select().from(Comment.instance()).where(Comment.tenant_id.eq(t))).get().getLong(Comment.post_id))));
			db.selectList(SQL.select().from(Post.instance()).where(
				Post.tenant_id.in(SQL.select(Comment.tenant_id).from(Comment.instance()).where(Comment.id.eq(1)))));
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.in(SQL.select(Comment.tenant_id).from(Comment.instance()).where(Comment.tenant_id.eq(Post.tenant_id)))));
			"""));

	}

	@Test
	@DisplayName("論理削除の列にも使える（is_null でも is_not_null でもよい）")
	void softDelete () throws IOException {

		RequiredColumn alive = new RequiredColumn("alive", "deleted_at", List.of(), List.of(), JimbleChecker.Level.WARN);

		assertEquals(List.of("!1"), check(rules(alive), """
			db.selectList(SQL.select().from(Post.instance()).where(Post.tenant_id.eq(t)));
			db.selectList(SQL.select().from(Post.instance()).where(Post.deleted_at.is_null()));
			db.selectList(SQL.select().from(Post.instance()).where(Post.deleted_at.is_not_null()));
			"""));

		assertEquals(JimbleChecker.Level.WARN, run(rules(alive)).findings().get(0).level());

	}

	@Test
	@DisplayName("除くパッケージ（下も含む）とテストのソースは見ない。名前が途中まで同じだけのパッケージは見る")
	void excluded () throws IOException {

		String select = "class A { void a (io.jimble.db.DB c) { c.selectList(io.jimble.db.sql.SQL.select().from(db.demo.table.post.Post.instance())); } }\n";
		write("src/main/java/app/admin/A.java", "package app.admin;\n" + select);
		write("src/main/java/app/admin/sub/A.java", "package app.admin.sub;\n" + select);
		write("src/main/java/app/administration/A.java", "package app.administration;\n" + select);
		write("src/test/java/app/ATest.java", "package app;\n" + select.replace("class A", "class ATest"));

		CheckResult result = run(rules(new RequiredColumn("tenant", "tenant_id", List.of("db.demo.table.plan.Plan"), List.of("app.admin"), JimbleChecker.Level.ERROR)));

		assertEquals(List.of("src/main/java/app/administration/A.java"), result.findings().stream().map(JimbleChecker.Finding::file).toList());
		assertEquals(List.of(), result.declarationErrors());

	}

	@Test
	@DisplayName("抑止の印は、名前の全体で比べる。確かめられないものも消せる")
	void ignore () throws IOException {

		assertEquals(List.of("!2", "!7"), tenant("""
			// jimble-check:ignore app:tenant2
			db.selectList(SQL.select().from(Post.instance()));
			// jimble-check:ignore app:tenant
			db.selectList(SQL.select().from(Post.instance()));
			db.selectList(SQL.select().from(Post.instance()).where(given)); // jimble-check:ignore J101 app:tenant 確かめた

			db.selectList(SQL.select().from(Post.instance()).where(Post.id.eq(1)));
			"""));

		JimbleChecker.Finding finding = run(rules(TENANT)).findings().get(0);
		assertTrue(finding.format().startsWith("[app:tenant ERROR]"), finding.format());
		assertTrue(finding.message().contains("Post") && finding.message().contains("tenant_id"), finding.message());
		assertTrue(finding.url().startsWith("https://jimble.io/ja/"), finding.url());

	}

	@Test
	@DisplayName("D-314 undecidedLevel が ERROR なら、確かめられないものを重さと直し方つきで数える。抑止したものは数えない")
	void undecidedLevel () throws IOException {

		RequiredColumn strict = new RequiredColumn("tenant", "tenant_id", List.of("plan"), List.of(), JimbleChecker.Level.ERROR, JimbleChecker.Level.ERROR);
		String body = """
			db.selectList(SQL.select().from(Post.instance()).where(given));
			db.selectList(SQL.select().from(Post.instance()).where(given)); // jimble-check:ignore app:tenant

			db.selectList(SQL.select().from(some));
			SelectBuilder c = SQL.select().from(Post.instance());
			if (x) { c.where(Post.tenant_id.eq(t)); }
			db.selectList(c);
			passed.clearWhere();
			db.selectList(SQL.select().from(Post.instance()));
			""";

		assertEquals(List.of("!9", "?1", "?4", "?5", "?8"), check(rules(strict), body));
		CheckResult result = run(rules(strict));
		assertEquals(4, result.undecidedErrors().size());
		assertEquals(1, result.count(JimbleChecker.Level.ERROR), "違反の数には混ぜない");
		assertTrue(result.undecidedErrors().stream().noneMatch(it -> it.fix().isEmpty()), result.undecidedErrors().toString());
		assertTrue(result.undecidedErrors().get(0).format().contains("[app:tenant 確かめられない ERROR] src/main/java/app/A.java:"), result.undecidedErrors().get(0).format());

		assertEquals(List.of("!9", "?1", "?4", "?5", "?8"), tenant(body), "書かなくても、見つけるものは同じ");
		assertEquals(List.of(), run(rules(TENANT)).undecidedErrors());

	}

	@Test
	@DisplayName("D-314 JSON では、確かめられないものを違反と別の一覧に置く。undecidedLevel を書かなければ、項目も変わらない")
	void undecidedJson () throws IOException {

		RequiredColumn strict = new RequiredColumn("tenant", "tenant_id", List.of("plan"), List.of(), JimbleChecker.Level.ERROR, JimbleChecker.Level.ERROR);
		String body = "db.selectList(SQL.select().from(Post.instance()).where(given));\n";

		check(rules(strict), body);
		String json = run(rules(strict)).toJson(":app", "3.5.0");
		assertTrue(json.contains("\"findings\": []") && json.contains("\"error\": 0"), json);
		assertTrue(json.contains("\"calls\": 0, \"reason\": \"Post に tenant_id の条件があるか分からない（条件を変数やメソッドで組み立てていて、中が見えない）\", \"level\": \"ERROR\", \"fix\": \""), json);

		String plain = run(rules(TENANT)).toJson(":app", "3.5.0");
		assertTrue(plain.contains("（条件を変数やメソッドで組み立てていて、中が見えない）\" }"), plain);

	}

	// endregion

	// region 禁止する呼び出し

	@Test
	@DisplayName("禁止した呼び出しを、メソッド参照も含めて見つける。別のクラスの同じ名前・除く場所・印のある行は見つけない")
	void forbiddenCalls () throws IOException {

		write("src/main/java/app/mail/MailService.java", """
			package app.mail;
			public class MailService { public static void send (io.jimble.util.mail.MailMessage m) { io.jimble.util.mail.Mailer.send(m); } }
			""");

		ForbiddenCall mail = new ForbiddenCall("mail", MAIL.className(), MAIL.method(), MAIL.message(), List.of("app.mail.MailService"), List.of(), MAIL.level());
		String body = """
			MailMessage m = null;
			Mailer.send(m);
			java.util.function.Consumer<MailMessage> f = Mailer::send;
			app.mail.MailService.send(m);
			Mailer.send(m); // jimble-check:ignore app:mail
			""";

		assertEquals(List.of("!2", "!3"), check(rules(mail), body));
		assertTrue(run(rules(mail)).findings().get(0).fix().contains("MailService.send を使う"));

		ForbiddenCall byPackage = new ForbiddenCall("mail", MAIL.className(), MAIL.method(), MAIL.message(), List.of(), List.of("app"), MAIL.level());
		assertEquals(List.of(), check(rules(byPackage), body));

	}

	@Test
	@DisplayName("同じ名前の呼び出しの型が分からなければ、確かめられないと出す")
	void unresolvedCall () throws IOException {

		write("src/main/java/app/A.java", "package app;\nclass A { void a (Missing m) { m.send(1); m.other(); } }\n");

		List<String> found = run(rules(MAIL)).unverified().stream().filter(it -> it.rule().equals("app:mail")).map(it -> it.file() + ":" + it.line()).toList();

		assertEquals(List.of("src/main/java/app/A.java:2"), found);

	}

	// endregion

	// region 宣言の間違い

	private void declarationError (AppRules rules, String word) {

		CheckResult result = run(rules);
		assertEquals(1, result.declarationErrors().size(), () -> word + ": " + result.declarationErrors());
		assertTrue(result.declarationErrors().get(0).contains(word), result.declarationErrors().get(0));

	}

	@Test
	@DisplayName("無い列・表・パッケージ・クラス・メソッドは、黙って無視せずエラーにする")
	void declarationErrors () throws IOException {

		write("src/main/java/app/A.java", "package app;\nclass A { }\n");
		JimbleChecker.Level error = JimbleChecker.Level.ERROR;

		declarationError(rules(new RequiredColumn("a", "tenantid", List.of(), List.of(), error)), "tenantid");
		declarationError(rules(new RequiredColumn("a", "tenant_id", List.of("plam"), List.of(), error)), "plam");
		declarationError(rules(new RequiredColumn("a", "tenant_id", List.of(), List.of("app.nothing"), error)), "app.nothing");
		declarationError(rules(new ForbiddenCall("a", "io.jimble.util.mail.Mailr", "send", "x", List.of(), List.of(), error)), "Mailr");
		declarationError(rules(new ForbiddenCall("a", MAIL.className(), "sent", "x", List.of(), List.of(), error)), "sent");
		declarationError(rules(new ForbiddenCall("a", MAIL.className(), "send", "x", List.of("app.Nothing"), List.of(), error)), "app.Nothing");
		declarationError(rules(new ForbiddenCall("a", MAIL.className(), "send", "x", List.of(), List.of("nothing"), error)), "nothing");

	}

	@Test
	@DisplayName("隣のモジュールのソース（sourcepath）にしか無い表も、宣言に書ける")
	void neighbourTables () throws IOException {

		Path other = root.resolve("other");
		Files.createDirectories(other.resolve("db"));
		Files.move(root.resolve("src/main/java/db/demo"), other.resolve("db/demo"));
		write("src/main/java/app/A.java", IMPORTS + "class A { void a (DB db) { db.selectList(SQL.select().from(Post.instance())); } }\n");

		CheckResult result = JimbleChecker.run(new CheckInput(root, root, "3.0.0", List.of(), List.of(stubs, other), false, rules(TENANT)));

		assertEquals(List.of("!1"), marks(result));

	}

	// endregion

}
