package io.jimble.gradle;

import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.FileCollection;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.jvm.toolchain.JavaToolchainService;
import org.gradle.language.jvm.tasks.ProcessResources;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * jimble の Gradle プラグイン
 *
 * <p>
 * <b>ローカルでは {@code migrate} → {@code codegen} → {@code compileJava} を連鎖させる</b>（要件 F-G-07）。
 * ローカル以外のビルドは {@code compileJava} だけを行う。
 * </p>
 *
 * <pre>
 * plugins {
 *     java
 *     id("io.jimble.db")
 * }
 * </pre>
 *
 * <h2>タスク</h2>
 * <table>
 *   <caption>追加されるタスク</caption>
 *   <tr><th>タスク</th><th>内容</th><th>DB</th></tr>
 *   <tr><td>{@code migrate}</td><td>未適用のマイグレーションを適用する</td><td>書込みあり</td></tr>
 *   <tr><td>{@code migrateCheck}</td><td>マイグレーションが当たっているかを確かめる</td><td>読取りのみ</td></tr>
 *   <tr><td>{@code codegen}</td><td>テーブル定義のコードを生成する（{@code migrate} のあと）</td><td>書込みあり</td></tr>
 *   <tr><td>{@code codegenCheckReadOnly}</td><td>コミットされている生成物が、いまの DB と合うかを確かめる（D-322）</td><td>読取りのみ</td></tr>
 *   <tr><td>{@code migrateAndCodegenCheck}</td><td>{@code migrate} してから、生成物が合うかを確かめる（D-322）</td><td>書込みあり</td></tr>
 *   <tr><td>{@code codegenCheck}</td><td>{@code migrateAndCodegenCheck} と同じ（要件 F-G-14）。3.5 までの名前</td><td>書込みあり</td></tr>
 * </table>
 *
 * <h2>中身は薄い</h2>
 * <p>
 * どのタスクも {@code io.jimble.db.cli.JimbleDbCli} を起動するだけである。
 * <b>ロジックを Gradle 側に置かない。</b>CI や本番デプロイからは CLI を直接叩けばよく
 * （要件 F-G-08）、Gradle でしか動かない処理を作らないため。
 * </p>
 */
public class JimbleDbPlugin implements Plugin<Project> {

	/**
	 * コンストラクタ
	 */
	public JimbleDbPlugin () {

	}

	/** CLI のメインクラス */
	public static final String CLI_MAIN_CLASS = "io.jimble.db.cli.JimbleDbCli";

	/** 拡張ブロック名 */
	public static final String EXTENSION_NAME = "jimble";

	/** タスクグループ */
	public static final String GROUP = "jimble";

	/** タスク名：マイグレーション */
	public static final String TASK_MIGRATE = "migrate";

	/** タスク名：マイグレーションが当たっているかの確認 */
	public static final String TASK_MIGRATE_CHECK = "migrateCheck";

	/** タスク名：コード生成 */
	public static final String TASK_CODEGEN = "codegen";

	/** タスク名：生成物の鮮度確認 */
	public static final String TASK_CODEGEN_CHECK = "codegenCheck";

	/**
	 * タスク名：DB に書かない、生成物の鮮度確認（D-322）
	 *
	 * @since 3.6.0
	 */
	public static final String TASK_CODEGEN_CHECK_READ_ONLY = "codegenCheckReadOnly";

	/**
	 * タスク名：マイグレーションを当ててからの、生成物の鮮度確認（D-322）
	 *
	 * @since 3.6.0
	 */
	public static final String TASK_MIGRATE_AND_CODEGEN_CHECK = "migrateAndCodegenCheck";

	/** タスク名：比較用の生成（{@code migrate} のあと） */
	private static final String TASK_CODEGEN_TO_TEMPORARY = "codegenToTemporary";

	/** タスク名：比較用の生成（DB に書かない） */
	private static final String TASK_CODEGEN_TO_TEMPORARY_READ_ONLY = "codegenToTemporaryReadOnly";

	/** 説明とログに出す、DB への書込みの有無 */
	private static final String DB_WRITE = "DB: 書込みあり";

