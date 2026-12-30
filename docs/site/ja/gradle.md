---
title: Gradle プラグイン
summary: io.jimble.db / jte / run のタスクと設定
section: 開発
order: 2
---

# Gradle プラグイン

3つあります。**必要なものだけ入れてください。**

| ID | 何をするか | 主なタスク |
| --- | --- | --- |
| `io.jimble.db` | マイグレーションとコード生成を `compileJava` の前に流す | `migrate` / `codegen` / `codegenCheckReadOnly` / `migrateAndCodegenCheck` / `codegenCheck` / `migrateCheck` |
| `io.jimble.jte` | `src/main/jte` を `compileJava` の前に Java に変換する | `generateJte` |
| `io.jimble.run` | 開発用のホットリロード | `jimbleRun` |

```kotlin
plugins {
	application
	id("io.jimble.jte") version "3.5.0"
	id("io.jimble.run") version "3.5.0"
	id("io.jimble.db")  version "3.5.0"
}
```

**Plugin Portal にも Maven Central にも出していません。**jimble の置き場（`https://repo.jimble.io`）から取るので、
`settings.gradle.kts` に置き場所を書いてください（`jimble new` の雛形には入っています）。
以前は Maven Central に出していました。そのころの版はそちらにも残っています。

```kotlin
pluginManagement {
	repositories {
		maven("https://repo.jimble.io")
		mavenCentral()
		gradlePluginPortal()
	}
}
```

> [!NOTE]
> プラグインは **Gradle デーモンの中**で動くので、バイトコードは Java 17 で出しています。
> アプリ側（Java 25）とは別です。**Gradle は 9 以上**が要ります。

## まっさらから書く

`jimble new` を使わないなら、この2つを置けば動きます。
**下は実際に動かして確かめたもの**です（`gradle build` で
`migrate` → `codegen` → `compileJava` が繋がり、`gradle run` で起動します）。

```kotlin
// settings.gradle.kts
pluginManagement {
	repositories {
		maven("https://repo.jimble.io")
		mavenCentral()
		gradlePluginPortal()
	}
}

rootProject.name = "memo"
```

```kotlin
// build.gradle.kts
plugins {
	application
	id("io.jimble.jte") version "3.5.0"   // src/main/jte を使うなら
	id("io.jimble.run") version "3.5.0"   // ホットリロードを使うなら
	id("io.jimble.db")  version "3.5.0"   // DB を使うなら
}

repositories {
	maven("https://repo.jimble.io")
	mavenCentral()
}

// jimble は Java 25 で作ってあります。これが無いと依存が解決できません
java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

dependencies {
	implementation("io.jimble:jimble-web:3.5.0")

	testImplementation(platform("org.junit:junit-bom:5.11.4"))
	testImplementation("org.junit.jupiter:junit-jupiter")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test>().configureEach {
	useJUnitPlatform()
}

// conf/ をリソースに足す。設定もマイグレーションもここから読みます（[設定](./config)）
sourceSets {
	main {
		resources {
			srcDir("conf")
		}
	}
}

application {
	mainClass = "memo.App"
}

jimbleRun {
	mainClass = "memo.App"
}
```

> [!TRAP]
> **ツールチェーンの指定は要ります。**書かないと、依存の解決の時点で止まります。
>
> ```
> Dependency resolution is looking for a library compatible with JVM runtime version 21,
> but 'io.jimble:jimble-web:3.5.0' is only compatible with JVM runtime version 25 or newer
> ```

## どれを依存に足すか

**まとめて入るものは書かなくてよい**です（`jimble-web` を足せば `jimble-db` も `jimble-util` も付いてきます）。

| 足すもの | 何が入るか | いっしょに付いてくるもの |
| --- | --- | --- |
| `io.jimble:jimble-web` | Web（Router / Context / Session / テンプレート） | `jimble-db` → `jimble-util` → `jimble-json` / `jimble-converter` / `jimble-core` |
| `io.jimble:jimble-db` | DB だけ（バッチや CLI から使うとき） | `jimble-util` → `jimble-json` / `jimble-converter` / `jimble-core` |
| `io.jimble:jimble-mq` | MQ | `jimble-db` |
| `io.jimble:jimble-batch` | バッチ・DB スケジューラ | `jimble-db` / `jimble-mq` |
| `io.jimble:jimble-batch-manager` | バッチ管理画面 | `jimble-web` / `jimble-batch` |
| `io.jimble:jimble-mcp` | MCP サーバー | `jimble-web` |
| `io.jimble:jimble-json` | JSON の読み書きだけ（jimble のほかを使わないとき） | なし |
| `io.jimble:jimble-converter` | 型変換だけ（Map・Bean・record・日時のあいだ。jimble のほかを使わないとき） | なし |
| `io.jimble:jimble-test` | テストの部品（起動・クライアント・ログイン済み・SQL の本数）。**`testImplementation` に書きます**（[テスト](./testing)） | `jimble-web` |
| `io.jimble:jimble-otel` | OpenTelemetry へトレースを出す（**足したときだけ 0.9MB 増えます**） | `jimble-core` |

