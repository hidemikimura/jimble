package io.jimble.gradle.ai.check;

import io.jimble.gradle.ai.JimbleChecker.Level;

import java.io.Serializable;

/**
 * 確かめられなかったこと（要件 D-309）
 *
 * <p>
 * 型が分からない所は名前だけで見ているので、見落としも誤検知もありうる。<b>黙って「0 件」にしない</b>ために必ず出す。
 * </p>
 *
 * @param rule		どの規則で分からなかったか（アプリの宣言した規則だけ）。それ以外は空文字
 * @param level		重さ。{@code ERROR} なら落とす（{@code requiredColumn} の {@code undecidedLevel}）
 * @param file		ファイル（根からの相対パス）。ファイルに依らないものは空文字
 * @param line		行（1 始まり）。型の分からない呼び出しは、最初の1つの行
 * @param calls		型の分からない呼び出しの数。それ以外は 0
 * @param reason	理由
 * @param fix		直し方（分からなければ空文字）
 */
public record Unverified(String rule, Level level, String file, int line, int calls, String reason, String fix) implements Serializable {

	/**
	 * 規則に依らないもの
	 *
	 * @param file		ファイル
	 * @param line		行
	 * @param calls		型の分からない呼び出しの数
	 * @param reason	理由
	 */
	public Unverified (String file, int line, int calls, String reason) {

		this("", Level.WARN, file, line, calls, reason, "");

	}

	/**
	 * 1件ぶんの文
	 *
	 * @return	文
	 */
	public String format () {

		String text = file.isEmpty() ? reason : "%s:%d  %s".formatted(file, line, reason);

		return level == Level.ERROR ? "[%s 確かめられない ERROR] %s%n    直し方: %s".formatted(rule, text, fix) : text;

	}

}
