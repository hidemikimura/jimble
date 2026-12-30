---
name: jimble-guide
description: jimble で Java のアプリを書く・直すときの入口。ルート、DB、認証、バッチ、テストの共通 skill と、プロジェクトの AGENTS.md を読む。
---

# jimble の共通 skill を読む

このファイルは Codex 向けの入口です。詳細な規則の原本は `.claude/skills/` にあります。
次のパスはすべてプロジェクトのルートからの相対パスです。

1. `AGENTS.md` と `.claude/skills/jimble/SKILL.md` を読みます。
2. 作業に応じて `.claude/skills/jimble-web/SKILL.md`、`jimble-db/SKILL.md`、
   `jimble-batch/SKILL.md`、`jimble-test/SKILL.md` などを `.claude/skills/` から読み、詳細な skill の案内に従います。
3. 使用する API は skill と実際の依存版で確認し、存在しない API を推測して書きません。
4. アプリの変更後は `./gradlew test jimbleCheck` を実行します。本体の保守ではルートの `AGENTS.md` の検証手順を使います。

アプリ固有の決まりは `AGENTS.md` に書きます。共通 skill は `./gradlew jimbleSkills` で更新します。
