package io.jimble.gradle.ai.check;

import io.jimble.gradle.ai.JimbleChecker.Finding;
import io.jimble.gradle.ai.JimbleChecker.Level;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 見た結果
 *
 * @param findings		見つけたもの
 * @param unverified	確かめられなかったこと
 * @param declarationErrors	アプリの宣言の間違い
 * @param files			見た Java のファイルの数
 * @param calls			見た呼び出しの数
 */
public record CheckResult(List<Finding> findings, List<Unverified> unverified, List<String> declarationErrors, int files, int calls) implements Serializable {

	/* JSON の形の版。項目を消す・意味を変えるときに上げる（足すだけなら上げない） */
	private static final int JSON_FORMAT = 1;

	/**
	 * コンストラクタ
	 */
	public CheckResult {

		// 直列化して別プロセスから渡すので、ふつうの List に写す
		findings = List.copyOf(findings);
		unverified = List.copyOf(unverified);
		declarationErrors = List.copyOf(declarationErrors);

	}

	/**
	 * 重さごとの数
	 *
	 * @param level	重さ
	 * @return	数
	 */
	public long count (Level level) {

		return findings.stream().filter(finding -> finding.level() == level).count();

	}

	/**
	 * 落とすことにした、確かめられなかったこと（{@code undecidedLevel} が {@code ERROR}）。違反の数には入れない
	 *
	 * @return	見た順
	 */
	public List<Unverified> undecidedErrors () {

		return unverified.stream().filter(it -> it.level() == Level.ERROR).toList();

	}

	/**
	 * 終わり方。<b>確かめられなかった所が残っていれば、合格にしない</b>（要件 D-321）
	 *
	 * @return	終わり方
	 */
	public Outcome outcome () {

		if (!declarationErrors.isEmpty() || count(Level.ERROR) > 0 || !undecidedErrors().isEmpty()) {
			return Outcome.failed;
		}

		return unverified.isEmpty() ? Outcome.passed : Outcome.incomplete;

	}

	/**
	 * 型の分からない呼び出しの数
	 *
	 * @return	数
	 */
	public int unresolvedCalls () {

		return unverified.stream().mapToInt(Unverified::calls).sum();

	}

	/**
	 * 機械で読める形
	 *
	 * @param project	プロジェクトのパス（{@code :app} など）
	 * @param version	使っている jimble の版
	 * @return	JSON
	 */
	public String toJson (String project, String version) {

		List<String> found = new ArrayList<>();
		for (Finding f : findings) {
			found.add("{ \"rule\": %s, \"level\": %s, \"file\": %s, \"line\": %d, \"message\": %s, \"fix\": %s, \"url\": %s }".formatted(
				quote(f.rule()), quote(f.level().name()), quote(f.file()), f.line(), quote(f.message()), quote(f.fix()), quote(f.url())));
		}

		List<String> unknown = new ArrayList<>();
		for (Unverified u : unverified) {
			unknown.add("{ \"rule\": %s, \"file\": %s, \"line\": %d, \"calls\": %d, \"reason\": %s%s }".formatted(
				quote(u.rule()), quote(u.file()), u.line(), u.calls(), quote(u.reason())
				// 重さを上げたものにだけ足す。書いていないアプリの JSON を変えない
				, u.level() == Level.ERROR ? ", \"level\": %s, \"fix\": %s".formatted(quote(u.level().name()), quote(u.fix())) : ""));
		}

		return """
			{
			  "format": %d,
			  "project": %s,
			  "jimble": %s,
			  "result": %s,
			  "notChecked": ["compile", "test", "database"],
			  "summary": { "error": %d, "warn": %d, "files": %d, "calls": %d, "unresolvedCalls": %d },
			  "findings": %s,
			  "unverified": %s,
			  "declarationErrors": %s
			}
			""".formatted(JSON_FORMAT, quote(project), quote(version), quote(outcome().name()), count(Level.ERROR), count(Level.WARN), files, calls, unresolvedCalls()
			, array(found), array(unknown), array(declarationErrors.stream().map(CheckResult::quote).toList()));

	}

	private static String array (List<String> items) {

		return items.isEmpty() ? "[]" : items.stream().collect(Collectors.joining(",\n    ", "[\n    ", "\n  ]"));

	}

	/**
	 * JSON の文字列
	 *
	 * @param text	文字列
	 * @return	引用符つき
	 */
	public static String quote (String text) {

		StringBuilder out = new StringBuilder("\"");

		for (char c : text.toCharArray()) {
			switch (c) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				case '\n' -> out.append("\\n");
				default -> out.append(c < ' ' ? "\\u%04x".formatted((int) c) : String.valueOf(c));
			}
		}

		return out.append('"').toString();

	}

}
