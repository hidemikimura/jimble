package io.jimble.gradle.info;

import groovy.json.JsonException;
import groovy.json.JsonSlurper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JSON のファイルを読む
 */
final class JsonFiles {

	private JsonFiles () {
	}

	/**
	 * 読む
	 *
	 * @param file	ファイル
	 * @return	中身。無い・壊れている（書きかけ）なら null
	 */
	@SuppressWarnings("unchecked")
	static Map<String, Object> read (Path file) {

		if (!Files.isRegularFile(file)) {
			return null;
		}

		try {
			return new JsonSlurper().parseText(Files.readString(file, StandardCharsets.UTF_8)) instanceof Map<?, ?> map
				? (Map<String, Object>) map : null;
		} catch (IOException | JsonException | IllegalArgumentException ex) {
			return null;
		}

	}

	/**
	 * 分からないことを、理由つきで書く
	 *
	 * @param status	様子
	 * @param reason	理由
	 * @return	中身
	 */
	static Map<String, Object> status (String status, String reason) {

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("status", status);
		result.put("reason", reason);

		return result;

	}

}
