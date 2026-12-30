---
title: Validation and paging
summary: ValidationRule / ValidationExecutor, and how page and per are read
section: Basics
order: 4
---

# Validation and paging

## Validation comes in three levels

| Level | Class | What it does |
| --- | --- | --- |
| One field | `ValidationRule` | Stack up "not empty", "an integer from 1 to 120" |
| One request | `ValidationRules` | Bind rules to columns and run them in one pass. `validate` **throws a 422** on failure |
| One route | `ValidationExecutor` | On failure, **stop everything downstream and return 422** |

Use only the lower levels, or only the top one. Either works.

## Building a rule

```java
ValidationRule rule = new ValidationRule()
	.empty()
	.textLengthMax(100);
```

They run in the order you stacked them and **stop at the first failure** (one error per field).

| Kind | Methods |
| --- | --- |
| Required | `empty()` / `required()` (the same thing) |
| Character count | `textLength(min, max)` / `textLengthMin(min)` / `textLengthMax(max)` |
| Byte length | `textByteLength(min, max[, charset])` / `textByteLengthMin` / `textByteLengthMax` (UTF-8 by default) |
| Numbers | `integer()` / `integer(min, max)` / `integerMin` / `integerMax` / `number()` / `number(min, max)` / `numberMin` / `numberMax` |
| Typed numbers (3.6.0) | `int32()` / `int32(min, max)` / `int64()` / `int64(min, max)` / `decimal()` / `decimal(precision, scale[, min, max])` |
| Format | `bool()` / `email()` / `url()` / `domain()` / `date()` / `date(format)` / `regex(regex)` / `enumType(Class)` |
| Character classes | `characterType(CharacterType[])` / `characterType(Character[])` / both |
| Your own | `custom(IValidator)` |
| Conditional | `insertRequired()` |
| Number of values | `single()` (3.2.0) / `multiple()` (3.6.0) |

> [!NOTE]
> **`integer()` accepts the whole range of a long.** `"2147483648"` passes, and then `getInt` fails (500).
> Use **`int32()`** for a field you read with `getInt`, `int64()` for `getLong` and `decimal()` for `getBigDecimal` (3.6.0).
> A value that passes can always be read by the matching getter. All three include `single()`; add `multiple()` after them to take a list.
> To fix where the value is read from as well, see "Typed input" below.

> [!NOTE]
> **Everything other than `empty()` lets empty through.**
> `textLengthMax(100)` means "at most 100 characters, if there is a value";
> an empty string or `null` is not an error. **Always write required as `empty()`.**
> `empty()` also fails **when the key was not sent at all**.

> [!NOTE]
> **Rules check a list one element at a time.**
> `?age=5&age=6` passes `integer()`, and then `getInt("age")` throws `DataConversionException` (500).
> **Add `single()` to a field that takes one value** (3.2.0). It fails two or more values and nested values with a 422 (type `Single`).
> A list holding one value (`["5"]`) passes, and so do empty and missing values (it does not make the field required).

> [!NOTE]
> **Format checks are matched against the whole value.**
> `email()`, `url()`, `domain()`, `regex(...)` and `characterType(...)`
> do **not** pass just because something plausible appears somewhere inside —
> `hello a@example.com there` fails `email()`.
> `regex("[0-9]{4}")` means "the whole value is four digits",
> so **wrap it in `.*` when you want a partial match.**

