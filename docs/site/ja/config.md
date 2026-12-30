---
title: 設定
summary: application.conf。環境別の上書きと、秘密の渡し方
section: 開発
order: 5
---

# 設定

`conf/application.conf` に書きます。書式は HOCON です。

## 置き場所

**設定は `conf/` に置きます。**

```
conf/application.conf          設定
conf/application.local.conf    環境別
conf/migration/<フォルダ名>/   マイグレーション
```

`build.gradle.kts` で `conf` をリソースに足します。

```kotlin
sourceSets {
	main {
		resources {
			srcDir("conf")
		}
	}
}
```

こうすると **`conf/` の中身はそのまま jar に入ります。**
`codegen` / `migrate` / `jimbleRun` / テストも、同じファイルをクラスパスから見ます。

**jimble が読むのはクラスパスだけです。** jar の外は見ません。
設定を変えたらビルドし直します。**動いている jar と設定が1対1になります。**

**読むのは1ファイルだけです。**

1. `application.<env>.conf` があれば**それ**
2. 無ければ `application.conf`

**どのファイルを読んだかは起動ログに出ます。**

```
設定: jar:file:/opt/app/app.jar!/application.prod.conf
```

## 環境で切り替える

共通を読み込むのは**環境別ファイルの `include`** です。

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
application.conf          共通
application.prod.conf     本番。1行目で共通を読み、続きで上書きする
```

環境は `-Djimble.env=prod` で決まります。既定は `local` です。

**jimble は裏で共通を足しません。** 足すと、`include` が効いているのか
フレームワークが足しているのかが**ファイルを見ても分からなくなる**からです。
読むファイルは1つ、続きは書いてあるとおりです。

### include を書き忘れたら

共通の設定が丸ごと落ちます。落ちたら起動時に名指しで言います。

```
設定: application.conf にしかないキーが読まれていません: cipher, session, server
 / application.prod.conf の先頭に include "application.conf" を書いてください
```

### 環境は変えずに、読むファイルだけ替える

`-Djimble.conf=application.batch` を渡すと、**環境（`env`）に関係なく** `application.batch.conf` だけを読みます（2.5.3 から）。
環境はそのままなので、`env = local` なら `isLocal()` も true のままです。
同じアプリをバッチとして動かすときなど、環境は変えずに設定だけ替えたいときに使います。

```bash
java -Djimble.conf=application.batch -jar app.jar
```

- 拡張子は書いても書かなくてもかまいません
- 置き場所は環境別ファイルと同じ `conf/`（クラスパスの中）です。jar の外は指せません
- **見つからなければ起動時に落ちます**（黙って `application.conf` を読みません）
- 共通を読み込むのは、ここでもファイルの `include "application.conf"` です

## 秘密はファイルに書かない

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

`${?ENV_NAME}` は「環境変数があれば上書き、無ければ前の行のまま」です。
同じキーを2回書くのが正しい書き方です。

## コメントは # か //

**HOCON に `/* */` はありません。** 書くとこうなります。

```
Key '/' may not be followed by token: '*'
```

## 設定キー

**ここに出ているのが、jimble が読むキーの全部です。**
出ていないキーは読みません（書き間違いは[起動時に知らせます](#書き間違いを起動時に見つける)）。
値は**既定値**なので、変えないものは書かなくて構いません。

> [!NOTE]
> **時間と大きさは、単位を値に書きます**（`30m` / `200ms` / `10MiB`）。
> **素の数値は起動時に落ちます**——`assets.max_age = 3600000` のような取り違えを、
> 黙って通さないためです。使えるのは
> `ns` / `us` / `ms` / `s` / `m` / `h` / `d` と、`B` / `KiB` / `MiB` / `GiB` です。

> [!TRAP]
> **`MB` は 1000 の3乗、`MiB` は 1024 の3乗です**（HOCON の決まり）。
> `10MB` は 10,000,000 バイトで、`10MiB` は 10,485,760 バイトです。
> **書いたとおりに解釈します**——どちらでも構いませんが、
> 既定値と比べるときは違うものだと思ってください。

```conf
server {
	host                 = ""       # 待ち受けるアドレス。空なら全部
	port                 = 9000
	max_request_size     = 10MiB    # リクエスト本文の上限
	max_header_size      = 16KiB    # ヘッダ全体の上限
	idle_timeout         = 60s      # 何もしない接続を閉じるまで
	compression          = true     # 文字の応答（1KB 以上）を gzip で返すか
	trust_proxy          = false    # ロードバランサの後ろに置くまで false（下を参照）
	trusted_proxies      = []       # 信じる中継の範囲（IP / CIDR）。中継が2段以上なら書く
	client_ip_header     = ""       # 送り元の IP が入るヘッダ（例: CF-Connecting-IP）
	access_log           = true     # 切ると速くなるが、何が起きたか残らない
	bot_access_log       = true     # ボットのアクセスログを分けるか
	access_log_mask      = []       # アクセスログのクエリで値を伏せる名前（token などは書かなくても伏せる）
	strict_routes        = false    # 一生呼ばれないルートを例外にする（CI では true に）
	shutdown_grace       = 0s       # 止め始めてから新規を断つまで
	shutdown_timeout     = 15s      # 処理中を待つ上限
	backlog              = 1024     # 受け付け待ちの接続を OS に持たせる数
	write_queue_length   = 0        # 応答を書き出す列の長さ。0/1 は「列を作らない」
	smart_async_writes   = false    # 列があるとき、空いていればその場で書く
	tcp_no_delay         = true     # TCP_NODELAY（Nagle を切り、小さく書いたものもすぐ送る）
}

