package io.jimble.util.conf;

import io.jimble.util.data.Data;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 設定キーの定義の集まり（D-320）
 *
 * <p>
 * モジュールごとに1つある（{@code WebConfSchema}・{@code DbConfSchema}・{@code MqConfSchema} など）。
 * <b>どれを使うかは {@link ConfCheck#enforce(ConfSchema...)} に自分で渡す。</b>
 * クラスパスを走査して集めることはしない。
 * </p>
 *
 * @since 3.6.0
 */
public final class ConfSchema {

	/** JSON の形の版（形を変えたら上げる） */
	public static final int FORMAT_VERSION = 1;

	/* 入っているモジュール */
	private final Set<String> modules;

	/* キー → 定義 */
	private final Map<String, ConfKey> keys;

	private ConfSchema (Set<String> modules, Map<String, ConfKey> keys) {

		this.modules = Set.copyOf(modules);
		this.keys = keys;

	}

	/**
	 * 作る
	 *
	 * @param module	モジュールの名前（{@code jimble-web} など）
	 * @param keys		定義
	 * @return	集まり
	 * @throws IllegalArgumentException	同じキーが2つあるとき
	 */
	public static ConfSchema of (String module, Collection<ConfKey> keys) {

		return new ConfSchema(Set.of(module), index(keys));

	}

	/**
	 * ほかの集まりを足す
	 *
	 * @param other	足すもの
	 * @return	新しい集まり
	 * @throws IllegalArgumentException	同じキーを別の定義で持っているとき
	 */
	public ConfSchema and (ConfSchema other) {

		Objects.requireNonNull(other, "other");

		Set<String> names = new LinkedHashSet<>(modules);
		names.addAll(other.modules);

		Map<String, ConfKey> merged = new LinkedHashMap<>(keys);

		other.keys.forEach((path, key) -> {
			ConfKey mine = merged.putIfAbsent(path, key);
			if (mine != null && !mine.equals(key)) {
				throw new IllegalArgumentException("設定キー %s の定義が2つあり、中身が違います".formatted(path));
			}
		});

		return new ConfSchema(names, merged);

	}

	private static Map<String, ConfKey> index (Collection<ConfKey> keys) {

		Map<String, ConfKey> result = new LinkedHashMap<>();

		for (ConfKey key : keys) {
			if (result.put(key.path(), key) != null) {
				throw new IllegalArgumentException("設定キー %s が2回定義されています".formatted(key.path()));
			}
		}

		return result;

	}

	/**
	 * 入っているモジュール
	 *
	 * @return	名前
	 */
	public Set<String> modules () {

		return modules;

	}

	/**
	 * 定義の一覧
	 *
	 * @return	定義（登録した順）
	 */
	public List<ConfKey> keys () {

		return List.copyOf(keys.values());

	}

	/**
	 * 機械が読む一覧にする
	 *
	 * <p>値（いまの設定）は入らない。いまの設定の側は {@link ConfReport#effective()}。</p>
	 *
	 * @return	{@code {"format_version": 1, "modules": [...], "keys": [{"key", "type", "default", ...}]}}
	 */
	public Data toData () {

		List<Data> list = new ArrayList<>();

		for (ConfKey key : keys.values()) {

			Data one = new Data()
				.putData("key", key.path())
				.putData("type", key.type().name().toLowerCase(java.util.Locale.ROOT))
				.putData("default", key.defaultText())
				.putData("secret", key.secret());

			if (!key.allowed().isEmpty()) {
				one.putData("allowed", key.allowed());
			}
			if (!key.oldNames().isEmpty()) {
				one.putData("old_names", key.oldNames());
			}

			list.add(one);

		}

		return new Data()
			.putData("format_version", FORMAT_VERSION)
			.putData("modules", modules.stream().sorted().toList())
			.putData("keys", list);

	}

	/**
	 * エディタが読む JSON Schema（2020-12）にする
	 *
	 * <p>
	 * 補完と説明のためのもの。時間と大きさは単位つきの文字列にしてある。
	 * 知らない最上位のキー（アプリのもの）は断らない。
	 * </p>
	 *
	 * @return	JSON Schema
	 */
	public Data toJsonSchema () {

		Data root = ConfJsonSchema.build(keys.values());

		return new Data()
			.putData("$schema", "https://json-schema.org/draft/2020-12/schema")
			.putData("title", "jimble application.conf")
			.putData("x-jimble-format-version", FORMAT_VERSION)
			.putData("type", "object")
			.putData("properties", root.get("properties"));

	}

}
