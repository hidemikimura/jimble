package io.jimble.gradle;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.tasks.JavaExec;
import org.gradle.testfixtures.ProjectBuilder;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link JimbleDbPlugin} のテスト
 *
 * <p>
 * タスクの配線を確かめる。実際に DB へ繋ぐところは
 * {@code jimble-db} の結合テストと {@code examples/blog} で見ている。
 * </p>
 */
class JimbleDbPluginTest {

	// region タスクの登録

	@Test
	@DisplayName("タスクが登録される")
	void registersTasks () {

		Project project = project();

		assertNotNull(project.getTasks().findByName(JimbleDbPlugin.TASK_MIGRATE));
		assertNotNull(project.getTasks().findByName(JimbleDbPlugin.TASK_CODEGEN));
		assertNotNull(project.getTasks().findByName(JimbleDbPlugin.TASK_CODEGEN_CHECK));
		assertNotNull(project.getTasks().findByName(JimbleDbPlugin.TASK_MIGRATE_CHECK));

	}

	@Test
	@DisplayName("jimble.migrateArgs を書かなければ、migrate はこれまでどおりコマンドだけを渡す")
	void migrateWithoutOptions () {

		Project project = project();

		assertEquals(List.of("migrate"), arguments(project, JimbleDbPlugin.TASK_MIGRATE));
		assertEquals(List.of("migrateCheck"), arguments(project, JimbleDbPlugin.TASK_MIGRATE_CHECK));

	}

	@Test
	@DisplayName("jimble.migrateArgs に書いたオプションを、migrate と migrateCheck のコマンドの後ろに渡す")
	void migrateWithOptions () {

		Project project = project();
		project.getExtensions().getExtraProperties().set(JimbleDbPlugin.PROPERTY_MIGRATE_ARGS, "  --migration-dir shop   --parallel 4 ");

		assertEquals(List.of("migrate", "--migration-dir", "shop", "--parallel", "4"), arguments(project, JimbleDbPlugin.TASK_MIGRATE));
		assertEquals(List.of("migrateCheck", "--migration-dir", "shop", "--parallel", "4"), arguments(project, JimbleDbPlugin.TASK_MIGRATE_CHECK));

	}

	/**
	 * タスクが CLI に渡す引数
	 *
	 * @param project	プロジェクト
	 * @param name		タスク名
	 * @return	引数
	 */
	private static List<String> arguments (Project project, String name) {

		JavaExec task = (JavaExec) project.getTasks().getByName(name);

		List<String> args = new ArrayList<>(task.getArgs());
		task.getArgumentProviders().forEach(provider -> provider.asArguments().forEach(args::add));

		return args;

	}

	@Test
	@DisplayName("java プラグインが無くても適用できる（自分で入れる）")
	void appliesJavaPlugin () {

		Project project = ProjectBuilder.builder().build();
		project.getPluginManager().apply(JimbleDbPlugin.class);

		assertTrue(project.getPlugins().hasPlugin(JavaPlugin.class));

	}

	// endregion

	// region 連鎖

	@Test
	@DisplayName("codegen は migrate のあとに走る")
	void codegenDependsOnMigrate () {

		Project project = project();

		assertTrue(
			dependencyNames(project.getTasks().getByName(JimbleDbPlugin.TASK_CODEGEN))
				.contains(JimbleDbPlugin.TASK_MIGRATE)
		);

	}

	@Test
	@DisplayName("ローカルなら compileJava の前に codegen が走る（F-G-07）")
	void compileJavaDependsOnCodegenOnLocal () {

		Project project = project();
		extension(project).getEnv().set("local");

		assertTrue(compileJavaDependsOnCodegen(project));

	}

	@Test
	@DisplayName("ローカル以外なら compileJava だけを行う（F-G-07）")
	void compileJavaStandsAloneOnOtherEnv () {

		Project project = project();
		extension(project).getEnv().set("production");

		assertFalse(compileJavaDependsOnCodegen(project));

	}

