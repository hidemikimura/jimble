package io.jimble.util.conf;

import io.jimble.util.data.Data;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * 定義から JSON Schema の木を作る（D-320）
 */
final class ConfJsonSchema {

	private ConfJsonSchema () {
	}

	/**
	 * 作る
	 *
	 * @param keys	定義
	 * @return	最上位の {@code object}
	 */
	static Data build (Collection<ConfKey> keys) {

		Data root = object();

		for (ConfKey key : keys) {
			place(root, key);
		}

		return root;

	}

	private static void place (Data root, ConfKey key) {

		Data at = root;
		List<String> segments = key.segments();

		for (String segment : segments.subList(0, segments.size() - 1)) {
			at = child(at, segment);
		}

		String last = segments.getLast();
		Data properties = (Data) at.get("properties");

		properties.put(last, leaf(key, false));
		key.oldNames().forEach(name -> properties.put(name, leaf(key, true)));

	}

	/* 1段降りる（無ければ作る）。名前を書く人が決める段は additionalProperties */
	private static Data child (Data at, String segment) {

		if (ConfKey.ANY_NAME.equals(segment)) {
			if (!(at.get("additionalProperties") instanceof Data)) {
				at.put("additionalProperties", object());
			}
			return (Data) at.get("additionalProperties");
		}

		Data properties = (Data) at.get("properties");
		properties.computeIfAbsent(segment, name -> object());

		return (Data) properties.get(segment);

	}

	private static Data object () {

		return new Data()
			.putData("type", "object")
			.putData("properties", new Data())
			.putData("additionalProperties", false);

	}

	private static Data leaf (ConfKey key, boolean old) {

		Data leaf = new Data()
			.putData("description", key.type().label())
			.putData("x-jimble-type", key.type().name().toLowerCase(Locale.ROOT));

		switch (key.type()) {
			case INTEGER -> leaf.put("type", "integer");
			case BOOLEAN -> leaf.put("type", "boolean");
			case STRING_LIST -> leaf.putData("type", "array").putData("items", new Data().putData("type", "string"));
			case STRING_LIST_OR_TEXT -> leaf.putData("type", List.of("array", "string")).putData("items", new Data().putData("type", "string"));
			case STRING, DURATION, BYTES -> leaf.put("type", "string");
		}

		if (key.defaultText() != null) {
			leaf.put("default", defaultValue(key));
		}
		if (!key.allowed().isEmpty()) {
			leaf.put("enum", key.allowed());
		}
		if (key.secret()) {
			leaf.put("x-jimble-secret", true);
		}
		if (old) {
			leaf.put("deprecated", true);
		}

		return leaf;

	}

	private static Object defaultValue (ConfKey key) {

		return switch (key.type()) {
			case INTEGER -> Long.valueOf(key.defaultText());
			case BOOLEAN -> Boolean.valueOf(key.defaultText());
			case STRING_LIST, STRING_LIST_OR_TEXT -> List.of();
			case STRING, DURATION, BYTES -> key.defaultText();
		};

	}

}
