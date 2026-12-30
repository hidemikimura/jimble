package io.jimble.util.conf;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 設定キー1つの定義（D-320）
 *
 * <p>
 * <b>キー・型・既定値・秘密かどうか・昔の名前を、1か所に書く。</b>
 * 検査（{@link ConfCheck}）・一覧・エディタ向けの JSON は、どれもここから作る。
 * </p>
 *
 * <pre>
 * ConfKey.integer("server.port", "9000")
 * ConfKey.duration("session.timeout", "30m")
 * ConfKey.string("cookie.secret", "").asSecret()
 * ConfKey.string("db.*.driver", null)          // * は書く人が名前を決める段
 * </pre>
 *
 * @param path			キー。書く人が名前を決める段は {@code *}
 * @param type			型
 * @param defaultText	既定値（{@code application.conf} に書くときの形。無い・ほかの設定で決まるなら {@code null}）
 * @param secret		秘密か（診断に値を出さない）
 * @param oldNames		昔の名前（最後の段だけ。読めるが、直すよう知らせる）
 * @param allowed		書ける値（空なら何でもよい。大文字小文字は見ない）
 * @param bareNumber	単位の無い数値も読むか（昔からの互換。直すよう知らせる）
 * @since 3.6.0
 */
public record ConfKey (String path, ConfType type, String defaultText, boolean secret
	, List<String> oldNames, List<String> allowed, boolean bareNumber) {

	/** 書く人が名前を決める段 */
	public static final String ANY_NAME = "*";

	/**
	 * コンストラクタ
	 *
	 * @param path			キー
	 * @param type			型
	 * @param defaultText	既定値
	 * @param secret		秘密か
	 * @param oldNames		昔の名前
	 * @param allowed		書ける値
	 * @param bareNumber	単位の無い数値も読むか
	 */
	public ConfKey {

		if (path == null || path.isBlank()) {
			throw new IllegalArgumentException("設定キーの名前がありません");
		}

		Objects.requireNonNull(type, "type");
		oldNames = List.copyOf(oldNames);
		allowed = List.copyOf(allowed);

	}

	private static ConfKey of (String path, ConfType type, String defaultText) {

		return new ConfKey(path, type, defaultText, false, List.of(), List.of(), false);

	}

	/**
	 * 文字列
	 *
	 * @param path			キー
	 * @param defaultText	既定値
	 * @return	定義
	 */
	public static ConfKey string (String path, String defaultText) {

		return of(path, ConfType.STRING, defaultText);

	}

	/**
	 * 整数
	 *
	 * @param path			キー
	 * @param defaultText	既定値
	 * @return	定義
	 */
	public static ConfKey integer (String path, String defaultText) {

		return of(path, ConfType.INTEGER, defaultText);

	}

	/**
	 * 真偽値
	 *
	 * @param path			キー
	 * @param defaultText	既定値
	 * @return	定義
	 */
	public static ConfKey bool (String path, String defaultText) {

		return of(path, ConfType.BOOLEAN, defaultText);

	}

	/**
	 * 時間
	 *
	 * @param path			キー
	 * @param defaultText	既定値（単位つき）
	 * @return	定義
	 */
	public static ConfKey duration (String path, String defaultText) {

		return of(path, ConfType.DURATION, defaultText);

	}

	/**
	 * 大きさ
	 *
	 * @param path			キー
	 * @param defaultText	既定値（単位つき）
	 * @return	定義
	 */
	public static ConfKey bytes (String path, String defaultText) {

		return of(path, ConfType.BYTES, defaultText);

	}

	/**
	 * 文字列の並び（既定は空）
	 *
	 * @param path	キー
	 * @return	定義
	 */
	public static ConfKey list (String path) {

		return of(path, ConfType.STRING_LIST, "[]");

	}

	/**
	 * 文字列の並び。{@code ,} で区切った文字列でもよい（既定は空）
	 *
	 * @param path	キー
	 * @return	定義
	 */
	public static ConfKey listOrText (String path) {

		return of(path, ConfType.STRING_LIST_OR_TEXT, "[]");

	}

	/**
	 * 秘密の値にする（診断に出さない）
	 *
	 * @return	新しい定義
	 */
	public ConfKey asSecret () {

		return new ConfKey(path, type, defaultText, true, oldNames, allowed, bareNumber);

	}

	/**
	 * 昔の名前を足す
	 *
	 * @param names	昔の名前（最後の段だけ）
	 * @return	新しい定義
	 */
	public ConfKey formerly (String...names) {

		List<String> all = new ArrayList<>(oldNames);
		all.addAll(List.of(names));

		return new ConfKey(path, type, defaultText, secret, all, allowed, bareNumber);

	}

	/**
	 * 書ける値を決める
	 *
	 * @param values	書ける値
	 * @return	新しい定義
	 */
	public ConfKey oneOf (String...values) {

		return new ConfKey(path, type, defaultText, secret, oldNames, List.of(values), bareNumber);

	}

	/**
	 * 単位の無い数値も読む（昔からの互換）
	 *
	 * @return	新しい定義
	 */
	public ConfKey withBareNumber () {

		return new ConfKey(path, type, defaultText, secret, oldNames, allowed, true);

	}

	/**
	 * 別の場所に置き換える（{@code db.*} と {@code db.*.read} のように、同じ組が何か所かに書けるとき）
	 *
	 * @param prefix	頭に付けるもの（{@code .} は要らない）
	 * @return	新しい定義
	 */
	public ConfKey under (String prefix) {

		return new ConfKey(prefix + "." + path, type, defaultText, secret, oldNames, allowed, bareNumber);

	}

	/**
	 * 段に分ける
	 *
	 * @return	段
	 */
	List<String> segments () {

		return List.of(path.split("\\."));

	}

}
