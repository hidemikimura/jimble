# AI利用性改善（R01〜R12）の状態

作業ブランチ: `worktree-agent-a7ac17fbaa1dd4f9c`（`feat/ai-usability` を取り込み済み。push していない）

| ID | 状態 | 主な変更ファイル |
|---|---|---|
| R01 | 実装済み・統合後は未検証 | `jimble-web/.../validation/`、`jimble-core` の例外、`WebConfSchema` |
| R02 | 実装済み・統合後は未検証 | `jimble-web/.../input/`、`ValidationRule`、雛形 `App.java.txt` |
| R03 | 実装済み・統合後は未検証 | `ThreadManager`、`VirtualThreadManager`、`MqQueue` |
| R04 | 実装済み・統合後は未検証 | `jimble-db/.../generator/`、`Data`、`examples/approval-data` |
| R05 | 実装済み・統合後は未検証 | `jimble-mcp`（`JsonSchema`・`McpDispatch`・`McpConf`） |
| R06 | 実装済み・統合後は未検証 | `jimble-util/.../conf/`、各 `*ConfSchema`、`ConfSchemaDriftTest` |
| R07 | 実装済み・統合後は未検証 | `gradle-plugin/.../ai/Verification*`、`JimbleCheckExtension`、雛形 `build.gradle.kts.txt` |
| R08 | 実装済み・統合後は未検証 | `DBUtil.loadReadOnly`、`JimbleDbPlugin`、`CodegenCheckTask`、`ci.yml` |
| R09 | 実装済み・統合後は未検証 | `Data`（find / getOrCreate） |
| R10 | 実装済み・統合後は未検証 | `gradle-plugin/.../info/`、`AppInfo`、`ConfInfoMain` |
| R11 | 実装済み・未検証 | `jimble-core/.../lifecycle/Startup`、`jimble-test/.../TestFixture`、例の `Bootstrap` と結合テスト、雛形 |
| R12 | 実装済み・統合後は未検証 | `BatchResult`、`ExitCodePolicy`、J305 |

## 実行済みの検証

統合前（それぞれの作業ツリー）: 各担当の `build`・`-p gradle-plugin build`、R04・R08 の `:jimble-db:dbTest`・`:jimble-db:pgTest`・`:examples:approval-data:pgTest` は成功。

## 次の作業

統合後の全体ビルド、DB 結合テスト、生成アプリでの確認、レビューの指摘の反映。
