---
title: SQL DSL
summary: SQL.select / insert / update / delete
section: Database
order: 2
---

# SQL DSL

You can write SQL as a string, but the DSL gives you types.

## Selecting

```java
List<Data> posts = db.selectList(
	SQL.select()
		.from(Post.instance())
		.where(Post.published.eq(true))
		.orderBy(Post.created_at.desc())
		.limit(20)
);
```

There are `limit` and `offset`. Pass nothing to `select()` and you get every column.
Pass columns to pick them.

```java
SQL.select(Post.id, Post.title).from(Post.instance())
```

## Conditions

```java
.where(Post.id.eq(1L))
.where(Post.title.like("%jimble%"))
.where(Post.created_at.ge(from).and(Post.created_at.lt(to)))
.where(Post.id.in(List.of(1L, 2L, 3L)))
```

Call `where` more than once and the conditions are joined with AND.

For OR and parentheses, group with `Dsl.anyOf(...)` / `Dsl.allOf(...)` (since 1.5.0).
Chaining `a.or(b).and(c)` reads **left to right** as `(a OR b) AND c` (since 2.2.3; up to 2.2.2 it was written
without parentheses as `a OR b AND c`, that is `a OR (b AND c)`).

> [!TRAP]
> **Do not pass the request straight to `apply(Data)` / `setRow(Data)` / `valueRow(Data)`.** They accept any column name,
> so `?where[users][password_hash|starts_with]=...` can probe columns the page never shows, and a form can add `role`.
> Use **the forms that take the allowed columns** (since 2.2.3):
> `apply(data, User.name, User.created_at)`, `setRow(form, User.nickname, User.bio)`.

```java
.where(Post.shop_id.eq(shopId), Dsl.anyOf(Post.status.eq("draft"), Post.status.eq("review")))
// WHERE (shop_id = ?) AND ( status = ? OR status = ?)
```

> [!TRAP]
> **One condition holds one comparison.** `Post.id.ge(1).le(9)` fails when the SQL is built —
> up to 1.4 **only the last `le(9)` survived, with no exception**. Use `between(a, b)` for a range
> and `.and(Post.id.le(9))` for a second condition.
> Calling `and(...)` / `or(...)` directly on a column also fails (up to 1.4 it returned `null`).

> [!NOTE]
> **`contains`, `starts_with` and `ends_with` look for the text you passed, literally.**
> A `50%` typed into a search box is looked up as the string **`50%`**, not as "anything starting with 50",
> and `a_c` does not match `abc` (`%` and `_` are escaped and an `ESCAPE '!'` clause is added).
> **When you want to write the `%` yourself, use `like(...)`** — that one passes the value through as-is.

> [!NOTE]
> **`in(...)` takes a `List` or an array**, including primitive arrays such as `long[]` and `int[]`.
> **An empty list (or `null`) fails while the SQL is being built** — `IN ()` is broken SQL, and
> collapsing it to `IN (NULL)` **matches no row and quietly returns nothing**.

> [!NOTE]
> **Compare with `NULL` using `is_null()` / `is_not_null()`.**
> `eq(null)` / `not(null)` throw `SqlBuildException` while the SQL is being built, because `= NULL` matches no row.

### Values that do not fit the column type are refused (3.4.0)

```java
.where(Post.id.eq("abc"))        // SqlBuildException
.where(Post.id.eq("12"))         // fine (text that reads as a number)
.where(Post.published.eq("true")) // SqlBuildException
```

When MySQL / MariaDB compare a numeric column with text, they read `'abc'` as **0** and `'12abc'` as **12**. Nothing fails,
so a wrong value **quietly matched the wrong row** (on MariaDB, `DELETE ... WHERE id = '12abc'` deletes row 12).
jimble checks the value against the type of the generated column and throws `SqlBuildException` before anything is sent.