	/** 説明とログに出す、DB への書込みの有無 */
	private static final String DB_READ_ONLY = "DB: 読取りのみ";

	/** DB へ書き込むタスク */
	private static final Set<String> WRITING_TASKS = Set.of(TASK_MIGRATE, TASK_CODEGEN, TASK_CODEGEN_TO_TEMPORARY);

	/** Gradle プロパティ：自動生成の可否 */
	public static final String PROPERTY_AUTO_GENERATE = "jimble.autoGenerate";

	/** Gradle プロパティ：環境名 */
	public static final String PROPERTY_ENV = "jimble.env";

	/** Gradle プロパティ：migrate・migrateCheck に渡すオプション（例 {@code --data-source shop_a --keep-going}） */
	public static final String PROPERTY_MIGRATE_ARGS = "jimble.migrateArgs";

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void apply (Project project) {

		// AI 向けのタスク（要件 D-187）。どのプラグインからでも1度だけ登録される
		io.jimble.gradle.ai.JimbleAiSupport.register(project);

		project.getPluginManager().apply(JavaPlugin.class);

		JimbleDbExtension extension = project.getExtensions().create(EXTENSION_NAME, JimbleDbExtension.class);
		extension.getSourceRoot().convention(JimbleDbExtension.DEFAULT_SOURCE_ROOT);
		extension.getEnv().convention(env(project));
		extension.getAutoGenerate().convention(project.provider(() -> autoGenerate(project, extension)));

		TaskProvider<JavaExec> migrate = registerMigrate(project, extension);
		registerMigrateCheck(project, extension);
		TaskProvider<JavaExec> codegen = registerCodegen(project, extension, migrate);
		registerCodegenCheck(project, extension, migrate);
		registerCodegenCheckReadOnly(project, extension);
		guardReadOnly(project);

		// ローカルだけ compileJava の前に流す（要件 F-G-07）
		project.getTasks().named(JavaPlugin.COMPILE_JAVA_TASK_NAME).configure(compileJava ->
			compileJava.dependsOn(project.provider(() ->
				extension.getAutoGenerate().get() ? new Object[]{codegen} : new Object[0]
			))
		);

	}

	// region タスク

	/**
	 * {@code migrate} を登録する
	 *
	 * @param project	プロジェクト
	 * @param extension	設定
	 * @return	タスク
	 */
	private TaskProvider<JavaExec> registerMigrate (Project project, JimbleDbExtension extension) {

		return project.getTasks().register(TASK_MIGRATE, JavaExec.class, task -> {
			task.setGroup(GROUP);
			task.setDescription("未適用のマイグレーションを適用する（" + DB_WRITE + "）");
			configureCli(project, extension, task, DB_WRITE);
			task.getArgumentProviders().add(() -> commandWithOptions(project, TASK_MIGRATE));
		});

	}

	/**
	 * {@code migrateCheck} を登録する
	 *
	 * <p>DB には書かない。ずれがあればタスクが失敗する（CLI が 0 以外で終わる）。</p>
	 *
	 * @param project	プロジェクト
	 * @param extension	設定
	 */
	private void registerMigrateCheck (Project project, JimbleDbExtension extension) {

		project.getTasks().register(TASK_MIGRATE_CHECK, JavaExec.class, task -> {
			task.setGroup(GROUP);
			task.setDescription("マイグレーションが当たっているかを確かめる（" + DB_READ_ONLY + "）");
			configureCli(project, extension, task, DB_READ_ONLY);
			task.getArgumentProviders().add(() -> commandWithOptions(project, TASK_MIGRATE_CHECK));
		});

	}

	/**
	 * コマンドと、{@code jimble.migrateArgs} に書いたオプション
	 *
	 * <pre>
	 * ./gradlew migrate -Pjimble.migrateArgs="--migration-dir shop --parallel 4 --keep-going"
	 * </pre>
	 *
	 * @param project	プロジェクト
	 * @param command	CLI のコマンド
	 * @return	引数
	 */
	private static List<String> commandWithOptions (Project project, String command) {

		List<String> args = new ArrayList<>();
		args.add(command);

		Object property = project.findProperty(PROPERTY_MIGRATE_ARGS);
		if (property != null && !property.toString().isBlank()) {
			args.addAll(List.of(property.toString().strip().split("\\s+")));
		}

		return args;

	}

