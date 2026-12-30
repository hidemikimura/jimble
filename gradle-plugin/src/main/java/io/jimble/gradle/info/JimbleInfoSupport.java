package io.jimble.gradle.info;

import io.jimble.gradle.JimbleDbExtension;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.result.ResolutionResult;
import org.gradle.api.artifacts.result.ResolvedComponentResult;
import org.gradle.api.artifacts.result.UnresolvedDependencyResult;
import org.gradle.api.file.FileCollection;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.SourceSet;
import org.gradle.jvm.toolchain.JavaToolchainService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * {@code jimbleInfo} の配線（要件 D-324）
 *
 * <p><b>どのタスクにも依存させない。</b>コンパイルが通らないときにこそ見たいものなので。</p>
 */
public final class JimbleInfoSupport {

	/** タスクの名前 */
	public static final String TASK = "jimbleInfo";

	/* 名前、確かめること、DB との関わり（io.jimble.db の自動生成が効いていると compileJava も書き換える） */
	private static final List<InfoCommand> COMMANDS = List.of(
		new InfoCommand("compileJava", "compile", InfoCommand.Database.via_compile)
		, new InfoCommand("test", "test", InfoCommand.Database.via_compile)
		, new InfoCommand("jimbleCheck", "staticAnalysis", InfoCommand.Database.none)
		, new InfoCommand("check", "compile, test, staticAnalysis", InfoCommand.Database.via_compile)
		, new InfoCommand("migrateCheck", "database", InfoCommand.Database.reads)
		, new InfoCommand("codegenCheckReadOnly", "database", InfoCommand.Database.reads)
		, new InfoCommand("migrateAndCodegenCheck", "database", InfoCommand.Database.writes)
		, new InfoCommand("codegenCheck", "database", InfoCommand.Database.writes)
		, new InfoCommand("migrate", "", InfoCommand.Database.writes)
		, new InfoCommand("codegen", "", InfoCommand.Database.writes)
	);

	private JimbleInfoSupport () {
	}

	/**
	 * 登録する
	 *
	 * @param project	プロジェクト
	 * @param group		グループ
	 */
	public static void register (Project project, String group) {

		var info = project.getTasks().register(TASK, JimbleInfoTask.class, task -> {
			task.setGroup(group);
			task.setDescription("AI と道具向けに、版・設定・生成物・確かめ方・起動の様子を JSON で出す（アプリは動かさない。DB にも繋がない）");
			task.getProjectPath().set(project.getPath());
			task.getProjectDir().set(project.getLayout().getProjectDirectory());
			task.getBuildDir().set(project.getLayout().getBuildDirectory());
			task.getGradleVersion().set(project.getGradle().getGradleVersion());
			task.getPlugins().set(project.provider(() -> List.of("io.jimble.jte", "io.jimble.run", "io.jimble.db").stream()
				.filter(project.getPluginManager()::hasPlugin).toList()));
			task.getWatched().set(project.provider(() -> watched(project)));
			task.getUnresolved().set(project.provider(() -> unresolved(project)));
			task.getCommands().set(project.provider(() -> commands(project)));
			task.getTablesDir().set(project.getLayout().dir(project.provider(() -> tablesDir(project))));
			task.getRunOnCheck().set(project.provider(() -> project.getExtensions()
				.getByType(io.jimble.gradle.ai.JimbleCheckExtension.class).getRunOnCheck().get()));
			task.getEnv().convention(project.provider(() -> env(project)));
			task.getReport().convention(project.getLayout().getBuildDirectory().file("reports/jimble/jimbleInfo.json"));
		});

		project.getPlugins().withType(JavaPlugin.class, plugin -> info.configure(task -> java(project, task)));

	}

	private static void java (Project project, JimbleInfoTask task) {

		JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
		SourceSet main = java.getSourceSets().getByName(SourceSet.MAIN_SOURCE_SET_NAME);
		Configuration runtime = project.getConfigurations().getByName(main.getRuntimeClasspathConfigurationName());

		task.getJavaLauncher().convention(project.getExtensions().getByType(JavaToolchainService.class).launcherFor(java.getToolchain()));
		task.getResourceDirs().from(main.getResources().getSourceDirectories());
		task.getClasspath().from(external(runtime));
		task.getDependencies().set(runtime.getIncoming().artifactView(view -> {
			view.lenient(true);
			view.componentFilter(ModuleComponentIdentifier.class::isInstance);
		}).getArtifacts().getResolvedArtifacts().map(artifacts -> artifacts.stream()
			.map(it -> (ModuleComponentIdentifier) it.getId().getComponentIdentifier())
			.collect(Collectors.toMap(it -> it.getGroup() + ":" + it.getModule(), ModuleComponentIdentifier::getVersion, (a, b) -> a))));

	}

