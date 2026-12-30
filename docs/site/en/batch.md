---
title: Batch
summary: Jobs that run on cron. Cancel requests, double starts, the admin screen
section: Runtime
order: 1
---

# Batch

## Writing one

```java snippet=batch-class
```

- `batchName()` is the name that shows up on the admin screen
- `cron()` is a five-field cron expression. Write one and the scheduler picks the batch up (`isEnableScheduler()` is `true` by default)
- **Do not make `isScheduler()` return `true`.** It asks whether the batch *is the scheduler itself*; return `true` and the batch never gets a master row, so cron never runs it
- `settings()` is the configuration held in the DB (`defaultBatchSettings()` supplies the initial values)

## Registering it

Nothing is scanned, so you register it yourself.

```java
BatchRegistry.add(PostCleanupBatch::new);

// Bring the list in the DB in line with what is registered right now
BatchRegistry.sync(DBUtil.getMainDB());
```

`sync` sets `status = nothing` on the rows for **batches that are gone from the
code** (the row stays, so the history is still reachable). A `nothing` row is not
shown in the batch manager and the scheduler does not run it.

**If a registered batch's row is `nothing`, `sync` puts it back to its earlier
state (`enable` or `disable`)** (since 3.1.1). `sync` does not change the
`status` of `enable` and `disable` rows (a batch you disabled in the manager is
never re-enabled by `sync`).

### An older version marks it `nothing`; the newer version brings it back

The newer version (which registers batch X) and an older version (which does
not) sometimes both start against the same DB:

- a release where old and new versions run side by side
- a rollback
- deploying an old branch to a test environment

The older version's `sync` sets X to `nothing`. When the newer version starts
again, its `sync` brings X back.

| Step | X's `status` |
|---|---|
| Newer version starts | `enable` |
| X is disabled in the manager | `disable` |
| Older version starts | `nothing` (the earlier state `disable` is kept in `status_before_nothing`) |
| Newer version starts | `disable` (back to the earlier state) |

Up to 3.1.0 it was not brought back: X stayed stopped and vanished from the
manager without a word (the upsert in `sync` does not write `status`).

#### Why "the state before `nothing`"

We also considered always going back to `enable`, and always going back to
`disable` with a WARN.

- **Always `enable`**: a batch you disabled in the manager comes back on just
  because an older and a newer version started in turn
- **Always `disable`**: a newly added batch stops without anyone noticing — the
  same problem in another form
- **The earlier state (chosen)**: needs one more column in `batch_master`
  (`status_before_nothing`), which `BatchTables.install` adds to existing tables
  at startup. Disabled batches come back disabled, enabled ones enabled

`status_before_nothing` is written when a row is set to `nothing` (by `sync`),
on every `sync` for registered rows, and when the manager switches a batch on
or off. **Even when jimble 3.1.0 or older (which does not write this column)
sets a row to `nothing` on the same DB**, the row goes back to the state the
newer version last recorded.

> [!NOTE]
> **A row whose earlier state is unknown goes back to `enable`, with a WARN.**
> These are rows that were already `nothing` before you upgraded to 3.1.1 (the
> column did not exist yet). If you had disabled that batch, check the log and
> disable it again in the manager.

> [!WARNING]
> **Register everything before you call `sync`.**
> "Nothing is registered" is treated as "everything is gone," so calling it
> before you register will set **every row to `nothing`** (and the scheduler
> then runs nothing at all). An app with no batches should not call it.
>
> **Do not share `batch_master` between apps.**
> Whether a batch is gone is decided by class name, so two apps looking at the
> same table will **set each other's rows to `nothing`.**

## Making it cancellable

```java
while (!isCancelOrder()) {
	// handle one at a time
}
```

Press cancel on the admin screen and `isCancelOrder()` turns `true`.
**In anything long-running, always check it.** A batch that never looks cannot be stopped.
**Always check it in anything long-running.** A batch that never looks cannot be stopped.

From code that does not extend `AbstractBatch` (a domain-layer call, say), the same signal
is reachable through the context.

```java
BatchContext context = Context.current(BatchContext.class);

for (Data row : rows) {
	if (context.isCancelOrdered()) { break; }
	// ...
}
```

**Both read the same order.** The DB is consulted only once per
`batch.cancel_check`, so calling it every iteration is fine.

> [!TRAP]
> **Up to 0.6.0 `BatchContext.isCancelOrdered()` was always false.** The cancel decision
> lived on `AbstractBatch` and nothing was wired to the context. No exception, no warning —
> **you find out when you press cancel in production** (wired up in 1.0).

## Reading a batch of rows at a time

When you don't want to hold a million rows in one transaction, extend `AbstractChunkBatch`.
It repeats **read → process → write in bulk**, committing every `chunkSize()` items.

