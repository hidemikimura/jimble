package io.jimble.gradle.ai;

import io.jimble.gradle.info.JimbleInfoSupport;
import org.gradle.api.Project;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.language.base.plugins.LifecycleBasePlugin;

import java.util.List;

/**
 * AI 向けのタスクを登録する（要件 D-187）
 *
 * <p>
 * <b>どの jimble のプラグインを当てても付く。</b>{@code io.jimble.jte} / {@code io.jimble.run} /
 * {@code io.jimble.db} のどれか1つでも当てていれば使える（{@code jimble new} は jte と run を当てる）。
 * 2つ以上当てたときに2度登録しないよう、名前で見る。
 * </p>
 */
public final class JimbleAiSupport {

	/** タスクの名前：skill を揃える */
	public static final String SKILLS_TASK = "jimbleSkills";

	/** タスクの名前：既知の落とし穴を見る */
	public static final String CHECK_TASK = "jimbleCheck";

	/** タスクのグループ */
	public static final String GROUP = "jimble";

	private JimbleAiSupport () {
	}

	/**
	 * 登録する
	 *
	 * @param project	プロジェクト
	 */
	public static void register (Project project) {

		if (project.getTasks().getNames().contains(SKILLS_TASK)) {
			return;
		}

		project.getTasks().register(SKILLS_TASK, JimbleSkillsTask.class, task -> {
			task.setGroup(GROUP);
			task.setDescription("AI 向けの skill（.claude/skills/）を、使っている jimble の版に揃える（足す・入れ替える・この版に無いものは消す）。手で直したものは触らない");
			task.getRootDir().set(project.getRootProject().getLayout().getProjectDirectory());
			task.getOverwrite().convention(false);
		});

		JimbleCheckExtension extension = project.getExtensions().create(CHECK_TASK, JimbleCheckExtension.class);
		extension.getRunOnCheck().convention(false);

		var verification = VerificationSupport.register(project);

		TaskProvider<JimbleCheckTask> check = project.getTasks().register(CHECK_TASK, JimbleCheckTask.class, task -> {
			task.setGroup(GROUP);
			task.setDescription("jimble の既知の落とし穴をソースと設定から見つける。見つけたものには直し方と引き先を付ける");
			task.getRootDir().set(project.getRootProject().getLayout().getProjectDirectory());
			task.getProjectDir().set(project.getLayout().getProjectDirectory());
			task.getProjectPath().set(project.getPath());
			task.getRules().set(project.provider(extension::toRules));
			task.getPreview().convention(false);
			task.getReport().convention(project.getLayout().getBuildDirectory().file("reports/jimble/jimbleCheck.json"));
			task.getVerification().set(verification);
			task.usesService(verification);
		});

		// java プラグインが無ければ、型の材料は無い（デーモンの JDK で、名前だけで見る）
		project.getPlugins().withType(JavaPlugin.class, plugin -> check.configure(task -> JimbleCheckSources.configure(project, task)));

		attachToCheck(project, extension, check);
		JimbleInfoSupport.register(project, GROUP);

	}

	/*
	 * check から流す（要件 D-321）。jimbleCheck は何にも依存しないので、循環しない。
	 * 一緒に流れるときだけ、生成コードを使えるようコンパイルのあとに回す（should なので、単独なら待たない）
	 */
	private static void attachToCheck (Project project, JimbleCheckExtension extension, TaskProvider<JimbleCheckTask> check) {

		project.getPlugins().withType(LifecycleBasePlugin.class, plugin ->
			project.getTasks().named(LifecycleBasePlugin.CHECK_TASK_NAME, task ->
				task.dependsOn(extension.getRunOnCheck().map(on -> on ? List.of(check) : List.of()))));

		project.getPlugins().withType(JavaPlugin.class, plugin -> check.configure(task ->
			task.shouldRunAfter(JavaPlugin.COMPILE_JAVA_TASK_NAME, JavaPlugin.COMPILE_TEST_JAVA_TASK_NAME)));

	}

}
