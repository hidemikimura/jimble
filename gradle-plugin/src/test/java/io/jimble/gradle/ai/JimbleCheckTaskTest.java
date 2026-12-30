package io.jimble.gradle.ai;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * jimbleCheck を Gradle から流す（要件 D-309）
 *
 * <p>
 * 別プロセスで動くこと・コンパイルを待たないこと・隣のモジュールのソースから型が付くことは、配線なので流さないと分からない。
 * </p>
 */
class JimbleCheckTaskTest {

	@TempDir
	private Path root;

	private void write (String path, String text) throws IOException {

		Path file = root.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);

	}

	private GradleRunner runner () {

		return GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
			.withArguments(":web:jimbleCheck", "--configuration-cache", "--offline");

	}

	@Test
	@DisplayName("隣のモジュールも自分もコンパイルが通らなくても、どのコンパイルも待たずに、型で見て JSON を書く")
	void brokenNeighbour () throws IOException {

		write("settings.gradle", "include 'web', 'common'\n");
		write("web/build.gradle", """
			plugins { id 'java'; id 'io.jimble.run' }
			tasks.named('jimbleCheck').get()
			sourceSets.create('late') { java.srcDir('gen/java') }
			dependencies { implementation project(':common'); lateImplementation project(':common') }
			""");
		write("common/build.gradle", "plugins { id 'java-library' }\n");
		write("common/src/main/java/io/jimble/web/request/Request.java", """
			package io.jimble.web.request;
			public class Request { int broken () { return 1 } }
			""");
		write("common/src/main/java/common/Holder.java", """
			package common;
			public class Holder { public static io.jimble.web.request.Request current () { return null; } }
			""");
		write("web/src/main/java/app/A.java", """
			package app;
			class A { String a () { return common.Holder.current().getString("x"); } }
			""");

		// タスクを作ったあとに足したソースセットと、その生成コード
		write("web/gen/java/gen/Gen.java", "package gen; public class Gen { public static io.jimble.web.request.Request r () { return null; } }\n");
		write("web/src/late/java/app/Late.java", "package app;\nclass Late { void a () { var r = gen.Gen.r(); r.getString(\"x\"); } }\n");

		BuildResult result = runner().buildAndFail();

		assertEquals(TaskOutcome.FAILED, result.task(":web:jimbleCheck").getOutcome(), result.getOutput());
		assertNull(result.task(":common:compileJava"), "隣のコンパイルを待たない");
		assertNull(result.task(":web:compileJava"), "自分のコンパイルを待たない");
		assertTrue(result.getOutput().contains("[J101 ERROR] src/main/java/app/A.java:2"), result.getOutput());
		assertTrue(result.getOutput().contains("[J101 ERROR] src/late/java/app/Late.java:2"), result.getOutput());
		assertTrue(result.getOutput().contains("[確かめられなかったこと] 2 件"), result.getOutput());

		String json = Files.readString(root.resolve("web/build/reports/jimble/jimbleCheck.json"), StandardCharsets.UTF_8);
		assertTrue(json.contains("\"project\": \":web\"") && json.contains("\"rule\": \"J101\""), json);

		// 直せば通り、JSON も書き直す（設定キャッシュを使い回した2回目）
		write("web/src/main/java/app/A.java", "package app;\nclass A { Object a () { return common.Holder.current(); } }\n");
		write("web/src/late/java/app/Late.java", "package app;\nclass Late { }\n");
		BuildResult fixed = runner().build();

		assertTrue(fixed.getOutput().contains("見つかりませんでした"), fixed.getOutput());
		assertTrue(Files.readString(root.resolve("web/build/reports/jimble/jimbleCheck.json"), StandardCharsets.UTF_8).contains("\"findings\": []"));

	}

	private void declared (String block) throws IOException {

		write("settings.gradle.kts", "include(\"web\")\n");
		write("web/build.gradle.kts", "plugins { java; id(\"io.jimble.run\") }\n" + block);
		write("web/src/main/java/app/A.java", "package app;\nclass A {\n	void a () { B.send(1); }\n	void b () { B.other(); }\n}\n");
		write("web/src/main/java/app/B.java", "package app;\nclass B { static void send (int a) { } static void other () { } }\n");

	}

	@Test
	@DisplayName("D-312 build.gradle.kts に宣言した規則で見て、その名前で落とす。WARN なら落とさない")
	void appRules () throws IOException {

		String block = """
			jimbleCheck {
				forbiddenCall("send") {
					method = "app.B#send"
					message = "C.send を使う"
				}
				forbiddenCall("other") { method = "app.B#other"; message = "使わない"; level = "WARN" }
			}
			""";
		declared(block);

		BuildResult failed = runner().buildAndFail();
		assertTrue(failed.getOutput().contains("[app:send ERROR] src/main/java/app/A.java:3"), failed.getOutput());
		assertTrue(failed.getOutput().contains("直し方: C.send を使う"), failed.getOutput());
		assertTrue(failed.getOutput().contains("[app:other WARN] src/main/java/app/A.java:4"), failed.getOutput());

		write("web/src/main/java/app/A.java", "package app;\nclass A { void b () { B.other(); } }\n");
		assertTrue(runner().build().getOutput().contains("ERROR 0 件 / WARN 1 件"));

	}

	@Test
	@DisplayName("D-312 宣言の間違いは、黙って無視せず落とす")
	void wrongDeclarations () throws IOException {

		declared("jimbleCheck { forbiddenCall(\"send\") { method = \"app.Nothing#send\"; message = \"x\" } }\n");
		BuildResult missing = runner().buildAndFail();
		assertTrue(missing.getOutput().contains("app:send: app.Nothing というクラスが無い"), missing.getOutput());

		for (String[] wrong : new String[][]{
			{ "requiredColumn(\"a b\") { column = \"x\" }", "規則の名前" }
			, { "requiredColumn(\"a\") { }", "app:a: column を書いてください" }
			, { "requiredColumn(\"a\") { column = \"x\"; level = \"INFO\" }", "app:a: level は" }
			, { "requiredColumn(\"a\") { column = \"x\"; undecidedLevel = \"FAIL\" }", "app:a: undecidedLevel は \"ERROR\" か \"WARN\" です: FAIL" }
			, { "forbiddenCall(\"a\") { method = \"app.B\"; message = \"x\" }", "app:a: method は" }
			, { "requiredColumn(\"a\") { column = \"x\" }; forbiddenCall(\"a\") { }", "同じ名前の規則が2つあります: a" } }) {
			declared("jimbleCheck { " + wrong[0] + " }\n");
			String output = runner().buildAndFail().getOutput();
			assertTrue(output.contains(wrong[1]), wrong[0] + "\n" + output);
		}

	}

	/** 本物の jimble と同じ名前の、形だけのクラスと表で、requiredColumn を流す */
	private void tenantApp (String option, String statements) throws IOException {

		write("settings.gradle.kts", "include(\"web\")\n");
		write("web/build.gradle.kts", "plugins { java; id(\"io.jimble.run\") }\njimbleCheck { requiredColumn(\"tenant\") { column = \"tenant_id\"; " + option + " } }\n");
		write("web/src/main/java/io/jimble/db/sql/query/where/IWhere.java", "package io.jimble.db.sql.query.where;\npublic interface IWhere { }\n");
		write("web/src/main/java/io/jimble/db/sql/definition/table/Table.java", "package io.jimble.db.sql.definition.table;\npublic class Table { }\n");
		write("web/src/main/java/io/jimble/db/sql/definition/column/Column.java", """
			package io.jimble.db.sql.definition.column;
			public class Column { public io.jimble.db.sql.query.where.IWhere eq (Object value) { return null; } }
			""");
		write("web/src/main/java/io/jimble/db/sql/SelectBuilder.java", """
			package io.jimble.db.sql;
			public class SelectBuilder {
				public SelectBuilder from (Object table) { return this; }
				public SelectBuilder where (io.jimble.db.sql.query.where.IWhere where) { return this; }
			}
			""");
		write("web/src/main/java/io/jimble/db/sql/SQL.java", "package io.jimble.db.sql;\npublic class SQL { public static SelectBuilder select () { return null; } }\n");
		write("web/src/main/java/db/demo/table/post/Post.java", """
			package db.demo.table.post;
			import io.jimble.db.sql.definition.column.Column;
			public class Post extends io.jimble.db.sql.definition.table.Table {
				public static final Column id = new Column(), tenant_id = new Column();
				public static Post instance () { return null; }
			}
			""");
		write("web/src/main/java/app/A.java", """
			package app;
			import db.demo.table.post.Post; import io.jimble.db.sql.SQL; import io.jimble.db.sql.query.where.IWhere;
			class A { void a (IWhere given) {
			%s} static void run (Object sql) { } }
			""".formatted(statements));

	}

	private static final String UNSEEN = "run(SQL.select().from(Post.instance()).where(given));";

	@Test
	@DisplayName("D-314 undecidedLevel を書かなければ、確かめられないものは今までどおり出すだけで落とさない")
	void undecidedByDefault () throws IOException {

		tenantApp("", UNSEEN + "\n");
		String output = runner().build().getOutput();

		assertTrue(output.contains("""
			[app:tenant 確かめられない] 1 件（条件を同じ文に直接書くと確かめられる。目で確かめたものは // jimble-check:ignore app:tenant で消せる）
			    src/main/java/app/A.java:4  Post に tenant_id の条件があるか分からない（条件を変数やメソッドで組み立てていて、中が見えない）
			"""), output);
		assertTrue(output.contains("既知の落とし穴）。ただし、上のとおり確かめられなかった所がある"), output);
		assertTrue(!output.contains("確かめられない ERROR"), output);

	}

	@Test
	@DisplayName("D-314 undecidedLevel が ERROR なら、確かめられない文を1件ずつ直し方つきで全部出して落とす。抑止すれば通る")
	void undecidedFails () throws IOException {

		int many = 60;
		tenantApp("undecidedLevel = \"ERROR\"", (UNSEEN + "\n").repeat(many));
		String output = runner().buildAndFail().getOutput();

		assertTrue(output.contains("[app:tenant 確かめられない ERROR] src/main/java/app/A.java:4  Post に tenant_id の条件があるか分からない"), output);
		assertTrue(output.contains("[app:tenant 確かめられない ERROR] src/main/java/app/A.java:63"), "途中で省かない\n" + output);
		assertTrue(output.contains("    直し方: "), output);
		assertTrue(output.contains("jimbleCheck: 確かめられないものが 60 件あります"), output);

		String json = Files.readString(root.resolve("web/build/reports/jimble/jimbleCheck.json"), StandardCharsets.UTF_8);
		assertTrue(json.contains("\"findings\": []") && json.contains("\"level\": \"ERROR\""), json);

		tenantApp("undecidedLevel = \"ERROR\"", UNSEEN + " // jimble-check:ignore app:tenant 確かめた\n");
		assertTrue(runner().build().getOutput().contains("見つかりませんでした"));

	}

}
