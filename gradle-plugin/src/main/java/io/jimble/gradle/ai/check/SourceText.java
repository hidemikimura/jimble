package io.jimble.gradle.ai.check;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * 読んだファイル
 *
 * <p>
 * 1つのファイルを何度も読まないよう、構文木・正規表現・抑止の印のどれもこれを見る。改行は LF に揃えてある。
 * </p>
 *
 * @param path	ファイル
 * @param name	プロジェクトからの相対パス（区切りは /）
 * @param raw	中身
 * @param lines	行
 */
public record SourceText(Path path, String name, String raw, List<String> lines) {

	/**
	 * 読む
	 *
	 * @param projectDir	プロジェクト
	 * @param dir			見るディレクトリ（無ければ空）
	 * @param suffix		拡張子
	 * @return	ファイル（パスの順）
	 */
	public static List<SourceText> read (Path projectDir, Path dir, String suffix) {

		if (!Files.isDirectory(dir)) {
			return List.of();
		}

		try (Stream<Path> paths = Files.walk(dir)) {
			List<Path> files = paths.filter(p -> p.toString().endsWith(suffix) && Files.isRegularFile(p)).sorted().toList();
			// 数千ファイルでは、開くのを待つ時間がいちばん長い
			return files.parallelStream().map(p -> of(projectDir, p)).toList();
		} catch (IOException ex) {
			throw new UncheckedIOException("読めませんでした: " + dir, ex);
		}

	}

	private static SourceText of (Path projectDir, Path path) {

		try {
			String raw = Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
			return new SourceText(path, projectDir.relativize(path).toString().replace('\\', '/'), raw, List.of(raw.split("\n", -1)));
		} catch (IOException ex) {
			throw new UncheckedIOException("読めませんでした: " + path, ex);
		}

	}

}
