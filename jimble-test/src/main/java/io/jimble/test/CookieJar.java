package io.jimble.test;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Cookie の入れ物（相手は1つのサーバーだけ）
 *
 * <p>
 * <b>JDK の {@code CookieManager} を使わない。</b>{@code cookie.secure = true}（既定）のとき、
 * {@code Secure} の付いた Cookie を http の相手へ送り返さず、<b>セッションがエラーも無しに効かなくなる</b>。
 * ここでは相手が自分の機械だけなので、{@code Secure} を見ずに送る。
 * </p>
 *
 * <p>見るのは {@code Path} と {@code Max-Age}。{@code Domain} と {@code Expires} は見ない（jimble は消すとき Max-Age=0 を付ける）。</p>
 */
final class CookieJar {

	/** 1つの Cookie の見分け（同じ名前でも Path が違えば別物） */
	private record Key(String name, String path) {}

	/* 名前と Path → 送り返す値（受け取ったままの字面） */
	private final Map<Key, String> values = new LinkedHashMap<>();

	/**
	 * {@code Set-Cookie} を1つ受け取る
	 *
	 * @param setCookie	ヘッダの値
	 */
	synchronized void accept (String setCookie) {

		String[] parts = setCookie.split(";");
		int equal = parts[0].indexOf('=');

		if (equal <= 0) {
			return;
		}

		String path = "/";
		boolean expired = false;

		for (int i = 1; i < parts.length; i++) {

			String[] attribute = parts[i].strip().split("=", 2);
			String value = attribute.length < 2 ? "" : attribute[1].strip();

			switch (attribute[0].toLowerCase(Locale.ROOT)) {
				case "path" -> path = value.startsWith("/") ? value : "/";
				case "max-age" -> expired = value.equals("0") || value.startsWith("-");
				default -> { }
			}

		}

		Key key = new Key(parts[0].substring(0, equal).strip(), path);

		if (expired) {
			values.remove(key);
		} else {
			values.put(key, parts[0].substring(equal + 1).strip());
		}

	}

	/**
	 * そのパスへ送る Cookie
	 *
	 * @param path	パス（クエリを除いたもの）
	 * @return	名前 → 値
	 */
	synchronized Map<String, String> forPath (String path) {

		Map<String, String> result = new LinkedHashMap<>();

		values.entrySet().stream()
			.filter(entry -> matches(entry.getKey().path(), path))
			// 同じ名前なら、長い Path のほうを使う
			.sorted((a, b) -> Integer.compare(b.getKey().path().length(), a.getKey().path().length()))
			.forEach(entry -> result.putIfAbsent(entry.getKey().name(), entry.getValue()));

		return result;

	}

	/**
	 * {@code Cookie} ヘッダの値
	 *
	 * @param path	パス
	 * @return	値。送るものが無ければ空文字
	 */
	String header (String path) {

		return forPath(path).entrySet().stream()
			.map(entry -> entry.getKey() + "=" + entry.getValue())
			.collect(Collectors.joining("; "));

	}

	private static boolean matches (String cookiePath, String path) {

		return cookiePath.equals("/") || path.equals(cookiePath)
			|| path.startsWith(cookiePath.endsWith("/") ? cookiePath : cookiePath + "/");

	}

}
