---
name: jimble-test
description: テスト（JUnit）を書く・直すとき。部品の TestServer・TestClient・loginAs・SqlCount（N+1）・TestDb・TestConf、CSRF のトークン、DB を使うテストの分け方。
---

# jimble のアプリのテスト

本物のサーバーを空いたポートで立てて叩く。**モック・注釈・DI は無い**（`@SpringBootTest` `MockMvc` `@MockBean` `@WithMockUser` は存在しない）。

```kotlin
testImplementation("io.jimble:jimble-test:<jimble-web と同じ版>")   // 3.4.0 から
testImplementation(platform("org.junit:junit-bom:6.1.3"))
testImplementation("org.junit.jupiter:junit-jupiter")
testRuntimeOnly("org.junit.platform:junit-platform-launcher")
// tasks.withType<Test>().configureEach { useJUnitPlatform() }
```

**`implementation` に書かない。**パスワード無しでログイン済みにする部品が入っている。

## 書く

```java
import io.jimble.test.*;                      // TestServer / TestClient / TestResponse / SqlCount / TestDb / TestConf
import io.jimble.web.auth.Principal;

class AppTest {

	@AutoClose                                // org.junit.jupiter.api.AutoClose。クラスの終わりに止まる
	static TestServer server;

	@BeforeAll
	static void start () { server = TestServer.start(new App()); }

	@Test
	void 一覧 () {
		TestResponse res = server.client().get("/requests");
		assertEquals(200, res.status(), res::toString);        // 落ちたら本文が見える
		assertEquals(10, res.json().getDataList("items").size());
	}

	@Test
	void 登録 () {
		TestClient client = server.client().loginAs(Principal.of(1, "申請 太郎", "member"));
		client.csrfFrom("/requests/new");                      // 画面の hidden からトークンを読む
		TestResponse res = client.postForm("/requests", "kind", "travel", "items[0][name]", "宿");
		assertEquals(302, res.status());
		assertEquals("/requests", res.location());
	}

}
```

| やること | 書き方 |
| --- | --- |
| 叩く | `get(path)` `postForm(path, "名前", "値", ...)` `postJson(path, Map.of(...))` `send("DELETE", path)` `send("PUT", path, "application/json", 本文)` |
| 応答 | `status()` `body()` `json()`（`Data`。オブジェクトだけ）`header("名前")`（無ければ空文字）`location()` `bytes()` |
| ヘッダ | `client.header("Authorization", "Bearer ...")`（それから全部に付く） |
| ログイン済み | `loginAs(principal)` / `loginAs(principal, "operator")`（`Auth.REALM`） |
| N+1 | `SqlCount.atMost(3, () -> client.get("/requests"))`（結果も返る）。一覧が要るなら `SqlCount.capture(() -> ...)` |
| 表を空にする | `TestDb.named("app_test", db).truncate("child", "parent")` |
| まとめて片付ける | `TestFixture.open(it -> { it.startup(Bootstrap.STARTUP); it.conf("..."); it.mail(); ... })`。同時に1つだけ |
| 設定 | `try (TestConf _ = TestConf.with("upload.max_file_size = 10")) { ... }` |

## DB を使うテスト

`@Tag("db")` を付けて普段の `test` から外し、`dbTest` で `-Djimble.env=dbtest`（`conf/application.dbtest.conf`）にして走らせる。Gradle の書き方は `testing.md`。

```java
@AutoClose
static TestFixture fixture;                   // 用意した順の逆に片付ける（サーバー → DB）
static TestServer server;                     // こちらに @AutoClose は付けない

@BeforeAll
static void start () {
	Conf.reload();                            // 環境を読み直す。いちばん先
	fixture = TestFixture.open(it -> {
		it.startup(Bootstrap.STARTUP);        // 本番の入口と同じ手順（io.jimble.core.lifecycle.Startup。3.6.0）
		server = it.server(new App());
	});
}

@BeforeEach
void clean () { TestDb.named("app_test", AppDb.db()).truncate("request_item", "request"); }
```

## 落とし穴

- **CSRF のトークンは自動では付かない。**`csrfFrom` より前の POST は 403。`loginAs` はトークンを忘れるので、`csrfFrom` はそのあと
- **リダイレクトは追わない。**行き先は `location()` を見る。ログインの失敗も 302 なので、状態コードだけで判断しない
- **`server.client()` は毎回別のブラウザ。**続きの操作は、変数に取った同じクライアントで
- **`loginAs` は、ID の人が居るかを見ない。**表の行が要るなら先に入れる。`session.store = none` だと例外。
  ログインの画面そのもののテストには使わず、`postForm("/login", ...)` する
- **SQL の本数は、行を何件も入れてから数える**（1件では N+1 が出ない）。初回は jimble の表を作る SQL が混ざるので、先に1回叩く。
  プロセス全体を数えるので、テストを並列にしない。`Tracing.use(...)` のままだと例外
- **自動のロールバックは無い。**`@BeforeEach` で空にする。DB の名前が接続先と違う・環境が production / staging だと `TestDb` は断る。
  **断られたら、名前を合わせて通すのではなく、繋ぎ先を確かめる**
- MySQL は外部キーで参照されている表を `TRUNCATE` できない。その表は `db.execute("DELETE FROM ...")`
- **`TestServer` は同時に1つ。**「前の TestServer が閉じていません」は止め忘れ。原因（Caused by）に立てた場所が出る
- `TestConf` はプロセス全体に効く。ポート・接続プール・`session.store` は、立てたあとに差し替えても変わらない（立てる前に差し替える）
- `multipart` のアップロードと WebSocket の部品は無い。`server.url()` と JDK の `HttpClient` で書く

詳しくは <https://jimble.io/ja/testing.md>。