| Column type | Accepted | Refused |
| --- | --- | --- |
| `long` / `int` / `double` | Any number type, `Boolean`, text that reads as a number (`"12"` `" 12 "` `"+1.5"` `"1e3"`) | Empty text, `"abc"` `"12abc"` `"12,000"` `"NaN"`, full-width digits, dates, enums, `UUID`, `Data`, binary |
| `boolean` | `Boolean`, any number type, text that reads as a number (`"1"` `"0"`) | **`"true"` `"false"`** (MySQL reads both as 0), empty text, and the same types as above |
| `Date` | `Date`, `Timestamp`, java.time dates and date-times, date-shaped text (`"2026-12-01"` `"2026/12/01 10:00"` `"2026-12-01T10:00:00+09:00"` `"20261201"`), numbers of the same shape, 0 | `"abc"`, empty text, `"2026-12"`, `"2026-13-01"`, epoch seconds and milliseconds, a time alone, `Boolean`, enums, `UUID`, `Data`, binary |
| `String` / `Data` | Everything | Nothing |

- Checked: `eq` `not` `gt` `lt` `ge` `le` `between` (both ends) `in` `not_in` (each element). Text matching such as `like`, columns and expressions (`Dsl`), and subqueries are not checked
- Markers in `SQL.template` are checked at `bind`
- **Values are never converted.** What passes reaches the DB exactly as before (PostgreSQL still refuses to compare a `bigint` column with `"12"`)
- The message names the column and the types, never the value

> [!TRAP]
> **Pass request text straight through and a non-numeric input (`?id=abc`) becomes a 500.**
> [Validate](./validation) first, or convert with `getLong` and the like. When a search box is empty, leave the condition out.

> [!NOTE]
> **Some places are not checked:** `apply(Data)`, columns of `SQL.sub(...)`, `TemporaryColumn`, subclasses of `Column`, and the values of `UPDATE ... SET` and `INSERT`.
> For `SET` and `INSERT`, MySQL / MariaDB in strict mode and PostgreSQL refuse the value themselves (with strict removed from `sql_mode`, a 0 is stored silently).
> **Generated code left over from codegen 3.3.0 or earlier can refuse correct values too.** On PostgreSQL, it has `interval`, range and array types, and your own types whose name contains
> `int` / `date` (`fingerprint`, say), as `int` or `Date` columns. Run `./gradlew codegen` again and they become `String` (domains: the underlying type), so correct values pass ([Type mapping](./codegen)).
> **A number given to a `String` column passes too.** On MySQL `code = 12` also matches `'12abc'`, so pass it as text.

If you cannot fix the callers right after upgrading, `sql.value_check = warn` logs a WARN instead of throwing (once per column and type).
**While it is on, wrong values keep matching the wrong rows, as before.** The setting goes away in 4.0.

## `EXISTS` (correlated subqueries)

Pass a subquery to `Dsl.exists(...)` / `Dsl.notExists(...)` (since 3.3.0).

```java
// Posts that have a published comment
SQL.select()
	.from(Post.instance())
	.where(Dsl.exists(SQL.select(Comment.id)
		.from(Comment.instance())
		.where(Comment.post_id.eq(Post.id), Comment.published.eq(true))))
// WHERE ( EXISTS (SELECT ... FROM comment WHERE (comment.post_id = post.id) AND (comment.published = ?)))
```

They work inside `and` / `or` / `Dsl.anyOf`, and in the `where` of `UPDATE` / `DELETE`.

> [!TRAP]
> **Write the link to the outer table (`Comment.post_id.eq(Post.id)`) in the subquery's `where`.**
> If you forget it, every post matches as soon as there is a single comment, and nothing throws.

> [!TRAP]
> **`column.exists(...)` is not usable** (`SqlBuildException` while building). `EXISTS` has no left-hand side.
> Up to 3.2.0 it built `column EXISTS (...)`, which was always a syntax error in the database.

> [!NOTE]
> `not_in(subquery)` matches nothing when the subquery's column contains even one `NULL` (that is how SQL works).
> To look for "has none", use `Dsl.notExists(...)`.

## Joins

```java
SQL.select()
	.from(Post.instance())
	.left(Comment.instance()).on(Comment.post_id.eq(Post.id))
	.where(Post.id.eq(id))
```

Inner joins are `inner(...)`. An `on()` attaches to the join right before it.
Calling it twice joins the conditions with AND. **Calling `on()` where there is no join fails**
(up to 1.4, when `from` was still a plain table, **the ON was silently dropped**).

The result nests under the table name, so you get it with `row.getData("comment")`.

### Index hints (MySQL)

Put `forceIndex(...)` / `useIndex(...)` / `ignoreIndex(...)` on a table and pass it to `from` or a join (since 2.5.0).

