---
title: Testing
summary: Start a real server and hit it. Helpers for logged-in sessions, CSRF, SQL counts and DB cleanup
section: Development
order: 4
---

# Testing

**Use the test kit, `jimble-test`** (since 3.4.0). It starts a real server on a free
port, so you check routing, filters, error handling and `Content-Type` end to end.
There are no annotations, and it does not depend on JUnit.

> [!NOTE]
> **There is no `jimble-test` up to 3.3.0.** Use the same version as `jimble-web`.
> To try main, publish the framework to your local Maven
> repository and use the version in `gradle/libs.versions.toml` for both `jimble-web` and `jimble-test` (see [CLI](./cli)).

```kotlin
dependencies {
	testImplementation("io.jimble:jimble-test:3.6.1")   // same version as jimble-web

	testImplementation(platform("org.junit:junit-bom:6.1.3"))
	testImplementation("org.junit.jupiter:junit-jupiter")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test>().configureEach {
	useJUnitPlatform()
}
```

> [!TRAP]
> **Always `testImplementation`, never `implementation`.**
> The kit can log someone in without a password.
> No other jimble module depends on it.

| What to do | What to use |
| --- | --- |
| Start and stop a server | `TestServer.start(app)` / `close()` |
| Hit it | `server.client()` → `get` / `postForm` / `postJson` / `send` |
| Read the CSRF token | `client.csrfFrom("/page")` |
| Start logged in | `client.loginAs(principal)` / `loginAs(principal, realm)` |
| Check the number of SQL statements | `SqlCount.atMost(3, () -> ...)` |
| Empty tables | `TestDb.named("app_test", db).truncate("post")` |
| Swap in configuration | `TestConf.with("...")` |
| Clean up everything you set up | `TestFixture.open(it -> { ... })` |

`io.jimble.test` is a **preview**. We are still settling its shape, so it is outside the
[compatibility promise](./versioning).

## Start it, hit it

```java snippet=testkit-server
```

- **Redirects are not followed.** You see the 302 and `res.location()` as they are
- **Every `server.client()` is a separate browser.** For two users, make two clients
- Cookies are carried even with `cookie.secure = true`
- For `PUT`, `DELETE` and the rest: `client.send("DELETE", "/posts/1")`,
  `client.send("PUT", "/posts/1", "application/json", "{...}")`
- For `Authorization` and the like: `client.header("Authorization", "Bearer ...")`
  (sent with every request from then on)

> [!NOTE]
> **Only one can be up at a time.** If the previous one is still open,
> `TestServer.start` throws and attaches the place that started it as the cause, so a
> forgotten `close()` does not turn into a puzzling failure somewhere else.
> It also refuses to start when the environment is `production`.

## Forms and CSRF

```java snippet=testkit-form
```

**The token is never added on its own.** Until you call `csrfFrom`, a POST to an
application with CSRF protection is a 403. Adding it automatically would hide a page
that forgot its hidden field.
It reads `<input name="csrf_token">` or `<meta name="csrf-token">` and sends the
`X-CSRF-Token` header. If your application hands the token out as JSON, pass it with
`client.csrfToken(value)`.

## Starting logged in

```java snippet=testkit-login
```

This skips the login page and calls `Auth.login` on the test's side, which creates a
real session. **There is no "test entrance" in jimble itself.** Roles, realms, logout
and revocation all work as they do in production.

- **Neither the password nor the user's existence is checked.** If the page needs a row,
  insert it first
- The user counts as having just typed the password, so `Auth.FULL_AUTH` routes pass
- With `session.store = none` it throws rather than leaving you silently logged out.
  Use `db` / `redis` / `cookie` in the test configuration
- **Do not use it to test the login itself.** `postForm` to the login page instead
- It forgets the CSRF token, so call `csrfFrom` after `loginAs`

## Checking the number of SQL statements (N+1)

```java snippet=testkit-sql
```