```java
public class RequestArchiveBatch extends AbstractChunkBatch<Data> {

	@Override public String batchName ()   { return "Archive old requests"; }
	@Override public String cron ()        { return "0 4 * * *"; }
	@Override public int chunkSize ()      { return 500; }

	@Override
	protected Iterator<Data> reader (BatchArgs args, DB db) {

		// read a little at a time, in key order
		return KeyPagingReader.of("id", 0L, chunkSize(), (lastKey, limit) -> db.selectList("""
				SELECT id, amount FROM request
				WHERE status = ? AND id > ?
				ORDER BY id ASC
				LIMIT ?
			""", "approved", lastKey, limit));

	}

	@Override
	protected Data process (Data item) {

		// return null to leave an item out (the default just passes it through)
		return item.getLong("amount") == 0 ? null : item;

	}

	@Override
	protected void write (List<Data> items, DB db) {

		for (Data item : items) {
			db.update("UPDATE request SET status = 'archived' WHERE id = ?", item.getLong("id"));
		}

	}

}
```

You register it, and see it in the admin screen, exactly like any other batch.

- **One call to `write()` is one transaction.** It commits when the method returns
- **Cancellation is checked at each chunk boundary.** You don't call `isCancelOrder()` yourself
- `execute()` is `final`. The only places you write code are `reader()`, `process()` and `write()`

### When it fails partway

**That chunk is rolled back and the whole batch fails.** It never quietly moves on.

How far it got is recorded in `batch_history.execute_info`.

| Key | What it holds |
|---|---|
| `chunk_read` | rows read |
| `chunk_filtered` | rows left out because `process()` returned `null` |
| `chunk_written` | rows committed |
| `chunk_committed` | chunks committed |
| `chunk_failed_at` | which chunk it failed on |
| `chunk_canceled` | whether it stopped on a cancel |

`chunk_written` is rewritten **every `batch.progress` (5 by default)**,
so the admin screen shows how far along a running batch is.

### The reading DB and the writing DB are different

The `db` handed to `reader()` and the `db` handed to `write()` are **different instances**.
**Use the one you are given.**

When a chunk's transaction (`Tx`) ends the connection goes back to the pool, so if you read through the same
`DB`, **your open read dies the moment the first chunk commits.**

> [!TIP]
> **Prefer `KeyPagingReader` over a cursor (`selectListWithFetcher`).**
> A cursor holds one connection for as long as it stays open.
> On a batch that runs for hours, that matters.
> Paging holds no connection between pages.

The key you give `KeyPagingReader` must be **unique, in step with the `ORDER BY`, and not
rewritten while the batch runs.** If a full page comes back without the key advancing, it throws —
better that than spinning forever in silence.

> [!WARNING]
> **When SQL inside `write()` fails, it throws `SqlExecuteException`.** That chunk is rolled back
> and the batch fails (see "When it fails partway" above).
> You do not need to check the result of each statement.
> **Do not `catch` the failure and carry on.** Committing that chunk is then refused with
> `TransactionException` (`DB_004`) and everything in it is rolled back.

### Running per data source

When databases with the same tables are lined up, override `db(args)` to choose the database to read and
write (since 2.7.8). The default is the main database. **Taking the data source as an argument** is the
recommended shape.

```java
@Override
protected DB db (BatchArgs args) {
	return DBUtil.getDB(args.cliArgs().getString("data_source"));
}
```

```bash
# Run once per shop database
java -cp app.jar ... class=com.example.ArchiveBatch data_source=shop_a
java -cp app.jar ... class=com.example.ArchiveBatch data_source=shop_b
```

- **One run, one data source.** Each data source gets its own `batch_history` record, so you can see which
  one failed and how far it got
- One data source failing does not affect the other runs (re-run only the failed one)
- The restart point is per data source too. Pass the starting key of `KeyPagingReader` as an argument to
  continue from where it stopped
- `db(args)` **must return a new `DB` on every call** (to keep the reading and writing DBs apart;
  `DBUtil.getDB` does). Returning the same one throws
- The run record, progress and cancel flag are still written to the main database

> [!NOTE]
> There is no built-in helper that walks every data source inside one run. Doing that would need a second
> mechanism to decide, per data source, what to do after a failure (continue or stop) and how far each got.

## Double starts

How many copies of the same batch may run at once is set by `allowConcurrentExecutionCount()`.
The default is one. If the previous execution has not finished, the next one is skipped.

Even across several servers, **one cron firing runs at most as many times as the concurrency limit** (since 2.5.8).

| Concurrency limit | Runs per cron firing (three servers) |
|---|---|
| 1 (default) | 1 (on one of the servers) |
| 2 | 2 |
| 0 (no limit) | 3 (one per server) |

Every server sees the same firing time, but only the servers that manage to advance the "last fired" time and the "runs in that firing" count in `batch_master` run it.
Up to 2.5.7 only the number of running copies was checked, so **a batch that finished quickly could run again on a server whose clock reached the same firing a little later** (the check runs every second, plus any clock drift between servers).

**The server that claimed a firing runs it, even if another server is less busy** (since 2.7.14). Up to 2.7.13, a server that was running more batches than another one tried to hand the firing over to the less busy server and skipped it. The other servers can no longer claim that firing, so **it did not run on any server** (the only trace was "同時実行数の上限に達しています" — the concurrency limit was reached). This does not happen with a single server.

