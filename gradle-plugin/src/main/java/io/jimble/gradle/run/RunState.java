package io.jimble.gradle.run;

import io.jimble.gradle.ai.check.CheckResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/**
 * jimbleRun のいまの様子を、{@code jimbleInfo} が読めるファイルに残す（要件 D-324）
 *
 * <p>HTTP の口は作らない。同じマシンの {@code build/} の中だけで渡す。</p>
 */
public final class RunState {

	/** 様子 */
	public static final String FILE = "jimble/run-state.json";

	/** 起動したアプリが書く情報（{@code io.jimble.web.server.AppInfo}） */
	public static final String APP_FILE = "jimble/app-info.json";

	/** 段階。JSON にはこの名前のまま出る */
	enum Phase {

		/** 作り直している */
		building,

		/** 作り直しが失敗した */
		build_failed,

		/** 動いている */
		running,

		/** 作れたが、起動に失敗した */
		start_failed,

		/** 止めた */
		stopped

	}

	private final Path file;

	private final Path appFile;

	private final RunLog log;

	RunState (Path buildDir, RunLog log) {

		this.file = buildDir.resolve(FILE);
		this.appFile = buildDir.resolve(APP_FILE);
		this.log = log;

	}

	Path appFile () {

		return appFile;

	}

	/**
	 * 残す
	 *
	 * @param phase	段階
	 * @param port	アプリのポート
	 */
	void write (Phase phase, int port) {

		try {

			if (phase != Phase.running) {
				// 前のアプリのルートを、いまのものとして見せない
				Files.deleteIfExists(appFile);
			}

			Files.createDirectories(file.getParent());
			Files.writeString(file, "{ \"phase\": %s, \"at\": %s, \"pid\": %d, \"appPort\": %d }%n".formatted(
				CheckResult.quote(phase.name()), CheckResult.quote(Instant.now().toString()), ProcessHandle.current().pid(), port)
				, StandardCharsets.UTF_8);

		} catch (IOException ex) {
			// 開発の手がかりなので、書けなくても続ける
			log.debug("様子を書けませんでした: " + ex);
		}

	}

}
