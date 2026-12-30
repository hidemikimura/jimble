---
title: MCP
summary: Stand up a Model Context Protocol server (2026-07-28 / Streamable HTTP and stdio)
section: Protocols
order: 3
---

# MCP

Expose your application's features in a form an AI can call.
What jimble implements is the **2026-07-28** revision, over two transports:
**Streamable HTTP** and **stdio**.

## Listing what you expose

```java
public class BlogMcp extends McpController {

	{
```

```java snippet=mcp-controller
```

```java
	}

}
```

```java
install(BlogMcp::new);
```

**Read it top to bottom and you know everything this server exposes.**
No annotations, no classpath scanning. Java MCP implementations usually declare things with
annotations and scan at startup, and then you cannot tell which classes were picked up until you run it.

## Writing a tool

```java snippet=mcp-tool
```

`description()` is **read by the model**. It is not a comment for humans.
Write when to use it, and **what it cannot do**.
One sentence saying it cannot return history or forecasts cuts out a lot of pointless calls.

You declare the shape of the input as JSON Schema.

```java snippet=mcp-input-schema
```

## Arguments are checked before the tool runs

**A tool does not run when its arguments do not match the declaration** (since 3.6.0; up to 3.5 only the presence of `required` was checked).
Violations come back together (up to 20) as `isError`, each with its position and how to fix it. **The argument values are never included** (only the type name and length). The messages are in Japanese.

```text
引数が正しくないので、ツールは実行していません。次を直して呼び直してください:
- page: integer が要りますが string（1 文字） です。引用符を付けずに数で渡してください
- items[2].count: 1 以上にしてください
- kind: 決まった値のどれかにしてください: new, used
```

| Declaration | What is checked |
| --- | --- |
| `string` / `integer` / `number` / `bool` / `array` / `object` | The type, **without coercion** (`"1"` is not an integer). `1.0` is an integer |
| `required()` | The key is present |
| `nullable()` | Only these accept `null`. Otherwise `null` is a violation (leaving the key out is fine) |
| `min` / `max` | A numeric range, inclusive. **Has no effect on string length** |
| `options(...)` | The string equals one of the values |
| `additionalProperties(false)` | Rejects undeclared keys. Without it they pass (`JsonSchema.empty()` rejects them). Does not reach into nested objects |

When an array holds strings or numbers, pass `JsonSchema.ofString()` / `ofInteger()` / `ofNumber()` / `ofBool()`.

```java
JsonSchema.object()
	.array("tags", "Tags", JsonSchema.ofString().options("java", "db")).required()
	.string("note", "Note").nullable()
	.additionalProperties(false);
```

`pattern`, `format`, `maxLength`, `oneOf` and `$ref` cannot be written (so nothing is declared that is not checked).
If you need them, check inside the tool and return `ToolResult.error`.

**A condition that is declared but has no effect is reported as a WARN when the first list or call arrives** (for a `RouteTool`, on registration) (`max` on a string, `options` on an integer, a path `{name}` missing from `input`, and so on).
Assert in a test that there are none, or set `mcp.strict_schema = true` to make registration fail.

```java snippet=mcp-schema-problems
```

If `arguments` is not an object, that is a protocol error (`-32602`), not a tool error.

### Receiving decimals without rounding

By default a JSON decimal is read as a `Double`: `12345678901234.5678` becomes `12345678901234.568`, and a value exactly equal to `max` can be rejected as too large.
For money, set `mcp.exact_decimals = true` (from 3.6.0; default `false`).

- The tool receives a `BigDecimal` with the digits and scale as written. Read it with `arguments.getBigDecimal("amount")`. `min` / `max` are compared without rounding too
- A `RouteTool` rounds neither the value it passes to the API nor the one it returns in `structuredContent`. **If the API itself reads the body with `bodyJson()`, it becomes a `Double` there**, so read it with `InputField.decimal(...)` of `Input`
- Integers keep their types (only `1.0` and `1e1` become `BigDecimal`; `getInt` still reads them)
- A tool that does `(Double) arguments.get("amount")` fails with a `ClassCastException`. Change it to `getDouble` or `getBigDecimal` first

### Upgrading from 3.5

These calls used to pass and are now rejected.

