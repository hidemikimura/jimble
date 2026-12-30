package io.jimble.gradle.ai.check;

import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Finding;
import io.jimble.gradle.ai.JimbleChecker.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 報告の口（抑止の印があるものは落とす）
 */
public final class Report {

	private final List<Finding> findings = new ArrayList<>();

	private final List<Unverified> unverified = new ArrayList<>();

	/**
	 * コンストラクタ
	 */
	public Report () {

	}

	/**
	 * 足す
	 *
	 * @param rule		規則
	 * @param level		重さ
	 * @param source	ファイル
	 * @param line		行（1 始まり）
	 * @param message	何が起きるか
	 * @param fix		直し方
	 * @param url		引き先
	 */
	public void add (String rule, Level level, SourceText source, int line, String message, String fix, String url) {

		if (!ignored(source.lines(), line, rule)) {
			findings.add(new Finding(rule, level, source.name(), line, message, fix, url));
		}

	}

	/**
	 * 確かめられなかったことを足す（抑止の印があれば足さない）
	 *
	 * @param rule		規則
	 * @param source	ファイル
	 * @param line		行（1 始まり）
	 * @param reason	理由
	 */
	public void unverified (String rule, SourceText source, int line, String reason) {

		unverified(rule, Level.WARN, source, line, reason, "");

	}

	/**
	 * 確かめられなかったことを、重さと直し方をつけて足す（抑止の印があれば足さない）
	 *
	 * @param rule		規則
	 * @param level		重さ
	 * @param source	ファイル
	 * @param line		行（1 始まり）
	 * @param reason	理由
	 * @param fix		直し方
	 */
	public void unverified (String rule, Level level, SourceText source, int line, String reason, String fix) {

		if (!ignored(source.lines(), line, rule)) {
			unverified.add(new Unverified(rule, level, source.name(), line, 0, reason, fix));
		}

	}

	/**
	 * 確かめられなかったこと
	 *
	 * @return	見た順
	 */
	public List<Unverified> unverified () {

		return List.copyOf(unverified);

	}

	/**
	 * ファイルに依らないものを足す
	 *
	 * @param finding	見つけたもの
	 */
	public void add (Finding finding) {

		findings.add(finding);

	}

	/**
	 * 別の口で見つけたものを足す
	 *
	 * @param other	別の口
	 */
	public void addAll (Report other) {

		findings.addAll(other.findings);

	}

	/**
	 * 見つけたもの
	 *
	 * @return	見つけた順
	 */
	public List<Finding> findings () {

		return List.copyOf(findings);

	}

	/* 抑止の印があるか（その行か、前の行） */
	private static boolean ignored (List<String> lines, int line, String rule) {

		// 名前の全体で比べる（app:tenant の印が app:tenant2 に効かないように）
		Pattern name = Pattern.compile("(?<![\\w:-])" + Pattern.quote(rule) + "(?![\\w-])");

		for (int i = Math.max(0, line - 2); i <= line - 1 && i < lines.size(); i++) {
			int at = lines.get(i).indexOf(JimbleChecker.IGNORE);
			if (at >= 0 && name.matcher(lines.get(i).substring(at + JimbleChecker.IGNORE.length())).find()) {
				return true;
			}
		}

		return false;

	}

}
