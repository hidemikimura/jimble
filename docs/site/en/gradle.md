---
title: Gradle plugins
summary: Tasks and settings for io.jimble.db / jte / run
section: Development
order: 2
---

# Gradle plugins

There are three. **Add only the ones you need.**

| ID | What it does | Main tasks |
| --- | --- | --- |
| `io.jimble.db` | Runs migrations and code generation in front of `compileJava` | `migrate` / `codegen` / `codegenCheckReadOnly` / `migrateAndCodegenCheck` / `codegenCheck` / `migrateCheck` |
| `io.jimble.jte` | Turns `src/main/jte` into Java in front of `compileJava` | `generateJte` |
| `io.jimble.run` | Hot reload for development | `jimbleRun` |

```kotlin
plugins {
	application
	id("io.jimble.jte") version "3.5.0"
	id("io.jimble.run") version "3.5.0"
	id("io.jimble.db")  version "3.5.0"
}
```

**They are on neither the Plugin Portal nor Maven Central.** They come from jimble's own
repository (`https://repo.jimble.io`), so write it into `settings.gradle.kts` (the `jimble new`
skeleton already has it). jimble used to be published to Maven Central, and those older versions
stay there.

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
> The plugins run **inside the Gradle daemon**, so their bytecode targets Java 17.
> That is separate from your application, which is Java 25.
> **Gradle 9 or later** is required.

## Writing it from scratch

If you are not using `jimble new`, these two files are enough.
**What follows was actually run** (`gradle build` chains
`migrate` → `codegen` → `compileJava`, and `gradle run` starts the app).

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
	id("io.jimble.jte") version "3.5.0"   // if you use src/main/jte
	id("io.jimble.run") version "3.5.0"   // if you want hot reload
	id("io.jimble.db")  version "3.5.0"   // if you use a database
}

repositories {
	maven("https://repo.jimble.io")
	mavenCentral()
}

// jimble is built for Java 25. Without this the dependencies will not resolve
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

// Add conf/ to the resources. Config and migrations are both read from there ([Configuration](./config))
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
> **The toolchain block is required.** Without it you stop at dependency resolution.
>
> ```
> Dependency resolution is looking for a library compatible with JVM runtime version 21,
> but 'io.jimble:jimble-web:3.5.0' is only compatible with JVM runtime version 25 or newer
> ```

## Which artifact to depend on

**You do not write down what comes along for the ride** (add `jimble-web` and you get
`jimble-db` and `jimble-util` too).

| Add this | What it is | What comes with it |
| --- | --- | --- |
| `io.jimble:jimble-web` | Web (Router / Context / Session / templates) | `jimble-db` → `jimble-util` → `jimble-json` / `jimble-converter` / `jimble-core` |
| `io.jimble:jimble-db` | The database layer alone (for a batch or a CLI) | `jimble-util` → `jimble-json` / `jimble-converter` / `jimble-core` |
| `io.jimble:jimble-mq` | MQ | `jimble-db` |
| `io.jimble:jimble-batch` | Batches and the DB scheduler | `jimble-db` / `jimble-mq` |
| `io.jimble:jimble-batch-manager` | The batch admin screen | `jimble-web` / `jimble-batch` |
| `io.jimble:jimble-mcp` | The MCP server | `jimble-web` |
| `io.jimble:jimble-json` | JSON reading and writing alone (when you use nothing else from jimble) | nothing |
| `io.jimble:jimble-converter` | Type conversion alone (between Maps, Beans, records, date-times; when you use nothing else from jimble) | nothing |
| `io.jimble:jimble-test` | The test kit (server, client, logged-in sessions, SQL counting). **Put it in `testImplementation`** ([Testing](./testing)) | `jimble-web` |
| `io.jimble:jimble-otel` | Sends traces to OpenTelemetry (**adds 0.9MB, but only if you add it**) | `jimble-core` |

**You do not need a JDBC driver** — `jimble-db` carries MySQL / MariaDB and PostgreSQL.

## io.jimble.db

