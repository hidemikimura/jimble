---
title: The jimble command
summary: Installing it, and new / migrate / codegen
section: Development
order: 1
---

# The jimble command

```
使い方: jimble <コマンド>

  new <name>              プロジェクトの雛形を作る
  migrate                 未適用のマイグレーションを適用する（DB: 書込みあり）
  migrateCheck            当たっているかを確かめる（DB: 読取りのみ）
  codegen <source root>   テーブル定義のコードを生成する（例: src/main/java。DB: 書込みあり）
  codegenReadOnly <source root>
                          いまの DB から生成する（DB: 読取りのみ。未適用があれば警告）
  version                 版を表示する
```

The help text prints in Japanese. What each command does:

| Command | What it does |
|---|---|
| `new <name>` | Write a project skeleton |
| `migrate` | Apply the migrations that have not been applied yet |
| `migrateCheck` | Check that the migrations have been applied (reads the DB only) |
| `codegen <source root>` | Generate the table definition code (`src/main/java`, say). Writes to the DB: connecting creates the database and the framework tables if they are missing |
| `codegenReadOnly <source root>` | Generate from the DB as it is now, reading only. Warns about pending migrations (since 3.6.0; see [From the CLI](./codegen#from-the-cli)) |
| `version` | Print the version |

## Installing it

**Build it from the jimble repository and put it on your PATH.**

```bash
git clone https://github.com/hidemikimura/jimble.git
cd jimble
./gradlew :jimble-cli:installDist
export PATH="$PWD/jimble-cli/build/install/jimble/bin:$PATH"
```

> [!NOTE]
> **The CLI is in jimble's repository (`repo.jimble.io`), but it will not run as it is** — the
> `io.jimble:jimble-cli` jar has no `Main-Class`, so `java -jar` does nothing.
> Build it from the repository.
>
> **You can start without the CLI.** Everything `jimble new` writes is spelled out in
> "Writing it from scratch" on the [Gradle plugins](./gradle) page, and `migrate` and
> `codegen` also run as Gradle tasks (`./gradlew migrate` / `./gradlew codegen`).

```bash
$ jimble version
jimble 3.6.2-SNAPSHOT
```

If you would rather not type that every time, add the `export` above to your
`~/.zshrc`, or make a link.

```bash
ln -sf "$PWD/jimble-cli/build/install/jimble/bin/jimble" /usr/local/bin/jimble
```

> [!WARN]
> **`java` has to resolve to Java 25.**
> The launch script uses `JAVA_HOME`, or `java` from your PATH, so an older Java
> gives you `UnsupportedClassVersionError`.
> Building the project it generates also needs **Gradle 9 or later**.

> [!TRAP]
> **Change jimble and you have to run `installDist` again.**
> What runs is the copy under `build/install/`, so
> **editing the source alone changes nothing.**

### Using a jimble you built yourself

The `build.gradle.kts` that `jimble new` writes points at **the version the CLI
was built from**. If that version is not published (`3.6.2-SNAPSHOT`, say),
**publish it locally first**.

```bash
./gradlew publishToMavenLocal
./gradlew -p gradle-plugin publishToMavenLocal
```

The skeleton's `settings.gradle.kts` already looks at `mavenLocal()` first (since 2.2.4 it takes only jimble's own artifacts, `io.jimble…`, from there).
If you only ever use published versions, you do not need any of this.

## jimble new

```bash
jimble new my-blog
```

What you get:

```
my-blog/
	settings.gradle.kts
	build.gradle.kts
	gradle.properties
	.gitignore
	README.md
	src/main/java/myblog/App.java
	src/test/java/myblog/AppTest.java
	src/main/jte/myblog/index.jte
	conf/application.conf
	conf/logback.xml
	conf/migration/my_blog/001_create_note.sql.example
	AGENTS.md
	CLAUDE.md
	.agents/skills/jimble-guide/SKILL.md   (Codex entry; points to the common skills)
	.claude/skills/jimble/SKILL.md          (the entry point; points to the others)
	.claude/skills/jimble-*/SKILL.md        (one per area: web, DB, batch, MQ, config, ...)
	.claude/jimble-skills.properties
```

**It also places guidance for AI assistants** (`AGENTS.md`, a `CLAUDE.md` that only loads it, and the skills under
`.claude/skills/`). Codex uses `.agents/skills/jimble-guide/SKILL.md` to find the same skills.
`.claude/jimble-skills.properties` records what was placed, so that after you upgrade jimble,
`./gradlew jimbleSkills` only replaces the skills nobody edited ([Gradle plugins](./gradle)).

**It does not create empty directories.** Create them when you need them.
Anything ending in `.example` becomes live once you rename it.

Rules for the name:

- Lowercase letters, digits, `-` and `_`
- It starts with a letter
- **The package name is the name with only letters and digits kept** (`my-blog` → `myblog`)
- **The DB name is the name with everything else turned into `_`** (`my-blog` → `my_blog`)
- Java reserved words, and names of directories that already exist, are refused

The error message tells you why.

> [!NOTE]
> **What comes out needs neither a DB nor Redis.** Build it and start it without
> touching anything.
> When you do want them, you uncomment the lines already sitting in
> `build.gradle.kts` and `application.conf`.

## What to do next

```bash
cd my-blog
gradle wrapper --gradle-version 9.7.1   # set up the Gradle wrapper (once)
./gradlew run           # start it
./gradlew jimbleRun     # start it with hot reload
```

```
$ curl http://localhost:9000/hello
{"message":"hello, jimble"}
```

## migrate / codegen

**Inside a project, you call these through Gradle.**

```bash
./gradlew migrate
./gradlew codegen
```

Add the `io.jimble.db` plugin and `migrate → codegen` is wired in front of
`compileJava` for you.

What they do is in [Migrations and code generation](./codegen); the tasks and
their settings are in [the Gradle plugins](./gradle).

> [!TRAP]
> **Running `jimble migrate` / `jimble codegen` bare does not work.**
> Both of them **look up the configuration (`application.conf`) and the migration
> SQL on the classpath**, so your application's resources have to be visible.
> Where Gradle is not available — CI, production — add the jar to the classpath
> and call it there.
>
> ```bash
> java -cp app.jar io.jimble.db.cli.JimbleDbCli migrate
> ```

For the options that apply to databases lined up side by side (`--data-source`,
`--migration-dir`, `--parallel`, `--keep-going`) and for `migrateCheck`, see
[Applying to databases lined up side by side](./codegen#applying-to-databases-lined-up-side-by-side).

## Checking the version

```bash
jimble version
```

It reads `Implementation-Version` out of the jar.
**The jimble version the skeleton points at is this same one** — nothing is
written by hand.