metrics {
	enabled = true                  # メトリクスを数えるか
}

validation {
	internal_error = "throw"        # 検証器そのものの失敗。throw = 500 / invalid = 422（3.5 までの返し方）
}

router {
	ignore_case           = false   # パスの大文字小文字を区別しないか
	redirect_to_canonical = false   # 正規の URL へ 301 で寄せるか
}

cookie {
	secure           = true                      # HTTPS のみ。ローカルでは false（下を参照）
	http_only        = true                      # JavaScript から読めない
	same_site        = "lax"                     # none | strict | lax
	domain           = ""                        # 空なら発行元ドメイン
	max_age          = 365d                      # 0 以下でセッション Cookie
	secret           = ${?COOKIE_SECRET}         # 署名鍵。空なら署名しない
	previous_secrets = [${?COOKIE_SECRET_OLD}]   # 鍵の入れ替え中だけ
	accept_unsigned  = false                     # 署名を入れる移行期間だけ true にする
	accept_legacy_signature = false              # 名前に結びついていない 2.2.2 までの署名も読むか（2.2.2 以前から上げる間だけ true）
}

csrf {
	max_age      = 1d      # トークンの寿命。cookie.max_age とは別
	bind_session = false   # true でトークンをセッションに置き、ログインで作り直す（session.store が要る）
}

session {
	store            = "none"                     # none | db | redis | cookie
	timeout          = 30m
	absolute_timeout = 1d                         # 発行からの上限（使い続けても延びない）。cookie は既定 1d。db / redis は書いたときだけ効く
	cookie_name      = "sid"
	table            = "session"                  # store = db のとき
	secret           = ${?SESSION_SECRET}         # store = cookie のとき必須
	previous_secrets = [${?SESSION_SECRET_OLD}]   # 鍵の入れ替え中だけ
}

upload {
	max_file_size  = 10MiB   # 1ファイル
	max_total_size = 10MiB   # 1リクエスト合計（server.max_request_size と揃える）
	max_files      = 20      # 1リクエストのファイル数（1000 まで。部分は項目も含めて 1000 個まで）
	temp_dir       = ""      # 空なら java.io.tmpdir
}

assets {
	max_age           = 0s      # Cache-Control の max-age
	immutable_max_age = 365d    # 不変扱い（js / css）のファイル
	if_modified_since = true    # If-Modified-Since を見るか
	etag              = true    # ETag / If-None-Match を使うか
}

template {
	package      = "gg.jte.generated.precompiled"   # 事前コンパイルの出力先
	content_type = "Html"                           # Html | Plain（jte のエスケープの種別。応答の Content-Type ではない）
	json_fallback = false   # view() のページに Accept: application/json で来たら、テンプレートに渡したデータを JSON で返すか
}