```bash
./gradlew migrate                 # apply the SQL that has not been applied
./gradlew migrateCheck            # check that the migrations have been applied (since 2.7.8)
./gradlew codegen                 # build the table definition classes (after migrate)
./gradlew codegenCheckReadOnly    # check the committed generated code against the DB as it is now (since 3.6.0)
./gradlew migrateAndCodegenCheck  # migrate, then check the generated code (since 3.6.0)
./gradlew codegenCheck            # same as migrateAndCodegenCheck (the name used up to 3.5)
```

**Whether the DB is written to is fixed per task.** The descriptions in `./gradlew tasks` and the log at run time say so too, in Japanese (since 3.6.0).

| Task | DB |
| --- | --- |
| `migrate`, `codegen`, `migrateAndCodegenCheck`, `codegenCheck` | **writes** (they run `migrate`; shown as `DB: 書込みあり`) |
| `migrateCheck`, `codegenCheckReadOnly` | read only (neither the database nor the framework tables are created; shown as `DB: 読取りのみ`) |

Use `codegenCheckReadOnly` on a DB you share, and `migrateAndCodegenCheck` on a throwaway DB in CI
([Checking that the generated code is current](./codegen#checking-that-the-generated-code-is-current)).

Pass options to `migrate` and `migrateCheck` through `jimble.migrateArgs`
(since 2.7.8).

```bash
./gradlew migrate -Pjimble.migrateArgs="--migration-dir shop --parallel 4 --keep-going"
```

What the options mean is in
[Applying to databases lined up side by side](./codegen#applying-to-databases-lined-up-side-by-side).

What they do is in [Migrations and code generation](./codegen).

```kotlin
jimble {
	sourceRoot   = "src/main/java"   // where generated code goes
	env          = "local"           // passed to the CLI as -Denv=...
	autoGenerate = true              // wire it in front of compileJava?
}
```

| Property | Default |
| --- | --- |
| `sourceRoot` | `src/main/java` |
| `env` | `-Pjimble.env` → environment variable `ENV` → `local` |
| `autoGenerate` | `-Pjimble.autoGenerate` → **true when `env == "local"`** |

So `migrate → codegen → compileJava` is wired **only locally**.
It is not wired in CI, which compiles straight from the committed generated code.

```bash
./gradlew build -Pjimble.autoGenerate=true    # when you want it wired in CI too
```

> [!NOTE]
> `migrate` and `codegen` **run every time** (they never go up-to-date).
> Gradle cannot see the state of the DB.

> [!TIP]
> Both of them are nothing but a call into the CLI (`io.jimble.db.cli.JimbleDbCli`).
> **No logic lives on the Gradle side**, so in CI or production you can do the
> same thing with the CLI directly.

> [!WARN]
> **This project's own classes are not on that classpath** (resources and
> dependencies only). Put them there and you get a
> `compileJava → codegen → compileJava` cycle.
> The SQL and the configuration are both resources, so this is enough.

When `codegenCheckReadOnly`, `migrateAndCodegenCheck` or `codegenCheck` finds drift, it fails and says this.

```
コミットされている生成物がスキーマと一致しません（2 件）。codegen を実行してコミットしてください。
  生成物が古いです: db/blog_example/table/post/Post.java
  生成物が足りません: db/blog_example/table/tag/Tag.java
```

> In English: "The committed generated code does not match the schema (2 files).
> Run codegen and commit the result." — then, per file, "generated code is stale"
> and "generated code is missing".

## io.jimble.jte

The `.jte` files under `src/main/jte` are **turned into Java**. `compileJava`
compiles them, so **a type error in a template fails the build**
([Templates](./view)).

| Task | Input | Output |
| --- | --- | --- |
| `generateJte` | `src/main/jte` | `build/generated/sources/jte/main/java` |
| `generateTestJte` | `src/test/jte` (**not configurable**) | `build/generated/sources/jte/test/java` |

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
> **Do not change `packageName`.** It is lined up with jte's own default.
> Move it and the templates are not found at runtime.

> [!NOTE]
> The output directory is **wiped completely before every run.**
> Leave the generated code for a deleted template behind and **something you
> thought you deleted compiles and ships in the jar.**

Only the plugin carries the compiler (`gg.jte:jte`).
The application's runtime classpath gets `jte-runtime` and nothing else
(requirement D-27).

## io.jimble.run

```bash
./gradlew jimbleRun
```

How it works and what to watch out for is in [Hot reload](./hot-reload).
This page is the list of settings.

```kotlin
jimbleRun {
	mainClass = "my_blog.App"        // required
}
```

| Property | Default | What it decides |
| --- | --- | --- |
| `mainClass` | **none (required)** | The class that has `main` |
| `port` | `9000` | The proxy port the browser talks to |
| `host` | `"127.0.0.1"` | The address the proxy listens on. **By default only this machine can open it** (since 2.2.3; before that it listened on every interface). Use `"0.0.0.0"` only to try it from a phone or another device |
| `appPort` | `port + 100` | The port the application listens on (the application always listens on `127.0.0.1`) |
| `env` | `"local"` | Passed through as `jimble.env` |
| `buildTasks` | `[":classes"]` | Tasks to run on a change |
| `watchDirs` | none | Extra directories to watch (relative to the root) |
| `excludeDirs` | none | Directories not to watch |
| `watchExtensions` | `.java .jte .html .js .css .conf .xml .properties .yml .sql` | Extensions to watch |
| `restartMode` | `"on_request"` | `on_request` (on the next request) / `immediate` (on save) |
| `quietMillis` | `300` | How long before the changes count as settled |
| `startTimeoutSeconds` | `60` | How long to wait for startup |
| `args` | none | Arguments passed to `main` |

What gets watched is `src`, `conf` (if it exists), and `watchDirs`.

> [!TRAP]
> **A value `restartMode` does not accept fails the build.**
> Before, it silently fell back to `on_request`, so a typo left you with nothing
> but "I configured it and it does nothing".

> [!NOTE]
> There is **no `debug` property and no `jvmArgs` property.**
> The application runs in **the same JVM as Gradle**, so your IDE's debugger
> works as it is.
> To change the heap, use `org.gradle.jvmargs` in `gradle.properties`.

### When the build fails

Nothing stops. **The failure comes out in the browser.**

| What happened | Status |
| --- | --- |
| The rebuild failed | **503** (Gradle's output, verbatim) |
| The application cannot be reached | **502** |
| An exception inside `jimbleRun` | **500** |

Fix it, save, reload, and you carry on.

> [!NOTE]
> The build calls `gradlew` **in a child process** (a running build cannot invoke
> a task of the same project from inside itself).
> If `gradlew` is broken, it says why and falls back to `gradle` from your PATH.

## Tasks for AI assistants

**Every jimble plugin (`io.jimble.jte` / `io.jimble.run` / `io.jimble.db`) adds them.**

| Task | What it does |
| --- | --- |
| `./gradlew jimbleSkills` | Brings `.claude/skills/` in line with **the skills of the jimble version you use**. Places `AGENTS.md` / `CLAUDE.md` if they are missing |
| `./gradlew jimbleCheck` | Finds jimble's **known pitfalls** in your source and configuration, each with a fix and a link to read |
| `./gradlew jimbleInfo` | Writes versions, configuration, generated code, how to verify, and the run state **as JSON**, without running the app or touching a database |

### jimbleSkills

`jimble new` **copies** the skills in, so upgrading jimble leaves the copies behind and your
application's AI keeps reading the old version's explanations. **Run it after you upgrade.**

```bash
./gradlew jimbleSkills
./gradlew jimbleSkills --overwrite   # also replace hand-edited skills and ones with no record (and delete ones this version dropped)
```

- **Hand-edited skills are never overwritten.** The hash of what was placed is recorded in
  `.claude/jimble-skills.properties`; a file that still matches (untouched since jimble placed it) is replaced,
  anything else is left alone
- **Skills with no record** (placed by a `jimble new` from before the record existed) are left alone too, since there is
  no telling whether they were edited. If you did not edit them, use `--overwrite`
- **Skills new in this version are added, and skills this version no longer ships are deleted** (2.7.8). A version that splits
  or renames skills is brought in line just by running the task. Only files that still match the record (untouched since jimble
  placed them) are deleted; an edited one is kept and reported as "old" every time (`--overwrite` deletes it).
  Skills that are not in the record (your application's own) are never looked at
- **Put your application's own rules in `AGENTS.md`, not in the skills.** An edited skill can no longer be brought up to date
- Commit `.claude/skills/` and `.claude/jimble-skills.properties` afterwards
- `AGENTS.md` / `CLAUDE.md` are **placed only if missing, never touched otherwise** (`CLAUDE.md` just says `@AGENTS.md`)
- The Codex entry, `.agents/skills/jimble-guide/SKILL.md`, is also placed if missing. It points to the common `.claude/skills/` rather than duplicating their rules. Commit this entry too
- If the application already has an `AGENTS.md`, add a link to `.claude/skills/jimble/SKILL.md` and the verification command `./gradlew test jimbleCheck`. Existing entry files are preserved even with `--overwrite`
- The record stores the installed hash separately from the hash expected by the update. `jimbleCheck` reports retained, missing and retired skills as J502 even when the recorded version is current. Review the changes, move application rules to `AGENTS.md`, and use `--overwrite` if appropriate

### jimbleCheck

It only looks for things that **go wrong silently at run time** (anything that fails at startup and tells you
how to fix it is left out). Any `ERROR` fails the task; `WARN` alone does not.

| Rule | Level | What it looks for |
| --- | --- | --- |
| J101 | ERROR | `context.request().getString(...)` and friends (`Request` is not a `Data`; go through `bodyAll()`). Also found when the `Request` is held in a variable |
| J102 | WARN | A `path(...)` block with `before` / `after` but no route at all (a filter only attaches to routes in its own block, so it guards nothing; the `path("/mcp", () -> before(...))` shape) |
| J103 | WARN | Adding a cookie (`cookies().put` …) or a header (`setResponseHeader` …) inside `after(...)` (it runs after the response has been sent, so nothing arrives and the exception is only logged). Not reported when `isSent()` is checked |
| J201 | WARN | `${ENV}` without `?` in configuration (fails at startup wherever the variable is not set) |
| J202 | ERROR | The same key written again after its `${?ENV}` line (the environment variable never wins) |
| J203 | WARN | `cookie.secure = false` in `application.conf` or a production file (production inherits it and cookies go over http; write it only in `application.local.conf`) |
| J204 | WARN | `server.trust_proxy = true` with neither `server.trusted_proxies` nor `server.client_ip_header` (with two or more hops, everyone looks like the nearer proxy's IP) |
| J205 | WARN | `server.tcp_no_delay = false` (responses written in pieces are delayed about 40 ms each from the second request on a connection; only for the special case that relies on Nagle) |
| J301 | ERROR | `Migration.install()` after `DBUtil.load(...)` (migrations never run). Judged by **the order of the calls**, following methods in the same file |
| J302 | ERROR | `BatchRegistry.sync` is used but `BatchTables.install` is called nowhere |
| J303 | ERROR | `BatchRegistry.sync` before `BatchRegistry.add` (every batch becomes `nothing`). Judged by call order, like J301 |
| J304 | WARN | codegen is in use but MQ tables (`mq_scheduler` …) are missing from `codegen.exclude_tables` |
| J305 | ERROR | `System.exit(result.isExecuted() ? 0 : 1)` (`isExecuted()` means "it ran", so a failed batch exits with 0). Also found through a variable, and as `if (result.isExecuted()) { System.exit(0); }`. Not reported when the same method looks at `completed` / `error` / `canceled`, or decides with `exitCode(...)` / `isSuccess()`. The fix is `System.exit(result.exitCode(ExitCodePolicy.completed_only))` |
| J401 | ERROR | An outer `before(Auth::guard)` with `Remember.restore` inside an `Auth.REALM` block (401 every time despite remember-me) |
| J402 | WARN | `Remember.forgetAll(...)` with no `Auth.revoke` / `revokeOthers` in the same flow of calls (sessions on other devices stay logged in) |
| J403 | WARN | `Lockout.waitSeconds` read first and `Lockout.fail` counted after, without `Lockout.attempt` in the same flow of calls (concurrent requests slip through) |
| J404 | WARN | Counting on the store directly with `RateLimits.store().consume(...)` (use `RateLimits.tryConsume(...)`). **`tryConsume` lets the request through when the store is down**, so where you must refuse in that case the direct call is right: add an `ignore` |
| J501 | WARN | The skills are not from the jimble version you use (run `jimbleSkills`) |
| J502 | WARN | A managed skill is missing, modified, awaiting an update, or retired but still present; review the individual file |
| J601 | WARN | An `error(...)` lambda returns `getMessage()` without checking for a 5xx status (DB errors and internal paths reach the client). Only writing it to a log is fine |
| J602 | WARN | A request value (`request().body…()`, or a variable holding or copying one) passed to the SQL builders' `apply` / `setRow` / `valueRow` without listing the allowed columns |
| J701 | WARN | An empty `catch` that discards a SQL failure inside a transaction, or a `TransactionException` (reports success when nothing was committed). A `catch` that cannot receive a SQL failure, such as `IOException`, is not reported |
| J702 | ERROR | `try (Tx tx = db.begin())` that writes but never calls `commit` / `checkpoint` / `rollback` (silently rolled back). Read-only blocks, writes to another DB, and blocks that hand `tx` to something else, are not reported |
| J703 | WARN | `db.begin()` not held by try-with-resources (an early `return` or an exception leaves it open). Not reported when it is closed in `finally`, rolled back in `catch`, returned, passed on, or kept in a field |
| J704 | WARN | Talking to the outside inside a transaction (the JDK's `HttpClient` and `URL`, OkHttp, Apache HttpClient, Jakarta Mail, `Mailer`). It cannot be rolled back, and locks are held while the other side is slow. Calls after the commit, and MQ `put()`, are not reported |
| J705 | WARN | One SELECT per loop item (N+1). Reported **only when the loop variable flows into the SELECT's arguments** (exceptions below) |
| J706 | WARN | Discarding a result that is pointless to discard: an `SQL.update(...)` that is never executed, `RateLimits.tryConsume`, `Lockout.attempt`, the validation `errors` |
| J707 | WARN | A `Dsl.exists` / `Dsl.notExists` subquery with no link to the outer table (one matching row makes every outer row match). Conditions passed in variables, and aliased tables, are not reported |
| J708 | WARN | Reading a row fetched with the builder by column name, as in `row.getString("title")` (results are nested by table name, so it is silently `null`). Reported only when a table in the query has that column |

**What J705 does not report**: chunks read with `in(...)`, loops that advance with `offset` or paging, going through several databases,
locking rows one by one with `forUpdate`, `selectCached`, work handed to another thread, `while`, updates in a loop,
SQL text built from the loop variable (such as a table name), and loops that always exit after the SELECT.

**J702, J704 and J705 skip test sources** (tests often roll back on purpose, or loop over a fixed handful of items).

It also lists **1.x code that 2.0 removed, or whose type or meaning 2.0 changed** (all WARN; the rewrites are in [Moving to 2.0](./migrate-2)).

| Rule | What it looks for |
| --- | --- |
| J801 | `new DBTransaction(...)` / `DBTransaction.transaction(...)` (removed in 2.0) |
| J802 | The DB's `beginTransaction()` / `commitEndTransaction()` / `rollbackEndTransaction()` / `endTransaction()` (removed in 2.0) |
| J803 | `Router x = router.path("/x")` (removed in 2.0; use the block form `path("/x", r -> { ... })`) |
| J804 | A column's `subtract(...)` (removed in 2.0; it produced a division) |
| J805 | `Dsl.or(...)` / `Dsl.and(...)` (removed in 2.0; use `Dsl.anyOf` / `Dsl.allOf`) |
| J806 | `cookies().put(cookie)` (removed in 2.0; it did not sign) |
| J807 | `eq(null)` / `not(null)` (throws in 2.0; use `is_null()` / `is_not_null()`) |
| J808 | The string `"now()"` (just a string in 2.0; use `Dsl.now()`) |
| J810 | `long id = db.insert(...)` (2.0's `insert` returns nothing; use `insertKey`). Only when the receiver is jimble's `DB` / `Tx` (an app call such as `ClientRepository.insert(db, ...)` is not reported) |
| J901 | `Data row = db.select(...)` / `selectCached(...)` (2.0 returns `Optional<Data>`; code that takes it with `.orElse(...)` and the like is not listed) |
| J902 | `if (!db.execute(...))` / `boolean x = db.execute(...)` (2.0 returns a count, and a failure throws) |
| J903 | `db.isError()` (gone in 2.0). Only when the receiver is jimble's `DB` (your own class's `isError()` is not reported) |
| J904 | Checking the return value of `DBUtil.load` / `DBLock.lock` / `DBLock.create` with `if (!...)` and the like (2.0 returns nothing, and a failure throws) |
| J905 | `RedisLock.tryLock(...)` (2.0 returns `Optional<RedisLockResult>`; code that takes it as an `Optional` is not listed) |
| J906 | `selectOrThrow` / `selectListOrThrow` / `insertNoReturnKey` (deprecated in 2.0) |
| J907 | `session().data().put(...)` (and `putData` / `remove` / `clear` / `putAll`; throws in 2.0) |

J8xx and J9xx are **always listed**. `--target=2.0` is still accepted so scripts from the 1.5 days keep working, but it does nothing.

> [!NOTE]
> **Silence a false positive with `// jimble-check:ignore J101` on that line or the one above**
> (`# jimble-check:ignore J201` in configuration).

#### How it reads Java, and what it could not verify

From 3.4.0, J1xx, J3xx, J4xx, J6xx and J7xx look at the **syntax tree and types** (using the compiler that ships with the JDK; no new dependency).
The check runs in a separate process on your app's toolchain JDK, so it reads Java 25 source even when Gradle itself runs on an older JDK.

- **It works on code that does not compile.** It does not wait for your own module, for neighbouring modules or for codegen.
  Types from a neighbouring module come from its compiled classes, or from its source when there are none
- **Where a type is unknown, it goes by names alone**, and it always says so (even with zero findings).
  That alone does not fail the task

```
[確かめられなかったこと] 1 件（型の分からない呼び出しは 2 / 310。コンパイルが通るようにするか、生成コードを作ってから流すと減る）
    src/main/java/demo/PostController.java:41  型の分からない呼び出しが 2 件ある（名前だけで見た）
```

(What could not be verified: 1 item. 2 of 310 calls have an unknown type. The number drops once the code compiles or the generated code exists.)

- Call order is followed **within one file** only. **J704 and J705 alone also follow other classes in the same module, up to two classes away**,
  and report on the caller's line with the route, such as `Notice.order → Gateway.post → HttpClient.send`
  (not through interfaces, into neighbouring modules, or into constructors)
- J8xx and J9xx target 1.x code that does not compile, so they match the text and do not rely on types

#### Adding your app's own rules

From 3.4.0 you can declare your app's important conventions in `build.gradle.kts`. Unlike a note to an AI, breaking one fails the task.

```kotlin
jimbleCheck {
	// SELECT, UPDATE and DELETE on tables that have tenant_id need a condition on tenant_id
	requiredColumn("tenant") {
		column = "tenant_id"
		excludeTables("plan", "prefecture")   // table names, or generated classes with their package
		excludePackages("demo.admin")         // includes the packages below it
		undecidedLevel = "ERROR"              // also fail on what cannot be verified (from 3.5.0; the default is "WARN")
	}
	// works for soft deletion too
	requiredColumn("alive") {
		column = "deleted_at"
		level = "WARN"                        // the default is "ERROR"
	}
	// a method that must not be called directly
	forbiddenCall("mail") {
		method = "io.jimble.util.mail.Mailer#send"
		message = "Use demo.mail.MailService.send (it keeps a record)"
		excludeClasses("demo.mail.MailService")
		excludePackages("demo.batch.mail")
	}
}
```

The name you give becomes the rule id: findings read `[app:tenant ERROR]`, and `// jimble-check:ignore app:tenant` suppresses one.
Declarations are per module. **A column, table, class, method or package that does not exist is an error** (a misspelled rule would find nothing).
The task also fails when the generated code does not exist yet, because the column cannot be checked.

> [!WARNING]
> **This alone does not guarantee tenant isolation.** It catches common omissions early.
> It does not check that the value you compare with belongs to the right tenant, and there are things it does not look at (below).
> Use it together with tests that prove one tenant cannot see another's data.

**How `requiredColumn` decides** (when both `post` and `comment` have `tenant_id`)

| Written as | Result |
| --- | --- |
| `Post.tenant_id.eq(t)` and `Comment.tenant_id.eq(t)` | passes |
| `Post.tenant_id.eq(t)` and `Comment.tenant_id.eq(Post.tenant_id)` | passes (joined on the same column to a restricted table) |
| only `Post.tenant_id.eq(t)`, joined with `Comment.post_id.eq(Post.id)` | reports `comment` |
| only `Comment.tenant_id.eq(Post.tenant_id)` | reports both (no tenant has been chosen) |
| a condition on the base table in the `on` of a `LEFT JOIN` | reports the base table (`on` does not remove its rows) |
| `Post.tenant_id.eq(t).or(...)` | reported (not restricted). `Dsl.anyOf(a, b).and(Post.tenant_id.eq(t))` passes |
| `Post.tenant_id.eq(context.tenantId())`, `Post.tenant_id.eq(row.getLong(Post.tenant_id))` | passes (the form of the value does not matter) |
| only `Post.id.eq(row.getLong(Post.id))` | reported (same as `Post.id.eq(id)`) |
| only `Post.id.in(SQL.select(...).from(...).where(...))` | reported (a condition inside the subquery does not restrict the outer table) |

Tables inside subqueries and `EXISTS` are checked one by one in the same way.
A builder held in a variable is judged **at each place it runs, using the conditions added up to that point** (running it before adding the condition is reported).
Any comparison with a value counts. For `deleted_at`, both `is_null()` and `is_not_null()` (a trash screen) pass; `tenant_id.not(x)` passes too.

**What cannot be verified** is listed separately from violations. Unless you set `undecidedLevel`, it does not fail the task by itself.

```
[app:tenant 確かめられない] 1 件（条件を同じ文に直接書くと確かめられる。目で確かめたものは // jimble-check:ignore app:tenant で消せる）
    src/main/java/demo/PostRepository.java:24  Post に tenant_id の条件があるか分からない（条件を変数やメソッドで組み立てていて、中が見えない）
```

(Cannot be verified: 1 item. The condition is built through a variable or a method whose contents are not visible.)

- Variables assigned once and not modified, and methods in the same module that are only `return condition;`, are followed
- The **value** you compare with can be a variable, a method's return value or a calculation. If the column is known, it counts as a condition on that column (from 3.5.0; 3.4.0 could not verify a value whose expression mentions a column, such as `eq(row.getLong(Post.id))`)
- Conditions returned by a method (other than one that is only `return condition;`), added to a list, received as a parameter, passed as `where(Data)` or `apply(Data)`, added only inside a branch, methods that a subclass overrides, comparisons with another column other than `eq`, comparisons with an expression that contains a column (`eq(Dsl.lower(Post.title))`), a `Dsl` expression compared with a column (`Dsl.lower(Post.title).eq(Post.body)`; comparing it with a value passes), comparisons with a subquery linked to a column of the outer statement, and methods that return a half-built builder cannot be verified
- **Write the required condition directly in the statement and it passes, even with other conditions that are not visible.** That is the surest form

A statement whose builder is handed to another method, for example, cannot be called a violation even when the condition was forgotten.
**Set `undecidedLevel = "ERROR"` for a column you cannot afford to miss** (from 3.5.0). One such statement fails the task, and every one of them is listed.

```
[app:tenant 確かめられない ERROR] src/main/java/demo/PostRepository.java:24  Post に tenant_id の条件があるか分からない（ビルダーをほかで組み立てているか、ほかへ渡している）
    直し方: 同じ文の where に、Post.tenant_id の比較を直接書く。目で確かめたものは、その行か前の行に // jimble-check:ignore app:tenant と書く
```

(Cannot be verified: the builder is built elsewhere or handed over. Fix: write the comparison on `Post.tenant_id` directly in the `where` of the same statement, or suppress the line once you have checked it.)

Statements with an `ignore` mark are not counted. `"WARN"` (the default) only lists them. This is separate from `level`, which sets the severity of violations.

**What it does not look at**

- **SQL written as a string** (`db.selectList("SELECT ...")`, `new FreeSQL(...)`, columns of a `SQL.sub` named by a string)
- `INSERT` (a `SELECT` given to an `INSERT` is checked)
- Test sources (also for `forbiddenCall`)

`forbiddenCall` covers every overload of the method and method references (`Mailer::send`).
It does not look inside the class itself, nor at reflective calls.

#### Machine-readable output (JSON)

The same content is written to `build/reports/jimble/jimbleCheck.json` on every run, including runs that fail on an `ERROR`.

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

`result` is `passed`, `failed` or `incomplete` (from 3.6.0). **It is `incomplete` while anything is left in `unverified`, even when the task succeeds.**
`file` is relative to the project. Entries not tied to a file or a line have `""` and `0`.
`rule` in `unverified` is set (such as `app:tenant`) only for your app's own rules. `declarationErrors` lists mistakes in the declarations.
Entries that fail the task through `undecidedLevel = "ERROR"` also have `"level": "ERROR"` and `"fix"`. They are not violations, so they are in neither `findings` nor `summary.error`.
`format` goes up when a field is removed or changes meaning (not when one is added).

#### Running it with check / build

From 3.6.0 it can be part of `./gradlew check` (and `build`).

```kotlin
jimbleCheck {
	runOnCheck = true
}
```

- **The default is `false`**: upgrading alone never breaks a `build` that used to pass. The `jimble new` template sets `true`
- In an existing app, run `./gradlew jimbleCheck` and fix the `ERROR`s first. Once set, an `ERROR` fails `check` and `build` (a `WARN` does not)
- `jimbleCheck` on its own still waits for neither compilation nor a database

#### Seeing what was verified

Whenever compilation, tests, static analysis or a database check runs, projects with a jimble plugin write
**what that run verified** to `build/reports/jimble/verification.json` (from 3.6.0).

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

| `result` | Meaning |
|---|---|
| `passed` | Verified, nothing to fix |
| `failed` | Something to fix, or a task failed |
| `incomplete` | Partly unverified (`unverified` of `jimbleCheck`, tasks that did not run, tests narrowed with `--tests` or `filter`, `ignoreFailures`) |
| `not_run` | Not verified in this run (also when there are no tests at all) |
| `not_configured` | There is nothing to verify (`io.jimble.db` is not applied, for example) |

**The overall `result` is never `passed` while a step has not run.**
Only the latest run is kept. `databaseWrites` lists the tasks that changed the database in that run (`migrate`).

### jimbleInfo

Writes the state of the app you are developing as JSON that AI assistants and tools can read, to `build/reports/jimble/jimbleInfo.json` (from 3.6.0).

```bash
./gradlew jimbleInfo
```

**It does not run your app.** Neither `main` nor the constructor of `App` is called, no database is contacted, and it does not wait for compilation.

| Field | Content |
|---|---|
| `build` / `dependencies` | Versions of jimble, Gradle, Java and external dependencies |
| `conf` | Files read, the environment, the keys you set and where, and [mistakes](config.md). **String values are not included** |
| `generated` | Whether templates and table classes exist. It cannot tell whether they match the database |
| `verification` | The previous `verification.json` and `jimbleCheck.json`; `stale` if sources or build settings of this module, or of a module it depends on, changed since |
| `commands` | Commands to verify with, and whether they touch the database (`none` / `reads` / `writes`; `writes` too when a neighbouring module's `migrate` runs) |
| `unresolvedDependencies` | Dependencies that could not be resolved |
| `app` | Run state (`not_started` / `building` / `build_failed` / `start_failed` / `running` / `stopped`). Routes, attributes and filters appear only while `running` |

- What cannot be known is written as a `status` (`not_available`, `not_run`, `not_started`, ...). When jimble is included as neighbouring modules, `conf` is `not_available`
- **Routes are written to `build/` by the app itself while it runs under `jimbleRun`.** No HTTP endpoint is added
- Attribute values are shown only for booleans, enums and jimble's own permission names (such as `Auth.ROLE`); for others only the type name
- Do not infer authentication or accepted input from a path or a filter name (`notDescribed`)

Where you build the app yourself, such as in a test, `io.jimble.web.server.AppInfo.of(new App())` returns the same route information.