```java
SQL.select()
	.from(Orders.instance().forceIndex("orders__created_at"))       // FROM `orders` FORCE INDEX (`orders__created_at`)
	.left(Customer.instance().useIndex("customer__code"))           // LEFT JOIN `customer` USE INDEX (`customer__code`)
	.on(Customer.id.eq(Orders.customer_id))
	.where(Orders.created_at.ge(from))
```

| | |
| --- | --- |
| `forceIndex` | Make it use that index (always in preference to reading the whole table) |
| `useIndex` | Make it choose from those indexes |
| `ignoreIndex` | Keep it off that index. The primary key is `"PRIMARY"` |

You can list as many names as you like. Anything that does not look like a name (spaces, quotes, parentheses) is a `SqlBuildException` before anything is built.

> [!TRAP]
> **Treat it as a last resort.** When the optimizer picks the wrong index it is usually stale statistics (`ANALYZE TABLE`), a missing index, or a condition that does not fit the index.
> A hint keeps using that index even after the data grows and another index would be faster. If you use one, confirm with `EXPLAIN` that it works.
>
> **PostgreSQL has no hints, so building it raises `DialectException`** (it is not silently dropped; dropping it would leave "fast on MySQL, slow on PostgreSQL" unnoticed).

### Optimizer hints (MySQL)

`optimizerHint(...)` writes `/*+ ... */` right after `SELECT` (since 3.3.0).

```java
SQL.select()
	.from(Post.instance())
	.where(Post.title.like(keyword))
	.optimizerHint("MAX_EXECUTION_TIME(1000)")      // SELECT /*+ MAX_EXECUTION_TIME(1000) */ ...
```

With `MAX_EXECUTION_TIME(1000)`, MySQL stops the query after one second (`SqlExecuteException`). It suits search lists that can get heavy.
Call it more than once and the hints line up in the order you called.

> [!TRAP]
> **Never pass user input.** The text goes into the SQL as is (it cannot be a `?` parameter).
> Text containing `*/`, `/*`, `?` or control characters (line breaks and so on), or empty text, is a `SqlBuildException` right at the call. Whether the hint itself is correct is not checked.

- **MySQL ignores a misspelled or ineffective hint instead of failing** (a warning only). Confirm with `EXPLAIN`
- **MariaDB 11.4 skips the hint as a plain comment** (`MAX_EXECUTION_TIME` has no effect either). On MariaDB, use `max_statement_time`
- It also goes into the count SQL (`selectListWithRowCount`, `countUpTo`), in both the outer and the inner `SELECT` (`MAX_EXECUTION_TIME` only works in the outer one, index and join hints only in the inner one)
- It survives `copy()` and `SQL.template`. A hint cannot hold a value marker (`Dsl.param`)
- **On PostgreSQL, building it raises `DialectException`** (it is not silently dropped). To cap the running time, use `statement_timeout`

## Subqueries in `FROM` (`SQL.sub`)

Pass `SQL.sub(subquery, "alias")` to `from` or a join (since 3.3.0).

```java
SubQuery hits = SQL.sub(
	SQL.select(Comment.post_id, Dsl.count().as("n"))
		.from(Comment.instance())
		.where(Comment.published.eq(true))
		.groupBy(Comment.post_id), "hits");

List<Data> rows = db.selectList(SQL.select(Post.title, hits.column("n"))
	.from(Post.instance())
	.inner(hits).on(hits.column("post_id").eq(Post.id))
	.where(hits.column("n").ge(10L)));

rows.getFirst().getData("hits").getLong("n");      // the result nests under the alias
```

- **Refer to its columns with `hits.column("name")`, and list them in the `SELECT` yourself.** The name is the column name in the inner `SELECT`, or the one given with `as(...)`.
  `SQL.select()` without columns is a `SqlBuildException` when `from` holds only the subquery; joined to a table, only the table's columns come out
- Do not repeat a name inside (the `id` of two joined tables, for example). Tell them apart with `as(...)`
- The alias is up to 64 letters, digits, `_` and `$`. `__` and a trailing `_` are not allowed (`__` separates table names in results)
- Values bind in the order written. Those of the inner `where` / `having` / `limit` come before those of the outer `where`
- `selectCached` is also cleared when a table inside changes. If the inner `FROM` is written with `new FreeSQL(...)` and its tables are unknown, the result is not cached
- The builder you pass is kept, not copied. Do not change it afterwards
- A builder whose `from` starts with a subquery cannot be used with `selectKeyset` or `selectListPerformance` (they need a table with a primary key first)

