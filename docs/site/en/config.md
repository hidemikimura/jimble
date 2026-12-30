---
title: Configuration
summary: application.conf. Per-environment overrides, and how to pass secrets
section: Development
order: 5
---

# Configuration

You write it in `conf/application.conf`. The format is HOCON.

## Where it lives

**Configuration goes in `conf/`.**

```
conf/application.conf          configuration
conf/application.local.conf    per environment
conf/migration/<folder name>/  migrations
```

Add `conf` to your resources in `build.gradle.kts`.

```kotlin
sourceSets {
	main {
		resources {
			srcDir("conf")
		}
	}
}
```

Now **everything under `conf/` goes into the jar as it is.**
`codegen`, `migrate`, `jimbleRun` and your tests all see the same files, from the
classpath.

**jimble reads the classpath and nothing else.** It does not look outside the jar.
Change the configuration and you rebuild. **The running jar and its configuration
are one to one.**

**It reads exactly one file.**

1. `application.<env>.conf` if it exists — **that one**
2. Otherwise `application.conf`

**The startup log says which file it read.**

```
設定: jar:file:/opt/app/app.jar!/application.prod.conf
```

## Switching by environment

What pulls in the shared file is **the `include` in the per-environment file.**

```conf
# application.prod.conf
include "application.conf"

db {
	main {
		url = ${?DB_URL}
	}
}
```

```
application.conf          shared
application.prod.conf     production. line 1 reads the shared file, the rest overrides it
```

The environment comes from `-Djimble.env=prod`. The default is `local`.

**jimble does not add the shared file behind your back.** If it did, **you could
not tell from the file** whether the `include` is doing the work or the framework
is. One file is read, and what follows is what is written there.

### If you forget the include

The entire shared configuration drops out. When it does, startup names what is
missing.

```
設定: application.conf にしかないキーが読まれていません: cipher, session, server
 / application.prod.conf の先頭に include "application.conf" を書いてください
```

> In English: keys that exist only in application.conf are not being read — cipher,
> session, server. Put `include "application.conf"` at the top of application.prod.conf.

### Switching only the file, not the environment

Pass `-Djimble.conf=application.batch` and only `application.batch.conf` is read, **whatever the environment (`env`) is** (since 2.5.3).
The environment stays as it is, so with `env = local`, `isLocal()` is still true.
Use it when you want different settings without changing the environment, such as running the same app as a batch.

```bash
java -Djimble.conf=application.batch -jar app.jar
```

- The extension is optional
- It lives in the same `conf/` as the environment files (on the classpath); nothing outside the jar can be named
- **If it is not found, startup fails** (it does not quietly read `application.conf` instead)
- Pulling in the common settings is still the file's own `include "application.conf"`

## Do not write secrets in the file

```conf
db {
	main_db {
		url      = "jdbc:mariadb://127.0.0.1:3306/app"
		url      = ${?DB_URL}
		password = ""
		password = ${?DB_PASSWORD}
	}
}
```

`${?ENV_NAME}` means "override if the environment variable is there, otherwise
leave the line above alone". Writing the same key twice is the correct way to do
this.

## Comments are # or //

**HOCON has no `/* */`.** Write one and you get this.

```
Key '/' may not be followed by token: '*'
```

## Every key

