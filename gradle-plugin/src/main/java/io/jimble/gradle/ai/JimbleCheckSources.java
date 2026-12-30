package io.jimble.gradle.ai;

import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.attributes.Bundling;
import org.gradle.api.attributes.Category;
import org.gradle.api.attributes.VerificationType;
import org.gradle.api.file.FileCollection;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.jvm.toolchain.JavaToolchainService;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

/**
 * jimbleCheck に、型を得るための材料を渡す（要件 D-309）
 *
 * <p>
 * <b>どのタスクにも依存させない。</b>コンパイルが通らないソース（1.x から移っている途中など）を見るのに、
 * 自分や隣のモジュールのコンパイルを待つと、いちばん要るときに動かない。
 * </p>
 * <ul>
 *   <li>外部の jar：コンパイル時のクラスパス（取れないものは飛ばす。型の分からない呼び出しとして出る）</li>
 *   <li>隣のモジュール：<b>ソースと、もうあればコンパイル済みのもの</b>。javac は新しいほうを使うので、
 *       ふだんは速く、直した直後やコンパイルが通らないときはソースから型が付く</li>
 *   <li>生成コード：もう作られていれば使う（codegen は DB が要るので、ここからは流さない）</li>
 * </ul>
 */
final class JimbleCheckSources {

	private static final String PREVIEW = "--enable-preview";

	private JimbleCheckSources () {
	}

	/**
	 * 渡す
	 *
	 * @param project	java プラグインを当てたプロジェクト
	 * @param task		タスク
	 */
	static void configure (Project project, JimbleCheckTask task) {

		JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);

		task.getJavaLauncher().convention(project.getExtensions().getByType(JavaToolchainService.class).launcherFor(java.getToolchain()));

		// あとから足されるソースセット（結合テストなど）も拾う
		java.getSourceSets().all(sourceSet -> {
			Configuration classpath = project.getConfigurations().getByName(sourceSet.getCompileClasspathConfigurationName());
			task.getClasspath().from(compiled(classpath));
			task.getSourcepath().from(neighbours(classpath, project.getObjects()));
			task.getSourcepath().from(project.provider(() -> generated(project, sourceSet)));
		});

		task.getPreview().convention(project.getTasks().named(JavaPlugin.COMPILE_JAVA_TASK_NAME, JavaCompile.class)
			.map(compile -> compile.getOptions().getAllCompilerArgs().contains(PREVIEW)));

	}

	private static FileCollection compiled (Configuration classpath) {

		return classpath.getIncoming().artifactView(view -> view.lenient(true)).getFiles();

	}

	/* java プラグインが出している「main のソース」（mainSourceElements）を取る */
	private static FileCollection neighbours (Configuration classpath, ObjectFactory objects) {

		return classpath.getIncoming().artifactView(view -> {
			view.withVariantReselection();
			view.lenient(true);
			view.componentFilter(ProjectComponentIdentifier.class::isInstance);
			view.attributes(attributes -> {
				attributes.attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.class, Category.VERIFICATION));
				attributes.attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.class, Bundling.EXTERNAL));
				attributes.attribute(VerificationType.VERIFICATION_TYPE_ATTRIBUTE, objects.named(VerificationType.class, VerificationType.MAIN_SOURCES));
			});
		}).getFiles();

	}

	/* src の下は規則で見るほうに入っているので、ここには入れない */
	private static List<File> generated (Project project, SourceSet sourceSet) {

		Path src = project.getProjectDir().toPath().resolve("src");
		return sourceSet.getJava().getSrcDirs().stream().filter(dir -> !dir.toPath().startsWith(src)).toList();

	}

}