	@Test
	@DisplayName("autoGenerate を直接指定すれば環境判定より優先される（F-G-17）")
	void autoGenerateOverridesEnv () {

		Project project = project();
		extension(project).getEnv().set("production");
		extension(project).getAutoGenerate().set(true);

		assertTrue(compileJavaDependsOnCodegen(project));

	}

	// endregion

	// region DB への書込み（D-322）

	@Test
	@DisplayName("codegenCheckReadOnly は、migrate も codegen も連れてこず、読取り専用のコマンドで別の一時ディレクトリへ作る")
	void codegenCheckReadOnlyDoesNotMigrate () {

		Project project = project();

		Set<String> tasks = allDependencyNames(project.getTasks().getByName(JimbleDbPlugin.TASK_CODEGEN_CHECK_READ_ONLY));

		assertTrue(tasks.contains("codegenToTemporaryReadOnly"), tasks.toString());
		for (String writing : List.of(JimbleDbPlugin.TASK_MIGRATE, JimbleDbPlugin.TASK_CODEGEN, "codegenToTemporary")) {
			assertFalse(tasks.contains(writing), writing + " を連れてきている");
		}

		File output = new File(project.getLayout().getBuildDirectory().get().getAsFile(), "codegen-check-readonly");
		assertEquals(List.of("codegenReadOnly", output.getAbsolutePath()), arguments(project, "codegenToTemporaryReadOnly"));

	}

	@Test
	@DisplayName("migrateAndCodegenCheck と、3.5 までの codegenCheck は、migrate してから確かめる")
	void migrateAndCodegenCheck () {

		Project project = project();

		for (String name : List.of(JimbleDbPlugin.TASK_MIGRATE_AND_CODEGEN_CHECK, JimbleDbPlugin.TASK_CODEGEN_CHECK)) {
			Set<String> tasks = allDependencyNames(project.getTasks().getByName(name));
			assertTrue(tasks.containsAll(List.of(JimbleDbPlugin.TASK_MIGRATE, "codegenToTemporary")), name + ": " + tasks);
		}

	}

	@Test
	@DisplayName("どの DB のタスクも、DB へ書き込むかを説明に書く")
	void descriptionsSayWhetherDatabaseIsWritten () {

		Project project = project();

		Map<String, String> expected = Map.of(
			JimbleDbPlugin.TASK_MIGRATE, "DB: 書込みあり"
			, JimbleDbPlugin.TASK_CODEGEN, "DB: 書込みあり"
			, "codegenToTemporary", "DB: 書込みあり"
			, JimbleDbPlugin.TASK_CODEGEN_CHECK, "DB: 書込みあり"
			, JimbleDbPlugin.TASK_MIGRATE_AND_CODEGEN_CHECK, "DB: 書込みあり"
			, JimbleDbPlugin.TASK_MIGRATE_CHECK, "DB: 読取りのみ"
			, "codegenToTemporaryReadOnly", "DB: 読取りのみ"
			, JimbleDbPlugin.TASK_CODEGEN_CHECK_READ_ONLY, "DB: 読取りのみ"
		);

		expected.forEach((name, access) -> {
			String description = project.getTasks().getByName(name).getDescription();
			assertTrue(description.contains(access), name + ": " + description);
		});
		assertTrue(project.getTasks().getByName(JimbleDbPlugin.TASK_CODEGEN_CHECK).getDescription().contains("DBへ書き込む（migrateを実行）"));

	}

	@Test
	@DisplayName("突き合わせは、手書きのファイルにも生成物にも触らず、ずれと案内を出す")
	void checkDoesNotTouchSources (@TempDir Path root) throws IOException {

		Project project = project();
		Path generated = write(root.resolve("generated/db/A.java"), "new").getParent().getParent();
		Path committed = write(root.resolve("src/db/A.java"), "old").getParent().getParent();
		Path handwritten = write(root.resolve("src/app/B.java"), "handwritten");

		CodegenCheckTask task = (CodegenCheckTask) project.getTasks().getByName(JimbleDbPlugin.TASK_CODEGEN_CHECK_READ_ONLY);
		task.getGenerated().set(generated.toFile());
		task.getCommitted().set(committed.toFile());

		String message = assertThrows(GradleException.class, task::check).getMessage();
		assertTrue(message.contains("生成物が古いです: db/A.java"), message);
		assertTrue(message.contains("いまの DB と比べた結果です"), message);
		assertFalse(message.contains("B.java"), message);

		assertEquals("old", Files.readString(committed.resolve("db/A.java")));
		assertEquals("handwritten", Files.readString(handwritten));

		write(root.resolve("src/db/A.java"), "new");
		task.check();

	}