security_headers {
	enabled                 = true
	content_type_options    = "nosniff"                           # 空なら付けない
	frame_options           = "SAMEORIGIN"                        # 別のサイトの iframe に入れさせない
	referrer_policy         = "strict-origin-when-cross-origin"
	hsts                    = 0s      # Strict-Transport-Security の max-age。0s なら付けない（https で受けたときだけ付ける）
	hsts_include_subdomains = false
}

paging {
	name_page = "page"   # ページ番号のリクエストパラメータ名（件数ではない）
	name_per  = "per"    # 取得件数のリクエストパラメータ名
	max_per   = 200      # 1ページの上限。per=all にも効く（0 で上限なし）
	cursor_secret = ${?PAGING_CURSOR_SECRET}   # キーセット（selectKeyset）のカーソルに署名する鍵。使うなら必須
	cursor_previous_secrets = []               # 鍵を入れ替える間だけ読む古い鍵
}

auth {
	full_auth_max_age = 0s   # Auth.FULL_AUTH のルートを、パスワードを入れてからこれだけの間だけ通す。0s なら切らない

	lockout {
		enabled       = true    # DB が無ければ何もしない
		free_attempts = 3       # ここまでは待たされない（打ち間違い）
		base          = 1s      # 4回目から 1 → 2 → 4 …
		max           = 5m      # 待ち時間の上限
		forget        = 24h     # これだけ間が空いたら数え直す
	}

	remember {
		enabled     = true         # DB が無ければ何もしない
		cookie_name = "remember"
		sliding     = 30d          # 最後に使ってからこれだけ
		absolute    = 90d          # 発行してからこれを超えたら、使っていても切れる
		grace       = 60s          # 回した直後、古いほうも通す時間
	}

	revocation {
		enabled     = true         # DB が無ければ比べない（Auth.revoke は例外）
		cache_ttl   = 5s           # 締め出しがあったかを見に行く間隔。複数台ではほかの台で効くまでの遅れ。0s で毎回引く
	}

	mfa {
		enabled        = true      # DB と secret_key が要る（下を参照）
		issuer         = ""        # 認証アプリの一覧に出る名前
		digits         = 6         # 6 から変えない（多くのアプリが6桁しか出せない）
		period         = 30        # 秒。RFC 6238 のパラメータなので、ここだけ数値
		window         = 1         # 前後いくつの窓まで許すか。広げるほど当たりも増える
		recovery_codes = 10        # 登録のときに出す数
		pending        = 5m        # パスワードが通ってからコードを入れるまでの猶予

		# 秘密鍵を暗号化する鍵。無ければ Mfa.enroll が断る。
		# cipher.key を流用しないこと（下を参照）
		secret_key     = ${?MFA_SECRET_KEY}
	}

	passkey {
		enabled = true
		rp_id   = ""        # パスキーを結びつけるドメイン（あとから変えると登録したものが全部使えなくなる）。クライアントごとに違うなら PasskeyRp を渡す
		rp_name = ""        # 登録のときにブラウザが出す名前（空なら rp_id）
		origins = []        # 受け付けるオリジン（空なら https:// + rp_id）
		timeout = 5m        # 始めてから終えるまで
	}

	# プロバイダごとに1ブロック。名前（google）は Oidc.callback に渡す名前
	oidc {
		google {
			issuer        = "https://accounts.google.com"
			client_id     = ${?GOOGLE_CLIENT_ID}      # 環境変数から
			client_secret = ${?GOOGLE_CLIENT_SECRET}  # 設定ファイルに書かない
			redirect_uri  = "https://example.com/auth/google/callback"

			# 省略できる。issuer から discovery で引く
			# authorization_endpoint = "..."
			# token_endpoint         = "..."
			# jwks_uri               = "..."

			scopes        = "openid email profile"
			clock_skew    = 60s     # 時計のずれをどこまで許すか
			discovery_ttl = 1h      # discovery と JWKS を持つ時間
		}
	}
}

cipher {
	# 移送してきたアプリの、暗号化済みパスワードハッシュを読むための鍵。
	# 二要素認証には使わない（下を参照）
	key = ${?CIPHER_KEY}   # 16 / 24 / 32 バイト
	iv  = ${?CIPHER_IV}    # 16 バイト
}

