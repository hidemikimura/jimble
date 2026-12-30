package io.jimble.gradle.info;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 前に確かめた結果（要件 D-324。中身は D-321 の JSON をそのまま使う）
 */
final class VerificationInfo {

	private final List<Path> watched;

	private final Path reports;

	VerificationInfo (List<Path> watched, Path buildDir) {

		this.watched = watched;
		this.reports = buildDir.resolve("reports/jimble");

	}

	Map<String, Object> describe (boolean runOnCheck) {

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("jimbleCheckRunsOnCheck", runOnCheck);
		result.put("lastRun", report("verification.json", "まだ何も確かめていない"));
		result.put("jimbleCheck", report("jimbleCheck.json", "まだ jimbleCheck を流していない"));

		return result;

	}

	private Map<String, Object> report (String name, String missing) {

		Path file = reports.resolve(name);
		Map<String, Object> report = JsonFiles.read(file);

		if (report == null) {
			return JsonFiles.status("not_run", missing);
		}

		Map<String, Object> result = new LinkedHashMap<>();
		boolean stale = newestSource() > modified(file);
		// 直したあとなら、前の合格はいまの合格ではない
		result.put("status", stale ? "stale" : "current");
		result.put("report", report);

		return result;

	}

	private long newestSource () {

		return watched.stream().filter(Files::exists)
			.mapToLong(VerificationInfo::newest).max().orElse(0);

	}

	private static long newest (Path root) {

		try (Stream<Path> files = Files.walk(root)) {
			// フォルダーも見る（ファイルを消したときに変わる）
			return files.mapToLong(VerificationInfo::modified).max().orElse(0);
		} catch (IOException ex) {
			throw new UncheckedIOException("jimbleInfo: ソースを見られませんでした: " + root, ex);
		}

	}

	private static long modified (Path file) {

		return file.toFile().lastModified();

	}

}
