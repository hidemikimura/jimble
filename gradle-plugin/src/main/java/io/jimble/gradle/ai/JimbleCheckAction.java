package io.jimble.gradle.ai;

import io.jimble.gradle.ai.check.CheckInput;
import io.jimble.gradle.ai.check.CheckResult;
import io.jimble.gradle.ai.check.app.AppRules;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.workers.WorkAction;
import org.gradle.workers.WorkParameters;

import java.io.File;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 別プロセスの中で見る（要件 D-309）
 *
 * <p>
 * <b>アプリの toolchain の JDK で動く。</b>Gradle のデーモンの JDK はビルドする人の環境で決まり、
 * アプリのソース（Java 25）を読めないことがあるため。結果はファイルで返す。
 * </p>
 */
public abstract class JimbleCheckAction implements WorkAction<JimbleCheckAction.Parameters> {

	/**
	 * コンストラクタ
	 */
	public JimbleCheckAction () {

	}

	/** 渡すもの */
	public interface Parameters extends WorkParameters {

		/**
		 * プロジェクトの根
		 *
		 * @return	根
		 */
		DirectoryProperty getRootDir ();

		/**
		 * プロジェクト
		 *
		 * @return	プロジェクト
		 */
		DirectoryProperty getProjectDir ();

		/**
		 * 使っている jimble の版
		 *
		 * @return	版
		 */
		Property<String> getVersion ();

		/**
		 * 外部の jar
		 *
		 * @return	クラスパス
		 */
		ConfigurableFileCollection getClasspath ();

		/**
		 * 隣のモジュールと生成コードのソース
		 *
		 * @return	置き場
		 */
		ConfigurableFileCollection getSourcepath ();

		/**
		 * プレビュー機能を使うか
		 *
		 * @return	使うなら true
		 */
		Property<Boolean> getPreview ();

		/**
		 * アプリが宣言した規則
		 *
		 * @return	規則
		 */
		Property<AppRules> getRules ();

		/**
		 * 結果を書くファイル
		 *
		 * @return	ファイル
		 */
		RegularFileProperty getResult ();

	}

	@Override
	public void execute () {

		Parameters parameters = getParameters();

		CheckResult result = JimbleChecker.run(new CheckInput(
			parameters.getRootDir().get().getAsFile().toPath()
			, parameters.getProjectDir().get().getAsFile().toPath()
			, parameters.getVersion().get()
			, paths(parameters.getClasspath())
			, paths(parameters.getSourcepath())
			, parameters.getPreview().get()
			, parameters.getRules().get()));

		write(parameters.getResult().get().getAsFile().toPath(), result);

	}

	private static List<Path> paths (FileCollection files) {

		return files.getFiles().stream().map(File::toPath).toList();

	}

	private static void write (Path file, CheckResult result) {

		try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(file))) {
			out.writeObject(result);
		} catch (IOException ex) {
			throw new UncheckedIOException("結果を書けませんでした: " + file, ex);
		}

	}

	/**
	 * 別プロセスが書いた結果を読む
	 *
	 * @param file	ファイル
	 * @return	結果
	 */
	static CheckResult read (Path file) {

		try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(file))) {
			return (CheckResult) in.readObject();
		} catch (IOException ex) {
			throw new UncheckedIOException("結果を読めませんでした: " + file, ex);
		} catch (ClassNotFoundException ex) {
			throw new IllegalStateException("結果の形が違います: " + file, ex);
		}

	}

}
