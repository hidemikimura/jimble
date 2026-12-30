package io.jimble.gradle.ai.check;

import java.io.Serializable;

/**
 * 確かめられなかったこと（要件 D-309）
 *
 * <p>
 * 型が分からない所は名前だけで見ているので、見落としも誤検知もありうる。<b>黙って「0 件」にしない</b>ために必ず出す。
 * </p>
 *
 * @param rule		どの規則で分からなかったか（アプリの宣言した規則だけ）。それ以外は空文字
 * @param file		ファイル（根からの相対パス）。ファイルに依らないものは空文字
 * @param line		行（1 始まり）。型の分からない呼び出しは、最初の1つの行
 * @param calls		型の分からない呼び出しの数。それ以外は 0
 * @param reason	理由
 */
public record Unverified(String rule, String file, int line, int calls, String reason) implements Serializable {

	/**
	 * 規則に依らないもの
	 *
	 * @param file		ファイル
	 * @param line		行
	 * @param calls		型の分からない呼び出しの数
	 * @param reason	理由
	 */
	public Unverified (String file, int line, int calls, String reason) {

		this("", file, line, calls, reason);

	}

	/**
	 * 1件ぶんの文
	 *
	 * @return	文
	 */
	public String format () {

		return file.isEmpty() ? reason : "%s:%d  %s".formatted(file, line, reason);

	}

}