hash {
	password {
		# cipher.* を書くなら、これも必ず書く（書かないと起動時に落ちる）
		encrypt = false
		pepper  = ${?PASSWORD_PEPPER}   # 1.x との互換のためだけ。守りにならない（下記）。入れ替えられない
		algorithm = "argon2id"   # argon2id（既定。2.7.17 から）| bcrypt。照合はハッシュの頭で見分けるので、変えても保存済みのものは照合できる
		argon2 {
			memory      = 19MiB   # 1 回に使うメモリ（並列 1 つあたり 8KiB〜1GiB）
			iterations  = 2       # 繰り返し（1〜100）
			parallelism = 1       # 並列（1〜64）
			max_concurrency = 8   # 同時に計算する数の上限（既定は CPU の数。超えた分は待つ）。1 回ごとに memory を持つので、ヒープが小さければ下げる
		}
		cost    = 10   # bcrypt のコスト（4〜31）。1 上げると倍の時間。72 バイトより後ろは bcrypt が読まない
	}
}

rate_limit {
	enabled = true
	store   = "memory" # memory | redis | db
}

altcha {
	secret      = ${?ALTCHA_SECRET}   # 問題に署名する鍵（32 文字以上。必ず環境変数から）
	cost        = 5000                # 1 回の計算の重さ（PBKDF2 の繰り返し回数）
	counter_max = 10000               # 答えの数の上限（半分〜上限から選ぶ）
	expires     = 10m                 # 問題の期限
}

cache {
	type          = "db"    # db | memory | redis
	temp_dir      = ""      # ファイルを置くところ
	memory.expire = 0s      # memory のときだけ。0 で無期限
}

mail {
	transport = "smtp"      # smtp | log（送らずにログ。手元用）| memory（テスト用）
	from      = ""          # From を書かないメールの差出人
	from_name = ""

	smtp {
		host            = ""            # smtp なら必須（書かずに送ると例外）
		port            = 587           # 書かなければ security から（starttls 587 / tls 465 / none 25）
		security        = "starttls"    # starttls | tls | none（none では認証できない）
		username        = ""
		password        = ${?SMTP_PASSWORD}
		connect_timeout = 10s
		timeout         = 30s
		helo            = ""            # EHLO で名乗る名前（空ならこの機械の名前）
		envelope_from   = ""            # バウンスの宛先（空なら From）
	}
}

sql {
	select_alias = false   # SELECT 句の列に AS `表__列` を付けるか。3.0.0 から既定は付けない（true で 2.x と同じ SQL）
	value_check  = "error" # 列の型と合わない値の扱い（3.4.0）。error は例外、warn はログだけ（上げた直後の逃げ道。4.0 でなくなる）
}

sql_cache {
	enabled = false
	store   = "memory"   # memory | redis | db
	ttl     = 5m
	max     = 10000      # 件数の上限（memory のみ）
	namespace = ""       # 1つの Redis を複数のアプリや環境で分け合うなら、それぞれ別の値に
}

redis {
	host = ""        # 空なら Redis 無し（クラスターなら書かない）
	port = 6379
	ssl  = false
	ssl_verification = "strict"   # strict | ca_only。TLS の証明書をどこまで確かめるか（2.7.12 から）
	username = ""    # Redis 6 の ACL の利用者。空なら送らない
	password = ${?REDIS_PASSWORD}   # 空なら送らない

	settings {
		connection_timeout      = 10s
		timeout                 = 3s      # コマンドの応答を待つ上限
		connection_minimum_idle = 24
		connection_pool_size    = 64
		retry_attempts          = 3
		retry_minimum_interval  = 500ms
		retry_maximum_interval  = 2s
		idle_connection_timeout = 10s

		subscription_connection_minimum_idle_size = 1
		subscription_connection_pool_size         = 50
	}

	# Redis クラスター（2.7.12 から）。書けばクラスターに繋ぐ。host とは同時に書けない
	cluster {
		nodes         = []   # "host:port" の並び（"a:6379,b:6379" のように , で区切った文字列でもよい。環境変数から渡すとき）
		scan_interval = 5s   # 構成（フェイルオーバー・ノードの増減）を見直す間隔
	}
}

