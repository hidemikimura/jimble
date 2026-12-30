package io.jimble.gradle.ai.check.app;

import java.io.Serializable;
import java.util.List;
import java.util.regex.Pattern;

/**
 * アプリが宣言した規則（要件 D-312）
 *
 * @param requiredColumns	必須の列
 * @param forbiddenCalls	禁止する呼び出し
 */
public record AppRules(List<RequiredColumn> requiredColumns, List<ForbiddenCall> forbiddenCalls) implements Serializable {

	/** 番号の頭。組み込みの規則（J101 など）と分ける */
	public static final String PREFIX = "app:";

	/** 宣言なし */
	public static final AppRules NONE = new AppRules(List.of(), List.of());

	private static final Pattern NAME = Pattern.compile("[A-Za-z][\\w-]*");

	/**
	 * コンストラクタ
	 */
	public AppRules {

		requiredColumns = List.copyOf(requiredColumns);
		forbiddenCalls = List.copyOf(forbiddenCalls);

	}

	/**
	 * 規則の番号
	 *
	 * @param name	宣言の名前
	 * @return	番号（{@code app:tenant} の形）
	 */
	public static String id (String name) {

		return PREFIX + name;

	}

	/**
	 * 宣言の名前に使えるか（抑止の印に書くので、空白や記号を入れさせない）
	 *
	 * @param name	名前
	 * @return	使えるなら true
	 */
	public static boolean isName (String name) {

		return NAME.matcher(name).matches();

	}

}
