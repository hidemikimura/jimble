package io.jimble.gradle.info;

import io.jimble.gradle.run.RunState;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 起動の様子と、動いているアプリが自分で書いた情報（要件 D-324）
 */
final class AppState {

	private static final int CONNECT_TIMEOUT_MILLIS = 300;

	private static final String RUNNING = "running";

	private final Path buildDir;

	AppState (Path buildDir) {

		this.buildDir = buildDir;

	}

	Map<String, Object> describe () {

		Map<String, Object> run = JsonFiles.read(buildDir.resolve(RunState.FILE));

		if (run == null) {
			return JsonFiles.status("not_started", "jimbleRun で動かしていない。ルートは、動かしているあいだだけ分かる");
		}

		// デーモンごと落ちると、ファイルには前の様子が残る
		boolean alive = run.get("pid") instanceof Number pid && ProcessHandle.of(pid.longValue()).isPresent();
		String phase = String.valueOf(run.get("phase"));
		boolean running = alive && RUNNING.equals(phase) && run.get("appPort") instanceof Number port && accepts(port.intValue());

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("status", running ? RUNNING : !alive || RUNNING.equals(phase) ? "stopped" : phase);
		result.put("at", run.get("at"));
		result.put("info", running ? info() : JsonFiles.status("not_started", "動いていないので、ルートは分からない"));

		return result;

	}

	private Object info () {

		Map<String, Object> info = JsonFiles.read(buildDir.resolve(RunState.APP_FILE));

		return info != null ? info : JsonFiles.status("unknown", "アプリが情報を書いていない（jimble-web が 3.6.0 より古い、など）");

	}

	private static boolean accepts (int port) {

		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress("127.0.0.1", port), CONNECT_TIMEOUT_MILLIS);
			return true;
		} catch (IOException ex) {
			return false;
		}

	}

}