**DB のドライバは要りません**（MySQL / MariaDB と PostgreSQL は `jimble-db` が持っています）。

## io.jimble.db

```bash
./gradlew migrate                 # 未適用の SQL を当てる
./gradlew migrateCheck            # マイグレーションが当たっているかを見る（2.7.8 から）
./gradlew codegen                 # テーブル定義のクラスを作る（migrate のあと）
./gradlew codegenCheckReadOnly    # コミットされている生成物が、いまの DB と合うか見る（3.6.0 から）
./gradlew migrateAndCodegenCheck  # migrate してから、生成物が合うか見る（3.6.0 から）
./gradlew codegenCheck            # migrateAndCodegenCheck と同じ（3.5 までの名前）
```

**DB へ書き込むかは、タスクごとに決まっています。**`./gradlew tasks` の説明と、実行したときのログにも出ます（3.6.0 から）。

| タスク | DB |
| --- | --- |
| `migrate`・`codegen`・`migrateAndCodegenCheck`・`codegenCheck` | **書込みあり**（`migrate` を実行します） |
| `migrateCheck`・`codegenCheckReadOnly` | 読取りのみ（データベースも管理の表も作りません） |

共有する DB には `codegenCheckReadOnly`、CI の使い捨ての DB には `migrateAndCodegenCheck` を使います
（[生成物がずれていないか確かめる](./codegen#生成物がずれていないか確かめる)）。

`migrate`・`migrateCheck` にオプションを渡すときは `jimble.migrateArgs` に書きます（2.7.8 から）。

```bash
./gradlew migrate -Pjimble.migrateArgs="--migration-dir shop --parallel 4 --keep-going"
```

オプションの意味は [並べた DB に当てる](./codegen#並べた-db-に当てる) を見てください。

中身は [マイグレーションとコード生成](./codegen) を見てください。

```kotlin
jimble {
	sourceRoot   = "src/main/java"   // 生成先
	env          = "local"           // CLI に -Denv=... で渡る
	autoGenerate = true              // compileJava の前に繋ぐか
}
```

| プロパティ | 既定 |
| --- | --- |
| `sourceRoot` | `src/main/java` |
| `env` | `-Pjimble.env` → 環境変数 `ENV` → `local` |
| `autoGenerate` | `-Pjimble.autoGenerate` → **`env == "local"` なら true** |

つまり**ローカルでだけ** `migrate → codegen → compileJava` が繋がります。
CI では繋がらないので、コミットされた生成物でそのままコンパイルできます。

```bash
./gradlew build -Pjimble.autoGenerate=true    # CI でも繋ぎたいとき
```

> [!NOTE]
> `migrate` と `codegen` は**毎回走ります**（up-to-date になりません）。
> DB の状態は Gradle からは見えないためです。

> [!TIP]
> どちらも実体は CLI（`io.jimble.db.cli.JimbleDbCli`）を叩いているだけです。
> **ロジックを Gradle 側に置いていない**ので、CI や本番では同じことを CLI で直接できます。

> [!WARN]
> クラスパスに**このプロジェクトのクラスは入りません**（リソースと依存だけ）。
> 入れると `compileJava → codegen → compileJava` で循環します。
> SQL も設定もリソース側にあるので、これで足ります。

`codegenCheckReadOnly`・`migrateAndCodegenCheck`・`codegenCheck` がずれを見つけると、こう言って落ちます。

```
コミットされている生成物がスキーマと一致しません（2 件）。codegen を実行してコミットしてください。
  生成物が古いです: db/blog_example/table/post/Post.java
  生成物が足りません: db/blog_example/table/tag/Tag.java
```

## io.jimble.jte

`src/main/jte` の `.jte` を **Java に変換**します。コンパイルは `compileJava` がやるので、
**テンプレートの型の間違いはビルドで落ちます**（[テンプレート](./view)）。

| タスク | 入力 | 出力 |
| --- | --- | --- |
| `generateJte` | `src/main/jte` | `build/generated/sources/jte/main/java` |
| `generateTestJte` | `src/test/jte`（**変えられません**） | `build/generated/sources/jte/test/java` |

```kotlin
jte {
	sourceDirectory       = "src/main/jte"
	packageName           = "gg.jte.generated.precompiled"
	contentType           = "Html"    // Html | Plain
	trimControlStructures = true
	htmlCommentsPreserved = false
}
```

> [!WARN]
> `packageName` は**変えないでください。**jte の既定と揃えてあります。
> ずらすと実行時にテンプレートが見つかりません。

> [!NOTE]
> 生成先は**毎回まるごと消してから**作ります。
> 消したテンプレートの生成物が残ると、**消したはずのものがコンパイルを通って jar に入ります。**

コンパイラ（`gg.jte:jte`）を持っているのはプラグインだけです。
アプリの実行時クラスパスには `jte-runtime` しか入りません（要件 D-27）。

## io.jimble.run

```bash
./gradlew jimbleRun
```

仕組みと注意は [ホットリロード](./hot-reload) にあります。ここは設定の一覧です。

```kotlin
jimbleRun {
	mainClass = "my_blog.App"        // 必須
}
```

| プロパティ | 既定 | 何を決めるか |
| --- | --- | --- |
| `mainClass` | **なし（必須）** | `main` を持つクラス |
| `port` | `9000` | ブラウザが見るプロキシのポート |
| `host` | `"127.0.0.1"` | プロキシが待ち受けるアドレス。**既定ではこのマシンからしか開けません**（2.2.3 から。それまではすべての NIC で待ち受けていました）。スマートフォンなどから確かめるときだけ `"0.0.0.0"` |
| `appPort` | `port + 100` | アプリが待ち受けるポート（アプリはいつも `127.0.0.1` で待ち受けます） |
| `env` | `"local"` | `jimble.env` として渡る |
| `buildTasks` | `[":classes"]` | 変更時に流すタスク |
| `watchDirs` | なし | 追加で見張る（ルートからの相対パス） |
| `excludeDirs` | なし | 見張らない |
| `watchExtensions` | `.java .jte .html .js .css .conf .xml .properties .yml .sql` | 見張る拡張子 |
| `restartMode` | `"on_request"` | `on_request`（次のリクエストで） / `immediate`（保存したら） |
| `quietMillis` | `300` | 変更が落ち着いたと見なす待ち |
| `startTimeoutSeconds` | `60` | 起動を待つ上限 |
| `args` | なし | `main` に渡す引数 |

見張るのは `src` と `conf`（あれば）＋ `watchDirs` です。

> [!TRAP]
> **`restartMode` に書けない値を書くと落ちます。**
> 前は黙って `on_request` に倒していたので、書き間違えても
> 「設定したのに効かない」だけが残っていました。

> [!NOTE]
> `debug` や `jvmArgs` のプロパティは**ありません。**
> アプリは Gradle と**同じ JVM**で動くので、IDE のデバッガがそのまま効きます。
> ヒープを変えたいときは `gradle.properties` の `org.gradle.jvmargs` です。

### ビルドに失敗したら

止まりません。**ブラウザにそのまま出ます。**

| 何が起きたか | ステータス |
| --- | --- |
| 作り直しに失敗した | **503**（Gradle の出力をそのまま） |
| アプリに繋がらない | **502** |
| `jimbleRun` の中で例外 | **500** |

直して保存し、リロードすれば続きができます。

> [!NOTE]
> ビルドは `gradlew` を**子プロセスで**叩きます（動いているビルドの中から
> 同じプロジェクトのタスクは呼べないため）。
> `gradlew` が壊れていたら、理由を出して PATH の `gradle` に逃がします。

## AI 向けのタスク

**どの jimble のプラグイン（`io.jimble.jte` / `io.jimble.run` / `io.jimble.db`）を当てても付きます。**

| タスク | すること |
| --- | --- |
| `./gradlew jimbleSkills` | `.claude/skills/` を、**使っている jimble の版の skill** に揃える。`AGENTS.md` / `CLAUDE.md` が無ければ置く |
| `./gradlew jimbleCheck` | jimble の**既知の落とし穴**をソースと設定から見つける。見つけたものには直し方と引き先を付ける |
| `./gradlew jimbleInfo` | 版・設定・生成物・確かめ方・起動の様子を **JSON で出す**。アプリは動かさず、DB にも繋がない |

### jimbleSkills

`jimble new` は skill を**写して**置くので、jimble の版を上げても写しは古いままです。
アプリの AI は古い jimble の説明を読み続けます。**版を上げたら流してください。**

```bash
./gradlew jimbleSkills
./gradlew jimbleSkills --overwrite   # 手で直したもの・控えの無いものも入れ替える（この版に無いものは消す）
```

- **手で直した skill は上書きしません。**置いたときの中身のハッシュを `.claude/jimble-skills.properties` に控えていて、
  控えと同じ（jimble が置いたまま）なら入れ替え、違えば触りません
- **控えの無い skill**（控えを書くようになる前の `jimble new` で置いたもの）も、直したかどうか分からないので触りません。
  直していなければ `--overwrite` で入れ替えてください
- **この版で増えた skill は足し、この版で無くなった skill は消します**（2.7.8）。skill を分けたり名前を変えたりした版でも、
  流すだけで揃います。消すのは控えと同じ（jimble が置いたまま）ものだけで、手で直してあれば消さずに「古い」と知らせ続けます
  （`--overwrite` なら消します）。控えに無い skill（アプリが自分で置いたもの）は見ません
- **アプリ固有の決まりは skill ではなく `AGENTS.md` に書きます。**skill を直すと、次の版に揃えられなくなります
- 揃えたら `.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください
- `AGENTS.md` / `CLAUDE.md` は**無ければ置き、あれば触りません**（`CLAUDE.md` は `@AGENTS.md` と書いて読み込むだけ）
- Codex の入口 `.agents/skills/jimble-guide/SKILL.md` も、無ければ置きます。共通の `.claude/skills/` を案内するだけなので、規則の写しは増えません。これもコミットしてください
- 既存の `AGENTS.md` があるアプリは、`.claude/skills/jimble/SKILL.md` への案内と `./gradlew test jimbleCheck` の手順を追記してください。入口ファイルは `--overwrite` でも上書きしません
- 控えには、配置した内容と更新先で期待する内容のハッシュを別々に持ちます。更新を保留した skill は、全体の版が揃っても `jimbleCheck` の J502 で継続して知らせます。差分を確認してアプリの決まりを `AGENTS.md` へ移し、必要なら `--overwrite` で揃えます

### jimbleCheck

**動かしても黙って間違えるもの**だけを見ます（起動時に落ちて直し方を言うものは見ません）。
`ERROR` が1つでもあれば落ち、`WARN` だけなら落ちません。

```
[J903 WARN] src/main/java/demo/PostController.java:83  isError() は 2.0 で無くなった（DB の失敗は SqlExecuteException）
    直し方: db.transaction(...) の中なら確定しないことで守られる。分岐したいのは一意制約くらいなので DuplicateKeyException で受ける
    詳しく: https://jimble.io/ja/migrate-2.md
```

| 規則 | 重さ | 見るもの |
| --- | --- | --- |
| J101 | ERROR | `context.request().getString(...)` など（`Request` は `Data` ではない。`bodyAll()` を通す）。`Request` を変数に入れたものも見る |
| J102 | WARN | `path(...)` のブロックに `before` / `after` があるのに、ルートが1つも無い（フィルタは書いたブロックのルートにしか付かず、何にも効かない。`path("/mcp", () -> before(...))` の形） |
| J103 | WARN | `after(...)` の中で Cookie（`cookies().put` など）やヘッダ（`setResponseHeader` など）を足している（応答を送ったあとに走るので届かず、例外はログに出るだけ）。`isSent()` を見ているものは出さない |
| J201 | WARN | 設定の `${ENV}` に `?` が無い（環境変数が無い環境で起動時に落ちる） |
| J202 | ERROR | `${?ENV}` の行のあとで同じキーを書き直している（環境変数が効かない） |
| J203 | WARN | `application.conf` や本番のファイルに `cookie.secure = false`（本番も引き継ぎ、Cookie が http でも送られる。`application.local.conf` にだけ書く） |
| J204 | WARN | `server.trust_proxy = true` なのに `server.trusted_proxies` も `server.client_ip_header` も無い（中継が2段以上だと、全員が手前の中継の IP に見える） |
| J205 | WARN | `server.tcp_no_delay = false`（分けて書く応答が、同じ接続の 2 回目から 1 回ごとに約 40ms 遅れる。Nagle に頼りたい特別な場合だけ） |
| J301 | ERROR | `Migration.install()` が `DBUtil.load(...)` のあと（マイグレーションが流れない）。**呼ばれる順**で見る（同じファイルのメソッドの中も追う） |
| J302 | ERROR | `BatchRegistry.sync` はあるのに `BatchTables.install` がどこにも無い |
| J303 | ERROR | `BatchRegistry.sync` が `BatchRegistry.add` より前（全部のバッチが `nothing` になる）。J301 と同じく、呼ばれる順で見る |
| J304 | WARN | codegen を使っているのに、MQ の表（`mq_scheduler` など）を `codegen.exclude_tables` に書いていない |
| J305 | ERROR | `System.exit(result.isExecuted() ? 0 : 1)`（`isExecuted()` は「走ったか」。失敗しても 0 で終わる）。変数越し・`if (result.isExecuted()) { System.exit(0); }` も見る。同じメソッドで `completed` / `error` / `canceled` のどれかを見ているか、`exitCode(...)` / `isSuccess()` で終わり方を決めていれば出さない。直し方は `System.exit(result.exitCode(ExitCodePolicy.completed_only))` |
| J401 | ERROR | 外側の `before(Auth::guard)` と、`Auth.REALM` のブロックの中の `Remember.restore`（覚えていても毎回 401） |
| J402 | WARN | `Remember.forgetAll(...)` があって、同じ流れの中で `Auth.revoke` / `revokeOthers` を呼んでいない（ほかの端末のセッションが残る） |
| J403 | WARN | `Lockout.waitSeconds` で読んでから `Lockout.fail` で数え、同じ流れの中で `Lockout.attempt` を使っていない（同時に送られると素通りする） |
| J404 | WARN | `RateLimits.store().consume(...)` で置き場を直に数えている（`RateLimits.tryConsume(...)` にする）。**`tryConsume` は置き場が落ちたとき通す**ので、落ちたら断りたい所はそのままが正しく、`ignore` を書く |
| J501 | WARN | skill が使っている jimble の版のものではない（`jimbleSkills` で揃える） |
| J502 | WARN | 管理対象の skill が欠落・編集済み・更新保留、または廃止された旧 skill が残っている（ファイルごとに確認する） |
| J601 | WARN | `error(...)` のラムダが `getMessage()` を返していて、500 番台かどうかを比べていない（DB の誤りや内部のパスが相手に届く）。ログに書くだけなら出さない |
| J602 | WARN | リクエストの値（`request().body〜()` か、それを入れた・詰め替えた変数）を、許す列を並べずに SQL ビルダーの `apply` / `setRow` / `valueRow` へ渡している |
| J701 | WARN | トランザクションの中の SQL の失敗か、`TransactionException` を捨てる空の `catch`（確定していないのに成功を返す）。`IOException` など、SQL の失敗を受けない `catch` は出さない |
| J702 | ERROR | `try (Tx tx = db.begin())` の中で書いているのに、`commit` / `checkpoint` / `rollback` がどこにも無い（黙って巻き戻る）。読むだけのもの・別の DB への書き込み・`tx` をほかへ渡しているものは出さない |
| J703 | WARN | `db.begin()` を try-with-resources で受けていない（途中の `return` や例外で閉じないまま残る）。`finally` で閉じるもの・`catch` で巻き戻すもの・返すもの・ほかへ渡すもの・フィールドに持つものは出さない |
| J704 | WARN | トランザクションの中の外部通信（JDK の `HttpClient`・`URL`、OkHttp、Apache HttpClient、Jakarta Mail、`Mailer`）。巻き戻せず、相手が遅いあいだロックを握る。確定したあとのものと、MQ の `put()` は出さない |
| J705 | WARN | ループの1件ごとの SELECT（N+1）。**ループの変数が SELECT の引数に流れているときだけ**出す（出さないものは下） |
| J706 | WARN | 捨てると意味が無い結果を捨てている：実行していない `SQL.update(...)` など、`RateLimits.tryConsume`・`Lockout.attempt`・検査の `errors` |
| J707 | WARN | `Dsl.exists` / `Dsl.notExists` の副問い合わせに、外の表との結びつきが無い（1件でもあれば外の行が全部当たる）。条件を変数で渡しているもの・別名を付けた表は出さない |
| J708 | WARN | ビルダーで引いた行を `row.getString("title")` のように列の名前の文字で読んでいる（結果は表の名前で入れ子なので、黙って `null`）。その列が引いている表にあるときだけ出す |

**J705 が出さないもの**：`in(...)` でまとめて読む分割、`offset` やページングで進むもの、DB を順に回すもの、
`forUpdate` で1件ずつロックするもの、`selectCached`、別のスレッドへ渡した仕事、`while`、ループの中の更新、
表の名前などを SQL の文に埋めるもの、引いたら必ずループを抜けるもの。

**J702・J704・J705 はテストのソースを見ません**（わざと巻き戻す後始末や、決まった数件を回すことが多いため）。

**1.x の書き方で、2.0 で消えたもの・型や意味が変わったもの**も出します（どれも WARN。書き換え先は [2.0 への移行](./migrate-2)）。

| 規則 | 見るもの |
| --- | --- |
| J801 | `new DBTransaction(...)` / `DBTransaction.transaction(...)`（2.0 で消えた） |
| J802 | DB の `beginTransaction()` / `commitEndTransaction()` / `rollbackEndTransaction()` / `endTransaction()`（2.0 で消えた） |
| J803 | `Router x = router.path("/x")`（2.0 で消えた。ブロックの `path("/x", r -> { ... })` にする） |
| J804 | 列の `subtract(...)`（2.0 で消えた。割り算を出していた） |
| J805 | `Dsl.or(...)` / `Dsl.and(...)`（2.0 で消えた。`Dsl.anyOf` / `Dsl.allOf` にする） |
| J806 | `cookies().put(cookie)`（2.0 で消えた。署名しなかった） |
| J807 | `eq(null)` / `not(null)`（2.0 で例外。`is_null()` / `is_not_null()` にする） |
| J808 | 文字列 `"now()"`（2.0 ではただの文字列。`Dsl.now()` にする） |
| J810 | `long id = db.insert(...)`（2.0 の `insert` は値を返さない。`insertKey` にする）。受け手が jimble の `DB` / `Tx` のときだけ（`ClientRepository.insert(db, ...)` のようなアプリのクラスの呼び出しは出さない） |
| J901 | `Data row = db.select(...)` / `selectCached(...)`（2.0 は `Optional<Data>`。`.orElse(...)` などで受けているものは出さない） |
| J902 | `if (!db.execute(...))` / `boolean x = db.execute(...)`（2.0 は件数を返し、失敗は例外） |
| J903 | `db.isError()`（2.0 で無くなった）。受け手が jimble の `DB` のときだけ（自分で作ったクラスの `isError()` は出さない） |
| J904 | `DBUtil.load` / `DBLock.lock` / `DBLock.create` の戻り値を `if (!...)` などで見ている（2.0 は値を返さず、失敗は例外） |
| J905 | `RedisLock.tryLock(...)`（2.0 は `Optional<RedisLockResult>`。`Optional` で受けているものは出さない） |
| J906 | `selectOrThrow` / `selectListOrThrow` / `insertNoReturnKey`（2.0 で非推奨） |
| J907 | `session().data().put(...)`（と `putData` / `remove` / `clear` / `putAll`。2.0 で例外） |

J8xx と J9xx は**いつも出します**。`--target=2.0` は 1.5 のころのスクリプトがそのまま動くように受け付けますが、何もしません。

> [!NOTE]
> **誤検知は、その行か前の行に `// jimble-check:ignore J101` と書けば出なくなります**
> （設定ファイルは `# jimble-check:ignore J201`）。

#### 読み方と、確かめられなかったこと

3.4.0 から、J1xx・J3xx・J4xx・J6xx・J7xx は Java を**構文木と型**で見ます（JDK 付属のコンパイラを使い、依存は増やしません）。
アプリの toolchain の JDK で別プロセスを立てるので、Gradle を動かす JDK が古くても Java 25 のソースを読めます。

- **コンパイルが通らなくても動きます。**自分や隣のモジュールのコンパイルも、codegen も待ちません。
  隣のモジュールの型は、コンパイル済みのものか、無ければソースから取ります
- **型が分からない所は、名前だけで見ます。**分からなかったことは必ず出します（指摘が 0 件のときも）。
  これだけではタスクは落ちません

```
[確かめられなかったこと] 1 件（型の分からない呼び出しは 2 / 310。コンパイルが通るようにするか、生成コードを作ってから流すと減る）
    src/main/java/demo/PostController.java:41  型の分からない呼び出しが 2 件ある（名前だけで見た）
```

- 順番や流れを追うのは**同じファイルの中**だけです。**J704 と J705 だけは、同じモジュールの別のクラスも2段まで追い**、
  呼び出し元の行に `Notice.order → Gateway.post → HttpClient.send` のような経路をつけて出します
  （インターフェースの先・隣のモジュールの中・コンストラクタの中は追いません）
- J8xx・J9xx は、コンパイルが通らない 1.x のコードが相手なので、型に頼らず文字の形で見ます

#### アプリの決まりを足す

3.4.0 から、アプリごとの大事な決まりを `build.gradle.kts` に宣言できます。AI への注意書きと違い、守らなければ落ちます。

```kotlin
jimbleCheck {
	// tenant_id を持つ表の SELECT・UPDATE・DELETE には、tenant_id の条件が要る
	requiredColumn("tenant") {
		column = "tenant_id"
		excludeTables("plan", "prefecture")   // 表の名前か、生成コードのクラス（パッケージつき）
		excludePackages("demo.admin")         // 下のパッケージも含む
		undecidedLevel = "ERROR"              // 確かめられないものも落とす（3.5.0 から。既定は "WARN"）
	}
	// 論理削除にも使える
	requiredColumn("alive") {
		column = "deleted_at"
		level = "WARN"                        // 既定は "ERROR"
	}
	// 直接呼ばない決まりのメソッド
	forbiddenCall("mail") {
		method = "io.jimble.util.mail.Mailer#send"
		message = "demo.mail.MailService.send を使う（送信の記録が残る）"
		excludeClasses("demo.mail.MailService")
		excludePackages("demo.batch.mail")
	}
}
```

付けた名前が番号になります。`[app:tenant ERROR]` と出て、抑止は `// jimble-check:ignore app:tenant` です。
宣言はモジュールごとです。**無い列・表・クラス・メソッド・パッケージを書くと、エラーで落ちます**（綴りを間違えた規則は何も見つけないため）。
生成コードがまだ無いときも、列を確かめられないので落ちます。

> [!WARNING]
> **これだけでテナントの分離は保証されません。**よくある書き忘れを早く見つけるためのものです。
> 比べている値が正しいテナントのものかは見ません。下の「見ないもの」もあります。
> テナントをまたいで見えないことのテストと合わせて使ってください。

**`requiredColumn` の判断**（`post` と `comment` の両方が `tenant_id` を持つとき）

| 書き方 | 判断 |
| --- | --- |
| `Post.tenant_id.eq(t)` と `Comment.tenant_id.eq(t)` | 通る |
| `Post.tenant_id.eq(t)` と `Comment.tenant_id.eq(Post.tenant_id)` | 通る（条件のある表と、同じ列で結んでいる） |
| `Post.tenant_id.eq(t)` だけで、`Comment.post_id.eq(Post.id)` で結合 | `comment` を指摘 |
| `Comment.tenant_id.eq(Post.tenant_id)` だけ | 両方を指摘（どのテナントか決まっていない） |
| `LEFT JOIN` の `on` に、元の表の条件 | 元の表を指摘（`on` では元の表の行は減らない） |
| `Post.tenant_id.eq(t).or(...)` | 指摘（絞れていない）。`Dsl.anyOf(a, b).and(Post.tenant_id.eq(t))` は通る |
| `Post.tenant_id.eq(context.tenantId())`・`Post.tenant_id.eq(row.getLong(Post.tenant_id))` | 通る（値の式の形は問わない） |
| `Post.id.eq(row.getLong(Post.id))` だけ | 指摘（`Post.id.eq(id)` と同じ） |
| `Post.id.in(SQL.select(...).from(...).where(...))` だけ | 指摘（副問い合わせの中の条件は、外の表を絞らない） |

副問い合わせと `EXISTS` の中の表も、同じように1つずつ見ます。
変数に入れたビルダーは、**実行した所ごとに、そこまでに付いた条件**で判断します（条件を足す前に実行していれば指摘）。
値との比較なら種類は問いません。`deleted_at` は `is_null()` でも `is_not_null()`（ごみ箱の画面）でも通り、`tenant_id.not(x)` も通ります。

**確かめられないもの**は、違反と分けて出します。`undecidedLevel` を書かなければ、これだけでは落ちません。

```
[app:tenant 確かめられない] 1 件（条件を同じ文に直接書くと確かめられる。目で確かめたものは // jimble-check:ignore app:tenant で消せる）
    src/main/java/demo/PostRepository.java:24  Post に tenant_id の条件があるか分からない（条件を変数やメソッドで組み立てていて、中が見えない）
```

- 1度だけ値を入れて書き換えていない変数と、同じモジュールの `return 条件;` だけのメソッドは、中まで追います
- 比べる**値**は、変数でもメソッドの戻り値でも計算でもかまいません。列が分かれば、その列の条件として判断します（3.5.0 から。3.4.0 では `eq(row.getLong(Post.id))` のように値の式の中に列があると、確かめられないと出していました）
- 条件そのものを返すメソッド（`return 条件;` だけのものを除く）・リストに足していく条件・引数で受けた条件・`where(Data)`・`apply(Data)`・分岐の中だけの条件・子のクラスが上書きしているメソッド・`eq` のほかで列と比べた条件・列を含む式と比べた条件（`eq(Dsl.lower(Post.title))`）・左辺が `Dsl` の式で列と比べた条件（`Dsl.lower(Post.title).eq(Post.body)`。値と比べていれば通ります）・外の表の列と結んだ副問い合わせとの比較・組み立て途中のビルダーを返すメソッドは、確かめられません
- **必須の列の条件を同じ文に直接書けば、ほかに見えない条件があっても通ります。**そう書くのがいちばん確実です

ビルダーをほかのメソッドへ渡している文などは、条件を忘れていても違反とは言い切れません。
**見落としたくない列には `undecidedLevel = "ERROR"` を書いてください**（3.5.0 から）。1 件でもあれば落ち、どの文かを省かずに出します。

```
[app:tenant 確かめられない ERROR] src/main/java/demo/PostRepository.java:24  Post に tenant_id の条件があるか分からない（ビルダーをほかで組み立てているか、ほかへ渡している）
    直し方: 同じ文の where に、Post.tenant_id の比較を直接書く。目で確かめたものは、その行か前の行に // jimble-check:ignore app:tenant と書く
```

`ignore` を書いた文は数えません。`"WARN"`（既定）なら出すだけです。違反の重さの `level` とは別に決まります。

**見ないもの**

- **文字列で書いた SQL**（`db.selectList("SELECT ...")`・`new FreeSQL(...)`・`SQL.sub` の外から文字で指した列）
- `INSERT`（`INSERT` に渡す `SELECT` は見る）
- テストのソース（`forbiddenCall` も）

`forbiddenCall` は、引数の違う同じ名前のメソッドと、メソッド参照（`Mailer::send`）も見ます。
そのクラス自身の中と、リフレクションでの呼び出しは見ません。

#### 機械で読む（JSON）

同じ内容を `build/reports/jimble/jimbleCheck.json` に毎回書きます（`ERROR` で落ちるときも）。

```json
{
  "format": 1,
  "project": ":app",
  "jimble": "3.6.0",
  "result": "failed",
  "notChecked": ["compile", "test", "database"],
  "summary": { "error": 1, "warn": 0, "files": 42, "calls": 310, "unresolvedCalls": 2 },
  "findings": [
    { "rule": "J301", "level": "ERROR", "file": "src/main/java/demo/Boot.java", "line": 12, "message": "…", "fix": "…", "url": "https://jimble.io/ja/codegen.md" }
  ],
  "unverified": [
    { "rule": "", "file": "src/main/java/demo/PostController.java", "line": 41, "calls": 2, "reason": "…" }
  ],
  "declarationErrors": []
}
```

`result` は `passed` / `failed` / `incomplete` です（3.6.0 から）。**`unverified` が残っていれば、タスクが通っても `incomplete`** です。
`file` はプロジェクトからの相対パスです。ファイルや行に依らないものは `""` と `0` になります。
`unverified` の `rule` は、アプリの規則で確かめられなかったときだけ `app:tenant` のように入ります。`declarationErrors` は宣言の間違いです。
`undecidedLevel = "ERROR"` で落とすものには、`"level": "ERROR"` と `"fix"` が付きます。違反ではないので、`findings` にも `summary.error` にも入りません。
`format` は、項目を消すか意味を変えるときに上げます（足すだけなら上げません）。

#### check / build でも流す

3.6.0 から、`./gradlew check`（と `build`）に載せられます。

```kotlin
jimbleCheck {
	runOnCheck = true
}
```

- **既定は `false`** です。版を上げただけで、今まで通っていた `build` が落ちることはありません。`jimble new` の雛形は `true` です
- 既存のアプリは、先に `./gradlew jimbleCheck` を流して `ERROR` を直してから書いてください。書いたあとは、`ERROR` があると `check` と `build` が落ちます（`WARN` は落ちません）
- 単独の `jimbleCheck` は、`true` でもコンパイルも DB も待ちません

#### 何を確かめたかを見る

jimble のプラグインを当てたプロジェクトは、コンパイル・テスト・静的解析・DB の確認のどれかを流すたびに、
**その実行で何を確かめたか**を `build/reports/jimble/verification.json` に書きます（3.6.0 から）。

```json
{
  "format": 1,
  "project": ":app",
  "result": "incomplete",
  "steps": {
    "compile": { "result": "passed", "tasks": { ":app:compileJava": "executed", ":app:compileTestJava": "up_to_date" } },
    "test": { "result": "incomplete", "tasks": { ":app:dbTest": "not_run", ":app:test": "executed" } },
    "staticAnalysis": { "result": "passed", "tasks": { ":app:jimbleCheck": "executed" } },
    "database": { "result": "not_configured", "tasks": {  } }
  },
  "databaseWrites": []
}
```

| `result` | 意味 |
|---|---|
| `passed` | 確かめて、直すものが無かった |
| `failed` | 直すものがある・タスクが落ちた |
| `incomplete` | 一部を確かめられなかった（`jimbleCheck` の `unverified`・流していないタスク・`--tests` や `filter` での絞り込み・`ignoreFailures`） |
| `not_run` | この実行では確かめていない（テストが1つも無いときも） |
| `not_configured` | 確かめるものを置いていない（`io.jimble.db` を当てていない、など） |

**全体の `result` は、流していない段階が1つでもあれば `passed` になりません。**
書くのは最後の1回分だけです。`databaseWrites` は、その実行で DB を書き換えたタスク（`migrate`）です。

### jimbleInfo

開発しているアプリの様子を、AI や道具が読める JSON で `build/reports/jimble/jimbleInfo.json` に書きます（3.6.0 から）。

```bash
./gradlew jimbleInfo
```

**アプリを動かしません。**`main` も `App` のコンストラクタも呼ばず、DB にも繋がず、コンパイルも待ちません。

| 項目 | 中身 |
|---|---|
| `build` / `dependencies` | jimble・Gradle・Java の版、外部の依存の版 |
| `conf` | 読んだファイル、環境、書いてある設定のキーと場所、[書き間違い](config.md)。**文字列の値は出しません** |
| `generated` | テンプレートとテーブルクラスがあるか。DB と合っているかは分かりません |
| `verification` | 前の `verification.json` と `jimbleCheck.json`。そのあとに、このモジュールか、依存する隣のモジュールのソース・ビルドの設定を直していれば `stale` |
| `commands` | 確かめるためのコマンドと、DB に触るか（`none` / `reads` / `writes`。隣のモジュールの `migrate` が流れるなら `writes`） |
| `unresolvedDependencies` | 解決できなかった依存 |
| `app` | 起動の様子（`not_started` / `building` / `build_failed` / `start_failed` / `running` / `stopped`）。`running` のときだけ、ルート・属性・フィルタが入ります |

- 分からないものは `status`（`not_available` / `not_run` / `not_started` など）で書きます。隣のモジュールとして jimble を取り込んでいるときは、`conf` は `not_available` です
- **ルートは、`jimbleRun` で動いているアプリが自分で `build/` に書いたもの**です。HTTP の口は増えません
- 属性の値は、真偽・列挙と、jimble の権限の名前（`Auth.ROLE` など）だけを出します。ほかは型の名前までです
- パスやフィルタの名前から、認証しているか・何を受け取るかは決められません（`notDescribed`）

テストなど、アプリを自分で組み立てた所では `io.jimble.web.server.AppInfo.of(new App())` で同じルートの情報が取れます。