	/**
	 * {@code codegen} を登録する
	 *
	 * @param project	プロジェクト
	 * @param extension	設定
	 * @param migrate	マイグレーションタスク
	 * @return	タスク
	 */
	private TaskProvider<JavaExec> registerCodegen (Project project, JimbleDbExtension extension, TaskProvider<JavaExec> migrate) {

		return project.getTasks().register(TASK_CODEGEN, JavaExec.class, task -> {
			task.setGroup(GROUP);
			task.setDescription("migrate を実行してから、テーブル定義のコードを生成する（" + DB_WRITE + "）");
			// スキーマを最新にしてから生成する
			task.dependsOn(migrate);
			configureCli(project, extension, task, DB_WRITE);
			task.getArgumentProviders().add(() -> List.of(
				"codegen"
				, project.file(extension.getSourceRoot().get()).getAbsolutePath()
			));
		});

	}

	/**
	 * {@code codegenCheck} を登録する
	 *
	 * <p>
	 * 生成物はリポジトリにコミットする決まりなので（要件 F-G-13）、
	 * <b>コミットされているものがスキーマと合っているかを CI で確かめる</b>（要件 F-G-14）。
	 * </p>
	 *
	 * @param project	プロジェクト
	 * @param extension	設定
	 * @param migrate	マイグレーションタスク
	 */
	private void registerCodegenCheck (Project project, JimbleDbExtension extension, TaskProvider<JavaExec> migrate) {

		File temporaryRoot = new File(project.getLayout().getBuildDirectory().get().getAsFile(), "codegen-check");

		TaskProvider<JavaExec> generateToTemporary = project.getTasks().register(TASK_CODEGEN_TO_TEMPORARY, JavaExec.class, task -> {
			task.setGroup(GROUP);
			task.setDescription("migrate を実行してから、生成物の比較用に一時ディレクトリへ生成する（" + DB_WRITE + "）");
			task.dependsOn(migrate);
			configureCli(project, extension, task, DB_WRITE);
			task.doFirst(t -> project.delete(temporaryRoot));
			task.getArgumentProviders().add(() -> List.of("codegen", temporaryRoot.getAbsolutePath()));
		});

		TaskProvider<CodegenCheckTask> check = project.getTasks().register(TASK_CODEGEN_CHECK, CodegenCheckTask.class, task -> {
			task.setDescription("DBへ書き込む（migrateを実行）。そのあと、コミットされている生成物がスキーマと一致するかを確かめる（"
				+ DB_WRITE + "。書かないなら " + TASK_CODEGEN_CHECK_READ_ONLY + "）");
			configureCheck(project, extension, task, generateToTemporary, temporaryRoot);
		});

		project.getTasks().register(TASK_MIGRATE_AND_CODEGEN_CHECK, task -> {
			task.setGroup(GROUP);
			task.setDescription("migrate を実行してから、コミットされている生成物がスキーマと一致するかを確かめる（" + DB_WRITE + "）");
			task.dependsOn(check);
		});

	}

