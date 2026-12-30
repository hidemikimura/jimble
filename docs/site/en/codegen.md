---
title: Migrations and code generation
summary: How SQL is applied, what classes are generated, and when each thing runs
section: Database
order: 6
---

# Migrations and code generation

**The schema comes first, the code second.** You write SQL and apply it, and the
table definition classes are built from that.

| When | Locally | Everywhere else (CI, staging, production) |
| --- | --- | --- |
| At build time | `migrate` → `codegen` → `compileJava` | **`compileJava` only** |
| At startup | nothing | **apply any migration that has not been applied** |

> [!NOTE]
> **Commit the generated code to the repository.** Otherwise you cannot build in
> an environment with no DB.
> `migrateAndCodegenCheck` in CI watches for drift
> ([Checking that the generated code is current](#checking-that-the-generated-code-is-current)).

## Migrations

Put your SQL in `conf/migration/<folder name>/`.

```sql
# --- !Ups

CREATE TABLE `note` (
	`id`         BIGINT UNSIGNED AUTO_INCREMENT COMMENT 'ID' PRIMARY KEY,
	`title`      VARCHAR(200) NOT NULL COMMENT 'Title',
	`created_at` DATETIME     NOT NULL COMMENT 'Created at'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='Note';

# --- !Downs

DROP TABLE `note`;
```

```bash
./gradlew migrate
```

> [!NOTE]
> **That is MySQL DDL.** Migration SQL is **handed to the database as it is**, so write
> PostgreSQL syntax if that is what you are on (`BIGINT UNSIGNED AUTO_INCREMENT` becomes
> `bigserial`, `DATETIME` becomes `timestamp`, no backticks). Unlike the SQL builder,
> **nothing here absorbs the dialect for you.** To ship both, you can
> [split them per product](#splitting-sql-per-product).

- File names are up to you. They are applied in **the natural order of the names**
  (a `001_` prefix makes it obvious)
- `<folder name>` is `db.<name>.migration_dir`. Without it, `schema`; without
  that, the data source name (changing `migration.resource_dir` changes the
  `conf/migration` part too)
- When several data sources are databases with the same tables, give them all
  the same `migration_dir`. The same SQL is applied once to each database, and
  each database keeps its own record (`migration` and `migration_history`)
- **They are looked up from the classpath.** Add `conf/` to your resources
  ([Configuration](./config))

### Splitting into single statements

One file can hold several statements. They are split on `;`, but **never on a
`;` inside a string, an identifier or a comment.**

Where those start and end **differs by product**, so they are read with the
rules of the product you are connected to.

| Written | MySQL | PostgreSQL |
|---|---|---|
| the `\` in `'a\'b'` | an escape | **an ordinary character** (an escape only in `E'a\'b'`) |
| `# ...` | a line comment | not a comment |
| `1--2` | not a comment (`--` needs a space after it) | a line comment |
| `` `a` `` | quotes an identifier | not a quote |
| `$$ ... $$` | ordinary characters | a string (function bodies, `DO` blocks) |
| `/* /* */ */` | closes at the first `*/` | can nest |

> [!TRAP]
> **Get the product's rules wrong and the split changes silently.**
> Read `insert into t values ('c:\');` with MySQL's rules and the `\'` looks
> like an escape, so **the string never closes** — every statement after it is
> glued onto this one.

A fragment that is nothing but a comment is dropped (MySQL fails it with "Query
was empty"). MySQL's and MariaDB's `/*!40101 ... */` and `/*M!100301 ... */` are
executable comments, so they are kept.

> [!WARN]
> **If not one statement can be taken out of it, that is a failure.** Letting
> "it was all comments" pass as success means a down that leaves **the tables in
> place and deletes only the history**.

### The record, and failures

| Table | What is in it |
| --- | --- |
| `migration` | The SQL applied, its hash, and its state (`complete` / `up_error` / `down_error`) |
| `migration_history` | **A run record per statement** (kind, SQL, success or failure, timestamp) |

A failure **stops there, and the application does not start.** That is so it
never takes requests in a half-migrated state.
The failure stays in `migration` as `up_error`, and the next run redoes
down → up.

> [!WARN]
> **DDL is not rolled back.** MariaDB / MySQL commit implicitly on
> `CREATE TABLE` and friends. On PostgreSQL too, migration SQL runs one
> statement at a time with each one committed (not inside a transaction).
> On either, put several DDL statements in one file and it stops **with part of
> it applied.**

### Do not rewrite SQL that has already been applied

The hash is checked, so **rewriting it after it has been applied fails.**

```
適用済みのマイグレーションが書き換えられています: 003_xxx.sql
（down が無効なため巻き戻せません。新しい SQL ファイルを追加してください）
```

> In English: "a migration that has already been applied was rewritten: 003_xxx.sql
> (down is off, so it cannot be rolled back — add a new SQL file instead)."

Set `migration.down = true` (the default is `false`) and it redoes down → the
new up.
**There is no command to roll back by hand.** down runs in exactly two cases:
the file is gone, or the hash changed.

### Splitting SQL per product

The same DDL will not do for both MySQL and PostgreSQL (`AUTO_INCREMENT` versus
`bigserial`, `ENGINE=InnoDB`, how column comments are written).
Split them **by filename suffix.**

```
conf/migration/blog_example/
	001_create_post.mysql.sql        <- mysql / mariadb only
	001_create_post.postgresql.sql   <- postgresql only
	002_add_status.sql               <- no suffix = both
```

- The suffix is the same name you can write in `db.<name>.product`
  (`mariadb` counts as `mysql`)
- **A file with no suffix is applied on every product.** SQL that works on both
  does not need splitting
- Files that were skipped are named in the startup log

```
マイグレーション: 他の製品向けを飛ばしました（いまは postgresql）: 001_create_post.mysql.sql
```

> In English: "migration: skipped files for other products (currently postgresql): ...".

What has been applied is remembered **by filename**, so
`001_create_post.mysql.sql` and `001_create_post.postgresql.sql` are separate
records. **A file that is present is never treated as "gone"**, not even a file
for the other product, so it is never downed.

Two files for the same version that both run on the current product is an error
(`001_x.mariadb.sql` and `001_x.mysql.sql` both run on MySQL).

> [!TRAP]
> **Renaming a file that has already been applied makes it a different file.**
> Rename `001_create_post.sql` to `001_create_post.mysql.sql` and the same SQL
> runs a second time, giving you `Table 'post' already exists`.
>
> That is detected by name and stopped, with the fix printed. The comparison is
> on the **name with the product suffix removed**, so it is still found when the
> split halves have different contents.
>
> ```
> マイグレーション SQL の名前が変わったようです（いまは mysql）:
>   001_create_post.sql → 001_create_post.mysql.sql
> 履歴の名前も変えてください。
>   UPDATE migration SET name = '001_create_post.mysql.sql' WHERE name = '001_create_post.sql';
>   UPDATE migration_history SET name = '001_create_post.mysql.sql' WHERE name = '001_create_post.sql';
> ```
>
> > In English: "the migration SQL looks renamed — rename it in the history too."
>
> **When the contents changed as well, `hash` is included in the `UPDATE`** (that
> version is already applied, so the record is corrected rather than re-applied).
> The printed SQL belongs to **that database's product**; on the other product's
> database, read it as that product's filename.

> [!WARN]
> **It stops when no file is left for the current product.**
> Rename `001_create_post.sql` to `001_create_post.postgresql.sql` only, and on a
> MySQL database that file will never be read again. Rather than downing it
> silently, jimble makes you choose: add the `mysql` file, or delete the history row.

> [!WARN]
> **Where an `ALTER TABLE` puts a new column differs by product.**
> MySQL takes `AFTER body`; PostgreSQL always appends.
> The column order in the generated classes is the **physical order**, so the
> same schema can produce a different order on a different product (the types,
> nullability and comments are the same).
> **Generate on the product you lead with**, and run `codegenCheck` there too.

### When several servers start at once

The row in `db_lock` is taken with `FOR UPDATE` before anything is applied, so
**only one machine runs.** The one that could not wait long enough fails to start
(`migration.lock_timeout`, 60 seconds by default).

The record tables (`migration` and the rest) are also created after the lock
is taken, so several servers starting on an empty database for the first time
do not fight over them (since 2.7.8).
The lock is held in a transaction on its own connection, and the SQL runs on
another connection. An implicit commit from DDL only affects the connection
that ran it, so **running DDL does not release the lock.** That is why **the
pool needs at least two connections** (with `maximum_pool_size = 1` it stops
right away with an exception that says so). What has been applied is read
from the write connection even when `read` is configured (since 2.7.8), so a
lagging replica does not make it run the same file again.

> [!NOTE]
> The lock wait timeout is set **for that session only** (`SET SESSION` on
> MySQL, `SET LOCAL` on PostgreSQL). The server-wide setting is left alone. On
> MySQL the old value is put back before the connection returns to the pool
> (since 2.7.8).

### Migrations written in Java

A migration you cannot express in SQL (repacking existing data, for instance)
goes in a class.

```java
CodeMigration.add(new V20260901FillUserKana());
Migration.install();
```

They run once each, in `versionYyyyMmDd()` order, and the result is kept in
`migration_code`.
**The classpath is not scanned** (principle 2). Write one, then `add` it.

> [!TRAP]
> **The CLI's `migrate` does not run code migrations.**
> The registration lives in your application code, so they only run **when the
> application starts.**

> [!NOTE]
> **Code migrations run only on the main data source (`main = true`).**
> Other data sources that share a `migration_dir` do not get them, unlike SQL
> migrations.

### Applying to databases lined up side by side

When several data sources are databases with the same tables (they share a
`migration_dir`), the recommended way is **not to apply at startup, but from
the CLI during deployment** (since 2.7.8).

```conf
db {
	main   { main = true, ... }                                    # fine to apply at startup
	shop_a { url = "...", migration_dir = "shop", migrate_on_startup = false }
	shop_b { url = "...", migration_dir = "shop", migrate_on_startup = false }
}
```

The deployment steps are:

```bash
# 1. Apply to the lined-up databases. Keep going past a failure and print a list at the end (non-zero exit if anything failed)
java -cp app.jar io.jimble.db.cli.JimbleDbCli migrate --migration-dir shop --parallel 4 --keep-going
# 2. Check that they are all at the same version (writes nothing; non-zero exit if anything is off)
java -cp app.jar io.jimble.db.cli.JimbleDbCli migrateCheck --migration-dir shop
# 3. Start the application
```

| Option | Meaning |
|---|---|
| `--data-source <name>` | Only these data sources (repeatable) |
| `--migration-dir <folder>` | Only the data sources that use this folder (repeatable). With `--data-source` too, those that match both |
| `--parallel <n>` | How many to apply at once (default 1). Each data source uses two connections |
| `--keep-going` | Keep going after a failure (`migrate` only). By default they run in name order and stop at the first failure |

- When you narrow it down, **only the chosen data sources are connected to**
  (a database that cannot be reached does not drag the rest down)
- `migrateCheck` compares the SQL files in the folder with each database's
  `migration` table and reports, per data source, **files not applied, extra
  records (no file), and hash mismatches**
- `db.<name>.migrate_on_startup` overrides `migration.on_startup` for that data
  source only. A data source that says `true` is applied at startup even when
  `migration.on_startup = false`
- From Gradle, pass them as `./gradlew migrate -Pjimble.migrateArgs="--migration-dir shop --keep-going"` ([Gradle plugin](./gradle))

## Code generation

```bash
./gradlew codegen
```

From the DB schema, four kinds of file are generated per data source.

| Generated | Where it goes | What it is for |
| --- | --- | --- |
| Schema class | `db/<data source>/BlogExample.java` | `BlogExample.db()`, the table list |
| Schema base | `db/<data source>/BlogExampleSchema.java` | Used by the table classes (not by your code) |
| Table class | `db/<data source>/table/post/Post.java` | The `Column`s, such as `Post.id` |
| Typed accessors | `db/<data source>/table_data/post/AbstractPostData.java` | `data.title("...").published(true)` |

```java
public class Post extends Table {

	/* Post ID */
	public static final Column id = new Column(instance(), "id", long.class, false, null, true);

	private static final List<Column> COLUMNS = List.of(id, title, body, published, created_at);
}
```

The column list is **fixed at generation time** (nothing is reflected on at
runtime).

The typed accessors' `setInsertSqlData(builder, req)` and `setUpdateSqlData(builder, req)`
put the columns found in the request (`req`) into `value` / `set`. **The primary key and the
created / updated / deleted timestamps (`created_at`, `updated_at`, `deleted_at`) are skipped
even when the request carries them, on insert and on update alike** (update skips them since 3.0.3).
Write timestamps and soft deletes explicitly, e.g. `builder.set(Post.updated_at, Dsl.now())`;
that value is kept. List any other column the request must not set in the trailing `excludeColumns`.

> [!WARN]
> **The output directory is rebuilt from scratch every time.**
> Put a hand-written file under `db/<data source>/` and **the next `codegen`
> deletes it.**
> Generated files carry a marker at the top, too.

```java
/*
 * このファイルは jimble が作りました（codegen）。手で直さないでください。
 * 直しても次の codegen で消えます。
 */
```

> In English: "jimble wrote this file (codegen). Do not edit it by hand — an edit
> is gone at the next codegen."

### Sharing generated code across databases with the same tables

When several data sources are databases with the same tables, give them the
same `codegen_name` and you keep **only one set of generated code** (since
2.7.8).

```conf
db {
	main   { main = true, ... }
	shop_a { url = "...", codegen_name = "shop" }
	shop_b { url = "...", codegen_name = "shop" }
	log    { url = "...", codegen = false }      # not generated
}
```

- Only `db/shop/` is generated (package `<codegen.package>.shop`, schema class
  `Shop`). `codegenCheck` compares that one set too
- The tables are read from the **representative** database (the main data
  source if it is in the group, otherwise the first by name). If another
  database's tables (table names, column names and types) differ from it, a
  warning is logged at generation time (generation does not stop)
- Table classes put **only the table name** into SQL, so they run on whichever
  database you pass. **For a shared set, run them with the database chosen for
  the request (the one you keep in `ContextDb` or the like).** `Shop.db()`
  returns the representative database
- `codegen_name` becomes a package name and a folder name, so it is lowercase
  letters, digits and `_`, starting with a letter
- A data source with `codegen = false` is not generated
- Without these settings, code is generated per data source as before (the
  output does not change)

> [!NOTE]
> If a data source name has uppercase letters, the folder (`db/blog/`) and the
> package (`db.Blog`) are spelled differently. That is how it has always been,
> and changing it would move the generated files, so it stays; a warning is
> logged at generation time. To line them up, write `codegen_name = "blog"`
> (the package becomes `db.blog`).

### Type mapping

| DB type | Java |
| --- | --- |
| `bigint` | `long` |
| `tinyint` (same for `bool`) | **`boolean`** |
| `int` / `smallint` / `mediumint` | `int` |
| `decimal` / `float` / `double` | `double` |
| `datetime` / `date` / `timestamp` | `java.util.Date` |
| `varchar` / `text` and so on | `String` |
| `json` | `Data` |
| Everything else (`blob` / `enum` / `time` / `year` / `point` and so on) | `String` |

On PostgreSQL it goes like this.

| DB type | Java |
| --- | --- |
| `bigint` / `bigserial` | `long` |
| `integer` / `smallint` / `serial` / `smallserial` | `int` |
| `numeric` / `real` / `double precision` | `double` |
| `boolean` | `boolean` |
| `date` / `timestamp` / `timestamp with time zone` | `java.util.Date` |
| `json` / `jsonb` | `Data` |
| Domains (`CREATE DOMAIN`) | **Same as the underlying type** (`CREATE DOMAIN user_id AS bigint` gives `long`) |
| Everything else (`text` / `uuid` / `time` / `interval` / `point` / ranges / arrays / your own `enum` and so on) | `String` |

Width and decorations such as `unsigned` are ignored (`bigint(20) unsigned` is the same as `bigint`).

> [!NOTE]
> **Up to 3.3.0, the type was decided by whether its name contained `int` or `date`.**
> So `interval`, `point`, `int4range`, `integer[]`, and custom types such as `fingerprint` became `int`, `daterange` became `Date`,
> and the generated accessors threw when you read them. Domains whose names contained no such word were `String`, whatever the underlying type.

> [!TRAP]
> **On PostgreSQL, you cannot write a plain string into an `interval`, `point`, range, array or custom `enum` column.**
> Reading works as a `String` (`1 days`, `[1,5)`, `{1,2}` and so on), but writing fails with a type mismatch error from the DB.
> To write through the accessor, add `stringtype=unspecified` to the connection URL (a PostgreSQL driver setting that lets the DB decide the type of strings. It applies to every string on that connection).

> [!TRAP]
> **`tinyint` is `boolean` no matter what width you gave it.** If you are storing
> something other than 0/1 in a `tinyint(4)`, make it a `smallint`.
> **`decimal` / `numeric` become `double` by default**, which is a poor fit for money.
> Use `codegen.exact_types = true`, below.

### Exact decimals and NULL (exact_types)

With `codegen.exact_types = true`, the generated types do not lose values (since 3.6.0; the default is `false`).
**Applications made with `jimble new` start with `true`.**

```conf
codegen {
	package     = "db"
	exact_types = true
}
```

| Column | `false` (default) | `true` |
| --- | --- | --- |
| `decimal` / `numeric` (NOT NULL) | `double` | `java.math.BigDecimal` (digits and scale as in the DB) |
| `decimal` / `numeric` (nullable) | `double`; NULL reads as `0.0` | `BigDecimal`; NULL reads as `null` |
| Integers, `double`, booleans (nullable) | `int` / `long` / `double` / `boolean`; NULL reads as `0` / `false` | `Integer` / `Long` / `Double` / `Boolean`; NULL reads as `null` |
| Integers, `double`, booleans (NOT NULL) | primitive | the same |
| `float` / `real` / `double` | `double` | the same (they are binary fractions to begin with) |

A `double` cannot hold `9007199254740993.00` (it becomes `9007199254740992`). A `BigDecimal` can.

**A `null` from an accessor means one of two things**: the SQL value is NULL, or the column was not selected. `contains…()` tells them apart.

```java
Long decidedBy = request.decidedBy();       // null for NULL, and null when not selected
request.containsDecidedBy();                // true when selected (even if NULL)
request.containsKey(Request.decided_by);    // the same
```

A NOT NULL column that was not selected still reads as `0` / `false` (`0` for `BigDecimal`), as before.

- The setter of a `BigDecimal` column takes only `BigDecimal`. Nullable numbers and booleans get two setters, one that takes `null` and one that takes the primitive, so `qty(5)` still compiles
- Of the `Column` types, only decimals change, to `BigDecimal.class`. `clazz()` of a nullable number stays `int.class` and so on (`isNullable()` says whether it can be NULL), so `sql.value_check` behaves the same
- Column defaults keep their scale, as `new BigDecimal("0.00")`. When the default of a decimal or a nullable number is an expression such as a function call, `null` (the DB decides) is written instead of `0`
- **JSON output keeps the digits** (`"price":9007199254740993.00`). **A decimal read from JSON into `Data` is a `Double`**, so take long values as a string (`"9007199254740993.00"`), or read them into a record with a `BigDecimal` component through `Dson.decodes(json, type)`
- `NaN` in a PostgreSQL `numeric` cannot become a `BigDecimal`, so reading it throws `DataConversionException`. `bigint unsigned` is still a `long` (reading a value beyond `long` throws)

#### Moving an existing application

Leave the key out and the generated code does not change by a single byte. To move:

1. Add `codegen { exact_types = true }` and run `./gradlew codegen`. The schema class comment now says `codegen.exact_types = true`, so you can tell which mode produced it
2. Fix the compile errors: `double price = row.price()` → `BigDecimal`, `.price(10.5)` → `.price(new BigDecimal("10.50"))`
3. **Look for code that still compiles, too.** `int qty = row.qty()` on a nullable column throws `NullPointerException` when it is NULL.
   Compare `BigDecimal` with `compareTo`, not `equals` (`1.0` and `1.00` are not `equals`). Check places that use `var` as well
4. Commit the generated code and check it with `codegenCheckReadOnly`

Your own classes that extend an accessor (`class RateData extends AbstractRateData<RateData>`) are left alone by `codegen` as long as they live outside `db/`.
`examples/approval-data` uses this mode.

### On PostgreSQL

Write `db.xxx.product = postgresql` and **the same `./gradlew codegen` works**
([Using the DB](./db)). Only the reading side changes; the shape of the
generated classes is the same.

There are a few places where it does not line up with MySQL.

| What it is | What happens |
| --- | --- |
| `bigserial` / `serial` | Read as auto-increment columns (the `nextval(...)` default is not emitted) |
| **Expression indexes** | Something like `create unique index ... (lower(code))` <b>does not count as a unique key</b>. The column cannot be recovered, so this avoids mistaking the remaining columns for a unique set |
| **Partial indexes** | Ones with a `where` <b>do not count as a unique key</b> either. They are only unique among the rows that match the condition |
| The generated `SchemaSQL` | Written in that product's DDL (comments come out separately, as `comment on ...`) |

> [!NOTE]
> **If the catalog cannot be queried, we fail.** Silently treating it as "zero
> tables" and deleting the generated code would hide the cause.

### Tables that are not generated

The tables jimble creates for itself (`migration` / `db_cache` / `session` /
`batch_*` and so on) are excluded automatically.
**The application names its own MQ queue tables**, so list those yourself.

```conf
codegen {
	package        = "db"
	exclude_tables = ["mq_blog", "mq_scheduler"]
}
```

> [!NOTE]
> Wildcards do not work (you cannot write `mq_*`). List them one by one.

## Checking that the generated code is current

This compares the committed code with the schema of a database. **There are two routes, depending on whether the DB is written to** (since 3.6.0).

| Task | What it does | DB |
| --- | --- | --- |
| `codegenCheckReadOnly` | Compare with **the DB as it is now** | read only |
| `migrateAndCodegenCheck` | Apply the pending migrations, then compare | **writes** |
| `codegenCheck` | Same as `migrateAndCodegenCheck`. The name used up to 3.5; its behavior has not changed | **writes** |

- **A throwaway DB in CI**: `migrateAndCodegenCheck`. It compares with the result of applying all the committed SQL
- **A DB you share, or one close to production**: `codegenCheckReadOnly`

`codegenCheckReadOnly` does more than skip `migrate`: it also avoids the writes that used to happen behind connecting.

- It does not create a missing database (`create_database_sql` is not run; it says the database is missing and fails)
- It does not create the framework tables (`db_lock`, `db_value` and so on)
- It makes the connection (session) read only, so the DB refuses anything that tries to write
- It writes files only under `build/codegen-check-readonly/`. Neither the committed code nor your own sources change

Pending migrations do not stop it. It warns with their count and names, and reports the comparison with the DB as it is now.
**To fail when migrations are pending, run `migrateCheck`** next to it (also read only).

```
blog_example: マイグレーションがそろっていません（未適用 1 件・余分 0 件・ハッシュ違い 0 件）。いまの DB のまま生成します。未適用: 003_add_tag.sql
```

> In English: "blog_example: the migrations are not in step (1 pending, 0 extra, 0 with a different hash). Generating from the DB as it is. Pending: 003_add_tag.sql"

> [!TRAP]
> **In a multi-module application, the local default lets `compileJava` of a module you depend on bring in `migrate`.**
> `codegenCheckReadOnly` fails before anything starts if a task that writes to the DB would run with it.
> Add `-Pjimble.autoGenerate=false`.

> [!NOTE]
> Read only is a mark on the connection. Connect to the DB directly, not through something that hands the same connection to other clients, such as PgBouncer in transaction mode.
> The surest protection is to connect as a user that only has read privileges.

## Configuration

```conf
migration {
	on_startup            = "auto"   # auto | true | false. auto applies them everywhere but locally
	down                  = false    # whether to roll back
	lock_timeout  = 1m
	resource_dir          = "migration"
}

codegen {
	package        = "db"
	exclude_tables = []
	exact_types    = false   # BigDecimal for decimals, boxed types for nullable numbers and booleans (since 3.6.0)
}
```

## From the CLI

Where Gradle is not available (CI, production), the CLI does the same things.

```bash
java -cp app.jar io.jimble.db.cli.JimbleDbCli migrate
java -cp app.jar io.jimble.db.cli.JimbleDbCli migrateCheck
java -cp app.jar io.jimble.db.cli.JimbleDbCli codegen src/main/java
java -cp app.jar io.jimble.db.cli.JimbleDbCli codegenReadOnly build/generated-check
```

| Command | DB |
| --- | --- |
| `migrate` | writes |
| `migrateCheck` | read only |
| `codegen` | **writes** (it applies no migrations, but connecting creates the database and the framework tables if they are missing) |
| `codegenReadOnly` | read only; warns about pending migrations (since 3.6.0) |

Up to 3.5, `migrateCheck` did not create the migration tables, but connecting still created the database and the framework tables (`db_lock` and so on).
Since 3.6.0 it creates nothing. **If the database does not exist, it fails instead of creating it.**

The options for `migrate` and `migrateCheck` are in
[Applying to databases lined up side by side](#applying-to-databases-lined-up-side-by-side).

Both the configuration and the SQL are looked up **from the classpath**.
The Gradle tasks are listed in [the Gradle plugins](./gradle).