## Counting up to a limit (`countUpTo`)

Where "1000 or more" is enough, this avoids counting every row (since 3.3.0).

```java
long hits = db.countUpTo(builder, 1001);
String text = hits > 1000 ? "1000 or more" : String.valueOf(hits);
// SELECT COUNT(...) FROM (SELECT 1 ... WHERE ... LIMIT ?) ...
```

It uses the builder's conditions, joins, `groupBy` and `having` as they are, and stops reading once the limit is reached. The builder is not changed.

> [!TRAP]
> **The builder's `limit` / `offset` / `paging` / `orderBy` and locks (`forUpdate` and so on) are ignored.**
> That lets you pass the builder that fetches a page and count the total (same as the count in `selectListWithRowCount`).
> If you need the count after `limit`, wrap it in `SQL.sub` and take `Dsl.count()`.

- With `groupBy` it counts the groups. It has to read until the grouping is done, so it may not stop early
- **When few rows match, the limit is never reached and it reads to the end.** It does not make a condition without an index fast
- The limit is 1 or more (0 or less is a `SqlBuildException`). A `SQL.template` cannot be passed

## Inserting, updating, deleting

```java
long id = db.insertKey(
	SQL.insert(Post.instance())
		.value(Post.title, title)
		.value(Post.created_at, new Date())      // the application's clock
);

int updated = db.update(
	SQL.update(Post.instance())
		.set(Post.published, true)
		.where(Post.id.eq(id))
);

int deleted = db.delete(
	SQL.delete(Post.instance()).where(Post.id.eq(id))
);
```

> [!NOTE]
> **Decide which clock stamps the row.** `new Date()` is **the application's** clock;
> `Dsl.now()` is **the database's**.
>
> ```java
> .value(Post.created_at, Dsl.now())       // the database's clock
> ```
>
> **Running more than one application node? Prefer the database's clock** — when the
> nodes' clocks drift, **a row inserted later can carry an earlier timestamp**, and a
> list ordered by creation time silently swaps rows around.

`insertKey` returns the generated key (it throws if no key was generated). When you do not need the ID,
use `insert` (it returns nothing). For `INSERT ... SELECT` and anything else where you need the count, use `execute(...)`.

`update` / `delete` return the number of rows hit. **Every failure is a `SqlExecuteException`**;
a unique-constraint violation alone is a `DuplicateKeyException` ([Using the DB](./db)).

> [!NOTE]
> The current time is `Dsl.now()`. **The string `"now()"` goes in as a plain string** (1.x replaced it with the current time).

Updating only the fields that were sent looks like this.

```java snippet=rest-patch
```

## Using functions

The functions live on `Dsl`. **Every one of them works on both MySQL and
PostgreSQL.**

```java
SQL.select(Dsl.count(), Dsl.max(Post.created_at)).from(Post.instance())
```

Things like `CASE WHEN` that **can be either a value or a column** cannot be
passed to `select` directly. Wrap them in a `SelectQuery`.

```java
SQL.select(new SelectQuery().dsl(Dsl.caseWhen()...)).from(...)
```

Pass one unwrapped and it is treated as **a bound value**, not a column.

### The list

| Family | Functions |
| --- | --- |
| String | `lower` / `upper` / `trim` / `ltrim` / `rtrim` / `length` / `byteLength` / `substring` / `replace` / `left` / `right` / `lpad` / `rpad` / `reverse` / `repeat` / `concat` / `concatWs` / `md5` / `locate` |
| Numeric | `abs` / `mod` / `power` / `sqrt` / `sign` / `exp` / `ln` / `log10` / `ceiling` / `floor` / `round` / `truncate` / `greatest` / `least` |
| Date | `now` / `curDate` / `curTime` / `date` / `year` / `month` / `day` / `hour` / `minute` / `second` / `quarter` / `dayOfWeek` / `dayOfYear` / `weekOfYear` / `dateAdd` / `dateSub` / `dateDiff` / `secondsBetween` / `unixTimestamp` / `fromUnixTime` / `secondsAgo` … `yearsAfter` |
| Conditional and casting | `caseWhen` / `ifThenElse` / `ifnull` / `coalesce` / `nullif` / `cast` / `castDecimal` / `regexp` / `regexpIgnoreCase` |
| Aggregate | `count` / `countDistinct` / `sum` / `sumDistinct` / `min` / `max` / `avg` / `stddev` / `variance` / `groupConcat` / `groupConcatDistinct` |
| Window | `rowNumber` / `rank` / `denseRank` / `nTile` / `lag` / `lead` / `firstValue` / `lastValue` / `over` |
| JSON and geospatial | `jsonExtract` / `jsonUnquote` / `stGeomFromText` / `stDistanceSphere` / `stWithin` / `match` |

