plugins {
	id("jimble.java-conventions")
	id("jimble.test-conventions")

	application
	// サイトのテンプレートは jte。ドキュメントサイト自身が jimble の実例になる
	id("io.jimble.jte")
}

description = "ドキュメントサイトの生成（要件 NF-D-01〜06）"

dependencies {
	/*
	 * jte のランタイムだけ。サーバーは要らない（静的 HTML を吐くだけ）。
	 */
	implementation(project(":jimble-util"))
	implementation(libs.jte.runtime)

	/*
	 * Markdown。ビルド時にだけ使うので、アプリの実行時クラスパスには入らない
	 * （jte のコンパイラや directory-watcher と同じ扱い）。
	 */
	implementation(libs.commonmark)
	implementation(libs.commonmark.tables)

	/*
	 * 設定の定義（*ConfSchema）と文書・コードを突き合わせるテストのため（D-320）。
	 * サイトを作る側（main）は、これまでどおり jimble-util だけに依存する。
	 */
	testImplementation(project(":jimble-web"))
	testImplementation(project(":jimble-batch"))
	testImplementation(project(":jimble-mq"))
	testImplementation(project(":jimble-batch-manager"))
	testImplementation(project(":jimble-mcp"))
}

application {
	mainClass = "io.jimble.docs.DocsBuilder"
	applicationDefaultJvmArgs = listOf("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

/*
 * ./gradlew :jimble-docs:site
 *
 * docs/site/<言語> の .md を読み、docs/site/build/ に静的 HTML を出す。
 */
tasks.register<JavaExec>("site") {
	group = "documentation"
	description = "ドキュメントサイトを生成する（要件 NF-D-01）"

	dependsOn(tasks.named("classes"))

	mainClass = "io.jimble.docs.DocsBuilder"
	classpath = sourceSets["main"].runtimeClasspath

	// Gradle デーモンの JVM ではなく、プロジェクトのツールチェーンで動かす
	javaLauncher = javaToolchains.launcherFor(java.toolchain)

	// 印の付いたコードを抜く元と、出す先
	args(rootDir.absolutePath, "${rootDir}/docs/site/build")

	jvmArgs("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")

	outputs.upToDateWhen { false }
}

/*
 * ApiSurfaceTest と DocsLinkTest は、<b>リポジトリの各モジュールのソースと docs を読む</b>。
 * 入力に書かないと、ソースや文書だけを直したときに「最新」とみなされて流れず、
 * 壊れた案内（D-189）や表に無いパッケージ（NF-C-04）を手元で見落とす。
 */
tasks.named<Test>("test") {
	inputs.files(fileTree(rootDir) {
		include("*/src/main/java/**/*.java", "docs/site/*/*.md", "docs/api-packages.txt")
		exclude("**/build/**")
	}).withPropertyName("repositorySources").withPathSensitivity(PathSensitivity.RELATIVE)
}
