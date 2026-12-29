---
title: レートリミット
summary: ルートに宣言する。トークンバケット、メモリ / Redis / DB
section: 基本
order: 9
---

# レートリミット

**ルートに宣言します。**書いたところにだけかかります。

```java
// 1本だけ
post("/api/login", handler)
	.attribute(RateLimit.KEY, RateLimit.perIp(5, Duration.ofMinutes(1)));

// このブロック全部
path("/api", () -> {
	rateLimit(RateLimit.perIp(60, Duration.ofMinutes(1)));

	get("/items", handler);
	get("/items/{id}", handler);
});
```

`before` と同じで**書いたブロックに付きます**（パスのノードではありません）。
内側に別のものを書けば内側が勝ち、ルートが属性で持っていればそれが勝ちます。

## 数え方

**トークンバケット**です。`duration` かけて `limit` 個まで戻ります。
**短いバーストは通り、続けて叩くと止まります。**

> [!NOTE]
> 固定の窓（「1分あたり N 回」）にしなかったのは、
> 窓の境目で**一瞬 2N 回通ってしまう**ためです。

## 数える単位

```java
RateLimit.perIp(60, Duration.ofMinutes(1));                       // 送信元ごと
RateLimit.of(context -> context.session().id(), 10, Duration.ofMinutes(1));   // ログインごと
```

> [!TRAP]
> **`perIp` は `server.trust_proxy` を見ます。**プロキシの後ろに置いているのに
> `false` のままだと、**全員がロードバランサの IP として1つに数えられます**
> （[サーバー設定](./server)）。

**宣言が違えば、同じ人でも別に数えます**（2.5.2 から）。上の例なら、`/api` を叩いてもログインの 5 回は戻りません。
回数と時間がまったく同じ宣言どうしは、同じ枠を分け合います。

社内からのアクセスなど、数えたくないものは外せます。

```java
RateLimit.perIp(60, Duration.ofMinutes(1))
	.exclude(context -> context.request().proxyAddress().startsWith("10."));
```

## 止めたときに返るもの

| | |
| --- | --- |
| ステータス | **429** |
| `Retry-After` | 待つ秒数（切り上げ。最低 1） |
| `X-RateLimit-Limit` / `X-RateLimit-Remaining` | 上限と残り |

**`before` より前で止めます。**認証や DB を触らせないためです。

## 返すものを自分で決める

**`RateLimits.tryConsume` は数えるだけで、応答には触りません**（3.3.0 から）。ヘッダも 429 も付かないので、
自前の画面を出す・一部だけ省く・204 で黙って捨てる、を呼ぶ側で決められます。
残りの回数を利用者に見せたくないときにも使えます。

超えたら画面を出す：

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

重い一部分だけを省き、残りは 200 で返す：

```java
static final RateLimit RECOMMEND = RateLimit.of(
	context -> "recommend:" + context.request().proxyAddress(), 10, Duration.ofMinutes(1));

get("/api/items/{id}", context -> {

	context.response().json("item", findItem(context));

	if (RateLimits.tryConsume(context, RECOMMEND).allowed()) {
		context.response().json("recommends", findRecommends(context));   // 重い
	}

});
```

| `RateLimitResult` | |
| --- | --- |
| `allowed()` | 通してよいか |
| `remaining()` | あと何回通せるか（数えなかったときは上限） |
| `retryAfterSeconds()` | 待つ秒数。`Retry-After` にそのまま書けます（切り上げ。止めたなら最低 1、通したなら 0） |
| `counted()` | 数えたか |

**数えなかったときは許可を返します**（`counted()` が `false`）。設定でオフ・`exclude` に当たった・鍵が空・置き場が使えない（ログに出ます）のどれかです。

> [!TRAP]
> **同じ宣言をルートに載せたまま `tryConsume` を呼ぶと、1つのリクエストで2回数えます。**どちらか片方にしてください。
> また、数える単位・回数・時間が同じなら、**別のつもりの宣言とも枠を分け合います**。上の例のように、単位の頭に用途（`search:`）を付けて分けます。
>
> 頭に用途を付けた鍵は空になりません。**ID が無いときに `"mail:null"` を渡すと、ID の無い人どうしが1つの枠を分け合います。**数えたくないなら、鍵に `null` か空文字を渡してください。

`WebContext` の無いところ（MQ・バッチ）では、鍵を直に渡します。

```java
RateLimitResult result = RateLimits.tryConsume("mail:" + userId, 10, Duration.ofHours(1));
```

バッチや MQ を Web と別のプロセスで動かしているなら、置き場は `redis` か `db` にします（`memory` はプロセスごとに数えます）。
`RateLimits` は `jimble-web` にあります。`jimble-batch` と `jimble-mq` は `jimble-web` を連れてこないので、別のプロジェクトなら依存に足してください。

> [!NOTE]
> 置き場が `db` のときは、呼ぶ側とは**別の接続**で数えて、その場で確定します。呼ぶ側のトランザクションが巻き戻っても、数えた1回は戻りません。
> トランザクションの中で呼ぶと、その間は接続を2本使うので、始める前に呼んでください。

## 置き場

```conf
rate_limit {
	store   = "memory"   # memory | redis | db
	enabled = true
}
```

| | 台をまたぐか | 向き |
| --- | --- | --- |
| `memory`（既定） | **またがない** | 1台のとき |
| `redis` | またぐ | 複数台に並べるとき |
| `db` | またぐ | Redis が無くて、**回数が少ない**とき |

> [!WARN]
> **`memory` のまま複数台に並べると、全体では台数ぶん通ります。**
> 3台なら 3 倍です。並べるなら `redis` にしてください。

> [!NOTE]
> `redis` は Lua で数えます。「残り」と「最後に足した時刻」を
> **一緒に読み書きしないと数え落ちる**ためです。
> `db` は `SELECT ... FOR UPDATE` なので、**高い頻度には向きません**
> （ログインの試行回数のような用途向け）。テーブルは初めて使うときに作ります。

> [!TRAP]
> **数えられなかったときは通します。**Redis が落ちているだけで
> サイト全体が 429 になるほうが困るからです。
> ただし**黙っては通しません**（`流量制限を数えられませんでした（通します）` がログに出ます）。