	/* 隣のモジュールは入れない（入れると、そのコンパイルを待つことになる） */
	private static FileCollection external (Configuration runtime) {

		return runtime.getIncoming().artifactView(view -> {
			view.lenient(true);
			view.componentFilter(id -> !(id instanceof ProjectComponentIdentifier));
		}).getFiles();

	}

	private static java.io.File tablesDir (Project project) {

		JimbleDbExtension db = project.getExtensions().findByType(JimbleDbExtension.class);

		return db == null ? null : project.file(db.getSourceRoot().get());

	}

	private static String env (Project project) {

		JimbleDbExtension db = project.getExtensions().findByType(JimbleDbExtension.class);
		if (db != null) {
			return db.getEnv().get();
		}

		Object property = project.findProperty("jimble.env");
		String environment = property != null ? property.toString() : System.getenv("ENV");

		return environment == null || environment.isEmpty() ? JimbleDbExtension.DEFAULT_ENV : environment;

	}

	private static boolean generates (JimbleDbExtension db) {

		return db != null && db.getAutoGenerate().get();

	}

	private static final List<String> CLASSPATHS = List.of(JavaPlugin.COMPILE_CLASSPATH_CONFIGURATION_NAME
		, JavaPlugin.RUNTIME_CLASSPATH_CONFIGURATION_NAME, JavaPlugin.TEST_RUNTIME_CLASSPATH_CONFIGURATION_NAME);

	private static java.util.stream.Stream<ResolutionResult> resolved (Project project) {

		return CLASSPATHS.stream().map(project.getConfigurations()::findByName).filter(java.util.Objects::nonNull)
			.map(it -> it.getIncoming().getResolutionResult());

	}

	/* 依存している隣のモジュール（間接も） */
	private static List<Project> dependencies (Project project) {

		return resolved(project).flatMap(it -> it.getAllComponents().stream()).map(ResolvedComponentResult::getId)
			.filter(ProjectComponentIdentifier.class::isInstance).map(ProjectComponentIdentifier.class::cast)
			.filter(it -> it.getBuild().getBuildPath().equals(buildPath(project)))
			.map(it -> project.getRootProject().findProject(it.getProjectPath()))
			.filter(it -> it != null && !it.equals(project)).distinct().toList();

	}

	private static String buildPath (Project project) {

		return project.getRootProject().getBuildTreePath();

	}

	/* 解決できなかった依存（理由の文は、リポジトリの場所が入りうるので出さない） */
	private static List<String> unresolved (Project project) {

		return resolved(project).flatMap(it -> it.getAllDependencies().stream()).filter(UnresolvedDependencyResult.class::isInstance)
			.map(it -> it.getRequested().getDisplayName()).distinct().sorted().toList();

	}

	/* 直したら、前に確かめた結果が古くなるもの */
	private static List<java.io.File> watched (Project project) {

		java.util.Set<java.io.File> files = new java.util.LinkedHashSet<>();

		for (String name : List.of("build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle", "gradle.properties", "gradle/libs.versions.toml")) {
			files.add(project.getRootProject().file(name));
		}

		java.util.stream.Stream.concat(java.util.stream.Stream.of(project), dependencies(project).stream()).forEach(it -> {
			for (String name : List.of("src", "conf", "build.gradle.kts", "build.gradle", "gradle.properties")) {
				files.add(it.file(name));
			}
			JavaPluginExtension java = it.getExtensions().findByType(JavaPluginExtension.class);
			if (java != null) {
				var build = it.getLayout().getBuildDirectory().get().getAsFile().toPath();
				// 生成したもの（build/ の下）は、ビルドのたびに新しくなる
				java.getSourceSets().forEach(set -> set.getAllSource().getSrcDirs().stream()
					.filter(dir -> !dir.toPath().startsWith(build)).forEach(files::add));
			}
		});

		return new java.util.ArrayList<>(files);

	}

	private static Map<String, List<String>> commands (Project project) {

		JimbleDbExtension db = project.getExtensions().findByType(JimbleDbExtension.class);
		boolean generates = generates(db) || dependencies(project).stream().anyMatch(it -> generates(it.getExtensions().findByType(JimbleDbExtension.class)));
		Map<String, List<String>> result = new LinkedHashMap<>();

		for (InfoCommand command : COMMANDS) {
			if (project.getTasks().getNames().contains(command.task())) {
				result.put(project.absoluteProjectPath(command.task())
					, List.of(command.verifies(), command.database().describe(generates)));
			}
		}

		return result;

	}

}
