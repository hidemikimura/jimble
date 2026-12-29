---
title: Rate limiting
summary: Declared on the route. Token bucket, memory / Redis / DB
section: Basics
order: 9
---

# Rate limiting

**You declare it on the route.** It applies where you wrote it, and nowhere else.

```java
// a single route
post("/api/login", handler)
	.attribute(RateLimit.KEY, RateLimit.perIp(5, Duration.ofMinutes(1)));

// the whole block
path("/api", () -> {
	rateLimit(RateLimit.perIp(60, Duration.ofMinutes(1)));

	get("/items", handler);
	get("/items/{id}", handler);
});
```

Like `before`, **it attaches to the block you wrote it in** (not to a node in the path).
Write another one further in and the inner one wins; if the route carries one as an
attribute, that wins.

## How it counts

It is a **token bucket**. It refills up to `limit` over `duration`.
**A short burst gets through; hammer it and you are stopped.**

> [!NOTE]
> We did not use a fixed window ("N per minute") because at the window boundary
> **2N requests get through in an instant**.

## What it counts by

```java
RateLimit.perIp(60, Duration.ofMinutes(1));                       // per source address
RateLimit.of(context -> context.session().id(), 10, Duration.ofMinutes(1));   // per login
```

> [!TRAP]
> **`perIp` looks at `server.trust_proxy`.** Sit behind a proxy with it left at
> `false` and **everyone is counted as one client — the load balancer's IP**
> ([Server configuration](./server)).

**Different declarations are counted separately, even for the same client** (since 2.5.2). In the example above, hitting `/api` does not give the login its 5 attempts back.
Declarations with exactly the same limit and duration share one bucket.

Things you do not want counted, such as access from inside the office, can be excluded.

```java
RateLimit.perIp(60, Duration.ofMinutes(1))
	.exclude(context -> context.request().proxyAddress().startsWith("10."));
```

## What comes back when it stops you

| | |
| --- | --- |
| Status | **429** |
| `Retry-After` | Seconds to wait (rounded up, minimum 1) |
| `X-RateLimit-Limit` / `X-RateLimit-Remaining` | The limit and what is left |

**It stops the request before `before` runs.** So it never reaches your authentication
or your DB.

## Deciding the response yourself

**`RateLimits.tryConsume` only counts; it never touches the response** (since 3.3.0). No headers, no 429,
so the caller decides: show your own page, leave one part out, or drop the request silently with a 204.
It also suits the case where you do not want users to see how many attempts are left.

Show a page when the limit is exceeded:

```java
static final RateLimit SEARCH = RateLimit.of(
	context -> "search:" + context.request().proxyAddress(), 30, Duration.ofMinutes(1));

get("/search", context -> {

	RateLimitResult result = RateLimits.tryConsume(context, SEARCH);

	if (!result.allowed()) {
		context.response()
			.setResponseHeader(RateLimits.HEADER_RETRY_AFTER, String.valueOf(result.retryAfterSeconds()))
			.code(RateLimits.STATUS_CODE)
			.view("error/busy.jte");
		return;
	}

	context.response().view("search.jte");

});
```

Leave out only the expensive part and return the rest with a 200:

```java
static final RateLimit RECOMMEND = RateLimit.of(
	context -> "recommend:" + context.request().proxyAddress(), 10, Duration.ofMinutes(1));

get("/api/items/{id}", context -> {

	context.response().json("item", findItem(context));

	if (RateLimits.tryConsume(context, RECOMMEND).allowed()) {
		context.response().json("recommends", findRecommends(context));   // expensive
	}

});
```

| `RateLimitResult` | |
| --- | --- |
| `allowed()` | Whether to let it through |
| `remaining()` | How many are left (the limit itself when nothing was counted) |
| `retryAfterSeconds()` | Seconds to wait, ready for `Retry-After` (rounded up; at least 1 when denied, 0 when allowed) |
| `counted()` | Whether it was counted |

**When it does not count, it returns "allowed"** (with `counted()` being `false`): rate limiting is off in the configuration, `exclude` matched, the key is empty, or the store is unavailable (which is logged).

> [!TRAP]
> **Call `tryConsume` with a declaration that is also on the route and one request is counted twice.** Use one or the other.
> Also, declarations with the same key, limit and duration **share a bucket even if you meant them to be separate**. Prefix the key with its purpose (`search:`), as above.
>
> A prefixed key is never empty. **Pass `"mail:null"` when there is no ID and everyone without an ID shares one bucket.** If you do not want those counted, pass `null` or an empty string as the key.

Where there is no `WebContext` (MQ, batch), pass the key directly.

```java
RateLimitResult result = RateLimits.tryConsume("mail:" + userId, 10, Duration.ofHours(1));
```

If your batch or MQ worker runs in a separate process from the web server, set the store to `redis` or `db` (`memory` counts per process).
`RateLimits` lives in `jimble-web`. Neither `jimble-batch` nor `jimble-mq` pulls it in, so add the dependency if the worker is a separate project.

> [!NOTE]
> With the `db` store, counting uses **a separate connection** and commits right away. If the caller's transaction rolls back, the attempt stays counted.
> Calling it inside a transaction holds two connections for that time, so call it before you begin one.

## Where the counters live

```conf
rate_limit {
	store   = "memory"   # memory | redis | db
	enabled = true
}
```

| | Shared across machines | Fits |
| --- | --- | --- |
| `memory` (the default) | **No** | A single machine |
| `redis` | Yes | Several machines side by side |
| `db` | Yes | No Redis available, and **the counts are low** |

> [!WARN]
> **Leave it on `memory` and run several machines, and the total that gets through
> is multiplied by the machine count.** Three machines, three times the limit.
> If you are running more than one, use `redis`.

> [!NOTE]
> `redis` counts in Lua, because "what is left" and "when it was last topped up"
> **have to be read and written together or the count slips**.
> `db` uses `SELECT ... FOR UPDATE`, so **it is not for high frequency**
> (it is for things like counting login attempts). The table is created the first
> time it is used.

> [!TRAP]
> **When it cannot count, it lets the request through.** Redis being down is not
> a good reason for the whole site to return 429.
> It does not **let it through silently**, though — `流量制限を数えられませんでした（通します）`
> goes to the log.