Go over the limit and it fails with the statements that ran, most frequent first.

```
SQL が 21 本流れました（上限 2 本）
  20 回: SELECT * FROM staff WHERE id = ?
  1 回: SELECT * FROM request ORDER BY id DESC LIMIT 20
```

(That reads "21 statements ran, the limit is 2", then "20 times" and "once".)

**Count with several rows in place.** With a single row, an N+1 does not show.
To compare counts, or to count one table only, `SqlCount.capture(() -> ...)` returns the
statements that ran.

> [!WARN]
> - **It counts the whole process.** Statements from parallel tests or a scheduler are mixed in
> - Statements jimble runs for DB sessions and revocation are included.
>   **The first use also includes creating jimble's own tables**, so hit it once before counting
> - Failed statements and `COMMIT` are not counted. A batch counts once per round trip
> - Bound values never appear (you see `?`). **Values written into the SQL string itself do**
> - It borrows the tracing hook, so it throws while `Tracing.use(...)` is in effect.
>   Call `Tracing.off()` in tests

## Tests that use the DB

### Keep them separate

Tag the tests that need a DB and **leave them out of the everyday build.**
That keeps the build from going red where there is nothing to connect to — CI,
or a fresh clone.

```java
@Tag("db")
class PostIntegrationTest { ... }
```

Add this to your application's `build.gradle.kts`.

```kotlin
tasks.withType<Test>().configureEach {
	useJUnitPlatform { excludeTags("db") }
}

tasks.register<Test>("dbTest") {
	group = "verification"
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = sourceSets.test.get().runtimeClasspath
	useJUnitPlatform { includeTags("db") }

	// switch the configuration over to dbtest
	systemProperty("jimble.env", "dbtest")

	// run every time, so it never sees what an earlier test TRUNCATEd
	outputs.upToDateWhen { false }
}
```

Put `conf/application.dbtest.conf` in place and write the connection there.
**The `include` on the first line is what reads the shared configuration**
([Configuration](./config)).

`dbtest` is a name you make up (it is not in the table in [Deploying](./deploy)).
**As long as `application.dbtest.conf` exists, the "unknown environment" warning is not logged.**
`isLocal()` / `isStaging()` / `isProduction()` are all false.

```conf
include "application.conf"

db {
	main {
		url      = "jdbc:mariadb://127.0.0.1:3306/app_test"
		url      = ${?TEST_DB_URL}
	}
}
```

### Bringing it up

```java snippet=testkit-db
```

The order is fixed.

1. **`Conf.reload()`** — the environment (`jimble.env`) is settled the first time
   the configuration is read, so read it again
2. `Migration.install()` — create the tables
3. `DBUtil.load(...)` — connect
4. `TestServer.start(app)`

Steps 2 and 3 come straight from the app's own startup steps ([`Startup`](./execution)).

`TestFixture` cleans up **only what was set up through it**, in reverse order
(so the server closes before the DB stops).

| What to set up | How | Cleanup |
| --- | --- | --- |
| Configuration | `it.conf("...")` | Puts the previous configuration back |
| Startup steps | `it.startup(Bootstrap.STARTUP)` | Runs the cleanups written in the steps |
| Server | `it.server(new App())` | Stops it |
| Mail | `it.mail()` (returns the unsent, collected messages) | Puts the previous transport back |
| Tracing | `it.tracer(...)` | Puts the previous one back |
| Anything else you swap | `it.swap("name", AppClock::replace, value)` | Puts the previous one back |
| Anything you set up yourself | `it.own("name", cleanup)` | Runs that cleanup |

- If setup fails halfway, what was done so far is cleaned up and the original exception is thrown. One failing cleanup does not stop the rest, and every failure is kept (suppressed)
- **Only one can be open at a time.** A nested one, or a second one from a parallel test, throws
- **It leaves alone what was already there.** It does not stop a DB connected elsewhere, and does not empty tables

