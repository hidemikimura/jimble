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
 * 生成物の様子（要件 D-324）
 *
 * <p>あるか・いくつあるかだけを見る。<b>DB と合っているかは、ここからは分からない。</b></p>
 */
final class GeneratedInfo {

	private static final String JTE_DIR = "generated/sources/jte/main/java";

	/* codegen は、ソースルートの db パッケージの下に作る */
	private static final String TABLES_DIR = "db";

	private final Path projectDir;

	GeneratedInfo (Path projectDir) {

		this.projectDir = projectDir;

	}

	Map<String, Object> describe (Path buildDir, List<String> plugins, Path tablesDir) {

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("templates", plugins.contains("io.jimble.jte") ? files(buildDir.resolve(JTE_DIR), "build/ の中。コミットしない")
			: JsonFiles.status("not_configured", "io.jimble.jte を当てていない"));
		result.put("tables", tablesDir == null ? JsonFiles.status("not_configured", "io.jimble.db を当てていない")
			: files(tablesDir.resolve(TABLES_DIR), "DB と合っているかは codegenCheck で確かめる"));

		return result;

	}

	private Map<String, Object> files (Path dir, String note) {

		Map<String, Object> result = new LinkedHashMap<>();
		long count = count(dir);
		result.put("status", count == 0 ? "not_generated" : "present");
		result.put("dir", projectDir.relativize(dir).toString().replace('\\', '/'));
		result.put("javaFiles", count);
		result.put("note", note);

		return result;

	}

	private static long count (Path dir) {

		if (!Files.isDirectory(dir)) {
			return 0;
		}

		try (Stream<Path> files = Files.walk(dir)) {
			return files.filter(file -> file.toString().endsWith(".java")).count();
		} catch (IOException ex) {
			throw new UncheckedIOException("jimbleInfo: 生成物を見られませんでした: " + dir, ex);
		}

	}

}