| What was sent | Fix |
| --- | --- |
| Numbers or booleans as strings (`"page":"2"`) | Fix the caller, or declare it as `string` if a string is what you want |
| `null` meaning "not given" | Leave the key out, or add `nullable()` |
| An array of strings whose items were declared as `JsonSchema.object()` | Use `JsonSchema.ofString()` |
| Arguments to a `RouteTool` without `input(...)` | Declare them in `input(...)` |

A tool you cannot fix right away can go back to the old behavior on its own: `.validatesInput(false)` on a `RouteTool`,
or return `false` from `validatesInput()` in a tool you wrote. `mcp.validate_input = false` turns it off for all tools.

### Checking results against the declaration

For a tool with an `outputSchema()`, the `structuredContent` of a successful result can be checked too.

| `mcp.validate_output` | On a mismatch |
| --- | --- |
| `off` | Not checked |
| `warn` | Logs a WARN. The result is returned as is |
| `error` | Logs an ERROR. Returns `isError` instead of the result (for tests) |

When not set, it is **`warn` in the local environment and `off` elsewhere**. The check happens after the tool has run,
so rejecting in production would not undo any side effect; it would only cost one more JSON conversion.

## Returning a failure

There are two kinds of failure.

| Which one | How to return it |
| --- | --- |
| The model can read it and fix it (bad argument, no such target) | `ToolResult.error("...")` |
| It cannot be fixed (the DB is down, the configuration is missing) | Throw an exception |

`ToolResult.error()` sets `isError` and returns it **as a normal response**.
The model reads that, changes the arguments, and calls again.
Turn it into an exception and all the model sees is "it broke".

## Exposing an API you already have

Often the API comes first and MCP comes later.
Write the same logic a second time inside the tool and **one of the two will go stale.** Guaranteed.

`RouteTool` **turns a route you have already registered into a tool, as it is**.

```java
public class BlogMcp extends McpController {

	{
		tool("list_posts", RouteTool.of("GET", "/api/posts")
			.description("Return the list of posts. page picks the page")
			.input(JsonSchema.object()
				.integer("page", "Page number, starting at 1").min(1)));

		tool("get_post", RouteTool.of("GET", "/api/posts/{id}")
			.description("Return one post")
			.input(JsonSchema.object()
				.string("id", "Post ID").required()));

		tool("create_post", RouteTool.of("POST", "/api/posts")
			.description("Create one post")
			.input(JsonSchema.object()
				.string("title", "Title").required()
				.string("body", "Body").required()));
	}

}
```

No HTTP is involved. The dispatcher **calls that route directly**.

> [!note]
> **`before` and `after` both apply.**
> An API with its authentication in a `before` is still authenticated when it is called through MCP
> (the headers and cookies of the MCP request carry straight through).
> There is no separate internal-only path, so **you cannot add authentication and forget one side**.

### Where each argument goes

| Argument | Where it goes |
| --- | --- |
| Same name as a `{name}` in the path | Into the path |
| The rest (`GET` / `DELETE` / `HEAD`) | The query string |
| The rest (anything else) | The JSON body |

Put the `{name}`s from the path into `input(...)` and mark them `required()`.
Leave them out and the model has no idea what to pass.

A route containing a wildcard (`/files/*`) **is refused at registration time**.
Letting it through with no way to fill it in would give you a silent 404 on every call.

### What comes back

| What the API returned | The tool result |
| --- | --- |
| 2xx with a JSON object | Both `structuredContent` and the body as text |
| 2xx with anything else | The body as text |
| 4xx | `isError` (**the body is passed through untouched**) |
| 5xx | `isError` (**the body is not passed**) |

A 4xx body was written for a client to read, so handing it to the model as-is lets the model
fix things ("no such post: 999").

A 5xx body was never written for anyone to read. Depending on the error handler it can carry
a stack trace, so **we do not pass it** (it still goes to the log).

### Things to watch for

- An API that takes an upload cannot be called (ownership of the temp file gets murky, so the file is empty)
- An API that returns a large file puts all of it in memory
- An API that returns bytes still compressed (`response().cache(...)`) becomes an `isError`, because it cannot be read

> [!trap]
> **If you can share the domain layer, do that first.**
> `RouteTool` is the tool for "I want to expose the thing that is **already assembled as an API** —
> validation, formatting, permissions and all — exactly as it is."
> The inside is **a different transaction from the outside**, so you cannot use it to call
> several APIs from one tool and commit them together.

### Calling it without a tool

The same machinery works from an ordinary handler.