### Emptying tables

```java
@BeforeEach
void clean () {
	TestDb.named("app_test", AppDb.db()).truncate("post_comment", "post");
}
```

**The database name is required.** It is compared with the name the connection itself
reports, and one character of difference means an exception instead of deleted rows.
It also refuses to run in `production` and `staging`. Sequences start over.

- PostgreSQL empties them in one statement, so foreign keys among the tables you pass are fine
- MySQL refuses to `TRUNCATE` a table referenced by a foreign key. `DELETE` from that one
- It never empties tables you did not pass (no `CASCADE`)

> [!TRAP]
> **There is no per-test automatic rollback.**
> What you write stays written. Delete it in `@BeforeEach`.

### Do not run them in parallel

> [!WARN]
> Run DB tests in parallel and **one test's `TRUNCATE` deletes another test's rows.**
> It only ever surfaces as "it fails now and then", which costs you a long time
> to track down.
> A Gradle shared service (`maxParallelUsages = 1`) serializes them for certain.

## Swapping in configuration

```java snippet=testkit-conf
```

It layers over the current configuration and puts it back on the way out. It nests.
Closing in the wrong order, or calling `Conf.reload()` in between, throws at `close()`.

> [!WARN]
> **It affects the whole process**, parallel tests included.
> Settings that are **read once at startup** — the port, the connection pool, the session
> store — do not change once the server is up.

`Conf.replace(config)` on its own has no way back. If you use it, call `Conf.reload()` in
`@AfterEach`.

## Without the kit

`JimbleServer.start(app, 0)` (**port 0 takes whatever is free**) and the JDK's
`HttpClient` work too. Use them to run two servers at once, send `multipart`, or connect
a WebSocket.

You can also call `Dispatcher` directly, without starting a server. It is faster, and
in exchange you check nothing on the Helidon side (streamed sends, compression).

```java snippet=test-dispatcher
```

> [!WARN]
> `Fakes` — `FakeRequestSource` / `FakeResponseSink` in the code above —
> **lives inside jimble's own tests and is not published** (nor is it in `jimble-test`).
> To do the same from your application, implement `RequestSource` / `ResponseSink`
> yourself.
> That rarely pays for the effort, so **start with "Start it, hit it" above.**

## Running jimble's own tests

```bash
./gradlew build                 # the ones that need no DB
./gradlew :jimble-db:dbTest     # the ones that use a real MySQL / MariaDB
./gradlew :jimble-db:pgTest     # the same tests against a real PostgreSQL
```

`dbTest` and `pgTest` run **exactly the same tests.**
The only difference is which configuration file they read
(`application.dbtest.conf` / `application.pgtest.conf`), and the latter carries
`product = "postgresql"`.
**Not one line of the test code changes.**

You can point them somewhere else with environment variables.

```bash
JIMBLE_TEST_DB_URL="jdbc:mariadb://127.0.0.1:3306/jimble_test" \
JIMBLE_TEST_DB_USER=jimble \
JIMBLE_TEST_DB_PASSWORD=jimble \
  ./gradlew :jimble-db:dbTest

JIMBLE_TEST_PG_URL="jdbc:postgresql://127.0.0.1:5432/jimble_test" \
JIMBLE_TEST_PG_USER=jimble \
JIMBLE_TEST_PG_PASSWORD=jimble \
  ./gradlew :jimble-db:pgTest
```

These are for **jimble's own tests**.
The samples under `examples/` read different names: **`JIMBLE_SAMPLE_DB_*` / `JIMBLE_SAMPLE_PG_*`**.

> [!NOTE]
> **The names are separate because mixing them causes real damage.**
> The samples used to read `JIMBLE_TEST_*` too, so setting these variables sent
> <b>the samples' migrations into `jimble_test`</b>, mixing up the history and
> <b>failing jimble's own migration tests</b> — in a way that looks like a framework bug.
