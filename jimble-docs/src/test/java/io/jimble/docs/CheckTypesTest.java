package io.jimble.docs;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * jimbleCheck が照らす型が、本体に実在する（要件 D-309）
 *
 * <p>
 * プラグインは別のビルドで、本体の型を参照できない（名前の文字列で持つ）。
 * 本体で型を動かすと、<b>規則が何も見つけなくなるだけで、ほかのテストは落ちない</b>ので、ここで確かめる。
 * </p>
 */
class CheckTypesTest {

	private static final Pattern TYPE = Pattern.compile("\"(io\\.jimble\\.[\\w.]+)\"");

	@Test
	@DisplayName("D-309 Jimble.java に並べた型のソースが、どれもどこかのモジュールにある")
	void typesExist () throws IOException {

		Path root = DocsLinkTest.projectRoot();
		String names = Files.readString(root.resolve("gradle-plugin/src/main/java/io/jimble/gradle/ai/check/Jimble.java"), StandardCharsets.UTF_8);
		List<String> types = TYPE.matcher(names).results().map(it -> it.group(1)).toList();

		List<Path> modules;
		try (Stream<Path> dirs = Files.list(root)) {
			modules = dirs.filter(dir -> dir.getFileName().toString().startsWith("jimble-")).toList();
		}

		List<String> missing = types.stream()
			.filter(type -> modules.stream().noneMatch(module -> Files.exists(module.resolve("src/main/java/" + type.replace('.', '/') + ".java"))))
			.toList();

		assertTrue(types.size() >= 10, "型が少なすぎる（探し方が壊れている）: " + types);
		assertEquals(List.of(), missing, "本体に無い型を照らしている");

	}

}
