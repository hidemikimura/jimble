package io.jimble.gradle.ai;

import org.gradle.api.Task;
import org.gradle.api.provider.Property;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import io.jimble.gradle.JimbleDbPlugin;
import org.gradle.api.Project;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.testing.Test;
import org.gradle.build.event.BuildEventsListenerRegistry;

import javax.inject.Inject;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 何を確かめたかを {@code build/reports/jimble/verification.json} に残す配線（要件 D-321）
 */
final class VerificationSupport {

	private static final String SERVICE = "jimbleVerification";

	private static final String REPORT = "reports/jimble/verification.json";

	/* io.jimble.db のタスクのうち、DB と照らし合わせるもの */
	private static final Set<String> DATABASE_CHECKS = Set.of("migrateCheck", "codegenCheckReadOnly", "migrateAndCodegenCheck", "codegenCheck");

	/* DB を書き換えるもの */
	private static final Set<String> DATABASE_WRITES = Set.of("migrate", "codegen", "codegenToTemporary");

	private VerificationSupport () {
	}

	/** 終わったタスクを知らせてもらう口（Gradle が入れる） */
	interface Events {

		/**
		 * 知らせを受けるものを登録する口
		 *
		 * @return	口
		 */
		@Inject
		BuildEventsListenerRegistry getRegistry ();

	}

	/**
	 * プロジェクトごとに1つ登録する
	 *
	 * @param project	プロジェクト
	 * @return	控え
	 */
	static Provider<VerificationService> register (Project project) {

		Property<Plan> plan = project.getObjects().property(Plan.class);
		plan.set(Plan.EMPTY);
		project.getGradle().getTaskGraph().whenReady(graph -> plan.set(plan(project, graph.getAllTasks())));

		// 名前にパスを入れて、モジュールどうしが混ざらないようにする
		Provider<VerificationService> service = project.getGradle().getSharedServices()
			.registerIfAbsent(SERVICE + project.getBuildTreePath(), VerificationService.class, spec -> {
				VerificationService.Settings settings = spec.getParameters();
				settings.getProjectPath().set(project.getPath());
				settings.getReport().set(project.getLayout().getBuildDirectory().file(REPORT));
				settings.getCompileTasks().set(paths(project, () -> project.getTasks().withType(JavaCompile.class).getNames()));
				settings.getTestTasks().set(paths(project, () -> project.getTasks().withType(Test.class).getNames()));
				settings.getStaticTasks().set(List.of(path(project, JimbleAiSupport.CHECK_TASK)));
				settings.getDatabaseTasks().set(paths(project, () -> known(project, DATABASE_CHECKS)));
				settings.getDatabaseWriteTasks().set(plan.map(Plan::databaseWrites));
				settings.getPlannedTasks().set(plan.map(Plan::own));
				settings.getUnreliableTasks().set(plan.map(Plan::unreliable));
				settings.getTestsFiltered().set(project.getGradle().getStartParameter().getTaskNames().stream()
					.anyMatch(it -> it.equals("--tests") || it.startsWith("--tests=")));
			});

		project.getObjects().newInstance(Events.class).getRegistry().onTaskCompletion(service);

		return service;

	}

	/**
	 * この実行で流すもの
	 *
	 * @param own				このプロジェクトのタスク
	 * @param unreliable		落ちても通ったことになる・一部しか流さないタスク → 理由
	 * @param databaseWrites	DB を書き換えるタスク（<b>隣のモジュールのものも</b>。compileJava が連れてくる）
	 */
	private record Plan (List<String> own, Map<String, String> unreliable, List<String> databaseWrites) implements java.io.Serializable {

		private static final Plan EMPTY = new Plan(List.of(), Map.of(), List.of());

	}

	private static Plan plan (Project project, List<Task> tasks) {

		List<String> own = new ArrayList<>();
		List<String> writes = new ArrayList<>();
		Map<String, String> unreliable = new TreeMap<>();

		for (Task task : tasks) {

			String path = path(task.getProject(), task.getName());

			if (DATABASE_WRITES.contains(task.getName()) && task.getProject().getPlugins().hasPlugin(JimbleDbPlugin.class)) {
				writes.add(path);
			}

			if (!task.getProject().equals(project)) {
				continue;
			}

			own.add(path);

			if (task instanceof Test test) {
				if (test.getIgnoreFailures()) {
					unreliable.put(path, "ignoreFailures なので、落ちたテストがあっても通ったことになる");
				} else if (!test.getFilter().getIncludePatterns().isEmpty() || !test.getFilter().getExcludePatterns().isEmpty()) {
					unreliable.put(path, "filter で一部だけを流した");
				}
			} else if (task instanceof JavaCompile compile && !compile.getOptions().isFailOnError()) {
				unreliable.put(path, "failOnError = false なので、コンパイルできなくても通ったことになる");
			}

		}

		// Serializable な形で持つ（設定キャッシュに入る）
		return new Plan(new ArrayList<>(own), new TreeMap<>(unreliable), new ArrayList<>(writes));

	}

	/* 名前だけを見る（タスクを作らせない） */
	private static Provider<List<String>> paths (Project project, java.util.function.Supplier<Collection<String>> names) {

		return project.provider(() -> names.get().stream().sorted().map(name -> path(project, name)).toList());

	}

	private static List<String> known (Project project, Set<String> names) {

		return project.getTasks().getNames().stream().filter(names::contains).toList();

	}

	private static String path (Project project, String task) {

		// 終わった知らせに入っているのは、取り込んだビルド（includeBuild）も含めた全体でのパス
		String tree = project.getBuildTreePath();

		return tree.equals(":") ? ":" + task : tree + ":" + task;

	}

}
