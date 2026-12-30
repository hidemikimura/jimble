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
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * jimbleCheck を check / build から流すことと、確かめた範囲の JSON（要件 D-321）
 */
class JimbleCheckOnCheckTest {

	private static final String ON = "jimbleCheck { runOnCheck = true }\n";

	private static final String RULE = """
		jimbleCheck {
			forbiddenCall("send") { method = "app.B#send"; message = "使わない"; level = "%s" }
		}
		""";

	@TempDir
	private Path root;

	private void write (String path, String text) throws IOException {

		Path file = root.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);

	}

	private GradleRunner runner (String...tasks) {

		List<String> args = new ArrayList<>(List.of(tasks));
		args.addAll(List.of("--configuration-cache", "--offline"));

		return GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath().withArguments(args);

	}

	private void module (String name, String plugins, String block) throws IOException {

		write(name + "/build.gradle.kts", "plugins { " + plugins + " }\n" + block);
		write(name + "/src/main/java/app/A.java", "package app;\nclass A { void a () { B.send(1); } }\n");
		write(name + "/src/main/java/app/B.java", "package app;\nclass B { static void send (int a) { } }\n");

	}

	private String verification (String module) throws IOException {

		return Files.readString(root.resolve(module + "/build/reports/jimble/verification.json"), StandardCharsets.UTF_8);

	}

	@Test
	@DisplayName("書かなければ check から流れない（既存のビルドを変えない）。確かめた範囲には not_run と出る")
	void offByDefault () throws IOException {

		write("settings.gradle.kts", "include(\"web\")\n");
		module("web", "java; id(\"io.jimble.run\")", RULE.formatted("ERROR"));

		BuildResult result = runner("build").build();

		assertNull(result.task(":web:jimbleCheck"), result.getOutput());
		String json = verification("web");
		assertTrue(json.contains("\"result\": \"incomplete\",\n  \"steps\""), json);
		assertTrue(json.contains("\"staticAnalysis\": { \"result\": \"not_run\""), json);
		assertTrue(json.contains("\"database\": { \"result\": \"not_configured\""), json);

	}

	@Test
	@DisplayName("runOnCheck で check と build から流れ、ERROR なら落とし、WARN なら通す。プラグインの順と数に依らない")
	void onWithAnyOrder () throws IOException {

		write("settings.gradle.kts", "include(\"a\", \"b\", \"off\")\n");
		module("a", "id(\"io.jimble.run\"); id(\"io.jimble.jte\"); java", RULE.formatted("ERROR") + ON);
		module("b", "java; id(\"io.jimble.jte\"); id(\"io.jimble.run\")", ON + RULE.formatted("ERROR"));
		module("off", "java; id(\"io.jimble.run\")", "jimbleCheck { runOnCheck = false }\n" + RULE.formatted("ERROR"));

		// jte は compileJava の前に jte の jar を要るので、コンパイルは外して配線だけを見る
		BuildResult failed = runner("check", "--continue", "-x", "generateJte", "-x", "compileJava").buildAndFail();

		assertEquals(TaskOutcome.FAILED, failed.task(":a:jimbleCheck").getOutcome(), failed.getOutput());
		assertEquals(TaskOutcome.FAILED, failed.task(":b:jimbleCheck").getOutcome(), failed.getOutput());
		assertNull(failed.task(":off:jimbleCheck"), failed.getOutput());
		assertTrue(verification("a").contains("\"staticAnalysis\": { \"result\": \"failed\""), verification("a"));

		module("b", "java; id(\"io.jimble.run\")", ON + RULE.formatted("WARN"));
		BuildResult warned = runner(":b:build").build();

		assertEquals(TaskOutcome.SUCCESS, warned.task(":b:jimbleCheck").getOutcome(), warned.getOutput());
		assertTrue(warned.getOutput().contains("[app:send WARN]"), warned.getOutput());
		assertTrue(warned.getOutput().indexOf(":b:compileJava") < warned.getOutput().indexOf("[app:send WARN]"), "一緒に流すときはコンパイルのあと");

		String json = verification("b");
		assertTrue(json.contains("\"staticAnalysis\": { \"result\": \"passed\""), json);
		assertTrue(json.contains("\"compile\": { \"result\": \"passed\""), json);
		assertTrue(json.contains("\"test\": { \"result\": \"not_run\", \"tasks\": { \":b:test\": \"no_source\""), "テストが1つも無いのは合格ではない\n" + json);

	}

	@Test
	@DisplayName("単独の jimbleCheck はコンパイルを待たず、確かめられなかった所があれば、通っても合格とは書かない")
	void aloneAndUnverified () throws IOException {

		write("settings.gradle.kts", "include(\"web\")\n");
		module("web", "java; id(\"io.jimble.run\")", ON);
		write("web/src/main/java/app/A.java", "package app;\nclass A { void a () { missing.Thing.call(); } }\n");

		BuildResult result = runner(":web:jimbleCheck").build();

		assertNull(result.task(":web:compileJava"), result.getOutput());
		String json = verification("web");
		assertTrue(json.contains("\"compile\": { \"result\": \"not_run\""), json);
		assertTrue(json.contains("\"staticAnalysis\": { \"result\": \"incomplete\""), json);
		assertTrue(json.contains("確かめられなかった所が 1 件ある"), json);

		String check = Files.readString(root.resolve("web/build/reports/jimble/jimbleCheck.json"), StandardCharsets.UTF_8);
		assertTrue(check.contains("\"result\": \"incomplete\"") && check.contains("\"notChecked\": [\"compile\", \"test\", \"database\"]"), check);

		// 設定キャッシュを使い回しても、コンパイルが落ちたことを書く
		BuildResult broken = runner(":web:check").buildAndFail();
		assertNotNull(broken.task(":web:compileJava"));
		assertTrue(verification("web").contains("\"result\": \"failed\",\n  \"steps\""), verification("web"));
		assertFalse(verification("web").contains("\"passed\""), verification("web"));

	}

	@Test
	@DisplayName("io.jimble.db を当てても、check は DB を確かめるタスクを連れてこない")
	void databaseIsSeparate () throws IOException {

		write("settings.gradle.kts", "include(\"web\")\n");
		module("web", "id(\"io.jimble.db\"); id(\"io.jimble.run\")", ON);

		BuildResult result = runner(":web:check", "--dry-run", "-Pjimble.autoGenerate=false").build();

		assertTrue(result.getOutput().contains(":web:jimbleCheck SKIPPED"), result.getOutput());
		assertFalse(result.getOutput().contains(":web:migrate"), result.getOutput());
		assertFalse(result.getOutput().contains(":web:codegen"), result.getOutput());

	}

	/* プラグイン自身のテストの JUnit を借りる（取りに行かない） */
	private static String junit () {

		String jars = Stream.of(System.getProperty("java.class.path").split(java.io.File.pathSeparator))
			.filter(path -> path.matches(".*(junit|opentest4j|apiguardian|jspecify)[^/\\\\]*\\.jar"))
			.map(path -> "\"" + path.replace("\\", "/") + "\"").collect(Collectors.joining(", "));

		return "dependencies { testImplementation(files(" + jars + ")) }\n";

	}

	private void tests (String module) throws IOException {

		write(module + "/src/test/java/app/OkTest.java", "package app;\nclass OkTest { @org.junit.jupiter.api.Test void ok () { } }\n");
		write(module + "/src/test/java/app/NgTest.java", "package app;\nclass NgTest { @org.junit.jupiter.api.Test void ng () { throw new IllegalStateException(); } }\n");

	}

	@Test
	@DisplayName("ignoreFailures で通したこと・--tests や filter で絞ったことを、合格と書かない")
	void unreliableTests () throws IOException {

		write("settings.gradle.kts", "include(\"web\")\n");
		module("web", "java; id(\"io.jimble.run\")", ON + junit() + "tasks.test { useJUnitPlatform(); ignoreFailures = providers.gradleProperty(\"ignore\").isPresent }\n"
			+ "if (providers.gradleProperty(\"narrow\").isPresent) { tasks.test { filter { includeTestsMatching(\"*OkTest\") } } }\n");
		tests("web");

		runner(":web:check").buildAndFail();
		assertTrue(verification("web").contains("\"test\": { \"result\": \"failed\""), verification("web"));

		runner(":web:check", "-Pignore").build();
		assertTrue(verification("web").contains("\"test\": { \"result\": \"incomplete\""), verification("web"));
		assertTrue(verification("web").contains("ignoreFailures"), verification("web"));

		runner(":web:test", "--tests=*OkTest").build();
		assertTrue(verification("web").contains("\"test\": { \"result\": \"incomplete\""), verification("web"));

		runner(":web:test", "-Pnarrow").build();
		assertTrue(verification("web").contains("filter で一部だけ"), verification("web"));

		Files.delete(root.resolve("web/src/test/java/app/NgTest.java"));
		runner(":web:check").build();
		assertTrue(verification("web").contains("\"result\": \"passed\",\n  \"steps\""), verification("web"));

	}

	@Test
	@DisplayName("隣のモジュールで先に落ちたら、前の合格を残さない（設定キャッシュを使い回しても）")
	void upstreamFailure () throws IOException {

		write("settings.gradle.kts", "include(\"core\", \"web\")\n");
		module("core", "java", "");
		module("web", "java; id(\"io.jimble.run\")", ON + "dependencies { implementation(project(\":core\")) }\n");

		runner(":web:check").build();
		assertTrue(verification("web").contains("\"compile\": { \"result\": \"passed\""), verification("web"));

		write("core/src/main/java/app/A.java", "broken");
		runner(":web:check").buildAndFail();
		assertFalse(verification("web").contains("\"compile\": { \"result\": \"passed\""), verification("web"));

		// 自分のタスクを流さない実行では、前の結果を消さない
		String before = verification("web");
		runner(":core:clean").build();
		assertEquals(before, verification("web"));

	}

	@Test
	@DisplayName("隣のモジュールの migrate も「DB を書き換える」に載せる")
	void upstreamDatabaseWrites () throws IOException {

		write("settings.gradle.kts", "include(\"core\", \"web\")\n");
		module("core", "id(\"io.jimble.db\")", "tasks.named(\"migrate\") { enabled = false }\ntasks.named(\"codegen\") { enabled = false }\n");
		module("web", "java; id(\"io.jimble.run\")", ON + "dependencies { implementation(project(\":core\")) }\n");

		// migrate・codegen は設定キャッシュに入れられない（3.5 から）
		GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
			.withArguments(":web:check", "-Pjimble.autoGenerate=true", "--offline", "--no-configuration-cache").build();
		assertTrue(verification("web").contains("\"databaseWrites\": [\":core:migrate\", \":core:codegen\"]"), verification("web"));

	}

}
