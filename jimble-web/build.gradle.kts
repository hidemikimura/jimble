plugins {
	id("jimble.java-conventions")
	id("jimble.test-conventions")
	id("jimble.publish-conventions")

	// テンプレートのテストのために src/test/jte を Java へ変換する
	id("io.jimble.jte")
}

description = "jimble の Web 層。Router / Dispatcher / Request / Response"

dependencies {
	// 依存は web → db → util → core（D-14）
	api(project(":jimble-db"))

	// HTTP サーバー。io.jimble.web.server 配下からしか触らない
	implementation(libs.helidon.webserver)
	// multipart（ファイルアップロード。要件 F-W-06）
	implementation(libs.helidon.media.multipart)
	// 応答の gzip 圧縮（要件 F-H-03）。server.compression = false で切れる
	/*
	 * 応答の gzip 圧縮（要件 F-H-03）。
	 *
	 * <b>import が1つも無いが消してはいけない。</b>
	 * META-INF/services の ContentEncodingProvider として helidon が拾うので、
	 * 依存を外すと<b>コンパイルは通ったまま gzip が黙って止まる</b>。
	 */
	implementation(libs.helidon.encoding.gzip)
	/*
	 * WebSocket（要件 F-W-22）。+3 jar / 0.1MB。
	 * helidon はアップグレードを HTTP のルーティングより前で横取りするので、
	 * jimble の Router は WS のパスを持てない。
	 * ルート表は jimble 側で持ち、起動時に helidon の WsRouting へ流し込む。
	 */
	implementation(libs.helidon.websocket)

	/*
	 * テンプレート（要件 F-W-08）。
	 * jte-runtime にはコンパイラが入っていない。
	 * 事前コンパイル済みのテンプレートしか描画できない（要件 F-W-10 / O-13）。
	 */
	api(libs.jte.runtime)
	runtimeOnly(libs.helidon.logging.jul)

	// 実 DB に繋ぐテスト（dbTest）用
	testRuntimeOnly(libs.mariadb.client)
	// email() を、メールを送る側の検査（JMail.strictValidator()）と比べるテスト用
	testImplementation(libs.jmail)
}

/*
 * HTTP/2 の確かめ（http2Test）。
 *
 * jimble は helidon-webserver-http2 に依存しない。アプリが足したときだけ helidon が HTTP/2 を受ける。
 * そのときもメモリに読み込む本文の上限が server.max_request_size になっているかを、
 * HTTP/2 のモジュールを足した別のクラスパスで確かめる。
 * ふだんの test に足すと、JDK の HttpClient（既定は HTTP/2）を使うほかのテストまで h2c に切り替わる。
 */
val http2Test: SourceSet by sourceSets.creating {
	compileClasspath += sourceSets.main.get().output
	runtimeClasspath += sourceSets.main.get().output
}

configurations[http2Test.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[http2Test.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

dependencies {
	"http2TestImplementation"(project(":jimble-db"))
	"http2TestImplementation"(libs.helidon.webserver)
	"http2TestRuntimeOnly"(libs.helidon.webserver.http2)
	"http2TestRuntimeOnly"(libs.helidon.media.multipart)
	"http2TestRuntimeOnly"(libs.helidon.encoding.gzip)
	"http2TestRuntimeOnly"(libs.helidon.websocket)
	"http2TestRuntimeOnly"(libs.helidon.logging.jul)
}

val http2TestTask = tasks.register<Test>("http2Test") {
	description = "helidon-webserver-http2 を足したときの HTTP/2 を確かめる"
	group = "verification"
	testClassesDirs = http2Test.output.classesDirs
	classpath = http2Test.runtimeClasspath
	shouldRunAfter(tasks.test)
}

tasks.check {
	dependsOn(http2TestTask)
}
