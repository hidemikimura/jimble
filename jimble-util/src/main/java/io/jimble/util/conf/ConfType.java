package io.jimble.util.conf;

/**
 * 設定値の型（D-320）
 *
 * @since 3.6.0
 */
public enum ConfType {

	/** 文字列 */
	STRING("文字列"),

	/** 整数 */
	INTEGER("整数"),

	/** 真偽値 */
	BOOLEAN("true か false"),

	/** 時間（単位つき。{@code 30m} / {@code 200ms}） */
	DURATION("時間（単位つき。例: 30m / 90s / 200ms）"),

	/** 大きさ（単位つき。{@code 10MiB}） */
	BYTES("大きさ（単位つき。例: 10MiB / 512KiB）"),

	/** 文字列の並び */
	STRING_LIST("文字列の並び（例: [\"a\", \"b\"]）"),

	/** 文字列の並び。{@code ,} で区切った1つの文字列でもよい（環境変数から渡すもの） */
	STRING_LIST_OR_TEXT("文字列の並び、または , で区切った文字列");

	/* 書き方の説明 */
	private final String label;

	ConfType (String label) {

		this.label = label;

	}

	/**
	 * 書き方の説明
	 *
	 * @return	説明
	 */
	public String label () {

		return label;

	}

}
