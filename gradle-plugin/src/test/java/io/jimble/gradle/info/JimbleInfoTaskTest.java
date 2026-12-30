package io.jimble.gradle.info;

import groovy.json.JsonSlurper;
import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * アプリの情報の JSON（要件 D-324）
 */
class JimbleInfoTaskTest {

	@TempDir
	private Path root;

	private void write (String path, String text) throws IOException {

		Path file = root.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);

	}

	private Map<?, ?> info () throws IOException {

		BuildResult result = GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
			.withArguments("jimbleInfo", "--configuration-cache", "--offline").build();

		assertNull(result.task(":compileJava"), "コンパイルを待たない");
		assertNull(result.task(":migrate"), "DB に触らない");

		return (Map<?, ?>) new JsonSlurper().parseText(text());

	}

	private String text () throws IOException {

		return Files.readString(root.resolve("build/reports/jimble/jimbleInfo.json"), StandardCharsets.UTF_8);

	}

	private static Object at (Object from, String...path) {

		Object value = from;
		for (String key : path) {
			value = ((Map<?, ?>) value).get(key);
		}

		return value;

	}

	/* 起動したら跡が残るアプリ。コンパイルも通らない */
	private void app () throws IOException {

		write("settings.gradle.kts", "");
		write("src/main/java/app/App.java", """
			package app;
			public class App {
				static { try { java.nio.file.Files.writeString(java.nio.file.Path.of("%s"), "x"); } catch (Exception ex) { } }
				public static void main (String[] args) { broken }
			}
			""".formatted(root.resolve("side-effect").toString().replace("\\", "/")));

	}

	@Test
	@DisplayName("動かしていなくても、コンパイルが通らなくても出る。分からないものは分からないと書き、アプリは動かさない")
	void withoutRunning () throws IOException {

		app();
		write("build.gradle.kts", "plugins { id(\"io.jimble.db\"); id(\"io.jimble.run\") }\njimbleRun { mainClass = \"app.App\" }\n");

		Map<?, ?> info = info();

		assertEquals(1, info.get("format"));
		assertEquals(List.of("io.jimble.run", "io.jimble.db"), at(info, "build", "plugins"));
		assertEquals("not_available", at(info, "conf", "status"));
		assertEquals("not_started", at(info, "app", "status"));
		assertEquals("not_run", at(info, "verification", "lastRun", "status"));
		assertEquals("not_generated", at(info, "generated", "tables", "status"));
		assertEquals("not_configured", at(info, "generated", "templates", "status"));
		assertEquals("writes", database(info, ":compileJava"), "手元では compileJava の前に migrate が流れる");
		assertEquals("reads", database(info, ":migrateCheck"));
		assertEquals("reads", database(info, ":codegenCheckReadOnly"));
		assertEquals("writes", database(info, ":migrateAndCodegenCheck"));
		assertEquals("none", database(info, ":jimbleCheck"));
		assertFalse(Files.exists(root.resolve("side-effect")), "アプリを動かした");

	}

	private static Object database (Map<?, ?> info, String task) {

		return ((List<?>) info.get("commands")).stream().map(Map.class::cast)
			.filter(it -> ("./gradlew " + task).equals(it.get("command"))).findFirst().orElseThrow().get("database");

	}

	@Test
	@DisplayName("動いているあいだだけ、アプリが書いた情報を入れる。死んだプロセスの跡は、動いていることにしない")
	void runningState () throws IOException {

		app();
		write("build.gradle.kts", "plugins { java; id(\"io.jimble.run\") }\n");

		try (ServerSocket socket = new ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))) {

			String state = "{ \"phase\": \"running\", \"at\": \"x\", \"pid\": %d, \"appPort\": " + socket.getLocalPort() + " }";
			write("build/jimble/app-info.json", "{ \"routes\": [ { \"path\": \"/a\" } ] }");

			write("build/jimble/run-state.json", state.formatted(ProcessHandle.current().pid()));
			Map<?, ?> running = info();
			assertEquals("running", at(running, "app", "status"));
			assertEquals(List.of(Map.of("path", "/a")), at(running, "app", "info", "routes"));

			write("build/jimble/run-state.json", state.formatted(Long.MAX_VALUE));
			Map<?, ?> dead = info();
			assertEquals("stopped", at(dead, "app", "status"));
			assertEquals("not_started", at(dead, "app", "info", "status"));

		}

	}

	@Test
	@DisplayName("確かめたあとにソースを直したら、前の結果を stale と書く")
	void stale () throws IOException {

		app();
		write("build.gradle.kts", "plugins { java; id(\"io.jimble.run\") }\n");
		write("build/reports/jimble/verification.json", "{ \"result\": \"passed\" }");
		root.resolve("build/reports/jimble/verification.json").toFile().setLastModified(System.currentTimeMillis() + 60_000);

		assertEquals("current", at(info(), "verification", "lastRun", "status"));

		root.resolve("build/reports/jimble/verification.json").toFile().setLastModified(1000);
		assertEquals("stale", at(info(), "verification", "lastRun", "status"));
		assertTrue(text().contains("\"passed\""));

	}

	@Test
	@DisplayName("隣のモジュールが migrate を連れてくるなら writes。隣を直したら stale。解決できない依存は隠さない")
	void neighbours () throws IOException {

		app();
		write("settings.gradle.kts", "include(\"core\")\n");
		write("core/build.gradle.kts", "plugins { id(\"io.jimble.db\") }\njimble { autoGenerate = true }\n");
		write("core/src/main/java/core/C.java", "package core;\nclass C { }\n");
		write("build.gradle.kts", "plugins { java; id(\"io.jimble.run\") }\ndependencies { implementation(project(\":core\")); implementation(\"example.none:missing:1.0\") }\n");
		write("build/reports/jimble/verification.json", "{ \"result\": \"passed\" }");
		Path report = root.resolve("build/reports/jimble/verification.json");
		report.toFile().setLastModified(System.currentTimeMillis() + 60_000);

		Map<?, ?> info = info();
		assertEquals("writes", database(info, ":compileJava"));
		assertEquals(List.of("example.none:missing:1.0"), info.get("unresolvedDependencies"));
		assertEquals("unknown", at(info, "conf", "status"));
		assertEquals("current", at(info, "verification", "lastRun", "status"));

		root.resolve("core/src/main/java/core/C.java").toFile().setLastModified(System.currentTimeMillis() + 120_000);
		assertEquals("stale", at(info(), "verification", "lastRun", "status"));

	}

}