	@Test
	@DisplayName("codegenCheckReadOnly と一緒に DB へ書き込むタスクが走るなら、何も始める前に失敗する")
	void readOnlyCheckRefusesWritingTasks (@TempDir Path root) throws IOException {

		write(root.resolve("settings.gradle"), "rootProject.name = 'app'");
		write(root.resolve("build.gradle"), "plugins { id 'java'; id 'io.jimble.db' }");

		// 依存するモジュールの compileJava が連れてくるのと同じ状態（ローカルの既定では compileJava → codegen → migrate）
		String output = runner(root, "codegenCheckReadOnly", "compileJava", "--dry-run").buildAndFail().getOutput();
		assertTrue(output.contains(":migrate") && output.contains("jimble.autoGenerate=false"), output);

		runner(root, "codegenCheckReadOnly", "compileJava", "--dry-run", "-Pjimble.autoGenerate=false").build();
		runner(root, "codegenCheckReadOnly", "--dry-run").build();

		// これまで並べて使えたものは、警告だけ
		assertTrue(runner(root, "migrate", "migrateCheck", "--dry-run").build().getOutput().contains("DB へ書き込むタスク"));

	}

	private static GradleRunner runner (Path root, String... arguments) {

		return GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath().withArguments(arguments);

	}

	private static Path write (Path file, String content) throws IOException {

		Files.createDirectories(file.getParent());

		return Files.writeString(file, content);

	}

	/**
	 * たどれる全部のタスク名
	 *
	 * @param task	タスク
	 * @return	タスク名
	 */
	private static Set<String> allDependencyNames (Task task) {

		Set<String> names = new HashSet<>();
		Deque<Task> rest = new ArrayDeque<>(List.of(task));

		while (!rest.isEmpty()) {
			Task current = rest.pop();
			for (Task dependency : current.getTaskDependencies().getDependencies(current)) {
				if (names.add(dependency.getName())) {
					rest.push(dependency);
				}
			}
		}

		return names;

	}

	// endregion

	// region 既定値

	@Test
	@DisplayName("生成先の既定は src/main/java")
	void defaultSourceRoot () {

		assertEquals(JimbleDbExtension.DEFAULT_SOURCE_ROOT, extension(project()).getSourceRoot().get());

	}

	@Test
	@DisplayName("環境の既定は local")
	void defaultEnv () {

		assertEquals(JimbleDbExtension.DEFAULT_ENV, extension(project()).getEnv().get());

	}

	// endregion

	// region ヘルパー

	/**
	 * プラグインを適用したプロジェクト
	 *
	 * @return	プロジェクト
	 */
	private Project project () {

		Project project = ProjectBuilder.builder().build();
		project.getPluginManager().apply(JavaPlugin.class);
		project.getPluginManager().apply(JimbleDbPlugin.class);

		return project;

	}

	/**
	 * 設定
	 *
	 * @param project	プロジェクト
	 * @return	設定
	 */
	private JimbleDbExtension extension (Project project) {

		return project.getExtensions().getByType(JimbleDbExtension.class);

	}

	/**
	 * compileJava が codegen に依存しているか
	 *
	 * @param project	プロジェクト
	 * @return	依存している場合 = true
	 */
	private boolean compileJavaDependsOnCodegen (Project project) {

		return dependencyNames(project.getTasks().getByName(JavaPlugin.COMPILE_JAVA_TASK_NAME))
			.contains(JimbleDbPlugin.TASK_CODEGEN);

	}

	/**
	 * 依存しているタスク名
	 *
	 * @param task	タスク
	 * @return	タスク名
	 */
	private List<String> dependencyNames (Task task) {

		return task.getTaskDependencies().getDependencies(task).stream().map(Task::getName).toList();

	}

	// endregion

}
