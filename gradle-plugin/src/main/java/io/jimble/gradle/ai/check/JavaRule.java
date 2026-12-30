package io.jimble.gradle.ai.check;

import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker.Level;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Java を構文木と型で見る規則（要件 D-309）。<b>1つの規則を1つのクラスにする</b>
 *
 * <p>
 * ファイルで閉じる規則は {@link #checkFile}、ファイルをまたぐ規則は {@link #checkProject} を上書きする。
 * 構文木・型・位置は {@link JavaFile} から取り、見つけたものは {@link Report} へ渡す。
 * 型が分からないときは {@link JavaTypes} が名前で判断するので、規則の中で分けて書かなくてよい。
 * </p>
 */
public abstract class JavaRule {

	/* src/test/・src/integrationTest/ など */
	private static final Pattern TEST_SOURCE = Pattern.compile("(?i)src/\\w*test\\w*/");

	private final String id;

	private final Level level;

	private final String url;

	/**
	 * コンストラクタ
	 *
	 * @param id	規則の番号
	 * @param level	重さ
	 * @param url	引き先
	 */
	protected JavaRule (String id, Level level, String url) {

		this.id = id;
		this.level = level;
		this.url = url;

	}

	/**
	 * 1ファイルを見る
	 *
	 * @param file		ファイル
	 * @param report	報告の口
	 */
	public void checkFile (JavaFile file, Report report) {
	}

	/**
	 * プロジェクトをまたいで見る
	 *
	 * @param files		Java のファイル
	 * @param conf		設定
	 * @param report	報告の口
	 */
	public void checkProject (List<JavaFile> files, List<SourceText> conf, Report report) {
	}

	/**
	 * テストのソースか（件数の少なさ・わざと巻き戻す後始末など、本番なら困る書き方が正しいことがある）
	 *
	 * @param file	ファイル
	 * @return	そうなら true
	 */
	protected static boolean isTest (JavaFile file) {

		return TEST_SOURCE.matcher(file.source().name()).lookingAt();

	}

	/**
	 * 番号
	 *
	 * @return	番号
	 */
	public final String id () {

		return id;

	}

	/**
	 * 重さ
	 *
	 * @return	重さ
	 */
	protected final Level level () {

		return level;

	}

	/**
	 * 引き先
	 *
	 * @return	URL
	 */
	protected final String url () {

		return url;

	}

	/**
	 * 式の始まりの行で報告する
	 *
	 * @param report	報告の口
	 * @param file		ファイル
	 * @param at		場所
	 * @param message	何が起きるか
	 * @param fix		直し方
	 */
	protected final void report (Report report, JavaFile file, TreePath at, String message, String fix) {

		report.add(id, level, file.source(), file.line(at), message, fix, url);

	}

	/**
	 * メソッドの名前の行で報告する（長くつないだ呼び出しは、始まりの行と離れる）
	 *
	 * @param report	報告の口
	 * @param file		ファイル
	 * @param call		呼び出し
	 * @param message	何が起きるか
	 * @param fix		直し方
	 */
	protected final void reportName (Report report, JavaFile file, TreePath call, String message, String fix) {

		report.add(id, level, file.source(), file.nameLine(call), message, fix, url);

	}

}