**Everything jimble reads is here.** A key that is not in this list is a key jimble does
not read — a mistake is [reported at startup](#catching-mistakes-at-startup). The values shown are the **defaults**, so leave out
anything you are not changing.

> [!NOTE]
> **Durations and sizes carry their unit in the value** (`30m`, `200ms`, `10MiB`).
> **A bare number fails at startup** — that is what stops `assets.max_age = 3600000` from
> going through as forty-one days. The units are `ns`, `us`, `ms`, `s`, `m`, `h`, `d`
> and `B`, `KiB`, `MiB`, `GiB`.

> [!TRAP]
> **`MB` is a power of 1000 and `MiB` a power of 1024** (HOCON's rule).
> `10MB` is 10,000,000 bytes; `10MiB` is 10,485,760.
> **What you write is what you get** — either is fine, but they are not the same number
> when you compare against a default.

```conf
server {
	host                 = ""       # the address to listen on. empty means all of them
	port                 = 9000
	max_request_size     = 10MiB    # cap on the request body
	max_header_size      = 16KiB    # cap on all headers together
	idle_timeout         = 60s      # how long a connection doing nothing is kept
	compression          = true     # gzip text responses (1KB and up)
	trust_proxy          = false    # false until it sits behind a load balancer (see below)
	trusted_proxies      = []       # proxies to trust (IP / CIDR). Write it when there are two or more hops
	client_ip_header     = ""       # header that carries the client IP (e.g. CF-Connecting-IP)
	access_log           = true     # turning it off is faster, and leaves no trace
	bot_access_log       = true     # keep bot access logs separate
	access_log_mask      = []       # extra query names whose values the access log hides (token etc. are hidden anyway)
	strict_routes        = false    # make unreachable routes an error (true in CI)
	shutdown_grace       = 0s       # from "start stopping" to refusing new requests
	shutdown_timeout     = 15s      # how long in-flight requests are waited for
	backlog              = 1024     # connections the OS holds while accept catches up
	write_queue_length   = 0        # length of the response write queue; 0/1 means "no queue"
	smart_async_writes   = false    # with a queue, write inline while it is not busy
	tcp_no_delay         = true     # TCP_NODELAY (turn Nagle off; send small writes at once)
}

metrics {
	enabled = true                  # whether to record metrics
}

validation {
	internal_error = "throw"        # a validator itself failed: throw = 500 / invalid = 422 (as up to 3.5)
}

router {
	ignore_case           = false   # whether to match paths case-insensitively
	redirect_to_canonical = false   # whether to 301 to the canonical URL
}

cookie {
	secure           = true                      # HTTPS only. false locally (see below)
	http_only        = true                      # not readable from JavaScript
	same_site        = "lax"                     # none | strict | lax
	domain           = ""                        # empty means the issuing domain
	max_age          = 365d                      # 0 or less for a session cookie
	secret           = ${?COOKIE_SECRET}         # signing key. empty means no signing
	previous_secrets = [${?COOKIE_SECRET_OLD}]   # only while a key is being rotated
	accept_unsigned  = false                     # true only while signing is being turned on
	accept_legacy_signature = false              # also read pre-2.2.3 signatures not bound to the name (true only while moving from 2.2.2 or earlier)
}

csrf {
	max_age      = 1d      # how long a token lives. separate from cookie.max_age
	bind_session = false   # true keeps the token in the session and regenerates it on login (needs session.store)
}

session {
	store            = "none"                     # none | db | redis | cookie
	timeout          = 30m
	absolute_timeout = 1d                         # limit from issue (does not slide). cookie: 1d by default. db / redis: only when written
	cookie_name      = "sid"
	table            = "session"                  # when store = db
	secret           = ${?SESSION_SECRET}         # required when store = cookie
	previous_secrets = [${?SESSION_SECRET_OLD}]   # only while a key is being rotated
}

upload {
	max_file_size  = 10MiB   # per file
	max_total_size = 10MiB   # per request, in total (keep it level with server.max_request_size)
	max_files      = 20      # files per request (at most 1000; a request carries at most 1000 parts, fields included)
	temp_dir       = ""      # empty means java.io.tmpdir
}

assets {
	max_age           = 0s      # Cache-Control max-age
	immutable_max_age = 365d    # files treated as immutable (js / css)
	if_modified_since = true    # honour If-Modified-Since
	etag              = true    # use ETag / If-None-Match
}

template {
	package      = "gg.jte.generated.precompiled"   # output of precompilation
	content_type = "Html"                           # Html | Plain (how jte escapes; not the Content-Type of the response)
	json_fallback = false   # when a view() page is asked for Accept: application/json, return the template's data as JSON
}

security_headers {
	enabled                 = true
	content_type_options    = "nosniff"                           # empty sends none
	frame_options           = "SAMEORIGIN"                        # no framing by other sites
	referrer_policy         = "strict-origin-when-cross-origin"
	hsts                    = 0s      # Strict-Transport-Security max-age; 0s sends none (only sent on https)
	hsts_include_subdomains = false
}

paging {
	name_page = "page"   # request parameter NAME for the page number (not a count)
	name_per  = "per"    # request parameter NAME for the row count
	max_per   = 200      # cap per page. applies to per=all too (0 for no cap)
	cursor_secret = ${?PAGING_CURSOR_SECRET}   # key that signs keyset (selectKeyset) cursors. required if you use it
	cursor_previous_secrets = []               # old keys still accepted while rotating
}

auth {
	full_auth_max_age = 0s   # Auth.FULL_AUTH routes pass only this long after the password was typed. 0s means no limit

	lockout {
		enabled       = true    # does nothing without a database
		free_attempts = 3       # nobody waits up to here (mistyping)
		base          = 1s      # from the fourth: 1 → 2 → 4 …
		max           = 5m      # cap on the wait
		forget        = 24h     # this long without a failure resets the count
	}

	remember {
		enabled     = true         # does nothing without a database
		cookie_name = "remember"
		sliding     = 30d          # measured from last use
		absolute    = 90d          # past this it expires even if still in use
		grace       = 60s          # right after rotation, the old one still passes
	}

	revocation {
		enabled     = true         # without a DB nothing is checked (Auth.revoke throws)
		cache_ttl   = 5s           # how often to check whether anyone was locked out; the delay on other servers. 0s reads every time
	}

	mfa {
		enabled        = true      # needs a database and secret_key (see below)
		issuer         = ""        # the name shown in the authenticator app
		digits         = 6         # leave it at 6 (most apps only show six)
		period         = 30        # seconds. an RFC 6238 parameter, so a plain number here
		window         = 1         # steps either side. wider accepts more guesses too
		recovery_codes = 10        # how many are shown at enrolment
		pending        = 5m        # from password accepted to code entered

		# Encrypts the TOTP secret. Mfa.enroll refuses without it.
		# Do not reuse cipher.key (see below)
		secret_key     = ${?MFA_SECRET_KEY}
	}

	passkey {
		enabled = true
		rp_id   = ""        # the domain passkeys are bound to (changing it later breaks every registered one). Per-client domains: pass a PasskeyRp
		rp_name = ""        # the name the browser shows at registration (empty means rp_id)
		origins = []        # accepted origins (empty means https:// + rp_id)
		timeout = 5m        # from start to finish
	}

	# One block per provider. The name (google) is what you pass to Oidc.callback
	oidc {
		google {
			issuer        = "https://accounts.google.com"
			client_id     = ${?GOOGLE_CLIENT_ID}      # from the environment
			client_secret = ${?GOOGLE_CLIENT_SECRET}  # never in the file
			redirect_uri  = "https://example.com/auth/google/callback"

			# Optional — discovery reads them from issuer
			# authorization_endpoint = "..."
			# token_endpoint         = "..."
			# jwks_uri               = "..."

			scopes        = "openid email profile"
			clock_skew    = 60s     # how much clock drift is accepted
			discovery_ttl = 1h      # how long discovery and JWKS are held
		}
	}
}

cipher {
	# Reads the already-encrypted password hashes of a migrated app.
	# Not for two-factor auth (see below)
	key = ${?CIPHER_KEY}   # 16 / 24 / 32 bytes
	iv  = ${?CIPHER_IV}    # 16 bytes
}

hash {
	password {
		# If you set cipher.*, you must set this too (startup fails otherwise)
		encrypt = false
		pepper  = ${?PASSWORD_PEPPER}   # only for 1.x compatibility. gives no protection (below). cannot be rotated
		algorithm = "argon2id"   # argon2id (default since 2.7.17) | bcrypt. checking tells them apart by prefix, so stored hashes keep working after a change
		argon2 {
			memory      = 19MiB   # memory per hash (8KiB per lane up to 1GiB)
			iterations  = 2       # passes (1-100)
			parallelism = 1       # lanes (1-64)
			max_concurrency = 8   # hashes computed at once (default: CPU count; the rest wait). each holds memory, so lower it on a small heap
		}
		cost    = 10   # bcrypt cost (4-31). each step doubles the time. bcrypt ignores everything past 72 bytes
	}
}

rate_limit {
	enabled = true
	store   = "memory" # memory | redis | db
}

altcha {
	secret      = ${?ALTCHA_SECRET}   # signs the challenges (32+ characters; always from the environment)
	cost        = 5000                # weight of one attempt (PBKDF2 iterations)
	counter_max = 10000               # upper bound of the answer (picked from half of it up to it)
	expires     = 10m                 # how long a challenge stays valid
}

cache {
	type          = "db"    # db | memory | redis
	temp_dir      = ""      # where the files go
	memory.expire = 0s      # memory only. 0 never expires
}

mail {
	transport = "smtp"      # smtp | log (do not send; log it. for local use) | memory (for tests)
	from      = ""          # the sender for mail without a From
	from_name = ""

	smtp {
		host            = ""            # required for smtp (sending without it throws)
		port            = 587           # without it, from security (starttls 587 / tls 465 / none 25)
		security        = "starttls"    # starttls | tls | none (none cannot authenticate)
		username        = ""
		password        = ${?SMTP_PASSWORD}
		connect_timeout = 10s
		timeout         = 30s
		helo            = ""            # the name given in EHLO (empty means this machine's name)
		envelope_from   = ""            # where bounces go (empty means From)
	}
}

sql {
	select_alias = false   # put AS `table__column` on SELECT columns; off by default since 3.0.0 (true gives the 2.x SQL)
	value_check  = "error" # values that do not fit the column type (3.4.0): error throws, warn only logs (a way out right after upgrading; gone in 4.0)
}

sql_cache {
	enabled = false
	store   = "memory"   # memory | redis | db
	ttl     = 5m
	max     = 10000      # cap on entries (memory only)
	namespace = ""       # give each app / environment its own value when they share one Redis
}

redis {
	host = ""        # empty means no Redis (leave it out for a cluster)
	port = 6379
	ssl  = false
	ssl_verification = "strict"   # strict | ca_only: how far to check the TLS certificate (since 2.7.12)
	username = ""    # Redis 6 ACL user; empty sends none
	password = ${?REDIS_PASSWORD}   # empty sends none

	settings {
		connection_timeout      = 10s
		timeout                 = 3s      # how long to wait for a command to answer
		connection_minimum_idle = 24
		connection_pool_size    = 64
		retry_attempts          = 3
		retry_minimum_interval  = 500ms
		retry_maximum_interval  = 2s
		idle_connection_timeout = 10s

		subscription_connection_minimum_idle_size = 1
		subscription_connection_pool_size         = 50
	}

	# Redis Cluster (since 2.7.12). Writing nodes connects to a cluster; it cannot be combined with host
	cluster {
		nodes         = []   # a list of "host:port" (or one comma-separated string such as "a:6379,b:6379", handy from an env var)
		scan_interval = 5s   # how often to re-read the topology (failover, nodes added or removed)
	}
}

db {
	# Drop all-null tables from the result.
	# Not a data source name, so it goes at this level
	remove_all_null_table_data = false

	# how many data sources to run the startup checks for in parallel (connect, framework tables, migrations). default 1 (since 2.7.8)
	startup_parallelism = 1

	# One block per data source. The name (blog) becomes the name of the DB class
	blog {
		main     = true                    # use as the main data source
		driver   = "com.mysql.cj.jdbc.Driver"
		url      = "jdbc:mysql://127.0.0.1:3306/blog"
		username = ${?DB_USER}
		password = ${?DB_PASSWORD}
		product  = "mysql"                 # mysql | mariadb | postgresql | postgres | pgsql
		schema   = ""                      # migration folder name. empty means the block's name. spelled scheme before
		migration_dir = ""                 # migration folder name. wins over schema when set (since 2.7.8). give same-shaped DBs the same name
		# migrate_on_startup = false        # apply migrations at startup? unset means follow migration.on_startup (since 2.7.8)
		codegen_name = ""                  # name for generated code (package tail and class name). empty means the block's name. same name = one shared set (since 2.7.8)
		codegen      = true                # generate code for this data source? (since 2.7.8)
		mq           = true                # put MQ queues on this data source? (since 2.7.8)
		required     = true                # stop startup if unreachable, and include in the health check? main cannot be false (since 2.7.8)
		# framework_tables = ["db_lock"]   # framework tables to create. unset means all (db_log / db_value / db_lock / redis_lock / db_cache); db_lock cannot be left out (since 2.7.8)

		maximum_pool_size     = 10         # largest the pool gets
		minimum_idle          = 1          # connections always kept open
		fetch_size            = 100        # rows fetched at a time
		idle_timeout          = 10m        # how long an unused connection is kept
		max_lifetime          = 30m        # how long one connection lives
		connection_timeout    = 30s        # cap on waiting for a connection
		keepalive_time        = 30s        # liveness check interval (Agroal: background checks, and a check before handing out a connection idle longer than this)
		leak_timeout          = 0s         # warn about a connection held longer than this as a possible leak; 0s turns it off
		validate_on_borrow    = false      # check every connection as it is handed out (Agroal only; HikariCP always checks). Roughly halves throughput; not needed just to survive a DB restart (broken connections are dropped by their exceptions)
		connection_init_sql   = ""         # SQL run right after connecting
		connection_test_query = ""         # SQL used for the liveness check
		connection_pool_type  = "hikari"   # hikari | agroal
		transaction_isolation = ""         # isolation level
		create_database_sql   = ""         # SQL used to create the database when missing
		long_connection_log   = false      # log connections held a long time
		long_connection_time  = 0s         # what counts as "a long time"

		# Read-only connection. Left out, reads go to the same place as writes
		read { url = "jdbc:mysql://127.0.0.1:3307/blog" }

		# Shards. Same keys as above
		subs {
			shard1 { url = "jdbc:mysql://127.0.0.1:3308/blog" }
		}
	}
}

db_sticky {
	use = true    # after a write, send reads in the same request to the write side
}

log {
	db = false    # log SQL
}

async {
	prefetch {
		on_response = false   # prefetch automatically before the response is sent
		max_depth   = 5       # cap on prefetch passes
	}
}

migration {
	on_startup   = "auto"        # auto | true | false. auto applies outside local
	down         = false         # run down migrations
	lock_timeout = 60s           # how long to wait for the lock
	resource_dir = "migration"   # resource directory holding the SQL files
}

codegen {
	package        = "db"   # package the generated code goes in
	exclude_tables = []     # tables left out of code generation
	exact_types    = false  # BigDecimal for decimals, boxed types for nullable numbers and booleans (since 3.6.0)
}

mq {
	poll_min          = 10ms   # the poller's first wait while the queue is empty (a worker that frees up wakes it at once)
	poll_max          = 1s     # the poller's longest wait while the queue is empty (grows)
	retry_backoff     = 10s    # interval between retries (doubles each time)
	retry_backoff_max = 10m
	stale             = 10m    # this long as running counts as dead (sent back to waiting, counted as one retry)
	recover_interval  = 1m     # how often rows left running are put back; 0s means only at startup (since 2.7.8)

	# Workers per execution type (how many run in parallel). Left out, each type uses its default (the values below).
	# One poller per queue reads the DB, so more workers do not add connections while idle.
	# The poller claims as many rows as there are idle workers, so more workers also means more messages per second.
	# Keep the pool (db.*.maximum_pool_size) larger than the workers plus one for the poller
	thread_count {
		short_minus_time = 1   # very short (up to a few hundred ms)
		short_time       = 2   # short (up to 1 second)
		short_plus_time  = 3   # fairly short (up to a few seconds)
		middle_time      = 4   # medium (up to 10-odd seconds)
		middle_plus_time = 5   # fairly long (up to 1 minute)
		long_time        = 8   # long (up to a few minutes)
		long_plus_time   = 9   # very long (anything longer)
	}

	hint           = off   # work hints: off | memory | redis (since 2.7.8; redis is recommended with many data sources)
	sweep_interval = 10s   # with hints, how often every data source is visited; rows without a hint wait at most this long (since 2.7.8)

	# per-queue settings (since 2.7.8). data_sources is where the queue lives (unset means every data source with db.<name>.mq = true)
	queues {
		mq_notice { data_sources = ["shop_a", "shop_b"] }
	}
}

scheduler {
	reload_interval = 10s             # how often batch_master is re-read
	tick_interval   = 1s              # how often cron is checked
	exit_check      = 3s              # how often a stop order is checked for
	execute_threads = 10              # threads that run batches (0 for unlimited)
	claim_stagger   = 1s              # how long a busy server waits before claiming a cron firing, per batch more than the least busy server (at most 5s; 0s to not wait)
	queue_name      = "mq_scheduler"
}

batch {
	scheduler_id = ""     # identifier for this instance. empty means the host name
	heartbeat    = 3s     # how often it says it is still running
	alive        = 10s    # this long without an update stops counting as alive
	cancel_check = 3s     # how often a cancel order is checked for
	progress     = 5s     # how often a chunk batch writes progress to the history
	all_stop     = 1h     # how long the stop-everything flag stays in force
}

batch_manager {
	enabled  = false                    # an empty user or password means no screen at all
	path     = "/jimble/batch/manager"
	realm    = "jimble batch manager"
	username = ${?BATCH_MANAGER_USER}
	password = ${?BATCH_MANAGER_PASSWORD}
}

proxy {
	connect_timeout = 5s     # cap on connecting to the target
	request_timeout = 30s    # no progress while sending / until the response headers (total) / per body read
	body_timeout    = 0s     # total cap on the response body. 0 means none (downloads and SSE are not cut)
}

sse {
	max_duration = 5m    # how long one stream may stay open (0 or less: unlimited)
	max_events   = 0     # cap on events sent (0 or less: unlimited)
	retry        = 3s    # how long before a disconnected client reconnects
}

mcp {
	path            = "/mcp"
	name            = "jimble"    # server name
	version         = "0.1.0"     # server version (not the MCP spec revision)
	instructions    = ""          # instructions for the model (returned by server/discover)
	page_size       = 100         # rows per page in listings
	allowed_origins = []          # allowed origins
	validate_input  = true        # check arguments against inputSchema before the tool runs
	validate_output = warn        # check results against outputSchema (off / warn / error; unset: warn locally, off elsewhere)
	strict_schema   = false       # fail registration when a declared condition has no effect (false: WARN only)
	exact_decimals  = false       # keep decimals as written (BigDecimal) instead of Double
}

jimble {
	conf_check           = "warn"   # on a mistake in the configuration: warn | error (stops startup) | off (since 3.6.0)
	app_keys             = []       # keys of your app (["shop"] etc.). Once written, undeclared top-level keys are mistakes too. When absent, only near-misses are reported (since 3.6.0)
	io.buffer_size       = 64KiB    # chunk size when sending files and streams / cap for buffering JSON
	read_only_container  = false    # running in a container you cannot write to

	# server.port also takes -Djimble.server.port=8080 (the system property wins)
}
```

## Catching mistakes at startup

**Unknown keys, wrong types and missing units are reported at startup, with the place and the fix** (since 3.6.0).
Until then, `server.prt = 12345` was silently ignored and the server ran on the default port 9000.

```
設定を確かめてください（1 件）:
  - server.prt: 知らないキーです（書いても効きません）。port ではありませんか（application.conf:3）。綴りを直すか、使っていなければ消してください
```

| `jimble.conf_check` | |
| --- | --- |
| `warn` (default) | Logs a WARN and carries on. Upgrading never stops an app |
| `error` | Throws, listing every mistake at once. **New projects use this** |
| `off` | Does not check |

`JimbleServer.start` checks the web, DB and common keys by itself. **If you use batches, MQ or MCP, pass their schemas yourself**
(the classpath is never scanned). Put it at the top of `Bootstrap`, so it runs before the database connection.

```java
ConfCheck.enforce(WebConfSchema.schema(), BatchConfSchema.schema(), MqConfSchema.schema());
```

| Schema | Keys |
| --- | --- |
| `UtilConfSchema` (always included) | `jimble` `metrics` `paging` `cipher` `hash` `mail` `async` |
| `DbConfSchema` | `db` `redis` `migration` `codegen` `cache` `sql` `sql_cache` `log` `db_sticky` |
| `WebConfSchema` (includes the DB schema) | `server` `cookie` `session` `auth` and so on |
| `BatchConfSchema` / `MqConfSchema` | `batch` `scheduler` / `mq` |
| `BatchManagerConfSchema` / `McpConfSchema` | `batch_manager` / `mcp` |

If keys of a module you did not pass are present (`mq { ... }`), they are reported as "not checked".

**Your own keys are not refused.** Top-level names such as `shop { ... }` are yours; only near-misses of jimble's names, like `sever`, are pointed out.
Declare `jimble.app_keys = ["shop"]` and undeclared top-level keys become mistakes too, so `sever { ... }` also stops startup under `error`.
If you add keys inside jimble's names, such as `server.my_option`, list them there as well.

**Values are never printed** — only the key, the file name and the line.

### Reading the list from a program

Keys, types, defaults and whether they are secret come from the same definition.

```java
WebConfSchema.schema().toData()         // the list of keys
WebConfSchema.schema().toJsonSchema()   // JSON Schema for editors
ConfCheck.inspect(Conf.conf(), WebConfSchema.schema()).toData()   // the result of the check (no exception, no log)
```

## Connecting to a Redis Cluster

**Writing `redis.cluster.nodes` connects to a Redis Cluster** (since 2.7.12).
If you also write `redis.host`, there is no telling which one you meant, so startup stops (checked in `DBUtil.load`, as are malformed nodes and ports).
Authentication (`username` / `password`), TLS (`ssl`) and `redis.settings` are shared with the single-server setup.

```hocon
# AWS ElastiCache / MemoryDB (cluster mode enabled)
redis {
	cluster.nodes = ["clustercfg.my-cache.xxxxxx.apne1.cache.amazonaws.com:6379"]   # configuration endpoint
	ssl      = true                        # if in-transit encryption is on
	password = ${?REDIS_PASSWORD}          # AUTH token (and a username with RBAC)
}
```

```hocon
# OCI Cache (sharded cluster). TLS is required
redis {
	cluster.nodes = ["<discovery endpoint FQDN>:6379"]
	ssl = true
}
```

- **An entry point is enough.** The other nodes are learned from the cluster after connecting.
  If you list the nodes of your own cluster, write two or more so that one being down does not stop the connection
- **Reads go to masters only**, never to replicas, so sessions, locks and SQL-cache invalidation never see a stale value right after a write
- **Connection counts are per master.** With `connection_minimum_idle = 24` and three masters, each app keeps at least 72 connections open.
  Lower it if you run many instances
- **Operations fail during a failover (a few seconds to a dozen or so).** The cache reports a failed write as `false`;
  sessions and locks throw. On a local cluster (`cluster-node-timeout 5000`) it recovered about 13 seconds after a master was stopped
- **If the TLS certificate name does not match** (nodes are announced by IP), the connection fails. Only then set
  `ssl_verification = "ca_only"` (the issuer is checked, the name is not). Not checking at all (`none`) is not offered
- If several apps or environments share one cluster, give each its own `sql_cache.namespace`, as with a single server

## `cipher.key` and `auth.mfa.secret_key` are different keys

**Do not reuse `cipher.key` for two-factor auth.**

**If you set `cipher.*`, you must also set `hash.password.encrypt`.** Leave it out and
startup fails.

The default used to be "true if `cipher.key` *and* `cipher.iv` are both set". So an app
that added only `cipher.key` stayed at false and **flipped the moment `cipher.iv` was
added** — stored BCrypt hashes were then read as encrypted and **everyone was locked
out**. All it says is "wrong id or password", so nothing points back at the setting that
was added.

**No default is decided by a distant key.** If you want encryption, say so.

| | |
| --- | --- |
| `cipher.key` / `cipher.iv` | Reads the **already-encrypted password hashes of a migrated app**. Not for anything new — fixed IV, no tamper detection |
| `auth.mfa.secret_key` | Encrypts **TOTP secrets**. AES-256-GCM |

An app with no `cipher.*` at all needs no setting, exactly as before (hash only, no
encryption).

## trust_proxy is false by default

Set it to `true` and `X-Forwarded-For` is trusted.
**Leave it `false` until the application sits behind a load balancer.**
Turn it on while the application can still be reached directly and anyone can
forge their source IP.

## cookie.secure is true by default

The default is the safe side, but local development is http, so the browser never
sends the cookie back. Session, CSRF and flash all stop working, and nothing
raises an error.

When `env=local` and `secure = true`, startup logs a WARN.
Put `cookie { secure = false }` in your local `application.conf`, and
**take it out when you ship to production**.

## Check it in the startup log

```
jimble 構成: env=local / session=none / cache=db / redis=なし / db=[blog_example]
```

The configuration that was loaded appears on the first line at startup.
"I thought I configured that" gets caught right here.
