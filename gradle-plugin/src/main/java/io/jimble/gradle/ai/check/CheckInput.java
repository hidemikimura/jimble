package io.jimble.gradle.ai.check;

import io.jimble.gradle.ai.check.app.AppRules;

import java.nio.file.Path;
import java.util.List;

/**
 * 見るもの
 *
 * @param rootDir		プロジェクトの根（{@code .claude/} がある所）
 * @param projectDir	プロジェクト（{@code src/} と {@code conf/} がある所）
 * @param version		使っている jimble の版（プラグインの版）
 * @param classpath		型を得るためのクラスパス（外部の jar）
 * @param sourcepath	型を得るためのソースの置き場（隣のモジュールと生成コード。<b>指摘は出さない</b>）
 * @param preview		プレビュー機能を有効にして読むか
 * @param rules			アプリが宣言した規則
 */
public record CheckInput(Path rootDir, Path projectDir, String version, List<Path> classpath, List<Path> sourcepath, boolean preview, AppRules rules) {

	/**
	 * コンストラクタ
	 */
	public CheckInput {

		classpath = List.copyOf(classpath);
		sourcepath = List.copyOf(sourcepath);

	}

	/**
	 * アプリの宣言なし
	 *
	 * @param rootDir		プロジェクトの根
	 * @param projectDir	プロジェクト
	 * @param version		使っている jimble の版
	 * @param classpath		クラスパス
	 * @param sourcepath	ソースの置き場
	 * @param preview		プレビュー機能を有効にして読むか
	 */
	public CheckInput (Path rootDir, Path projectDir, String version, List<Path> classpath, List<Path> sourcepath, boolean preview) {

		this(rootDir, projectDir, version, classpath, sourcepath, preview, AppRules.NONE);

	}

}