```java
// Tidy up the name, and fall back to "(no name)" when it is empty
Dsl.coalesce(Dsl.trim(Post.title), "(no name)").as("title")

// Count per month
SQL.select(Dsl.year(Post.created_at).as("y"), Dsl.month(Post.created_at).as("m"), Dsl.count())
    .from(Post.instance())
    .groupBy(Dsl.year(Post.created_at), Dsl.month(Post.created_at))

// 30 days from now
Dsl.dateAdd(Post.created_at, 30, DateUnit.DAY)

// Roll the tags up into one string
Dsl.groupConcat(Tag.name, "/").as("tags")
```

Units (`DateUnit`) and types (`CastType`) are enums. **You cannot pass strings.**
They go straight into the SQL, so the API is built so that a string from outside
cannot reach them.

## Filtering on an aggregate (`having`)

**An aggregate can be a condition directly** — the same way a column can.

```java
SQL.select(
        Department.id
        , Dsl.sum(Request.amount).as("total"))
    .from(Request.instance())
    .groupBy(Department.id)
    // only departments over 500,000
    .having(Dsl.sum(Request.amount).ge(500_000L));
```

It works inside `CASE` too.

```java
new SelectQuery().dsl(Dsl.caseWhen()
        .when(Dsl.sum(Request.amount).ge(500_000L)).then("large")
        .elseCase("small")).as("size")
```

Only the **comparisons** are there
(`eq` / `not` / `gt` / `lt` / `ge` / `le` / `between` / `is_null` / `is_not_null`).
`like` and `contains` are not, because they mean nothing against an aggregate.

> [!TRAP]
> **It cannot go in `where`.** SQL evaluates `WHERE` before aggregation.
> Filtering on an aggregated value is what `having` is for.

## Window functions

**They attach an aggregate to each row without collapsing rows.** Unlike
`GROUP BY`, you do not lose rows.

```java
SQL.select(
        Sale.shop_id
        , Sale.amount
        // Sales rank within each shop
        , Dsl.rank().partitionBy(Sale.shop_id).orderBy(Sale.amount.desc()).as("rank")
        // Running total
        , Dsl.over(Dsl.sum(Sale.amount))
            .orderBy(Sale.sold_at.asc())
            .rowsBetween(WindowFrame.unboundedPreceding(), WindowFrame.currentRow())
            .as("total"))
    .from(Sale.instance());
```

What you pass to `Dsl.over(...)` is an aggregate (`sum` / `count` / `avg` and so
on). Put an alias or a calculation inside it and you get an exception (attach
those after the `OVER`).

> [!WARNING]
> **A window function cannot go in `where` or in `having`.**
> SQL forbids it, because a window function is evaluated after both of them.
> Write `Dsl.rowNumber().over(...).eq(1)` and you get an exception **the moment
> the SQL is built.** To filter on a rank, select it in a subquery first and
> filter on the outside.

## `in` will not take an empty list

```java
where(Site.id.in(List.of()))   // ← throws the moment the SQL is built
```

`IN ()` is a syntax error. **Send it to the database quietly and the error
message tells you nothing about where the empty list came from** (F-D-07).

**We do not "drop the condition when the list is empty."**
`in(empty)` means "matches nothing"; dropping the condition means **everything**.
Only the caller knows which one was meant, so the caller decides.

```java
if (ids.isEmpty()) {
	return List.of();          // "matches nothing"
}
where(Site.id.in(ids));
```

## Reusing a fixed-shape SELECT (`SQL.template`)

If you run the same shape of SELECT on every request (same tables, same columns, same WHERE,
only the values differ), **build the shape once and swap in the values** (3.0.0).