	/**
	 * {@code codegenCheckReadOnly} を登録する（D-322）
	 *
	 * <p>
	 * <b>{@code migrate} に依存しないだけでは足りない。</b>つなぐだけで、データベースと管理の表が作られていた。
	 * CLI の {@code codegenReadOnly} は、作らずに、接続も読取り専用にする。
	 * </p>
	 *
	 * @param project	プロジェクト
	 * @param extension	設定
	 */
	private void registerCodegenCheckReadOnly (Project project, JimbleDbExtension extension) {

		File temporaryRoot = new File(project.getLayout().getBuildDirectory().get().getAsFile(), "codegen-check-readonly");

		TaskProvider<JavaExec> generate = project.getTasks().register(TASK_CODEGEN_TO_TEMPORARY_READ_ONLY, JavaExec.class, task -> {
			task.setGroup(GROUP);
			task.setDescription("いまの DB から、生成物の比較用に一時ディレクトリへ生成する（" + DB_READ_ONLY + "）");
			configureCli(project, extension, task, DB_READ_ONLY);
			task.doFirst(t -> project.delete(temporaryRoot));
			task.getArgumentProviders().add(() -> List.of("codegenReadOnly", temporaryRoot.getAbsolutePath()));
		});

		project.getTasks().register(TASK_CODEGEN_CHECK_READ_ONLY, CodegenCheckTask.class, task -> {
			task.setDescription("コミットされている生成物が、いまの DB のスキーマと一致するかを確かめる。migrate はしない（" + DB_READ_ONLY + "）");
			task.getHint().set("migrate はしていません。いまの DB と比べた結果です。"
				+ "上に未適用の警告が出ていれば、migrate で当ててから確かめてください（" + TASK_MIGRATE_AND_CODEGEN_CHECK + " なら続けて行います）。");
			configureCheck(project, extension, task, generate, temporaryRoot);
		});

	}

	/**
	 * 突き合わせるタスクの、共通の設定
	 *
	 * @param project		プロジェクト
	 * @param extension		設定
	 * @param task			タスク
	 * @param generate		一時ディレクトリへ生成するタスク
	 * @param temporaryRoot	一時ディレクトリ
	 */
	private void configureCheck (Project project, JimbleDbExtension extension, CodegenCheckTask task, TaskProvider<JavaExec> generate, File temporaryRoot) {

		task.setGroup(GROUP);
		task.dependsOn(generate);
		task.getGenerated().set(temporaryRoot);
		task.getCommitted().set(project.getLayout().dir(
			project.provider(() -> project.file(extension.getSourceRoot().get()))
		));

	}

	/**
	 * 読取りだけの確認と、DB へ書き込むタスクが一緒に走るなら言う（D-322）
	 *
	 * <p>
	 * 複数モジュールのアプリでは、依存するモジュールの {@code compileJava} が {@code codegen} → {@code migrate} を連れてくる
	 * （ローカルの既定）。<b>{@code codegenCheckReadOnly} は、そのときは始める前に失敗する。</b>黙って書かれるのを防ぐため。
	 * {@code migrateCheck} は {@code migrate} と並べて使われてきたので、警告だけにする。
	 * </p>
	 *
	 * @param project	プロジェクト
	 */
	private static void guardReadOnly (Project project) {

		project.getGradle().getTaskGraph().whenReady(graph -> {

			boolean check = graph.hasTask(path(project, TASK_CODEGEN_TO_TEMPORARY_READ_ONLY));

			if (!check && !graph.hasTask(path(project, TASK_MIGRATE_CHECK))) {
				return;
			}

			String writing = graph.getAllTasks().stream()
				.filter(JimbleDbPlugin::writesDatabase)
				.map(Task::getPath)
				.collect(Collectors.joining(", "));

			if (writing.isEmpty()) {
				return;
			}

			String message = "DB を読むだけのタスクと一緒に、DB へ書き込むタスクが走ります: " + writing
				+ "。ほかのモジュールの compileJava が連れてきたなら -P" + PROPERTY_AUTO_GENERATE + "=false を付けてください";

			if (check) {
				throw new GradleException(message + "。当ててから確かめるなら " + TASK_MIGRATE_AND_CODEGEN_CHECK + " を使ってください");
			}

			project.getLogger().warn(message);

		});

	}

	/**
	 * DB へ書き込む、このプラグインのタスクか
	 *
	 * @param task	タスク
	 * @return	書き込む場合 = true
	 */
	private static boolean writesDatabase (Task task) {

		return task instanceof JavaExec exec
			&& WRITING_TASKS.contains(task.getName())
			&& CLI_MAIN_CLASS.equals(exec.getMainClass().getOrNull());

	}

	/**
	 * タスクのパス
	 *
	 * @param project	プロジェクト
	 * @param name		タスク名
	 * @return	パス
	 */
	private static String path (Project project, String name) {

		return project.absoluteProjectPath(name);

	}

