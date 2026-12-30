---
name: jimble-web-server
description: プロキシの後ろに置く・流量制限・ロボット対策のとき。trust_proxy、送り元の IP、RateLimit、ALTCHA、CORS、ReverseProxy、アクセスログ、MCP サーバー（/mcp）。
---

# jimble の Web をプロキシの後ろに置く・外と繋ぐ

全体の決まりと、ほかの skill への案内は `jimble-web`。

## プロキシの後ろ

- **ロードバランサの後ろで `trust_proxy = true` にするなら、`X-Forwarded-For` は右から読む**（2.2.3）。
  中継が2段以上なら `server.trusted_proxies`（IP / CIDR）を書く。`CF-Connecting-IP` / `X-Real-IP` は
  `server.client_ip_header` に書いたときだけ信じる。`RateLimit.perIp` はここで決めた IP で数える
- **`trust_proxy = true` なら、`request().scheme()` と `isSecure()` は `X-Forwarded-Proto` を見る**（2.5.3。`trusted_proxies` を書けばそこからの接続だけ、値が複数なら右端）。
  TLS をロードバランサで終端していても **`security_headers.hsts`（HSTS）が出るようになる**（2.5.2 までは一度も出ていなかった）
- **`IPUtil.inRange(対象, 範囲)` の対象は IP の字面だけ**（2.2.4。名前は DNS で引かず、範囲外）。送り元の IP は `context.request().address()` を渡す

## 流量制限と CORS

- **流量制限は宣言ごとに数える**（2.5.2。それまではログインの `perIp(5, 1m)` と `/api` の `perIp(60, 1m)` が同じ枠を分け合い、ログインの制限が効いていなかった）
- **超えたときに返すものを自分で決めるなら `RateLimits.tryConsume(context, 宣言)`**（3.3.0。自前の画面・一部だけ省く・204）。ヘッダも 429 も付けず `RateLimitResult` を返す。
  `allowed()` で分け、`Retry-After` は `retryAfterSeconds()`。オフ・除外・鍵が空・置き場が落ちたときは許可（`counted()` が false）。**`store().consume(...)` を直に呼ぶのは、置き場が落ちたら断りたい所だけ**（`jimbleCheck` の J404）
- **同じ宣言をルートに載せたまま `tryConsume` を呼ぶと2回数える。**単位・回数・時間が同じ宣言とは枠を分け合うので、鍵の頭に用途を付ける（`"search:" + IP`）
- MQ・バッチは `RateLimits.tryConsume("mail:" + id, 10, Duration.ofHours(1))`。Web と別のプロセスなら置き場は `redis` か `db`。`db` は別の接続で数えるので、トランザクションの前に呼ぶ。
  `jimble-web` の依存が要る。ID が無いなら `"mail:null"` にせず、鍵に null を渡す（数えない）
- **`new Cors().addAllowOrigin("*")` と `allowCredentials(true)` は一緒に使えない**（例外。2.2.3）。資格情報つきなら、オリジンを並べる

## ロボット対策（ALTCHA）

- 外のサービスに登録しない proof-of-work（2.7.13）。`get("/altcha/challenge", Altcha::challenge)` と、フォームを受けるブロックに `before(Altcha::verify)`。ブラウザ側は ALTCHA のウィジェット（`altcha` 3.x）を版を決めて置く
- `altcha.secret` は 32 文字以上で、環境変数から読む（`${?ALTCHA_SECRET}`）。無い・短いと使ったところで例外
- 断るのは 403（`AltchaResult` の文言）。フォームを出し直すなら `Altcha.check(値)`。**`check` は通った答えを「使った」と記録するので、`verify` を掛けたルートの中で呼び直さない**（2 回目は `REPLAYED`）
- 使った印は `rate_limit.store` に置く。**複数台なら `redis` か `db`**（`memory` だと別の台で同じ答えが通る）。置き場が落ちたときは通す（ログに出す）
- これだけでは止めきれない。送る回数は流量制限、ログインは `Lockout.attempt` でも絞る

## リバースプロキシ

- **`ReverseProxy` は `.` / `..` を含むパスを 400 で断る**（2.2.2）。転送先の `Host` やヘッダを決めるなら `preserveHost()` /
  `setHeader(...)`、`Location` の書き換えは既定で入る（`noRedirectRewrite()` で外す）（2.2.0）
- **タイムアウトの `proxy.request_timeout`（既定 30s）は「送り終えてから応答のヘッダが届くまで」の全体の上限**（2.2.4。それまでは1回の読み込みごと）。
  ヘッダを返すまで長くかかる転送先なら上げる。本文の全体の上限は `proxy.body_timeout` / `ReverseProxy#bodyTimeout`（既定 0 ＝ 上限なし。
  ダウンロードや SSE を通すルートでは 0 のまま）

## アクセスログ

**トークンなどの秘密はパスに入れない**（`/reset/{token}` ではなく `/reset?token=...`）。アクセスログはクエリの `token` / `password` / `api_key` などの値を `***` にする（2.5.12）が、
パスは伏せられない。アプリ固有の名前は `server.access_log_mask = ["invite"]` で足す。
アクセスログを `AsyncAppender` に替えたのは 2.5.2 の `jimble new` の雛形から（前の版で作ったアプリは書き換える。`log.md`）。

## MCP サーバー

**`/mcp` には認証が無い。**`McpController` を継承したクラスの初期化ブロックに `before(...)` を書く
（`Origin` の検査はブラウザしか止めない）。**別のブロックの `path("/mcp", () -> before(...))` は効かない**（フィルタは書いたブロックのルートにしか付かない）。

**引数は `inputSchema` で書いたとおりに、ツールの前に確かめられる**（3.6.0）。合わなければツールは動かず、`isError` で位置と直し方が返る。

- 読み替えない（`"1"` は integer ではない）。`null` は `.nullable()` を付けたものだけ
- `min` / `max` は数だけ。**文字列の長さは確かめない**（ツールの中で見て `ToolResult.error`）
- 配列の中身が文字列なら `.array("tags", "タグ", JsonSchema.ofString())`。余分なキーを断るなら `.additionalProperties(false)`
- 効かない宣言は WARN（最初の一覧・呼び出しで）。テストで `assertEquals(Map.of(), new MyMcp().registry().schemaProblems())`
- 小数は既定で `Double`。金額なら `mcp.exact_decimals = true` にして `getBigDecimal` で読む
- 結果と `outputSchema` は `mcp.validate_output`（`off` / `warn` / `error`。既定はローカルだけ `warn`）。テストでは `error`

詳しくは <https://jimble.io/ja/server.md> / <https://jimble.io/ja/ratelimit.md> / <https://jimble.io/ja/mcp.md> / <https://jimble.io/ja/log.md>。