```java
// Build once (keep it in a static final)
static final SelectTemplate POST_BY_ID = SQL.template(SQL.select()
	.from(Post.instance())
	.where(Post.id.eq(Dsl.param("id")))
	.where(Post.deleted_at.is_null()));

static final SelectTemplate POSTS_IN = SQL.template(SQL.select()
	.from(Post.instance())
	.where(Post.site_id.eq(Dsl.param("site")))
	.where(Post.id.in(Dsl.params("ids")))       // a list of values for IN
	.orderBy(Post.id.asc()));

// On each request, bind the values and run it
Optional<Data> post = db.select(POST_BY_ID.bind("id", id));
List<Data> posts    = db.selectListCached(POSTS_IN.bind("site", siteId, "ids", ids));
```

- **Put `Dsl.param("name")` where a value goes, and `Dsl.params("name")` where `in` / `not_in` takes a list.**
  Bind the values with `bind("name", value, ...)` (or a `Map`). A missing or unknown name is a `SqlBuildException`
- **The SQL text is built once per dialect.** The per-request work (creating the builder, writing the SQL,
  collecting the parameters) goes away. The wider the tables you select all columns from, the more it saves
- **The SQL, the parameters and the shape of the result (`Data` nested by table name) are the same as
  binding the values into a builder of the same shape.** `selectCached` / `selectListCached` work too, with the same cache key
- The statement changes with the number of `in` values: one `?` per value (one template serves any count)
- Values that are not markers (the `1` in `status.eq(1)`) are sent as they are, every time
- A template does not change once built, so threads can share it