db {
	# 全部 null のテーブルを結果から落とすか。
	# データソースの名前ではないので、この位置に書く
	remove_all_null_table_data = false

	# 起動時の確かめ（つなぐ・管理の表・マイグレーション）を並べる数。既定 1（2.7.8 から）
	startup_parallelism = 1

	# データソースごとに1ブロック。名前（blog）が DB クラスの名前になる
	blog {
		main     = true                    # 主データソースにするか
		driver   = "com.mysql.cj.jdbc.Driver"
		url      = "jdbc:mysql://127.0.0.1:3306/blog"
		username = ${?DB_USER}
		password = ${?DB_PASSWORD}
		product  = "mysql"                 # mysql | mariadb | postgresql | postgres | pgsql
		schema   = ""                      # マイグレーションのフォルダ名。空ならブロックの名前。以前は scheme という綴りだった
		migration_dir = ""                 # マイグレーションのフォルダ名。書けば schema より優先（2.7.8 から）。同じ作りの DB には同じ名前を書く
		# migrate_on_startup = false        # 起動時にマイグレーションを当てるか。書かなければ migration.on_startup に従う（2.7.8 から）
		codegen_name = ""                  # 生成コードの名前（パッケージの末尾とクラス名）。空ならブロックの名前。同じ名前のデータソースは 1 組を共有（2.7.8 から）
		codegen      = true                # 生成コードを作るか（2.7.8 から）
		mq           = true                # MQ のキューを置くか（2.7.8 から）
		required     = true                # つながらなければ起動を止め、死活監視に入れるか。主は false にできない（2.7.8 から）
		# framework_tables = ["db_lock"]   # 作る管理の表。書かなければ全部（db_log / db_value / db_lock / redis_lock / db_cache）。db_lock は外せない（2.7.8 から）

		maximum_pool_size     = 10         # プールの最大
		minimum_idle          = 1          # 常に開けておく数
		fetch_size            = 100        # 一度に取り出す行数
		idle_timeout          = 10m        # 使っていない接続を閉じるまで
		max_lifetime          = 30m        # 1本の接続の寿命
		connection_timeout    = 30s        # 接続を待つ上限
		keepalive_time        = 30s        # 生存確認の間隔（Agroal は裏の定期確認と、これより長く寝ていた接続を渡す前の確認）
		leak_timeout          = 0s         # これより長く握られた接続をリークの疑いとして警告する。0s なら見ない
		validate_on_borrow    = false      # 取り出すたびに生存確認する（Agroal だけ。HikariCP はいつも確かめる）。速さが半分ほどになる。DB の再起動に備えるだけなら要らない（切れた接続は例外を見て捨てる）
		connection_init_sql   = ""         # 接続直後に流す SQL
		connection_test_query = ""         # 生存確認の SQL
		connection_pool_type  = "hikari"   # hikari | agroal
		transaction_isolation = ""         # 分離レベル
		create_database_sql   = ""         # 無ければ作るときの SQL
		long_connection_log   = false      # 長く握った接続をログに出すか
		long_connection_time  = 0s         # それを「長い」とみなす時間

		# 読み取り専用の接続。書かなければ上と同じところを読む
		read { url = "jdbc:mysql://127.0.0.1:3307/blog" }

		# シャード。中身は上と同じキー
		subs {
			shard1 { url = "jdbc:mysql://127.0.0.1:3308/blog" }
		}
	}
}

db_sticky {
	use = true    # 書いたあと、同じリクエストの読みを書き側に寄せるか
}

log {
	db = false    # SQL をログに残すか
}

async {
	prefetch {
		on_response = false   # レスポンスを送る前に自動で先読みするか
		max_depth   = 5       # 先読みの周回の上限
	}
}

migration {
	on_startup   = "auto"        # auto | true | false。auto はローカル以外で当てる
	down         = false         # down を実行するか
	lock_timeout = 60s           # ロック待ちの上限
	resource_dir = "migration"   # SQL ファイルのリソースディレクトリ
}

codegen {
	package        = "db"   # 生成先パッケージ
	exclude_tables = []     # 生成対象から外すテーブル
	exact_types    = false  # decimal を BigDecimal、null を許す数値と真偽を boxed 型で生成するか（3.6.0 から）
}