> [!NOTE]
> **`email()` rejects every address the sending side (simplejavamail's default check) rejects**,
> so an address that passed cannot later fail to send and pile up MQ retries.
> The local part has no consecutive, leading or trailing dots (`a..b@`, `.a@` and `a.@` fail).
> Domain labels are letters, digits and hyphens, do not start or end with a hyphen, and are at most 63 characters; the last label is not all digits.
> The accepted characters are narrower than the sender's: letters, digits and `+ _ % - .` only (quotes, spaces, `Name <a@…>` and non-ASCII fail). The whole address is at most 254 characters.

> [!NOTE]
> **`bool()` accepts only `true` / `false` / `1` / `0`** (case does not matter).
> `yes` fails — **the reading side uses the same spellings**, so widening this
> means someone who answered "yes" gets stored as `false`.

> [!WARN]
> **`date()` and `date(format)` only check that the value can be read.**
> `2026-13-01` (month 13), `2026-02-31` (Feb 31st) and
> `2026-09-12x` (trailing junk) all **pass**.
> `date()` goes through the same shared conversion as database reads and request binding.
> **To check that the date is real, stack a `regex(...)` on it or write a `custom(...)`.**

## Binding rules to columns

```java snippet=validation
```

- **Errors across fields are all collected** (being told about them one at a time is the worst possible experience for the person retyping the form)
- **A field that was not sent fails only the rules with `empty()` (`required()`) in them.** Other rules do not look at it
- A rule with `insertRequired()` means "required on insert; on update, checked only when sent" (see "Required only on insert" below)
- When an array arrives for one column, every element is run through
- `put(rule)` (with no column) lets you write cross-field checks that belong to no single field. Say which column is wrong with `InvalidInputException` (see "Writing your own validator"); otherwise the field name is `unknown`

### Writing your own validator

`custom(...)` returns **`false` when the input is wrong**. To give a reason or a column, throw `InvalidInputException` (3.6.0). Its message goes into the 422 body as it is.

```java
rules.put(new ValidationRule().custom((db, req, insert, value) -> {
	if (req.getInt("start") >= req.getInt("end")) {
		throw new InvalidInputException(Event.end, "The end must be after the start");
	}
	return true;
}));
```

**No other exception counts as wrong input** (3.6.0).

| What the validator produced | Result |
| --- | --- |
| `false` / `InvalidInputException` | 422 |
| `DataConversionException` (`req.getInt(...)` and friends could not read **a value of this request**) | 422 (an error on that field) |
| `ValidationException` (it ran another `rules.validate(...)`) | 422 (the inner errors are merged) |
| Any other `HttpException` (403 and so on) | Passed through |
| Anything else (a bug in the validator, a database failure, a `DataConversionException` from a database row) | **500**. `ValidatorFailedException` carries the field, the validator and the original exception, and is logged with the execution id |

> [!WARN]
> Up to 3.5, a bug in a validator or a database failure became a 422 ("検証できませんでした") and the cause was lost.
> **If a validator relied on an exception such as `NumberFormatException` from `Integer.parseInt(...)` to produce a 422, make it return `false`.**
> Until then, `validation.internal_error = "invalid"` brings back the 422 of 3.5 (the cause is logged at ERROR).
> A `put(rule)` without a target column also used to pass even when it returned `false`. That is fixed too, and the setting does not bring it back.

### The raw shape of an error

What `errors(...)` returns is **not wording.** It is which kind of check failed, and the settings it failed against.

```java
{ "validation_type": Empty, "validation_setting": {}, "input": "" }
```

`ValidationMessages.toMessages(errors)` turns that into something a person can read:
**a map of field name to messages**.

```json
{ "title": ["入力してください"], "age": ["1 以上 120 以下の整数で入力してください"] }
```

> [!TIP]
> Because the result carries a kind instead of wording, **the same validation result can become Japanese, English, or an API code.**

### Swapping the wording

```java snippet=validation-message
```

> [!TRAP]
> `ValidationMessages` is **static and global**. If you swap it in a test,
> call `ValidationMessages.reset()` in a `finally`.
> Forget, and **the tests that run afterwards are the ones that fail.**

## Typed input (Input)

**One definition for both checking and reading** (3.6.0). Describe each field with `InputField`, and say **where it is read from**.

```java snippet=typed-input
```

- **Sources are not mixed.** `bodyAll()` overwrites in the order path → query → form → json, so sending `{"id": 9}` to `/items/1` makes the id 9. `path(ID)` looks at the path only
- All violations come back together in one 422. Field names carry their position (`items[2].count`), and the body has the same shape as with `ValidationRules`
- A field is an immutable value: keep it in a `static final` and reuse it. Pass `in.get(...)` the same instance you read with

| Create | Type you get |
| --- | --- |
| `InputField.string(name)` | `String` |
| `InputField.int32(name)` / `int64(name)` | `Integer` / `Long` |
| `InputField.decimal(name)` / `decimal(name, precision, scale)` | `BigDecimal` (JSON decimals keep the digits as written, without going through double) |
| `InputField.bool(name)` | `Boolean` |
| `InputField.object(name, fields...)` | `InputValues` (nested) |

| Condition | Meaning |
| --- | --- |
| `required()` | Required |
| `range(min, max)` / `min` / `max` | Range, both ends included (integers and decimals) |
| `rule(ValidationRule)` | Apply existing rules such as length, email or enum (no `db` is passed) |
| `multiple()` / `count(min, max)` | A list / how many. Write ranges and rules before `multiple()` |

Absent values are told apart like this.

| Sent | `state(field)` | `get(field)` when optional | With `required()` |
| --- | --- | --- | --- |
| No key | `MISSING` | `null` | 422 |
| `null` (JSON) | `NULL` | `null` | 422 |
| `""` | `BLANK` | `null` | 422 |
| `0` / `false` | `VALUE` | `0` / `false` | Passes |
| `[]` (`multiple()`) | `VALUE` | An empty list | 422 |
| The same name twice | — | 422 (a list with `multiple()`) | 422 |

Read an optional field with a default, `in.get(PAGE, 1)` (`int page = in.get(PAGE)` fails when it was not sent).
For partial updates, `in.isSent(TITLE)` says whether it was sent.
Line items are `InputField.object("items", NAME, COUNT).multiple().count(1, 100)`.

> [!NOTE]
> `decimal()` in `ValidationRules` uses the same conversion, but **a JSON decimal in `bodyAll()` is already a `Double`** (about 17 digits).
> Read amounts that must not lose digits with `json(...)` of `Input`.

## Stop, or take the list

| Method | When validation fails |
| --- | --- |
| `rules.validate(db, data)` | **Throws `ValidationException` (422) and stops.** Returns nothing |
| `rules.errors(db, data)` | Returns the list of errors (a `Data`). Does not stop. Empty when it passes |

Normally you write `validate` as a statement.

```java
rules.validate(db, context.request().bodyAll());   // a 422 right here if it fails
db.insert(...);
```

If you do nothing else, the framework replies **422** with the body `{"validation": {"field": ["message"]}}` **plus the input that was sent**
(the same shape as `ValidationExecutor`). It is an exception, so the `error(...)` hook does run ([Error handling](./errors)).
`ValidationException` is a subclass of `HttpException`; `errors()` gives you the list.

When you want to look at the list and branch yourself, use `errors(...)`. To run several sets together, use `Validator.validate(db, data, rules...)` / `Validator.errors(db, data, rules...)`.

## Required only on insert

```java snippet=validation-insert-required
```

You hand the "is this an insert request?" decision to `insertRequestChecker`.
The same decision reaches each validator as `isInsertRequest`.

## Validating multiple rows

```java snippet=validation-list
```

**Only the rows with errors** come back, and each one carries an `index` (**1-based**).

`validate(db, list)` throws `ValidationException` if even one row fails (the exception's `errors()` is `{"rows": [...]}`).
The 422 body is `{"validation": {"rows": [{"index": 2, "name": ["入力してください"]}]}}` (up to 3.5 it was an empty `{"validation": {}}`).

## Applying it to a route

Extend `ValidationExecutor` and write nothing but `validate`.

```java snippet=validation-executor
```

On the route, **stack it first.**

```java snippet=validation-executor-route
```

When it fails, this is what you get.

| | |
| --- | --- |
| Status | **422** |
| Body | `{"validation": {"field": ["message"]}}` **plus the input that was sent** |
| Executors after it | **Not run** (discarded) |
| The `error(...)` hook | **Not reached** (nothing was thrown — see [Error handling](./errors)) |

You can also stack the result of `ValidationRules` directly.

```java
addErrors(rules.errors(db, context.request().bodyAll()));
```

> [!NOTE]
> In 1.x, `validate(...)` only returned the list, so throwing the return value away let invalid input straight through.
> 2.0 made it `void` and throws when validation fails. Where you need the list, rewrite it as `errors(...)` ([Moving to 2.0](./migrate-2)).

> [!NOTE]
> `ValidationExecutor` **does not hold `WebContext` in a field.**
> It receives it as the argument to `validate(WebContext)`.
> That avoids the accident where a reused instance **writes into the previous request's context.**

> [!WARN]
> **Rules are not generated from your column definitions.**
> The generated table classes (`Post.title` and the rest) carry
> the type, nullability and primary key only — **they do not carry the varchar length.**
> There is nothing to derive `textLengthMax` from, so you write the rules by hand.

## Paging

### Reading it from the request

```java
Paging paging = context.request().paging();
```

| | |
| --- | --- |
| Keys it reads | `page` / `per` |
| Defaults | `page = 1`, `per = 10` |
| Cap | `paging.max_per` (200 by default). **A larger request is rounded down to it** |
| Everything | `per=all`. **The cap still applies, so 200 rows by default** (`paging.max_per = 0` for a real "everything") |
| Renaming the keys | `paging.name_page` / `paging.name_per` (configuration) |
| A non-numeric value | Ignored; the default is used |

Write `context.request().paging(20)` to change the default used when no `per` arrives.
There is one `Paging` per request, and the first one made is reused. **Call `paging()` first and then `paging(50)` with a different count, and you get `IllegalStateException`.** Pass the count on the first call.

### Applying it to a SELECT

```java snippet=paging-select
```

`selectListWithRowCount` **also issues a COUNT for the total.**
The COUNT statement copies only FROM / WHERE / GROUP BY / HAVING,
so the SELECT list, ORDER BY and LIMIT have no effect on it.

> [!TRAP]
> **`selectListWithRowCount` is the only thing that counts the total.**
> With an ordinary `selectList(builder)`, `paging.totalCount()` stays 0
> and **your pager reads "page 1 of 1".**

> [!WARN]
> The raw-SQL version (`selectListWithRowCount(sql, params...)`) does not touch `Paging`.
> Call `paging.set(response.list.size(), response.rowCount)` yourself.

### What you can read

| Method | What it holds |
| --- | --- |
| `page()` | The current page |
| `per()` | Rows per page |
| `perAll()` | Whether "everything" was requested |
| `totalCount()` | The total number of rows |
| `maxPage()` | The total number of pages (**at least 1**) |
| `start()` | The index of this page's first row (**1-based**) |
| `count()` | How many rows this page actually returned |

> [!NOTE]
> **There are no "has next" / "has previous" methods.**
> Decide with `page() > 1` and `page() < maxPage()`.
> If later pages of a large list are slow, use keyset pagination (`db.selectKeyset`), which returns "has next" without counting. See [SQL DSL](./sql).

### It rides on the response

**The moment you call** `context.request().paging()`, it is on the response. You do not repack it yourself.

```json
{
  "rows": [ ... ],
  "paging": { "page": 2, "per": 10, "perAll": false,
              "maxPage": 3, "totalCount": 25, "start": 11, "count": 10 }
}
```

Templates see the same thing (`${paging.page()}`).

### What to watch for

> [!TRAP]
> **There is no upper bound on `per`.** Send `?per=100000` and
> `LIMIT 100000` goes out exactly as written. On a listing you expose publicly,
> cap it yourself around the `paging(...)` call.

An out-of-range page (`?page=999`) is not an error; **it returns zero rows.**
