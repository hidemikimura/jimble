# AI利用性改善（R01〜R12）の状態

作業ブランチ: `worktree-agent-a7ac17fbaa1dd4f9c`（`feat/ai-usability` を取り込み済み。push していない）

| ID | 状態 | 主な変更ファイル |
|---|---|---|
| R01 | 検証済み | `jimble-web/.../validation/`、`jimble-core` の例外、`WebConfSchema` |
| R02 | 検証済み | `jimble-web/.../input/`、`ValidationRule`、雛形 `App.java.txt` |
| R03 | 検証済み | `ThreadManager`、`VirtualThreadManager`、`MqQueue` |
| R04 | 検証済み | `jimble-db/.../generator/`、`Data`、`examples/approval-data` |
| R05 | 検証済み | `jimble-mcp`（`JsonSchema`・`McpDispatch`・`McpConf`） |
| R06 | 検証済み | `jimble-util/.../conf/`、各 `*ConfSchema`、`ConfSchemaDriftTest` |
| R07 | 検証済み | `gradle-plugin/.../ai/Verification*`、`JimbleCheckExtension`、雛形 `build.gradle.kts.txt` |
| R08 | 検証済み | `DBUtil.loadReadOnly`、`JimbleDbPlugin`、`CodegenCheckTask`、`ci.yml` |
| R09 | 検証済み | `Data`（find / getOrCreate） |
| R10 | 検証済み | `gradle-plugin/.../info/`、`AppInfo`、`ConfInfoMain` |
| R11 | 検証済み | `jimble-core/.../lifecycle/Startup`、`jimble-test/.../TestFixture`、例の `Bootstrap` と結合テスト、雛形 |
| R12 | 検証済み | `BatchResult`、`ExitCodePolicy`、J305 |

## 実行済みの検証（統合後）

| 検証 | 結果 |
|---|---|
| `./gradlew build :jimble-docs:site` | 成功（3,469 件、失敗 0） |
| `./gradlew -p gradle-plugin build` | 成功（186 件、失敗 0） |
| `dbTest`（MariaDB 11.4）：db・mq・batch・web・batch-manager・test・blog | 失敗 0（飛ばし 7） |
| `pgTest`（PostgreSQL 18）：同じ 6 モジュール・blog・approval-auth / data / forms / jobs / list | 失敗 0（飛ばし 9） |
| `migrateAndCodegenCheck`・`codegenCheckReadOnly`（DB を使う例 6 本、PostgreSQL / blog は MariaDB） | 一致 |
| 雛形から作ったアプリの `test jimbleCheck`・`check jimbleInfo` | 成功。設定を書き間違えるとテストが落ちることも確認 |

`OwnBearerNoSessionTest` が、並行して流したときに 1 度だけ `Connection reset` で落ちた。その後の全体ビルドと、単独の 6 回では再現しない。原因は分かっていない。

## 未解決・制約

| ID | 内容 | 影響 | 次の対応 |
|---|---|---|---|
| R05 | MCP の小数は、読んだ時点で `Double` | 桁の多い金額は丸まる | 文字列で受けるか、`exactDecimals` を MCP でも使えるようにする |
| R07 | `migrate`・`codegen` は設定キャッシュに入らない（3.5 から） | `--configuration-cache` と併用できない | タスクが `Project` を持たない形に直す |
| R08 | 読取り専用は接続（セッション）の単位 | PgBouncer のトランザクションモードを通せない | 直に繋ぐ（文書に記載） |
| R10 | `./gradlew :a:jimbleRun :b:jimbleRun --parallel` では、起動の情報が混ざる | 2 つ同時に動かしたときの `jimbleInfo` が当てにならない | 1 つずつ動かす。直すなら起動ごとに渡す |
| R10 | 実際の `jimbleRun` から `jimbleInfo` までを通した自動テストが無い | 書く側と読む側のずれを、片方ずつのテストでしか見つけられない | 結合テストを足す |
| R10 | 隣のビルドとして jimble を取り込むと、設定の情報は `not_available` | この確認方法では、設定の別プロセス読取りを通していない（単体テストのみ） | 公開した jar で確かめる |
| — | 変更した CI は、GitHub 上では動かしていない | | push 後に見る |