> [!TRAP]
> **`bind` does not take `null`** (`SqlBuildException`). As with `eq(null)` on a builder, `= NULL` matches no row.
> To compare with NULL, build a separate template that uses `is_null()`.
> **An empty list is refused as well** (just as `in` refuses one).
> **So are SQL parts such as columns and expressions** (the marker is already a `?`, so the part object itself would be sent).
> To compare with a column, build a template with that column in place of the marker.
> **Nor values that do not fit the column type** (3.4.0; the [same rules](#values-that-do-not-fit-the-column-type-are-refused-340) are applied at `bind`).
> **`starts_with` / `contains` / `ends_with` cannot take a marker** (they turn the value into a string with `%`).
> Use `like(Dsl.param("q"))` and bind the value with the `%` added and escaped.

> [!TRAP]
> **The markers (`Dsl.param` / `Dsl.params`) only work inside a template.**
> Pass a builder holding a marker straight to `db.select(...)` and you get a `SqlBuildException` before anything is sent.
> **Do not use a builder again after handing it to `SQL.template(...)`.**
> The template copies the lists of clauses, but shares the FROM and condition parts with the original,
> so adding `inner(...)` to the original later changes the template too.
> Building it in place, `SQL.template(SQL.select()...)`, is the safe way.

**It does not suit statements that add WHERE conditions only sometimes** (the shape changes each time). Keep using a builder for those.

### Paged lists (markers in `limit` / `offset`)

`limit` and `offset` take a `Dsl.param` too (3.0.2). The SQL is the same `LIMIT ? OFFSET ?` as with numbers.

```java
static final SelectTemplate POSTS_PAGE = SQL.template(SQL.select()
	.from(Post.instance())
	.where(Post.site_id.eq(Dsl.param("site")))
	.orderBy(Post.id.desc())
	.limit(Dsl.param("per"))
	.offset(Dsl.param("skip")));

static final SelectTemplate POSTS_COUNT = SQL.template(SQL.select(Dsl.count().as("cnt"))
	.from(Post.instance())
	.where(Post.site_id.eq(Dsl.param("site"))));

List<Data> posts = db.selectList(POSTS_PAGE.bind("site", siteId, "per", paging.per(), "skip", paging.start() - 1));
long total = db.select(POSTS_COUNT.bind("site", siteId)).map(d -> d.getLong("cnt")).orElse(0L);
```

- **Bind a non-negative integer (`long` / `int`).** A negative number, a decimal, a string or `null` is a `SqlBuildException`
- **Listing everything (no `LIMIT`) is a different shape.** Build a separate template for `paging.perAll()`
- A template does not count rows (`selectListWithRowCount` does not take a template). Build a separate count template
- A marker in `offset` with no `limit` is a `SqlBuildException` from `SQL.template(...)` (with a builder too, `OFFSET` is only written when there is a `LIMIT`)

## Keyset pagination (`selectKeyset`, 3.1.0)

Paging with `limit` / `offset` **gets slower the further you go.** `OFFSET 100000` reads the 100,000 skipped rows every time.
For large lists, "load more" buttons and infinite scroll, use keyset pagination: it fetches the rows **after the last row's key of the previous page** with a WHERE.
With an index in the same order, every page is equally fast.

```java
// Keep the ordering in a constant (cursors are bound to it)
static final Keyset NEWEST = Keyset.of(Post.created_at.desc(), Post.id.desc());

KeysetPage page = db.selectKeyset(
	SQL.select().from(Post.instance()).where(Post.site_id.eq(siteId)),   // no ORDER BY / LIMIT
	NEWEST,
	context.request().bodyQuery().getString("cursor"),                    // null for the first page
	20);

context.response().put("page", page);
```

The response looks like this. The screen just puts `nextCursor` / `previousCursor` into the next request's `?cursor=`.

```json
{
  "page": { "list": [ ... ], "hasNext": true, "hasPrevious": true,
            "nextCursor": "1.n.t…~…", "previousCursor": "1.p.t…~…", "invalidCursor": false }
}
```

| | |
| --- | --- |
| `list()` | Rows of this page (in screen order, also after going back) |
| `hasNext()` / `nextCursor()` | Whether there is a next page / the cursor for "next" (`null` if none) |
| `hasPrevious()` / `previousCursor()` | Whether there is a previous page / the cursor for "previous" (`null` if none) |
| `invalidCursor()` | Whether the given cursor could not be read (the first page was returned instead) |

**Whether there is a next page is found by fetching one extra row** (`LIMIT 21`). No count query is sent.
In exchange, **there is no total count, no last page number, and no jumping to a page number.** Use `paging` for screens that need them.

### Setting the key

A cursor is the key values with a signature. **Without a key you get an `IllegalStateException`.**

```hocon
paging {
  cursor_secret = ${?PAGING_CURSOR_SECRET}          # an unguessable value, 32+ characters
  # cursor_previous_secrets = [${?PAGING_CURSOR_OLD}]   # also accept the old key while rotating
}
```

- **The content is not hidden.** The key values (dates, ids) can be read from a cursor. Do not use values you need to hide as keys
- A tampered cursor, a cursor for another ordering, or one made with a removed old key **does not throw: the first page is returned** and `invalidCursor()` is `true` (the same as treating `?page=abc` as page 1)
- `per` is capped at `paging.max_per` (default 200). 0 or less means 10

### Rules for keys

> [!TRAP]
> **Always include the primary key.** With only `Keyset.of(Post.created_at.desc())`, rows with the same timestamp are skipped or shown twice at page boundaries.
> Add the primary key last (`created_at DESC, id DESC`). Without it, `selectKeyset` refuses with a `SqlBuildException`.

- **Nullable columns cannot be keys** (`SqlBuildException` from `Keyset.of`). NULL cannot be compared, so those rows would silently disappear. Floating-point (FLOAT / DOUBLE) columns are refused too
- **Do not join a child table one-to-many** (posts with their comments, for example). The same primary key appears on many rows, so child rows are lost at page boundaries. Many-to-one joins (posts with their author) are fine
- Do not use long string columns as keys. A cursor over 2048 characters is an `IllegalStateException`
- **`orderBy` / `limit` / `offset` / `paging` on the builder is a `SqlBuildException`.** The ordering comes from `Keyset.of` and the size from `per`
- Ascending and descending can be mixed (`Keyset.of(Post.pinned.desc(), Post.id.asc())`)
- For speed you need **an index on the WHERE columns followed by the keys** (`(site_id, created_at, id)` above)
- Include the key columns in the `SELECT` (otherwise `IllegalStateException`)

> [!NOTE]
> When going back and the earlier rows were deleted so the page is not full, the first page is fetched again and returned.
> When going forward and every row after the cursor was deleted, an empty page with `hasPrevious() = true` is returned (show a "back to start" link).

## Product differences to watch

**Where the name is the same but the meaning is not**, the DSL lines them up.

| | How it is lined up |
| --- | --- |
| `length` | **Characters** (MySQL's `LENGTH` counts bytes). For bytes, use `byteLength` |
| `dayOfWeek` | **Sunday is 1** (PostgreSQL's `DOW` is 0, so we add 1) |
| `weekOfYear` | **ISO week** (MySQL's `WEEK` does not default to ISO, so we use `WEEKOFYEAR`) |
| `second` | Fractional seconds are **truncated** (raw PostgreSQL rounds, and can hand you 60) |
| `unixTimestamp` | Read in **the connection's time zone** (a raw PostgreSQL `timestamp` is treated as UTC) |
| `stddev` / `variance` | **Sample** (`STDDEV_SAMP` / `VAR_SAMP`) |
| `concat` | NULL if any argument is NULL (on PostgreSQL it becomes `\|\|`) |

Some things we **do not** line up.

| | The difference |
| --- | --- |
| `greatest` / `least` | **MySQL returns NULL if any argument is NULL; PostgreSQL ignores NULLs.** If NULL is possible, fill it with `ifnull` before passing it in |
| `regexp` | The regex dialects differ (MySQL 8 is ICU, PostgreSQL is POSIX). `^` `$` `[]` `+` are the same, but **`\d` only works on one of them.** Write `[0-9]` |
| Division by zero, negative lengths | MySQL returns NULL, **PostgreSQL blows up** (`mod(x, 0)`, `left(x, -1)`, and so on) |
| Passing a number to a string function | MySQL converts implicitly, **PostgreSQL blows up with "no such function".** Put a `cast` in between |
| `groupConcat` | MySQL **silently truncates** past `group_concat_max_len` (1024 bytes by default) |
| `cast` on a string that is not a number | MySQL returns **0**, PostgreSQL blows up |

**What the product does not have raises an exception (`DialectException`) at the
point where the SQL is built.**
The list is in [Using the DB](./db).

## When the DB product differs

**The same code emits SQL that follows `db.xxx.product`.**
Identifier quoting (`` ` `` and `"`), `ON DUPLICATE KEY UPDATE` versus
`ON CONFLICT`, `INSERT IGNORE` versus `ON CONFLICT DO NOTHING`, `RAND()` versus
`RANDOM()` — the builder absorbs all of it.

**What you cannot write for that product raises an exception
(`DialectException`) at the point where the SQL is built.**
Which ones those are is listed in [Using the DB](./db).

```java
// DialectException on PostgreSQL (to_char uses a different format language)
SQL.select(Dsl.dateFormat(Post.created_at, "%Y-%m-%d")).from(Post.instance());
```

## Running a batch

```java
List<Integer> counts = db.executeBatch(builderList);   // row counts
List<Long>    ids    = db.insertBatch(builderList);    // generated keys
```

**The two return different things.** `executeBatch` gives you row counts
(`List<Integer>`); `insertBatch` gives you the generated keys (`List<Long>`).
**Failures are exceptions.** Pass an empty list and you get an empty list back.

> [!TRAP]
> **Every builder you stack has to produce the same SQL.** The point of a batch is
> one statement with the parameters swapped in, so if the order you call `value()`
> changes partway through, the SQL changes too — **keep the order the same inside
> the loop**. When it does not match, you get a `SqlExecuteException` with `DB_998`
> (until this was fixed, **the values were silently shifted sideways** with no
> exception and no warning).

## Large results

When you do not want the whole thing in a list, take it one row at a time with a cursor.

```java
try (DB db = BlogExample.db();
	 ResultSetFetcher fetcher = new ResultSetFetcher()) {

	db.selectListWithFetcher(fetcher, SQL.select().from(Post.instance()));

	for (Data row : fetcher) {
		// arrives one row at a time
	}

}
```

> [!TRAP]
> **Close the `DB` too.** An ordinary statement **returns its connection to the pool
> as soon as it finishes**, so forgetting to close a `DB` leaves nothing behind — that
> is what makes the throwaway `DBUtil.getMainDB()` style work.
> **A cursor is the exception.** The `ResultSet` has to stay open until you have read
> it, so the connection **stays held until `close()`**. Close the `fetcher` but not the
> `DB` and **every call takes one more connection out of the pool** — the SQL succeeds
> and nothing is logged, so **nobody notices until the pool runs dry**.
> An unclosed one is picked up at the end of the execution (F-D-16), but that
> **writes an error to the log**.
