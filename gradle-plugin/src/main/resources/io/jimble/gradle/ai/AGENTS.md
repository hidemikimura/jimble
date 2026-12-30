# AI への案内

このリポジトリは **jimble**（Java 25 の Web フレームワーク）で書いたアプリです。
**注釈も DI も無い**ので、Spring の書き方（`@RestController` / `@Autowired` / `@Transactional` など）は通りません。

## 書く前に

- **`.claude/skills/jimble/SKILL.md` を読む。**DB は `jimble-db`、Web は `jimble-web`、バッチと MQ は `jimble-batch`、テストは `jimble-test` の skill から、
  案内に従って分野ごとの skill（`jimble-db-tx` など）を読む
- Codex 向けの入口は `.agents/skills/jimble-guide/SKILL.md`。詳細な規則は上記の共通 skill を使う
- **推測で書かない。**全ページが Markdown で取れる：目次 <https://jimble.io/ja/llms.txt>、個別は `https://jimble.io/ja/<名前>.md`
- 使っている jimble の版は `build.gradle.kts` の `io.jimble` の版。版で挙動が変わることがあるので、
  変更は <https://github.com/hidemikimura/jimble/blob/main/CHANGELOG.md> を見る

- **`./gradlew jimbleInfo`** で、版・設定のキー・生成物・確かめ方・起動の様子が `build/reports/jimble/jimbleInfo.json` に出る（アプリは動かさない。ルートは `jimbleRun` で動いているあいだだけ）

## 書いたあとに

- **`./gradlew test jimbleCheck`** で、テストと既知の落とし穴を確かめる。診断は `build/reports/jimble/jimbleCheck.json` にも出る。解析できなかった箇所（`unverified`）も確認する
- 何を確かめたかは `build/reports/jimble/verification.json`（コンパイル・テスト・静的解析・DB）。`not_run` と `incomplete` は合格ではない
- jimble の版を上げたら **`./gradlew jimbleSkills`** で skill をその版に揃える
  （手で直した skill は上書きしない。アプリ固有のことは skill を直さず、下の「このアプリの決まり」に書く）
- `J502` が出たら、欠落・編集済み・廃止された旧 skill の差分を確認する。書き足しはこのファイルへ移し、必要なら `./gradlew jimbleSkills --overwrite` で揃える

## このアプリの決まり

（アプリ固有の決まりはここに書き足す。必須の列の条件と、直接呼ばないメソッドは、`build.gradle.kts` の `jimbleCheck { }` に宣言すると機械で確かめられる：<https://jimble.io/ja/gradle.md>）