	// endregion

	// region 共通設定

	/**
	 * CLI を起動する設定を入れる
	 *
	 * <p>
	 * クラスパスは<b>依存関係とリソースだけ</b>で、このプロジェクトのクラスは含めない。
	 * 含めると {@code compileJava} が要り、{@code compileJava → codegen → compileJava} で循環する。
	 * マイグレーション SQL と設定ファイルはリソース側にあるので、これで足りる。
	 * </p>
	 *
	 * @param project	プロジェクト
	 * @param extension	設定
	 * @param task		タスク
	 * @param access	DB への書込みの有無（実行するときのログに出す）
	 */
	private void configureCli (Project project, JimbleDbExtension extension, JavaExec task, String access) {

		task.getMainClass().set(CLI_MAIN_CLASS);
		task.setClasspath(toolClasspath(project));

		/*
		 * プロジェクトの toolchain で起動する。
		 * 既定では Gradle デーモンの Java が使われるが、デーモンはビルドする側の環境で決まるため、
		 * アプリより古い Java だと UnsupportedClassVersionError になる。
		 */
		JavaToolchainService toolchains = project.getExtensions().getByType(JavaToolchainService.class);
		JavaPluginExtension javaExtension = project.getExtensions().getByType(JavaPluginExtension.class);
		task.getJavaLauncher().set(toolchains.launcherFor(javaExtension.getToolchain()));
		task.systemProperty("stdout.encoding", "UTF-8");
		task.systemProperty("stderr.encoding", "UTF-8");
		task.getJvmArgumentProviders().add(() -> List.of("-Denv=" + extension.getEnv().get()));

		// 常に実行する。DB の状態は Gradle からは見えない
		task.getOutputs().upToDateWhen(t -> false);

		task.doFirst(t -> t.getLogger().lifecycle("{}: {}（env={}）", t.getName(), access, extension.getEnv().get()));

	}

	/**
	 * CLI のクラスパス
	 *
	 * @param project	プロジェクト
	 * @return	クラスパス
	 */
	private FileCollection toolClasspath (Project project) {

		SourceSet main = project.getExtensions()
			.getByType(SourceSetContainer.class)
			.getByName(SourceSet.MAIN_SOURCE_SET_NAME);

		// processResources は compileJava に依存しないので循環しない
		TaskProvider<ProcessResources> processResources =
			project.getTasks().named(main.getProcessResourcesTaskName(), ProcessResources.class);

		return project.files(processResources)
			.plus(project.getConfigurations().getByName(main.getRuntimeClasspathConfigurationName()));

	}

	/**
	 * 自動生成するかを決める
	 *
	 * <p>
	 * Gradle プロパティ {@code jimble.autoGenerate} が指定されていればそれに従う
	 * （環境判定に依存しない指定。要件 F-G-17）。無ければローカルのときだけ。
	 * </p>
	 *
	 * @param project	プロジェクト
	 * @param extension	設定
	 * @return	自動生成する場合 = true
	 */
	private boolean autoGenerate (Project project, JimbleDbExtension extension) {

		Object property = project.findProperty(PROPERTY_AUTO_GENERATE);
		if (property != null && !property.toString().isEmpty()) {
			return Boolean.parseBoolean(property.toString());
		}

		return JimbleDbExtension.DEFAULT_ENV.equals(extension.getEnv().get());

	}

	/**
	 * 環境名を決める
	 *
	 * <p>
	 * Gradle プロパティ {@code jimble.env} → 環境変数 {@code ENV} → {@code local} の順に見る。
	 * </p>
	 *
	 * @param project	プロジェクト
	 * @return	環境名
	 */
	private String env (Project project) {

		Object property = project.findProperty(PROPERTY_ENV);
		if (property != null && !property.toString().isEmpty()) {
			return property.toString();
		}

		String environment = System.getenv("ENV");
		if (environment != null && !environment.isEmpty()) {
			return environment;
		}

		return JimbleDbExtension.DEFAULT_ENV;

	}

	// endregion

}
