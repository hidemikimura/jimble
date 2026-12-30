plugins {
	id("jimble.java-conventions")
	id("jimble.test-conventions")
	id("jimble.publish-conventions")

	application
}

description = "プロジェクト雛形の生成と、マイグレーション・コード生成の実行（要件 F-X-01 / F-G-08）"

val runAppClasspath = configurations.create("runAppClasspath") { isCanBeConsumed = false }
val runPluginClasspath = configurations.create("runPluginClasspath") { isCanBeConsumed = false }

dependencies {
	/*
	 * migrate / codegen は jimble-db の CLI に委ねる。
	 * ここが持つのは入口と雛形だけである。
	 */
	api(project(":jimble-db"))

	// 雛形の logback.xml を読んで確かめる
	testImplementation(libs.logback.classic)

	runAppClasspath(project(":jimble-web"))
	runPluginClasspath(libs.jte.compiler)
	runPluginClasspath(libs.directory.watcher)
}

/*
 * jimbleRun → jimbleInfo を、本物の Gradle で通すテスト（JimbleRunInfoTest。要件 D-324）の材料。
 * アプリは jar の jimble-web に、ビルドスクリプトは jar のプラグインに依存させる（publish は要らない）。
 */
tasks.test {

	val app: FileCollection = runAppClasspath
	val pluginJar = rootProject.layout.projectDirectory.file("gradle-plugin/build/libs/jimble-gradle-plugin-${project.version}.jar")
	val plugin: FileCollection = files(pluginJar) + runPluginClasspath
	val wrapper = rootProject.layout.projectDirectory

	dependsOn(gradle.includedBuild("gradle-plugin").task(":jar"))
	inputs.files(app).withPropertyName("runAppClasspath").withNormalizer(ClasspathNormalizer::class)
	inputs.files(plugin).withPropertyName("runPluginClasspath").withNormalizer(ClasspathNormalizer::class)

	jvmArgumentProviders.add(CommandLineArgumentProvider {
		listOf("-Djimble.test.app=${app.asPath}", "-Djimble.test.plugin=${plugin.asPath}", "-Djimble.test.wrapper=${wrapper.asFile}")
	})

}

/*
 * skill を雛形へ写す（要件 NF-D-09）。
 *
 * <b>正は .claude/skills/ の1か所だけ。</b>ここへ手で写した写しを置くと、
 * 直したときに<b>片方だけ古くなる</b>——しかも古いほうが利用者の手元へ配られる。
 * ビルドで写して、写し忘れは JimbleNewSkillsTest が落とす。
 */
val skeletonSkills = layout.buildDirectory.dir("generated/skeleton")

val copySkills by tasks.registering(Copy::class) {
	from(rootProject.layout.projectDirectory.dir(".claude/skills")) {
		// リソースの根から見た置き場所に合わせる（Skeleton.BASE + "skills/"）
		into("skills")
	}
	/*
	 * AI への案内（AGENTS.md / CLAUDE.md。要件 D-187）。
	 * 正は Gradle プラグインの中の1か所（./gradlew jimbleSkills も同じものを置く）。
	 */
	from(rootProject.layout.projectDirectory.dir("gradle-plugin/src/main/resources/io/jimble/gradle/ai")) {
		include("AGENTS.md", "CLAUDE.md", "CODEX_SKILL.md")
		into("ai")
	}
	into(skeletonSkills.map { it.dir("io/jimble/cli/skeleton") })
}

sourceSets.main {
	resources.srcDir(copySkills.map { skeletonSkills })
}

/*
 * 版は雛形が参照する依存の版になる（Version クラスが読む）。
 * 手で書かず、ビルドの版をそのまま入れる。
 */
tasks.jar {
	manifest {
		attributes(
			"Implementation-Title" to "jimble",
			"Implementation-Version" to project.version,
		)
	}
}

application {
	mainClass = "io.jimble.cli.internal.JimbleCli"
	applicationName = "jimble"
	applicationDefaultJvmArgs = listOf("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}
