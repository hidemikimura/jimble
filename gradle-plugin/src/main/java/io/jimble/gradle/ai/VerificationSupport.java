package io.jimble.gradle.ai;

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
	private static final Set<String> DATABASE_WRITES = Set.of("migrate");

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
				settings.getDatabaseWriteTasks().set(paths(project, () -> known(project, DATABASE_WRITES)));
				settings.getTestsFiltered().set(project.getGradle().getStartParameter().getTaskNames().contains("--tests"));
			});

		project.getObjects().newInstance(Events.class).getRegistry().onTaskCompletion(service);

		return service;

	}

	/* 名前だけを見る（タスクを作らせない） */
	private static Provider<List<String>> paths (Project project, java.util.function.Supplier<Collection<String>> names) {

		return project.provider(() -> names.get().stream().sorted().map(name -> path(project, name)).toList());

	}

	private static List<String> known (Project project, Set<String> names) {

		return project.getTasks().getNames().stream().filter(names::contains).toList();

	}

	private static String path (Project project, String task) {

		return project.absoluteProjectPath(task);

	}

}
