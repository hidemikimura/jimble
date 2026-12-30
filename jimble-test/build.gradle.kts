plugins {
	id("jimble.java-conventions")
	id("jimble.test-conventions")
	id("jimble.publish-conventions")
}

description = "アプリのテストの部品（起動・クライアント・ログイン済み・SQL の本数・DB の後始末・設定の差し替え）。testImplementation で使う"

dependencies {

	/*
	 * JUnit には依存しない（D-310）。失敗は AssertionError、後始末は AutoCloseable で足りる。
	 * <b>jimble のほかのモジュールは、このモジュールに依存しない</b>（ログイン済みにする口を、本番の成果物に入れないため）。
	 */
	api(project(":jimble-web"))
}
