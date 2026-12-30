# jimble 本体を変更するAIへの案内

ここは Java 25 の Web フレームワーク jimble 自体のリポジトリです。生成アプリとはビルドと検証の範囲が異なります。

## 読むもの

- 利用者向けAPIや例を変更するときは `.claude/skills/jimble/SKILL.md` と該当分野の skill を読みます。注釈・DI・クラスパス走査を使わず、登録はコードに明示します。
- 公開ドキュメントの原稿は `docs/site/ja/` と `docs/site/en/`。APIの変更は両言語、該当 skill、`CHANGELOG.md` に反映します。
- 依存の版は `gradle/libs.versions.toml`、公開版の変更履歴は `CHANGELOG.md` を確認します。main には未公開の変更が含まれます。
- skill 本体の原本は `.claude/skills/`。CLI と Gradle プラグインへビルド時に同梱されます。`.agents/skills/jimble-guide/` は同じ原本を案内する入口です。

## 構成

- `jimble-core` は実行の基盤、`jimble-util` は設定・Data等、`jimble-db` はDB、`jimble-web` はHTTPを扱います。`jimble-json` と `jimble-converter` は独立した部品です。
- `gradle-plugin/` と `build-logic/` は別ビルドです。本体のビルドと同時に走らせず、出力先を競合させないでください。
- `jimble-cli/` は雛形、`jimble-test/` はアプリ用テスト部品、`examples/` は実行例です。codegenの生成物はコミットします。

## 検証

JDK 25 と同梱の `./gradlew` を使います。変更範囲に応じて以下を実行し、実施した範囲を報告します。

| 変更範囲 | コマンド |
|---|---|
| 本体のJavaコード | `./gradlew :<モジュール>:test :<モジュール>:javadoc` |
| Gradleプラグイン・skill更新 | `./gradlew -p gradle-plugin build` |
| CLI・雛形・AIへの入口 | `./gradlew :jimble-cli:test :jimble-docs:test :jimble-docs:site` |
| 広い変更の最終確認（DB不要） | `./gradlew build :jimble-docs:site` |

DB結合テストは通常のビルドから分離しています。接続先と準備手順は `README.md` と `.github/workflows/ci.yml` を確認し、必要な場合だけ対象の `dbTest` / `pgTest` を実行します。

文書のJava例は可能なら実コードの `docs:begin` / `docs:end` から抜粋します。生成アプリの動作は、そのアプリで `./gradlew test jimbleCheck` を実行して確かめます。