mq {
	poll_min          = 10ms   # キューが空のときの取り出し役の待ちの最初（ワーカーの手が空いたら、待たずに取りにいく）
	poll_max          = 1s     # キューが空のときの取り出し役の待ちの上限（だんだん伸びる）
	retry_backoff     = 10s    # リトライの間隔（回を追うごとに倍）
	retry_backoff_max = 10m
	stale             = 10m    # これだけ running のままなら落ちたとみなす（waiting に戻し、リトライの1回と数える）。一番長い処理より長くする
	recover_interval  = 1m     # running のまま残った行を戻す間隔。0s なら起動のときだけ（2.7.8 から）

	# 実行種別ごとのワーカーの数（並んで処理する数）。書かなければ種別ごとの既定（下の値）。種別は Executor の executeType() で選ぶ。
	# DB から取るのはキューごとに1本の取り出し役なので、増やしても待っているときの接続は増えない。
	# 取り出し役は手の空いたワーカーの数だけまとめて取るので、増やせば秒あたりの件数も伸びる。
	# プール（db.*.maximum_pool_size）は、ワーカーの数＋取り出し役の1本より多くしておく
	thread_count {
		short_minus_time = 1   # ごく短い（〜数百ミリ秒）
		short_time       = 2   # 短い（〜1秒）
		short_plus_time  = 3   # やや短い（〜数秒）
		middle_time      = 4   # ふつう（〜十数秒）
		middle_plus_time = 5   # やや長い（〜1分）
		long_time        = 8   # 長い（〜数分）
		long_plus_time   = 9   # とても長い（それ以上）
	}

	hint           = off   # 仕事のある印。off | memory | redis（2.7.8 から。データソースを並べたら redis を勧める）
	sweep_interval = 10s   # 印を使うとき、全部のデータソースを回る間隔。印の無い行は遅くともこれで拾う（2.7.8 から）

	# キューごとの設定（2.7.8 から）。data_sources はそのキューを置くデータソース（書かなければ db.<名前>.mq = true の全部）
	queues {
		mq_notice { data_sources = ["shop_a", "shop_b"] }
	}
}

scheduler {
	reload_interval = 10s             # batch_master を読み直す間隔
	tick_interval   = 1s              # cron を確かめる間隔
	exit_check      = 3s              # 止められていないか確かめる間隔
	execute_threads = 10              # バッチを走らせるスレッド数（0 で無制限）
	claim_stagger   = 1s              # cron の回を取りにいく前に、忙しい台が待つ時間（いちばん少ない台より1本多いごと。上限 5 秒。0s で待たない）
	queue_name      = "mq_scheduler"
}

batch {
	scheduler_id = ""     # このインスタンスの識別子。空ならホスト名
	heartbeat    = 3s     # 実行中であることを知らせる間隔
	alive        = 10s    # これだけ更新が無ければ「実行中ではない」とみなす
	cancel_check = 3s     # 中断指示を見にいく間隔
	progress     = 5s     # チャンクバッチが進み具合を履歴に書く間隔
	all_stop     = 1h     # 全停止フラグが効く時間
}

batch_manager {
	enabled  = false                    # 利用者名かパスワードが空だと画面が生えない
	path     = "/jimble/batch/manager"
	realm    = "jimble batch manager"
	username = ${?BATCH_MANAGER_USER}
	password = ${?BATCH_MANAGER_PASSWORD}
}

proxy {
	connect_timeout = 5s     # 転送先に繋ぐまでの上限
	request_timeout = 30s    # 送るときに進まない待ち・応答のヘッダが届くまで（全体）・本文の1回の読み込み
	body_timeout    = 0s     # 応答の本文の全体の上限。0 なら上限なし（ダウンロードや SSE を切らない）
}

sse {
	max_duration = 5m    # 1本を張っていられる上限（0 以下で無制限）
	max_events   = 0     # 送れる件数の上限（0 以下で無制限）
	retry        = 3s    # 切れたクライアントがどれだけ後で繋ぎ直すか
}

