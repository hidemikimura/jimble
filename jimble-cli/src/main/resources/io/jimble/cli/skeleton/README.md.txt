# __NAME__

[jimble](https://jimble.io) で作った Web アプリケーション。

## 要るもの

- **Java 25**
- **Gradle 9 以上**（`gradle wrapper` で用意すれば以降は `./gradlew` でよい）

## 動かす

```bash
./gradlew run
```

```bash
curl http://localhost:9000/hello
open http://localhost:9000/
```

## 直しながら動かす

```bash
./gradlew jimbleRun
```

`http://localhost:9000` を開く。ソースやテンプレートを直してリロードすれば、
作り直してから応える。ビルドに失敗したらブラウザにその内容が出る。

## テストする

```bash
./gradlew test
```

`src/test/java/__PACKAGE_PATH__/AppTest.java` が、本物のサーバーを空いたポートで立てて叩く。
書き方は <https://jimble.io/ja/testing.md>。

## どこに何があるか

```
src/main/java/__PACKAGE_PATH__/App.java   ルート定義とエントリポイント
src/main/jte/__PACKAGE_PATH__/            テンプレート（jte）
conf/application.conf                     設定（クラスパスのリソースとして jar にも入る）
```

**ルートは `App.java` の初期化ブロックに上から書く。**
アノテーションもDIも使わない。上から読めば何が動くか分かる状態を保つこと。

## DB を使う

1. `application.conf` の `db { ... }` のコメントを外す
2. `build.gradle.kts` の `io.jimble.db` プラグインと JDBC ドライバのコメントを外す
3. `conf/migration/<DB名>/001_xxx.sql` を書く
4. `App.main` の `Migration.install()` と `DBUtil.load(...)` のコメントを外す

```bash
./gradlew migrate    # 未適用のマイグレーションを適用する
./gradlew codegen    # テーブル定義のコードを生成する
```

生成したコードが DB と合っているかは、次で確かめる。

```bash
./gradlew codegenCheckReadOnly     # いまの DB と比べる。DB には書かない（共有の DB・本番の DB はこちら）
./gradlew migrateAndCodegenCheck   # 未適用のマイグレーションを当ててから比べる。DB へ書き込む（CI の使い捨ての DB）
```

ローカルでは `build` が `migrate` → `codegen` → `compileJava` を繋ぐ。
**生成したコードはコミットする。**ローカル以外は DB に繋がずコンパイルできること。

## AI に書かせるとき

`AGENTS.md` がプロジェクトの入口です。詳細な規則は `.claude/skills/` の分野別 skill にあります。
Claude Code 向けには `CLAUDE.md`、Codex 向けには `.agents/skills/jimble-guide/SKILL.md` から同じ規則を案内します。
アプリ固有の決まりは `AGENTS.md` に書いてください。

```bash
./gradlew check              # テストと既知の落とし穴を確認する（何を確かめたかは build/reports/jimble/verification.json）
./gradlew jimbleSkills       # jimble の版を上げたら skill を更新する
```

手で直した skill は上書きしません。編集済み・欠落・廃止された旧 skill は `jimbleCheck` の J502 でも知らせます。
差分を確認し、アプリの決まりを `AGENTS.md` へ移してから、必要なら `jimbleSkills --overwrite` で揃えます。
skill、入口、`.claude/jimble-skills.properties` はコミットしてください。

ドキュメントは Markdown でそのまま取れます。

```
https://jimble.io/ja/llms.txt        目次
https://jimble.io/ja/<名前>.md        個別（routing / sql / auth …）
```

## 覚えておくこと

- **SELECT の結果はテーブル名でネストする。**`row.getData("user").getString("name")`、
  または `row.getString(User.name)`
- **DB の失敗は `SqlExecuteException` などの例外。**`select` の0件は `Optional.empty()`、`selectList` の0件は空のリスト
- **セッションは明示的に `save()` する。**自動保存しない
