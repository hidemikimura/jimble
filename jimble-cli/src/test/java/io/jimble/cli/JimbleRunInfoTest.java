package io.jimble.cli;

import io.jimble.json.Json;
import io.jimble.json.JsonReadOptions;
import io.jimble.util.data.Data;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code jimbleRun} で動かしたアプリの情報が、{@code jimbleInfo} に出るまで（要件 D-324）
 *
 * <p>
 * 書く側（{@code io.jimble.web.server.AppInfo}・{@code ConfInfoMain}）と読む側（Gradle プラグイン）は
 * 別のビルドにあり、片方ずつのテストでは、置き場や名前のずれを見つけられない。
 * ここだけは、本物の {@code gradlew} を別プロセスで動かして、つなげて確かめる。
 * </p>
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class JimbleRunInfoTest {

	private static final Duration LIMIT = Duration.ofSeconds(60);

	private static final String SECRET = "do-not-print-this-secret";

	private static final String APP = """
		package app;

		import io.jimble.web.server.JimbleApp;
		import io.jimble.web.server.JimbleServer;

		public class App extends JimbleApp {
			public App () {
				get("%s", context -> context.response().send("%s"));
			}
			public static void main (String[] args) {
				JimbleServer.start(new App());
			}
		}
		""";

	/* Windows では、終わりかけのデーモンが掴んでいて消せないことがある */
	@TempDir(cleanup = CleanupMode.ON_SUCCESS)
	private Path root;

	private Process run;

	@AfterEach
	void stop () throws InterruptedException {

		if (run != null && run.isAlive()) {
			run.destroy();
			run.waitFor(30, TimeUnit.SECONDS);
		}

	}

	@Test
	@DisplayName("動かす前・動いているあいだ・直したあと・止めたあとで、jimbleInfo が本当の様子を出す。秘密は出さない")
	void fromRunToInfo () throws Exception {

		int port = freePort();
		int appPort = freePort();
		project(port, appPort);

		// 動かす前：設定は、アプリの版の jimble-util が別プロセスで読む
		Data before = info();
		assertEquals("not_started", before.getData("app").getString("status"));
		Data conf = before.getData("conf");
		assertEquals("ok", conf.getString("status"), before::getJsonString);
		assertTrue(conf.getStringList("schemas").contains("io.jimble.web.server.WebConfSchema"), conf::getJsonString);
		assertEquals(List.of("server.prt"), conf.getData("check").getDataList("problems").stream().map(it -> it.getString("key")).toList());

		// 動いているあいだ：アプリが自分で書いたルートが出る
		run = gradle("run.log", "jimbleRun");
		waitFor("jimbleRun が答える", () -> "v1".equals(get(port, "/first/1")));
		Data running = info().getData("app");
		assertEquals("running", running.getString("status"), running::getJsonString);
		assertEquals("app.App", running.getData("info").getString("app"));
		assertEquals(List.of("/first/{id}"), routes(running));
		assertEquals(appPort, running.getData("info").getInt("port"));

		// 直したあと：前のルートを、いまのものとして見せない
		write("src/main/java/app/App.java", APP.formatted("/second", "v2"));
		waitFor("直したものが答える", () -> "v2".equals(get(port, "/second")));
		assertEquals(List.of("/second"), routes(info().getData("app")));

		// 止めたあと
		run.destroy();
		assertTrue(run.waitFor(30, TimeUnit.SECONDS), "jimbleRun が止まらない");
		waitFor("止めたと分かる", () -> "stopped".equals(status()));
		Data stopped = info().getData("app");
		assertEquals("stopped", stopped.getString("status"));
		assertEquals("not_started", stopped.getData("info").getString("status"));

	}

	private static List<String> routes (Data app) {

		return app.getData("info").getDataList("routes").stream().map(it -> it.getString("path")).toList();

	}

	// region アプリ

	private void project (int port, int appPort) throws IOException {

		write("settings.gradle", "rootProject.name = 'runinfo'\n");
		// テストのデーモンを残さない。同じ設定のデーモン（手元のもの）とも混ざらない
		write("gradle.properties", "org.gradle.daemon.idletimeout=15000\norg.gradle.jvmargs=-Xmx512m -Djimble.test.runinfo=true\n");
		write("build.gradle", """
			buildscript { dependencies { classpath files(%s) } }
			apply plugin: 'java'
			apply plugin: 'io.jimble.run'
			dependencies { implementation files(%s) }
			jimbleRun {
				mainClass = 'app.App'
				port = %d
				appPort = %d
			}
			""".formatted(files("jimble.test.plugin"), files("jimble.test.app"), port, appPort));
		write("src/main/resources/application.conf", "server { port = 9000, prt = 1 }\nsession { secret = \"" + SECRET + "\" }\n");
		write("src/main/java/app/App.java", APP.formatted("/first/{id}", "v1"));

		Path wrapper = Path.of(System.getProperty("jimble.test.wrapper"));
		for (String name : List.of("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")) {
			Path target = root.resolve(name);
			Files.createDirectories(target.getParent());
			Files.copy(wrapper.resolve(name), target, StandardCopyOption.COPY_ATTRIBUTES);
		}

	}

	private static String files (String property) {

		return Stream.of(System.getProperty(property).split(File.pathSeparator))
			.map(it -> "'" + it.replace("\\", "/") + "'").collect(Collectors.joining(", "));

	}

	private void write (String path, String text) throws IOException {

		Path file = root.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);

	}

	// endregion

	// region 動かす

	private Process gradle (String log, String task) throws IOException {

		boolean windows = System.getProperty("os.name").startsWith("Windows");
		List<String> command = new ArrayList<>(List.of(root.resolve(windows ? "gradlew.bat" : "gradlew").toString()
			, task, "--offline", "--console=plain"));

		ProcessBuilder builder = new ProcessBuilder(command).directory(root.toFile())
			.redirectErrorStream(true).redirectOutput(root.resolve(log).toFile());
		// jimbleRun はデーモンの JVM でアプリを動かすので、このテストと同じ Java にする
		builder.environment().put("JAVA_HOME", System.getProperty("java.home"));
		builder.environment().remove("ENV");

		return builder.start();

	}

	private Data info () throws IOException, InterruptedException {

		Process process = gradle("info.log", "jimbleInfo");
		assertTrue(process.waitFor(LIMIT.toSeconds(), TimeUnit.SECONDS), "jimbleInfo が終わらない");
		String log = Files.readString(root.resolve("info.log"), StandardCharsets.UTF_8);
		assertEquals(0, process.exitValue(), log);

		String text = Files.readString(root.resolve("build/reports/jimble/jimbleInfo.json"), StandardCharsets.UTF_8);
		assertFalse(text.contains(SECRET) || log.contains(SECRET), "秘密を出した");

		return read(text);

	}

	private static Data read (String json) {

		return (Data) Json.read(json, JsonReadOptions.builder().mapFactory(Data::new).build());

	}

	private String status () {

		try {
			return read(Files.readString(root.resolve("build/jimble/run-state.json"), StandardCharsets.UTF_8)).getString("phase");
		} catch (IOException ex) {
			return "";
		}

	}

	private static String get (int port, String path) {

		try (HttpClient client = HttpClient.newHttpClient()) {
			HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
				.timeout(LIMIT).build(), HttpResponse.BodyHandlers.ofString());
			return response.statusCode() == 200 ? response.body() : "";
		} catch (IOException ex) {
			// まだ待ち受けていない
			return "";
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return "";
		}

	}

	private void waitFor (String what, BooleanSupplier done) throws IOException, InterruptedException {

		long end = System.nanoTime() + LIMIT.toNanos();

		while (!done.getAsBoolean()) {
			if (System.nanoTime() > end) {
				throw new AssertionError(what + "：時間切れ\n" + Files.readString(root.resolve("run.log"), StandardCharsets.UTF_8));
			}
			Thread.sleep(200);
		}

	}

	private static int freePort () throws IOException {

		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			return socket.getLocalPort();
		}

	}

	// endregion

}