mcp {
	path            = "/mcp"
	name            = "jimble"    # サーバーの名前
	version         = "0.1.0"     # サーバーの版（MCP の仕様の版ではない）
	instructions    = ""          # モデルへの手引き（server/discover で返す）
	page_size       = 100         # 一覧の1ページの件数
	allowed_origins = []          # 許すオリジン
	validate_input  = true        # ツールの前に、引数を inputSchema で確かめる
	validate_output = warn        # 結果を outputSchema と照らす（off / warn / error。書かなければ、ローカルは warn、それ以外は off）
	strict_schema   = false       # 書いてあるのに効かない条件のある宣言を、登録で止める（false は WARN だけ）
	exact_decimals  = false       # 小数を Double にせず、書かれた桁のまま（BigDecimal）扱う
}

jimble {
	conf_check           = "warn"   # 設定の書き間違いを見つけたとき。warn | error（起動を止める）| off（3.6.0 から）
	app_keys             = []       # アプリのキー（["shop"] など）。書くと、宣言していない最上位のキーも間違いにする。書かなければ、綴りが近いものだけ知らせる（3.6.0 から）
	io.buffer_size       = 64KiB    # ファイル・ストリームを送るときに1回に写す大きさ／JSON を溜める上限
	read_only_container  = false    # 書き込めないコンテナで動かすか

	# server.port は -Djimble.server.port=8080 でも指定できる（システムプロパティが優先）
}
```

## 書き間違いを起動時に見つける

**知らないキー・型違い・単位の書き忘れを、起動時に場所と直し方つきで言います**（3.6.0 から）。
以前は `server.prt = 12345` と書いても、何も言わずに既定の 9000 で動いていました。

```
設定を確かめてください（1 件）:
  - server.prt: 知らないキーです（書いても効きません）。port ではありませんか（application.conf:3）。綴りを直すか、使っていなければ消してください