Instead, **steering work to less busy servers now happens before a firing is claimed** (since 2.7.14). A server running more batches than the least busy server waits that difference × `scheduler.claim_stagger` (1 second by default, at most 5 seconds) before claiming.
Every server sees the same firing within `tick_interval` (1 second by default), so the less busy server usually claims it first. If no less busy server claims it (it is stopped, say), the busier server claims it after waiting, so the firing is never lost.
This steers work "usually", not always (clocks and check intervals differ between servers). Set it to `0s` to not wait at all.

**A database outage does not let more than the limit run either** (since 2.7.18). While the database is down, the heartbeat (`batch_execute_info.updated_at`, every `batch.heartbeat`) cannot be written, so right after it comes back the running batch's row looks old (rows older than `batch.alive` are not counted, and rows older than three times that are deleted). If a second copy starts in that window, the first one, whose heartbeat was interrupted, recounts the next time it reaches the database and **steps aside** (its cancel order is set). Up to 2.7.17 nothing recounted, so each outage could add one more copy.
Only a batch that checks the cancel order can step aside. **A batch that never calls `isCancelOrder()` runs until it finishes** (it is still counted, so no further copies start).

## Running one on its own

**You write the batch entry point yourself.** The whole startup order is right there in that one file.

```java
public class BlogBatch {

	public static void main (String[] args) {

		DBUtil.load(Conf.conf().config(), BlogBatch.class);   // 1. DB
		BatchTables.install(DBUtil.getMainDB());              // 2. the batch tables

		BatchRegistry.add(PostCleanupBatch::new);             // 3. register
		BatchRegistry.sync(DBUtil.getMainDB());

		BatchResult result = BatchExecutor.start(args);       // 4. run

		DBUtil.stop();
		System.exit(result.exitCode(ExitCodePolicy.completed_only));

	}

}
```

```bash
java -Djimble.env=prod -cp app.jar blog.BlogBatch class=blog.batch.PostCleanupBatch days=30
```

Anything you pass as `key=value` lands in `args.cliArgs`.
The environment comes from `-Djimble.env` (passing `env=` does not change it, and a value that differs from the running environment stops the batch).

### Exit codes

**Pass a policy** to `result.exitCode(...)` to get the exit code (since 3.6.0). It is 0 or 1.

| Result | `isExecuted()` | `isSuccess()` | `completed_only` | `allow_skipped` |
| --- | --- | --- | --- | --- |
| `completed` | true | **true** | 0 | 0 |
| `error` | true | false | 1 | 1 |
| `canceled` | true | false | 1 | 1 |
| `skipped_disabled` (disabled in the master) | false | false | 1 | **0** |
| `skipped_concurrent` (concurrency limit) | false | false | 1 | **0** |
| `skipped_all_stopped` (all batches stopped) | false | false | 1 | **0** |
| `skipped_not_registered` | false | false | 1 | 1 |
| `skipped_no_master` (no row in the master) | false | false | 1 | 1 |
| `invalid_args` (missing arguments) | false | false | 1 | 1 |

- When in doubt, use `ExitCodePolicy.completed_only`: cron and monitoring also notice a batch that did not run
- Use `allow_skipped` if a skip you caused on purpose should not raise an alert.
  A missing registration, a typo in `class=` and bad arguments never fix themselves, so they are not 0
- **Do not decide with `isExecuted()`.** It means "it ran", and is `true` for `error` and `canceled` too (J305 in `jimbleCheck`)
- For a different code per result, decide it yourself with `switch (result)`

`result == BatchResult.completed ? 0 : 1` from 3.5 and earlier keeps working; it equals `completed_only`.

To run on cron, stand up a separate resident process with `DbScheduler` as its entry point.

## The admin screen

Add `jimble-batch-manager` and you get a web view that lists your batches and lets you run them, cancel them, and read their history.

```kotlin
implementation("io.jimble:jimble-batch-manager:<version>")
```

```java
install(BatchManagerController::new);
```

Basic authentication is built in. Turn the screen on in the config and give it a user name and password.

```hocon
batch_manager {
  enabled  = true                                   # false by default
  username = "admin"
  password = ${?JIMBLE_BATCH_MANAGER_PASSWORD}
}
```

**If the user name or password is empty, the screen is not mounted at all** (only an error is logged). It is never published without authentication.

The history and batch lists use cursor paging (since 3.1.2). History is newest first and batches are in class-name order;
you move with "previous" and "next". Later pages stay fast however much history piles up, and a batch that runs while
the screen is open does not make the same row show up twice. In exchange, there are no page numbers and no total count.

When you call the API from a script, pass `next` from the response (or `null` when there is none) as `after` in the
next request, and `previous` as `before`.

```json
POST /jimble/batch/manager/api/history   {"per": 50, "after": 1234}
→ {"rows": [...], "next": 1184, "previous": 1233}
```

`per` is 1 to 100 (20 when omitted); anything else is a 400. Pass only one of `after` and `before`.