```java
CallResponse response = context.dispatcher().call(context
	, CallRequest.of("GET", "/api/posts").query("page", "2"));

Data json = response.json();
```

Nesting has a limit (8).
A route that calls itself would go down forever, so it stops there and throws.

## Resources and prompts

```java
resource("blog://latest", LatestPostsResource::new);
prompt("summarize", SummarizePrompt::new);
```

A resource is read-only data. A prompt is a canned instruction.

## Running it over standard input and output

You can also skip HTTP entirely and let **the client start the process**.
This is what you want for local tooling, and anywhere you would rather not open a port.

```java
public class BlogStdio {

	public static void main (String[] args) throws Exception {

		Bootstrap.load();

		App app = new App();

		McpStdio.run(app, app.mcp().registry());

	}

}
```

```json
{
	"mcpServers": {
		"blog": {
			"command": "java",
			"args": ["-cp", "app.jar", "blog.BlogStdio"]
		}
	}
}
```

**No port is opened, but the route table is still built.**
`RouteTool` (exposing an API you already have) and the `before` checks on those routes
behave exactly as they do over HTTP.

There is also `McpStdio.run(registry)`, without the application.
`RouteTool` cannot work there — with no route table, calling one says so instead.

### Do not write anything to standard output

The spec says **a server MUST NOT write anything but MCP messages to stdout**.
One stray log line and the client treats it as malformed JSON and drops the connection.

`McpStdio.run` does not ask you to be careful about this — **it makes it impossible**.
`McpStdio` keeps the real stdout to itself and replaces `System.out` with stderr.
Whatever the application prints, and whatever logback writes, goes to stderr
(clients are allowed to ignore stderr).

**It stops when standard input closes.** Open subscriptions are closed cleanly first,
then whatever was handed to `Shutdown` is stopped.

## Telling the client something changed

A client opens a subscription with `subscriptions/listen`.
That request never finishes: it becomes an SSE stream over HTTP, or the same stdout over stdio.

On your side it is one line, where the change happens.

```java
postDao.save(post);

McpNotify.resourceUpdated("blog://posts/" + post.getId());
```

- **Only what was asked for is delivered.** Other URIs are skipped
- With nobody subscribed, nothing happens
- `notifications/subscriptions/acknowledged` comes back first, carrying
  **only the kinds that were accepted**, so the client can compare it against what it asked for

**Only the two resource notifications can ever fire** (`resources/updated` and
`resources/list_changed`). Tools and prompts are registered explicitly at startup, so they
cannot appear or disappear while the server runs. Claiming support for something that will
never arrive is worse than saying no, so `toolsListChanged` is dropped from the acknowledgement.

## When a list gets long

`tools/list` and friends come back in pages.

```json
{"jsonrpc":"2.0","id":1,"method":"resources/list","params":{"cursor":"..."}}
```

- `nextCursor` is only present when there is more
- **The default is 100.** An application with fewer than that registered sees no change at all
- The cursor is opaque — **do not read it**
- **An unreadable cursor is refused** (`-32602`). Quietly restarting from the top would
  have the client read the same page forever, with no error anywhere

```conf
mcp {
	page_size = 100
}
```

## Cache hints

In 2026-07-28, the results of `tools/list` / `prompts/list` / `resources/list` / `resources/read`
**must carry `ttlMs` (how long the result stays fresh) and `cacheScope` (who may cache it)**.
jimble always sends these values:

```json
{"resultType":"complete","tools":[...],"ttlMs":0,"cacheScope":"private"}
```

- **`ttlMs` is 0** (re-fetch whenever needed). That is what a client assumes when the field is missing,
  so nothing changes in behaviour. The tool and prompt lists change when you redeploy, yet no `list_changed` is sent,
  so a positive value would leave clients holding a stale list