```

| `jimble.conf_check` | |
| --- | --- |
| `warn`（既定） | WARN のログを出して続けます。上げただけのアプリが止まることはありません |
| `error` | 間違いが1つでもあれば、全部まとめて例外にして止めます。**新しいアプリの雛形はこちらです** |
| `off` | 確かめません |

`JimbleServer.start` は、Web・DB・共通のキーを自動で確かめます。**バッチ・MQ・MCP を使うなら、その定義を自分で渡します**
（クラスパスは走査しません）。DB に繋ぐ前に見られるよう、`Bootstrap` のいちばん上に書きます。

```java
ConfCheck.enforce(WebConfSchema.schema(), BatchConfSchema.schema(), MqConfSchema.schema());
```

| 定義 | キー |
| --- | --- |
| `UtilConfSchema`（いつも入る） | `jimble` `metrics` `paging` `cipher` `hash` `mail` `async` |
| `DbConfSchema` | `db` `redis` `migration` `codegen` `cache` `sql` `sql_cache` `log` `db_sticky` |
| `WebConfSchema`（DB の定義も入る） | `server` `cookie` `session` `auth` など |
| `BatchConfSchema` / `MqConfSchema` | `batch` `scheduler` / `mq` |
| `BatchManagerConfSchema` / `McpConfSchema` | `batch_manager` / `mcp` |

渡していないモジュールのキー（`mq { ... }` など）が書いてあれば、「確かめていません」と出します。

**アプリのキーは断りません。**`shop { ... }` のような最上位の名前は自由に使えます。`sever` のように jimble の名前に近いときだけ知らせます。
`jimble.app_keys = ["shop"]` と宣言すると、宣言していない最上位のキーも間違いになり、`sever { ... }` も `error` で止まります。
`server.my_option` のように jimble の名前の中へ足しているなら、それもここに書きます。

**値は出しません。**報告するのはキー・ファイル名・行だけです。

### 一覧を機械で読む

キー・型・既定値・秘密かどうかを、同じ定義から取り出せます。

```java
WebConfSchema.schema().toData()         // キーの一覧
WebConfSchema.schema().toJsonSchema()   // エディタ向けの JSON Schema
ConfCheck.inspect(Conf.conf(), WebConfSchema.schema()).toData()   // 検査の結果（例外もログも出さない）
```

## Redis クラスターに繋ぐ

**`redis.cluster.nodes` を書くと、Redis クラスターに繋ぎます**（2.7.12 から）。
`redis.host` と両方書くと、どちらに繋ぐか分からないので起動で止まります（`DBUtil.load` のときに見ます。ノードの書き方やポートの誤りも同じ）。
認証（`username` / `password`）・TLS（`ssl`）・`redis.settings` は、単体と同じものを使います。

```hocon
# AWS ElastiCache / MemoryDB（クラスターモード有効）
redis {
	cluster.nodes = ["clustercfg.my-cache.xxxxxx.apne1.cache.amazonaws.com:6379"]   # 設定エンドポイント
	ssl      = true                        # 転送中の暗号化を有効にしているなら
	password = ${?REDIS_PASSWORD}          # AUTH トークン（RBAC ならユーザー名も）
}
```

```hocon
# OCI Cache（シャード化されたクラスター）。TLS は必須
redis {
	cluster.nodes = ["<ディスカバリー・エンドポイントの FQDN>:6379"]
	ssl = true
}
```

- **書くのは入口だけでよい。**残りのノードは、繋いでからクラスターに教わります。
  自前のクラスターでノードを並べるなら、入口が1つ落ちても繋げるよう2つ以上書いてください
- **マスターだけから読みます。**レプリカからは読みません（書いた直後に読むセッション・ロック・SQL 結果キャッシュの消し込みが、古い値を見ないように）
- **接続の数はマスター1つごとです。**`connection_minimum_idle = 24` でマスターが3つなら、アプリ1つにつき最低 72 本を開けておきます。
  台数が多いなら小さくしてください
- **フェイルオーバーのあいだ（数秒〜十数秒）は失敗します。**キャッシュは書けなかったことを `false` で返し、
  セッションとロックは例外になります。手元のクラスター（`cluster-node-timeout 5000`）では、マスターを止めてから約 13 秒で戻りました
- **TLS の証明書の名前が合わない**（ノードが IP で返ってくる）と繋がりません。そのときだけ `ssl_verification = "ca_only"`
  （発行元は確かめ、名前は確かめない）にしてください。確かめない（`none`）は選べません
- 1つのクラスターを複数のアプリや環境で分け合うなら、`sql_cache.namespace` をそれぞれ別の値にしてください（単体と同じ）

## cipher.key と auth.mfa.secret_key は別のもの

**二要素認証に `cipher.key` を流用しないでください。**

**`cipher.*` を書いたら、`hash.password.encrypt` も必ず書いてください。**
書いていないと**起動時に落ちます**。

以前は「`cipher.key` と `cipher.iv` の両方が揃っていれば true」という既定でした。
つまり **`cipher.key` だけ足したアプリは false のまま**で、
**あとから `cipher.iv` を足した瞬間に反転しました**——
保存済みの BCrypt が「暗号化済み」として読まれ、**全員入れなくなります**。
出るのは「IDかパスワードが違います」だけなので、設定を足したことと結び付きません。

**離れたキーで決まる既定は置きません。**暗号化を使うなら、そう書いてもらいます。

| | |
| --- | --- |
| `cipher.key` / `cipher.iv` | **移送してきたアプリの暗号化済みパスワードハッシュを読む**ためのもの。新しく暗号化するものには使いません（固定 IV で、改ざん検知もありません） |
| `auth.mfa.secret_key` | **TOTP の秘密鍵を暗号化する**ためのもの。AES-256-GCM です |

`cipher.*` をまったく書いていないアプリは、これまでどおり何も書かなくて構いません
（暗号化なし、ハッシュだけ）。

## trust_proxy は既定で false

`true` にすると `X-Forwarded-For` を信じます。
**ロードバランサの後ろに置くまでは `false` のままにしてください。**
直接叩ける状態で `true` にすると、送信元 IP を誰でも偽れます。

## cookie.secure は既定で true

安全側が既定ですが、ローカルは http なのでブラウザが Cookie を返しません。
セッションも CSRF も Flash も、エラーを出さずに効かなくなります。

`env=local` かつ `secure = true` のときは、起動時に WARN が出ます。
ローカル用の `application.conf` には `cookie { secure = false }` を入れて、
**本番へ出すときに消してください**。

## 起動ログで確認する

```
jimble 構成: env=local / session=none / cache=db / redis=なし / db=[blog_example]
```

読み込まれた設定が起動の1行目に出ます。
「設定したつもりが効いていない」はここで気づけます。
