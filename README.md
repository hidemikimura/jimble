# jimble

[![CI](https://github.com/hidemikimura/jimble/actions/workflows/ci.yml/badge.svg)](https://github.com/hidemikimura/jimble/actions/workflows/ci.yml)

Java 製の Web アプリケーションフレームワーク。

- Web サーバーは [Helidon WebServer](https://helidon.io/) を使い、ルーティングは `routing.any()` で受けて自作の Router で処理する
- **アノテーションと DI を使わない。**コードを上から辿れば処理が分かることを最優先にする
- Web / バッチ / MQ を同じ `Context` で扱う

**3.6.1 を公開している。置き場は `https://repo.jimble.io`（以前の版は Maven Central）。ドキュメントは <https://jimble.io>。**

```kotlin
plugins {
	application
	// src/main/jte を compileJava の前に Java へ変換する
	id("io.jimble.jte") version "3.6.1"
	// 開発用のホットリロード（./gradlew jimbleRun）
	id("io.jimble.run") version "3.6.1"
}

dependencies {
	implementation("io.jimble:jimble-web:3.6.1")
}
```

ライブラリも Gradle プラグインも **jimble の置き場（`https://repo.jimble.io`）** から取る（Plugin Portal には出さない。
以前の版は Maven Central にある）。`settings.gradle.kts` に置き場を書く。

```kotlin
pluginManagement {
	repositories {
		maven("https://repo.jimble.io")
		mavenCentral()
	}
}

dependencyResolutionManagement {
	repositories {
		maven("https://repo.jimble.io")
		mavenCentral()
	}
}
```

雛形を作るなら `jimble new` が上を全部書いた状態で出す。

| アーティファクト | 中身 |
|---|---|
| `io.jimble:jimble-web` | Router / Request / Response / Session / SSE / WebSocket |
| `io.jimble:jimble-db` | SQL ビルダー / DB / マイグレーション / コード生成 |
| `io.jimble:jimble-util` | Data / Log / Conf / Dson / 各種ユーティリティ |
| `io.jimble:jimble-core` | Context / Executor |
| `io.jimble:jimble-batch` | バッチ / DB スケジューラ |
| `io.jimble:jimble-mq` | MQ（DB キュー） |
| `io.jimble:jimble-batch-manager` | バッチ管理画面 |
| `io.jimble:jimble-mcp` | MCP サーバー |
| `io.jimble:jimble-test` | テストの部品（3.4.0 から。`testImplementation` で使う） |
| `io.jimble:jimble-cli` | `jimble new` / migrate / codegen |

`jimble-web` を入れれば `jimble-db` / `jimble-util` / `jimble-core` は付いてくる。

---

公開ドキュメントの原稿は [`docs/site/ja/`](docs/site/ja/) と [`docs/site/en/`](docs/site/en/) にある。
[クイックスタート](docs/site/ja/quickstart.md)、[Gradle](docs/site/ja/gradle.md)、
[テスト](docs/site/ja/testing.md)、[版と互換性](docs/site/ja/versioning.md)を参照する。
設計メモは公開対象を選んでおり、原稿と公開範囲が異なる。

**冒頭の依存例は公開版。main には未公開の変更も含まれる。**
次のリリースで追加する機能は [CHANGELOG](CHANGELOG.md) の「未公開」と各ページの対象版を確認する。
本体を保守するAI向けの入口は [AGENTS.md](AGENTS.md)。

---

## 必要なもの

- **JDK 25**
- **Gradle 9 系**

## 初回セットアップ

版を固定した Gradle Wrapper はリポジトリに入っている（版は `gradle/wrapper/gradle-wrapper.properties`）。`./gradlew` をそのまま使う。

## ビルド

```bash
./gradlew build
```

JDK 25 が自動検出されない場合は、パスを渡す。

```bash
./gradlew build -Dorg.gradle.java.installations.paths=/path/to/jdk-25
```

## テスト

```bash
./gradlew test
```

### DB 結合テスト

実 DB が要るテストは `@Tag("db")` を付けてあり、**通常の `build` では実行されない**。
開発用 DB に接続して動かす。

```bash
./gradlew :jimble-db:dbTest
```

接続先は `jimble-db/src/test/resources/application.dbtest.conf`。
環境変数で上書きできる。

```bash
JIMBLE_TEST_DB_URL="jdbc:mariadb://127.0.0.1:3306/jimble_test?..." \
JIMBLE_TEST_DB_USER=jimble \
JIMBLE_TEST_DB_PASSWORD=jimble \
  ./gradlew :jimble-db:dbTest
```

同じテストを PostgreSQL に対して流すのが `pgTest`（接続先は `application.pgtest.conf`）。

```bash
./gradlew :jimble-db:pgTest
```

### CI

GitHub Actions（`.github/workflows/ci.yml`）でビルド・プラグイン・DB別に分けて流している。

| ジョブ | 中身 |
| --- | --- |
| `build` | **DB を使わない。**`build`（単体テスト・javadoc・`-Werror`）とドキュメントサイトの生成 |
| `plugin` | Gradle プラグイン（本体とは**別のビルド**） |
| `db` | MariaDB + Redis を立てて `dbTest`、`migrateAndCodegenCheck`・`codegenCheckReadOnly`、`migrate → codegen → compileJava` の連鎖 |
| `pg` | PostgreSQL + Redis を立てて `pgTest` |

**`db` と `pg` を分けてある。**1つにまとめると、落ちたときに製品差の問題なのかを
ログを追わないと判別できない。`plugin` を分けてあるのも同じ理由で、
同じ作業ディレクトリでルートの build（`includeBuild` で巻き込む）と
`-p gradle-plugin` の build を続けて流すと、**同じ出力先を2つのビルドが触る**。

---

## マイグレーション

SQL は `conf/migration/<スキーマ名>/` に置く。ファイル名の**自然順**に適用される。

```sql
# --- !Ups
create table site (
	id   bigint unsigned auto_increment primary key,
	name varchar(250) null
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

# --- !Downs
drop table site;
```

SQL で書けない移行は Java で書く。**クラスパス走査はしないので明示的に登録する。**

```java
public class V20260901FillUserKana extends AbstractCodeMigration {

	@Override
	protected int versionYyyyMmDd () { return 20260901; }

	@Override
	protected void execute () {
		...
		addExecuteInfo("updated", count);
	}
}
```

```java
public static void main (String[] args) {
	CodeMigration.add(new V20260901FillUserKana());
	Migration.install();
	...
}
```

設定は次のとおり。**失敗したらアプリは起動しない。**

```hocon
migration {
  on_startup = auto        # auto | true | false（既定 auto = ローカル以外で適用）
  down = false             # 既定は down を実行しない
  lock_timeout_seconds = 60
}
```

ローカルでは起動時に何もしない。**スキーマを変えたら Gradle を回す**（下の「Gradle プラグイン」）。

---

## コード生成

DB のスキーマからテーブル定義クラスと型付きアクセサを生成する。**生成物はリポジトリにコミットする**（F-G-13）。

```bash
./gradlew migrate
./gradlew codegen
```

CI や本番デプロイからは Gradle を通さず CLI を直接叩ける。

```bash
java -cp <クラスパス> io.jimble.db.cli.JimbleDbCli migrate
java -cp <クラスパス> io.jimble.db.cli.JimbleDbCli codegen src/main/java
```

生成物はこうなる。

```java
public class GenItem extends Table {

	/* 商品ID */
	public static final Column id = new Column(instance(), "id", long.class, false, null, true);

	/* 商品コード */
	public static final Column code = new Column(instance(), "code", java.lang.String.class, false, null, false);

	/* 列一覧（生成時に確定。実行時のリフレクションはしない） */
	private static final List<Column> COLUMNS = List.of(id, code);

	...
}
```

jimble の管理テーブル（`migration` / `db_lock` など）は生成対象から外れる。

```hocon
codegen {
  package = "db"                       # 生成先パッケージ（既定 "db"）
  exclude_tables = ["legacy_import"]   # さらに外したいもの
  exact_types = true                   # decimal を BigDecimal、null を許す数値を Long などに（既定 false）
}
```


---

## Gradle プラグイン

```kotlin
plugins {
	application
	id("io.jimble.db")
}
```

**ローカルでは `migrate` → `codegen` → `compileJava` が連鎖する**（要件 F-G-07）。
ローカル以外のビルドは `compileJava` だけを行うので、CI は DB に繋がなくてよい。

| タスク | 内容 | DB |
|---|---|---|
| `migrate` | 未適用のマイグレーションを適用する | 書込みあり |
| `migrateCheck` | マイグレーションが当たっているかを確かめる | 読取りのみ |
| `codegen` | テーブル定義のコードを生成する（`migrate` のあと） | 書込みあり |
| `codegenCheckReadOnly` | コミットされている生成物が、いまの DB と一致するかを確かめる | 読取りのみ |
| `migrateAndCodegenCheck` | `migrate` してから、生成物が一致するかを確かめる | 書込みあり |
| `codegenCheck` | `migrateAndCodegenCheck` と同じ（3.5 までの名前） | 書込みあり |

生成物はリポジトリにコミットする決まりなので（F-G-13）、**CI の使い捨ての DB では `migrateAndCodegenCheck` を回す。**
ほかの人と共有する DB に対しては、DB に書かない `codegenCheckReadOnly` を使う。
スキーマを変えたのに生成し直すのを忘れると落ちる。

連鎖するかどうかは次の順で決まる。**環境判定に依存しない指定ができる。**

```kotlin
jimble {
	sourceRoot = "src/main/java"   // 生成先（既定）
	autoGenerate = true            // 1. ここに直接書く
	env = "local"                  // 3. これが local なら連鎖する（既定）
}
```

```bash
./gradlew build -Pjimble.autoGenerate=true   # 2. プロパティ
```

どのタスクも `io.jimble.db.cli.JimbleDbCli` を起動するだけで、
**ロジックは Gradle 側に置いていない。**CI からは CLI を直接叩ける（F-G-08）。

### テンプレート

```kotlin
plugins {
	application
	id("io.jimble.jte")
}
```

| タスク | 内容 |
|---|---|
| `generateJte` | `src/main/jte` を Java に変換する（`compileJava` の前） |
| `generateTestJte` | `src/test/jte` を Java に変換する |

**`.class` ではなく `.java` を出して、アプリと一緒にコンパイルする。**
テンプレートの型の間違いが**アプリのコンパイルエラーとして出る**（要件 F-W-10 / O-13）。

実行時コンパイルには対応しない。これは設定ではなく**依存関係で保証している。**
アプリが持つのは `gg.jte:jte-runtime` だけで、**コンパイラを含む `gg.jte:jte` は
このプラグインしか持たない。**

```java
context.response().putData("title", "ブログ");
context.response().view("blog/posts.jte");
```

```
@import io.jimble.util.data.Data
@param Data data

<h1>${data.getString("title")}</h1>
```

### ホットリロード

```kotlin
plugins {
	application
	id("io.jimble.db")
	id("io.jimble.jte")
	id("io.jimble.run")
}

jimbleRun {
	mainClass = "blog.BlogApp"
}
```

```bash
./gradlew :examples:blog:jimbleRun
```

`http://localhost:9000` を開くと、**その時点のソースで**アプリが動く。
直してリロードすれば、作り直してから応える。

```
[jimbleRun] 変わりました: examples/blog/src/main/jte/blog/posts.jte
[jimbleRun] 次のリクエストで入れ替えます
[jimbleRun] 入れ替えます
[jimbleRun] 作り直しました (5454ms)
[jimbleRun] アプリが起きました (1641ms)
```

- **保存では何もしない。**次のリクエストが来たときに作り直して入れ替え、
  そのリクエストを待たせてから返す。連続して保存しても再起動は1回で、
  それでいて「リロードしたときには必ず最新」になる
- **アプリは別プロセス**で動く（要件 F-X-02 / D-48）。
  止まりきらないスレッドが次の起動と二重に動くことがない。
  アプリだけをプロジェクトのツールチェーンで動かせる
- **ビルドに失敗したらブラウザに出す。**コンソールを見に行かなくてよい

| 名前 | 既定 | 内容 |
|---|---|---|
| `mainClass` | （必須） | アプリの `main` を持つクラス |
| `port` | 9000 | ブラウザで開くポート |
| `appPort` | `port + 100` | アプリが待ち受けるポート |
| `buildTasks` | `<このプロジェクト>:classes` | 作り直しに流すタスク |
| `watchDirs` / `excludeDirs` / `watchExtensions` | （下記） | 見張るところ |
| `restartMode` | `on_request` | `on_request` / `immediate` |

既定で見張るのはこのプロジェクトの `src` と `conf`、拡張子は
`.java .jte .html .js .css .conf .xml .properties .yml .sql`。

`classes` には `codegen` と `generateJte` が繋がっているので、
テンプレートも生成コードもここで作り直される。

## CLI

```bash
./gradlew :jimble-cli:installDist
export PATH="$PWD/jimble-cli/build/install/jimble/bin:$PATH"
```

```bash
jimble new my-blog
cd my-blog
gradle wrapper          # 1回だけ
./gradlew run
```

```
$ curl http://localhost:9000/hello
{"message":"hello, jimble"}
```

**手を入れずにビルドして起動できるものが出る。**DB も Redis も要らない。
使うようになったら、`build.gradle.kts` と `application.conf` の
コメントを外していく形にしてある。

| コマンド | 内容 |
|---|---|
| `jimble new <name>` | プロジェクトの雛形を作る |
| `jimble migrate` | 未適用のマイグレーションを適用する |
| `jimble codegen <ソースルート>` | テーブル定義のコードを生成する |
| `jimble version` | 版を表示する |

`migrate` と `codegen` はアプリの設定とマイグレーションの SQL を
クラスパスから探す。プロジェクトの中では `./gradlew migrate` を使う。

**要るもの：Java 25 と Gradle 9 以上。**
Gradle 8 は Java 25 の上では動かない（ツールチェーンとして使うのは問題ない）。

### 手元で試すとき

公開済みの版を使う場合、ローカルへの publish は要らない。
**手元で直した jimble を試すとき**は、生成したプロジェクトが
ローカルの Maven リポジトリを先に見るので、先に publish しておく。

```bash
./gradlew publishToMavenLocal
./gradlew -p gradle-plugin publishToMavenLocal
```

`view()` は `Accept: application/json` でもテンプレートを描画する。
JSON を返すルートでは `json(...)` を使う（[リクエストとレスポンス](docs/site/ja/request-response.md)）。

---

## サンプル

| サンプル | 内容 |
|---|---|
| `examples/hello` | DB なし。ルーティングとエラーハンドラだけ |
| `examples/blog` | **機能を一通り通すもの。**「これが動く＝その機能が動く」 |

`examples/blog` を動かすには DB が要る。

```bash
./gradlew :examples:blog:build -Pjimble.autoGenerate=true
./gradlew :examples:blog:run
```

| ルート | 通しているもの |
|---|---|
| `GET /` | jte / DB |
| `GET /posts` | JSON |
| `GET /posts/{id}` | AsyncList（記事→コメントの遅延読み込み） |
| `POST /posts` | トランザクション + MQ（ロールバックすればキューも消える） |
| `PUT /posts/{id}` | 全部置き換える |
| `PATCH /posts/{id}` | 送った項目だけ変える |
| `DELETE /posts/{id}` | 消す |
| `OPTIONS /posts` | CORS のプリフライト |
| `GET /posts.csv` | ストリーミング + CSV（全件をメモリに載せない） |
| `GET /form` / `POST /form` | CSRF / Flash / Cookie / ファイルアップロード |
| `GET /posts/reindex` | SSE（進捗を1件ずつ流す） |
| `ws://.../ws/posts` | WebSocket（新しい記事が流れてくる） |
| `POST /mcp` | MCP サーバー（`search_posts` / `create_post` / `blog://latest`） |

```bash
curl -XPOST -d '{"title":"はじめての記事","body":"本文です","published":true}' localhost:9000/posts
curl localhost:9000/posts
curl localhost:9000/posts.csv
open http://localhost:9000/form
```

バッチ・DB スケジューラ・MQ ワーカー・バッチ管理画面は
`BlogBatch` / `BlogScheduler` / `blog.mq` / `blog.batch` にある。

**サンプルが動き続けること**は `./gradlew :examples:blog:dbTest` で確かめる
（実サーバーを起動して 15 本叩く。要件 NF-T-06）。


---

## MCP サーバー

```java
public class BlogMcp extends McpController {

	{
		tool("search_posts", SearchPostsTool::new);
		tool("create_post", CreatePostTool::new);

		resource("blog://latest", LatestPostsResource::new);
	}

}
```

```java
install(BlogMcp::new);   // POST /mcp が生える
```

**上から読めば、このサーバーが何を公開しているかが全部分かる。**
アノテーションもクラスパスの走査も無い（原則1・原則2）。
ツールは `Supplier` なので**呼ばれるたびに1つ作る**（原則3）。

```bash
curl -s localhost:9000/mcp \
  -H 'Content-Type: application/json' \
  -H 'MCP-Protocol-Version: 2026-07-28' \
  -H 'Mcp-Method: tools/list' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}'
```

対応する仕様は **2026-07-28 の1版のみ**（Streamable HTTP）。
`Origin` の検証、ヘッダと本文の突き合わせ、通知の 202、
知らないメソッドの 404 + `-32601` まで実装してある。

**ツールの失敗は例外にしない。**`ToolResult.error(...)` で返す。
JSON-RPC のエラーにすると<b>モデルには直しようがない</b>。

---

## SSE

```java
try (SseStream sse = context.response().sse()) {
	sse.send("progress", new Data().putData("percent", 10));
	sse.send("done", new Data().putData("ok", true));
}
```

**終わらないループを書かないこと。**
相手が切ったことは検知できず、書き込みが止まったまま帰ってこないことがある
（Java のソケットに書き込みタイムアウトが無い）。
1本の寿命には上限がある（`sse.max_duration_seconds`。既定 300 秒）。
`isOpen()` が見ているのは**上限と明示的な close だけ**で、相手の生死ではない。

SSE はもともと繋ぎ直す前提の仕組みなので（開いたときに `retry:` を送る）、
**有限のぶんを送って閉じる**のが正しい形である。

## WebSocket

```java
ws("/chat", ChatHandler::new);
```

```java
public class ChatHandler implements WsHandler {

	@Override
	public boolean onUpgrade (WsSession session) {
		// 認証はここで通す。Cookie が読めるのはこの時点だけ。断ると 403
		return session.cookie("token").equals(expected());
	}

	@Override
	public void onMessage (WsContext context, String message) {
		context.session().send("echo: " + message);
	}

}
```

- **Context はメッセージごとに1つ**（接続ごとではない）。MQ と同じ形。
  接続に紐づけたいものは `session.attributes()` に置く
- **ルートは HTTP と同じ表に載る。**起動時の一覧に `WS /chat` と出るし、
  同じパスを2回書けば起動時に落ちる
- **接続の一覧はフレームワークが持たない。**持つと複数台構成で
  「自分の台に繋いでいる人にしか届かない」ものになり、
  **1台で動かしているうちは正しく見えてしまう。**
  配信が要るなら MQ か Redis の Pub/Sub を挟む

---

---

## モジュール

| モジュール | 内容 | 状態 |
|---|---|---|
| `jimble-core` | HTTP を知らない層（`Context` / `Executor` / `AppLifecycle`） | **完了** |
| `jimble-util` | `Data` / `Log` / `Conf` / 型変換 / `Dson` / 各種ユーティリティ | **完了** |
| `jimble-db` | SQL ビルダー / `DB` / マイグレーション / コード生成 | **完了** |
| `jimble-web` | Router / Dispatcher / Request / Response / helidon 結線 | **完了** |
| `gradle-plugin` | `migrate` / `codegen` / jte 変換 / ホットリロードの Gradle タスク | **完了** |
| `jimble-batch` | バッチ実行基盤 + DB スケジューラ（cron） | **完了** |
| `jimble-mq` | MQ 実行基盤（DB キュー / リトライ / デッドレター） | **完了** |
| `jimble-batch-manager` | バッチ管理画面（Basic 認証つき） | **完了** |
| `jimble-cli` | プロジェクト雛形生成（`jimble new`）と migrate / codegen の入口 | **完了** |
| `jimble-mcp` | MCP サーバー（Streamable HTTP / 仕様 2026-07-28） | **完了** |
| `jimble-test` | アプリのテストの部品（起動・クライアント・ログイン済み・SQL の本数・DB の後始末。preview） | **完了** |
| `jimble-docs` | ドキュメントサイトの生成（jte + commonmark） | **完了** |

依存は一方向：`web → db → util → core`。`core` は HTTP も `Data` もログも設定も知らない。

---

## API を確認する

`Request` は `Data` を継承しない。入力は `context.request().bodyAll()` / `bodyPath()` / `bodyQuery()` などから読む。
`Response` は `Data` を継承する。DB の `select` は `Optional<Data>`、更新の失敗は例外として返る。

API と動作例は [Web](docs/site/ja/request-response.md)、[SQL](docs/site/ja/sql.md)、
[機能別サンプル](examples/)を参照する。変更履歴と移行手順は [CHANGELOG](CHANGELOG.md)。

---

## ドキュメントサイト

```bash
./gradlew :jimble-docs:site
```

`docs/site/{ja,en}/*.md` を読み、`docs/site/build/` に静的 HTML と Markdown を出す。

- **jimble 自身で作っている**（jte + commonmark）。外部の CDN には繋がない
- **コード片は実コードから抜く。**`// docs:begin <名前>` 〜 `// docs:end` の印を付け、
  Markdown 側では ```` ```java snippet=名前 ```` と書く
- **印が消えたらサイトのビルドが落ちる**（要件 NF-D-03）。ドキュメントが黙って古くならない
- 検索は索引を配って素の JavaScript で絞る。検索エンジンを足さない

```
docs/site/
	ja/*.md        原稿（front matter で title / summary / section / order）
	snippets/      コンパイルされないコード片（置き場所が無いものだけ）
	static/        site.css / search.js
	build/         出力
```

日本語（`docs/site/ja/`）と英語（`docs/site/en/`）の原稿を公開している。中身がある言語に切り替えリンクが出る。

出力は <https://github.com/hidemikimura/jimble-document> の `dist/` へ置き換えて push する。
Cloudflare Workers がそれを配る。手順はあちらの README にある。

---

## AI に渡すもの（要件 NF-D-09）

**文書と skill がある。**本体の保守では `AGENTS.md` を最初に読む。

### 1. ドキュメントを引ける形で出す

全ページが**同じパスの `.md`** でも出る（`/ja/db` → `/ja/db.md`）。
`snippet=` は**実コードを埋めてから**出すので、サイトで見えているものと同じである。

```
https://jimble.io/llms.txt              言語を選ぶ
https://jimble.io/ja/llms.txt           目次
https://jimble.io/ja/llms-full.txt      全文1枚（約 280KB）
https://jimble.io/ja/<名前>.md          個別
```

`DocsBuilder` が `sitemap.xml` と同じところで出すので、**維持費はゼロ**である。

### 2. skill を同梱する

生成アプリには `AGENTS.md` と、それを読む `CLAUDE.md` を置く。
Codex が検出する `.agents/skills/jimble-guide/SKILL.md` は、下記の共通 skill への入口。
詳細な規則は複製せず `.claude/skills/` に集め、`jimble new` と `jimbleSkills` で同じ内容を配る。
既存の案内は上書きしない。既存の `AGENTS.md` があるアプリでは、共通 skill へのリンクと
`./gradlew test jimbleCheck` の検証手順を追記する。

```
.claude/skills/jimble/SKILL.md          入口。原則・注釈もDIも無いこと・Spring の癖の対応表・skill の案内
.claude/skills/jimble-db/SKILL.md       DB の入口（→ jimble-db-select / -template / -data / -write / -tx / -migration / -config）
.claude/skills/jimble-web/SKILL.md      Web の入口・ルーティング（→ jimble-web-input / -validation / -response / -session / -auth / …）
.claude/skills/jimble-batch/SKILL.md    バッチと MQ の入口（→ jimble-batch-write / -chunk / -run・jimble-mq / -mq-worker）
.claude/skills/jimble-config/SKILL.md   設定・jimble-json（JSON と型変換）・jimble-upgrade（版を上げる）・jimble-test（テスト）
```

**1つの skill は 8 KB まで**（`SkillsInstallerTest` が見る）。大きいと AI が読むのに手間がかかり、要るところが埋もれる。
入口の skill には全体の決まりと案内だけを置き、細かい決まりと落とし穴は分野ごとの skill に書く。

**`description` は、AI がどの skill を読むかを決める文**（要件 D-313。`SkillsInstallerTest` が見る）。skill の多いアプリでは一覧の途中で切られるので、次のように書く。

- 最初の文に「いつ読むか」を 30 字までで書き、ほかの skill と先頭の 6 字以上を同じにしない。「jimble の」で始めない（skill の名前に入っている）
- 全体で 120 字まで。残りには、AI が探しそうな言葉（メソッド名・設定のキー・エラーの番号）を並べる。使い方の説明は本文に書く
- 足した skill は、入口の skill（`jimble`・`jimble-db`・`jimble-web`・`jimble-batch`）のどれかから案内する

**ドキュメントだけでは足りない。**AI に jimble を書かせたときの失敗は
「API が分からない」ではなく<b>Spring のつもりで書く</b>ことで、
`@RestController` も `@Autowired` も `@Transactional` も jimble には無いのに、
モデルは自信を持って書く。**自信があるとき、モデルはドキュメントを引かない。**

- **正は `.claude/skills/` の1か所だけ。**jimble 自身のリポジトリでもそのまま効く
- **`jimble new` が同じものを配る。**ビルドが `.claude/skills/` を CLI のリソースへ写すので、
  写しは無い（`copySkills` → `Skeleton.ENTRIES`）
- **更新の保留を見逃さない**：`jimbleCheck` の J502 が、編集済み・欠落・廃止された旧 skill をファイルごとに知らせる。手動編集は通常の更新では上書きしない
- **腐らせない**：`AiDocsTest` が「指すページが実在するか」「コード例に jimble に無い注釈が出ていないか」を見る。
  `JimbleNewSkillsTest` が「足した skill が雛形に入っているか」「jar に入っているか」を見る

---

## 公開する（repo.jimble.io）

**Maven Central ではなく自前の置き場 `https://repo.jimble.io`（Cloudflare R2）へ出す。**
Central に月ごとの上限（ファイル数・大きさ・リリース数）が入り、jimble の1版（16 成果物・約 400 ファイル・約 60MB）で
ほぼ届くため。座標（`io.jimble:*`）もプラグイン ID も変わらない。

```bash
export JIMBLE_SIGNING_KEY="$(gpg --armor --export-secret-keys <鍵ID>)"
export JIMBLE_SIGNING_PASSWORD='...'
export JIMBLE_R2_ACCOUNT_ID='...'
export JIMBLE_R2_ACCESS_KEY_ID='...'
export JIMBLE_R2_SECRET_ACCESS_KEY='...'

./gradlew repoPublish -Pjimble.version=<版> -Prepo.dryRun=true   # 上げるものを並べるだけ
./gradlew repoPublish -Pjimble.version=<版>                      # 上げて、v<版> のタグを打って push する
```

- **コミットして push した木からしか上げられない**（要件 D-142）。タグは上げた木に打つ（要件 D-186）
- **上げた版は上書きしない**（同じ版の pom が置き場にあれば止まる）
- 署名（`.asc`）は今までどおり付ける。無いと止まる
- S3 の API を JDK の HttpClient で直に叩く（AWS の SDK は入れない。署名は AWS の例と突き合わせてテストしている）

手順の全体（バケット / repo.jimble.io / API トークン）は `docs/publishing-repo.md`。
以前の Maven Central の手順と記録は `docs/publishing.md`（`central*` のタスクも残してある）。

---

## セキュリティ

**脆弱性を見つけたら、公開の Issue ではなく
[非公開の報告](https://github.com/hidemikimura/jimble/security/advisories/new)からお願いします。**
窓口と対応方針は [`SECURITY.md`](SECURITY.md) にあります。

---

## ライセンス

Apache License 2.0（`LICENSE`）。

同梱している第三者のものは `NOTICE` にまとめてある。
ボット判定の一覧（`crawler-user-agents.json`）は
[monperrus/crawler-user-agents](https://github.com/monperrus/crawler-user-agents)（MIT）をそのまま使っている。