- **`cacheScope` is `private`** (only the requesting user's client). What `resources/read` returns may depend on who is logged in,
  and jimble cannot tell whether the application keeps the lists behind authentication. `public` would let a shared gateway
  hand the result to someone else
- **A resource whose content never changes can ask for longer.** Whatever an overridden `toContents` puts in is returned as is

```java
@Override
public Data toContents (String uri, String text) {
	Data data = McpResource.super.toContents(uri, text);
	data.put("ttlMs", 3_600_000L);	// one hour
	return data;
}
```

## One way in

Over HTTP, the only thing exposed is `POST /mcp`.

- **GET and DELETE are both refused with a 405.** Both left the spec in 2026-07-28
- **There are no sessions.** `Mcp-Session-Id` is not used
- **The server never sends a request.** It only sends responses

To change the path, configure it.

```conf
mcp {
	path            = "/mcp"
	name            = "blog"
	version         = "1.0.0"
	allowed_origins = ["https://example.com"]
	page_size       = 100
	instructions    = "Search and post articles"
	validate_input  = true      # check arguments before the tool runs (default true)
	validate_output = warn      # check results against outputSchema (off / warn / error; by default warn only locally)
	strict_schema   = false     # fail registration on conditions that have no effect (default false: WARN only)
	exact_decimals  = false     # keep decimals as written instead of Double (default false)
}
```

## Always configure Origin

**With `allowed_origins` empty, every request carrying an `Origin` header is refused** (browsers cannot call it).
List the origins you allow if browsers should call it.
An MCP server a browser can reach is **a target for DNS rebinding**.
The more local the server, the more dangerous it is (`localhost` exists on everybody's machine).

## Put authentication on `/mcp`

**`/mcp` itself has no authentication.** The `Origin` check only stops browsers;
`curl` and MCP clients call it directly without `Origin`.
If you wrote tools that touch the database, anyone on the network can call them.
Put authentication in a `before` (separate from the authentication of the APIs behind `RouteTool`).

```java
public class BlogMcp extends McpController {
	{
		// Applies to the MCP endpoint itself (this class's only route is POST /mcp)
		before(context -> {
			if (!isValidToken(context.request().header().getStringOptional("authorization"))) {   // your own check
				throw new HttpException(401, "Authentication required");
			}
		});

		tool("search_posts", SearchPostsTool::new);
	}
}
```

> [!TRAP]
> **A `path("/mcp", () -> before(...))` written in another block does not apply to `install(BlogMcp::new)`.**
> Filters attach only to the routes in the block they are written in (the same path in another block is not covered).
> Put it inside the MCP class, or put `before` and `install` in the same block.

Cancelling a subscription (`subscriptions/listen`) is accepted **only from the same source address, `Authorization` and cookies that opened it** (2.2.3+).
An unauthenticated `/mcp` called from the same source address cannot tell callers apart.

**Checking arguments does not replace authorization.** `inputSchema` only checks the shape. Whether this caller may touch that post is for the tool to decide.

## Connecting to it

```json
{
	"mcpServers": {
		"blog": {
			"type": "http",
			"url": "http://localhost:9000/mcp"
		}
	}
}
```

A client starts with `server/discover` to find out which revisions the server speaks
and what it has. **That one call does not need the version header** — it is the call
you make to learn the version.

### Connecting from LangChain4j

The LangChain4j MCP client speaks the 2026-07-28 revision
(checked with langchain4j-mcp 1.22.0-beta32 and jimble 2.7.6: listing, calls, resources, prompts, subscriptions and failed authentication).

```java
McpTransport transport = StreamableHttpMcpTransport.builder()
	.url("https://app.example.com/mcp")
	.customHeaders(() -> Map.of("Authorization", "Bearer " + tokens.current()))
	.build();

McpClient client = DefaultMcpClient.builder()
	.key("app")
	.transport(transport)
	.protocolVersion("2026-07-28")   // pin the revision (see below)
	.onResourceUpdated((c, uri) -> refresh(uri))
	.build();

long subscription = client.subscribeToResources(List.of("blog://latest"));
```

- **Set `protocolVersion("2026-07-28")`.**
  Without it the client still picks 2026-07-28 through `server/discover`, but when the auth on `/mcp` answers 401,
  it retries with the old revision's `initialize` and ends up with an exception saying the server answered neither revision —
  which does not look like an authentication failure.
  With it, `statusCode()` on `dev.langchain4j.exception.HttpException` is 401 (the 401 body is dropped)
- **Tool failures become exceptions.** `ToolResult.error(...)`, a missing required argument and a tool that throws
  all arrive as `McpApplicationErrorException`. The message is the text you gave `ToolResult.error(...)`
  (what the tool threw is not exposed). Catch it if you call `executeTool` directly
- **When a result has `structured(...)`, that JSON is what the model gets;** the `ToolResult.text(...)` text is not used.
  Put anything you want the model to read into the structured value
- Lists are followed to the last page, a subscription receives only the URIs it asked for, and `unsubscribeFromResources` works
