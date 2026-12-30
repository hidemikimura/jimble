---
title: テスト
summary: 本物のサーバーを立てて叩く。ログイン済み・CSRF・SQL の本数・DB の後始末の部品
section: 開発
order: 4
---

# テスト

**テストの部品 `jimble-test` を使います**（3.4.0 から）。
本物のサーバーを空いたポートで立てて叩くので、ルーティング・フィルタ・エラー処理・
Content-Type まで通しで確かめられます。注釈はありません。JUnit にも依存していません。

> [!NOTE]
> **3.3.0 までの版に `jimble-test` はありません。**`jimble-web` と同じ版を指定してください。
> main を試す場合は本体をローカルへ publish し、`gradle/libs.versions.toml` の版を
> `jimble-web` と `jimble-test` の両方に指定してください（[CLI](./cli#手元でビルドした-jimble-を使うとき)）。

```kotlin
dependencies {
	testImplementation("io.jimble:jimble-test:3.6.0")   // jimble-web と同じ版

	testImplementation(platform("org.junit:junit-bom:6.1.3"))
	testImplementation("org.junit.jupiter:junit-jupiter")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test>().configureEach {
	useJUnitPlatform()
}
```

> [!TRAP]
> **必ず `testImplementation` に書いてください。`implementation` にしないこと。**
> パスワード無しでログイン済みにする部品が入っています。
> jimble のほかのモジュールは、このモジュールに依存していません。

| やること | 使うもの |
| --- | --- |
| サーバーを立てる・止める | `TestServer.start(app)` / `close()` |
| 叩く | `server.client()` → `get` / `postForm` / `postJson` / `send` |
| CSRF のトークンを読む | `client.csrfFrom("/画面")` |
| ログイン済みで始める | `client.loginAs(principal)` / `loginAs(principal, 種別)` |
| SQL の本数を確かめる | `SqlCount.atMost(3, () -> ...)` |
| 表を空にする | `TestDb.named("app_test", db).truncate("post")` |
| 設定を差し替える | `TestConf.with("...")` |
| 用意したものをまとめて片付ける | `TestFixture.open(it -> { ... })` |

`io.jimble.test` は **preview** です。使われ方を見て形を直すので、
[互換の約束](./versioning)の対象外です。

## 立てて、叩く

```java snippet=testkit-server
```

- **リダイレクトは追いません。**302 と `res.location()` をそのまま見られます
- **`server.client()` は、呼ぶたびに別のブラウザです。**2人ぶんの操作はクライアントを2つ作ります
- `cookie.secure = true` のままでも Cookie を持ち回ります
- `PUT`・`DELETE` などは `client.send("DELETE", "/posts/1")`、
  `client.send("PUT", "/posts/1", "application/json", "{...}")`
- `Authorization` などは `client.header("Authorization", "Bearer ...")`（それからのリクエスト全部に付きます）

> [!NOTE]
> **同時に立てられるのは1つです。**前のものが閉じていなければ、
> `TestServer.start` が「前の TestServer が閉じていません」と例外にし、立てた場所を原因に付けます。
> 止め忘れが、あとのテストの不思議な失敗にならないようにするためです。
> 環境が本番（`production`）のときも断ります。

## フォームと CSRF

```java snippet=testkit-form
```

**トークンは自動では付きません。**`csrfFrom` を呼ぶまでは、CSRF のあるアプリの POST は 403 です。
自動にすると、画面に hidden を書き忘れたことをテストが隠してしまうためです。
読むのは `<input name="csrf_token">` か `<meta name="csrf-token">` で、
送るのは `X-CSRF-Token` ヘッダです。JSON などで配るアプリは `client.csrfToken(値)` で渡します。

## ログイン済みで始める

```java snippet=testkit-login
```

ログインの画面を通らず、テストの側で `Auth.login` を呼んで本物のセッションを作ります。
**本体に「テスト用の入口」はありません。**役割・種別・ログアウト・締め出しは本番と同じに効きます。

- **パスワードも、その ID の人が居るかも見ません。**表の行が要る画面なら、先に行を入れます
- 「いまパスワードを入れた人」として入るので、`Auth.FULL_AUTH` のルートも通ります
- `session.store = none` だと例外です（黙って未ログインにはしません）。テストの設定で `db` / `redis` / `cookie` にします
- **ログインそのもののテストには使わないでください。**ログインの画面へ `postForm` します
- CSRF のトークンは忘れるので、`csrfFrom` は `loginAs` のあとに呼びます

## SQL の本数を確かめる（N+1）

```java snippet=testkit-sql
```

上限を超えると、流れた SQL を多い順に出して落ちます。

```
SQL が 21 本流れました（上限 2 本）
  20 回: SELECT * FROM staff WHERE id = ?
  1 回: SELECT * FROM request ORDER BY id DESC LIMIT 20
```

**行が何件もある状態で数えてください。**1件しか無いと、N+1 でも本数が増えません。
本数を比べたいとき・決まった表だけ数えたいときは、
`SqlCount.capture(() -> ...)` が流れた SQL の一覧を返します。

> [!WARN]
> - **数えるのはプロセス全体です。**並べて走らせたテストやスケジューラの SQL も混ざります
> - DB セッションや締め出しの確認で jimble が流す SQL も入ります。
>   **初めて使うときは、jimble の表を作る SQL も混ざる**ので、先に1回叩いてから数えます
> - 失敗した SQL と `COMMIT` は数えません。一括実行は、まとめて送る1回が1本です
> - バインドした値は出ません（`?` のまま）。**SQL の文字列に直に書いた値は、そのまま出ます**
> - トレースの口を借りるので、`Tracing.use(...)` をしたままだと例外になります。
>   テストでは `Tracing.off()` にしてください

## DB を使うテスト

### 分ける

DB が要るテストには印を付けて、**普段のビルドからは外します。**
繋ぎ先が無い環境（CI やクローンした直後）でビルドが赤くなるのを避けるためです。

```java
@Tag("db")
class PostIntegrationTest { ... }
```

アプリ側の `build.gradle.kts` にこう足します。

```kotlin
tasks.withType<Test>().configureEach {
	useJUnitPlatform { excludeTags("db") }
}

tasks.register<Test>("dbTest") {
	group = "verification"
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = sourceSets.test.get().runtimeClasspath
	useJUnitPlatform { includeTags("db") }

	// 設定を dbtest に切り替える
	systemProperty("jimble.env", "dbtest")

	// 前のテストが TRUNCATE した結果を見てしまわないよう、毎回走らせる
	outputs.upToDateWhen { false }
}
```

`conf/application.dbtest.conf` を置いて、繋ぎ先を書きます。
**共通の設定を読むのは1行目の `include` です**（[設定](./config)）。

`dbtest` は自分で付ける名前です（[デプロイ](./deploy)の表にはありません）。
**`application.dbtest.conf` があれば「知らない環境です」の警告は出ません。**
`isLocal()` / `isStaging()` / `isProduction()` はどれも false になります。

```conf
include "application.conf"

db {
	main {
		url      = "jdbc:mariadb://127.0.0.1:3306/app_test"
		url      = ${?TEST_DB_URL}
	}
}
```

### 立ち上げる

```java snippet=testkit-db
```

順番が決まっています。

1. **`Conf.reload()`** — 環境（`jimble.env`）は最初に読まれた時点で決まっているので、読み直す
2. `Migration.install()` — テーブルを作る
3. `DBUtil.load(...)` — 接続する
4. `TestServer.start(app)`

2 と 3 は、アプリの起動の手順（[`Startup`](./execution)）に書いてあるものをそのまま使います。

`TestFixture` は、**ここから用意したものだけ**を、用意した順の逆に片付けます（サーバーを閉じてから DB を止める、も守られます）。

| 用意するもの | 書き方 | 片付け |
| --- | --- | --- |
| 設定 | `it.conf("...")` | 前の設定に戻す |
| 起動の手順 | `it.startup(Bootstrap.STARTUP)` | 手順に書いた片付けを走らせる |
| サーバー | `it.server(new App())` | 止める |
| メール | `it.mail()`（送らずに溜めた一覧が返る） | 前の送り先に戻す |
| トレース | `it.tracer(...)` | 前のものに戻す |
| ほかに差し替えるもの | `it.swap("名前", AppClock::replace, 値)` | 前のものに戻す |
| 自分で用意したもの | `it.own("名前", 片付け)` | 渡した片付けを走らせる |

- 用意の途中で失敗したら、そこまでを片付けて元の例外を投げます。片付けが1つ失敗しても残りを片付け、失敗はどれも残します（suppressed）
- **同時に開けるのは1つです。**入れ子や、並べて走らせたテストからの2つ目は例外になります
- **もとからあるものには触りません。**よそで繋いだ DB は止めず、表も空にしません

### 表を空にする

```java
@BeforeEach
void clean () {
	TestDb.named("app_test", AppDb.db()).truncate("post_comment", "post");
}
```

**DB の名前は必ず書きます。**接続先に聞いた名前と1文字でも違えば、消さずに例外にします。
環境が `production` / `staging` のときも断ります。連番も最初に戻します。

- PostgreSQL は1文で空にするので、渡した表どうしの外部キーは気にしなくてかまいません
- MySQL は、外部キーで参照されている表の `TRUNCATE` を断ります。その表は `DELETE` してください
- 渡していない表まで空にすること（`CASCADE`）はしません

> [!TRAP]
> **テストごとに自動でロールバックする仕組みはありません。**
> 書いたものは残ります。`@BeforeEach` で消してください。

### 並べて走らせない

> [!WARN]
> DB を使うテストを並列で走らせると、**あるテストの `TRUNCATE` が別のテストの行を消します。**
> 「たまに落ちる」でしか出ないので、原因を追うのに時間を取られます。
> Gradle の共有サービス（`maxParallelUsages = 1`）で直列にするのが確実です。

## 設定を差し替える

```java snippet=testkit-conf
```

いまの設定に重ね、抜けると戻します。入れ子にもできます。
閉じる順を間違えたときと、途中で `Conf.reload()` したときは、閉じるところで例外になります。

> [!WARN]
> **プロセス全体に効きます。**並べて走らせたテストにも見えます。
> ポート・接続プール・セッションの置き場のように**起動のときに1度だけ読む設定**は、
> 立てたあとに差し替えても変わりません。

`Conf.replace(config)` を直に使うと、元に戻す口がありません。使うなら `@AfterEach` で `Conf.reload()` します。

## 部品を使わずに書く

`JimbleServer.start(app, 0)`（**ポート 0 で空いているところ**）と JDK の `HttpClient` でも書けます。
同時に2つ立てる・`multipart` を送る・WebSocket を繋ぐときは、こちらを使います。

サーバーを立てずに `Dispatcher` を直接呼ぶこともできます。速いぶん、
Helidon 側の挙動（ストリーム送信や圧縮）は確かめられません。

```java snippet=test-dispatcher
```

> [!WARN]
> `Fakes`（上のコードの `FakeRequestSource` / `FakeResponseSink`）は
> **jimble のテストの中にあるもので、公開していません**（`jimble-test` にも入っていません）。
> アプリから同じことをするなら `RequestSource` / `ResponseSink` を自分で実装します。
> 手間に見合うことは少ないので、**まずは「立てて、叩く」を使ってください。**

## jimble 自身のテストを動かす

```bash
./gradlew build                 # DB 不要のぶん
./gradlew :jimble-db:dbTest     # 実 MySQL / MariaDB を使うぶん
./gradlew :jimble-db:pgTest     # 同じテストを実 PostgreSQL に流す
```

`dbTest` と `pgTest` は**まったく同じテスト**を走らせます。
違うのは読む設定ファイル（`application.dbtest.conf` / `application.pgtest.conf`）だけで、
後者に `product = "postgresql"` が入っています。
**テストのコードは1行も変えていません。**

繋ぎ先は環境変数で変えられます。

```bash
JIMBLE_TEST_DB_URL="jdbc:mariadb://127.0.0.1:3306/jimble_test" \
JIMBLE_TEST_DB_USER=jimble \
JIMBLE_TEST_DB_PASSWORD=jimble \
  ./gradlew :jimble-db:dbTest

JIMBLE_TEST_PG_URL="jdbc:postgresql://127.0.0.1:5432/jimble_test" \
JIMBLE_TEST_PG_USER=jimble \
JIMBLE_TEST_PG_PASSWORD=jimble \
  ./gradlew :jimble-db:pgTest
```

これは **jimble 本体のテスト用**です。
`examples/` のサンプルは **`JIMBLE_SAMPLE_DB_*` / `JIMBLE_SAMPLE_PG_*`** という別の名前を見ます。

> [!NOTE]
> **名前を分けているのは、混ぜると事故になるためです。**
> 以前はサンプルも `JIMBLE_TEST_*` を見ていたので、
> この環境変数を立てると<b>サンプルのマイグレーションが `jimble_test` に流れ込み</b>、
> 履歴が混ざって<b>jimble 本体のマイグレーションテストが落ちて</b>いました。
> 落ち方が「フレームワークの不具合」に見えるのが厄介なところでした。
