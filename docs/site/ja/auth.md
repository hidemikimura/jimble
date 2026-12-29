---
title: ログインと認可
summary: before 1行と、ルート属性だけ。既定は「閉じている」
section: 基本
order: 9
---

# ログインと認可

**注釈はありません。**`before` を1行と、ルートに付ける属性だけです。

```java
public class App extends JimbleApp {

	{
		before(Auth::guard);                                    // これだけ

		path("/public", () -> {
			attribute(Auth.PUBLIC, true);                       // ブロックごと公開
			attribute(Auth.NO_SESSION, true);
			get("/guide", Guide::show);
		});

		get("/login",  Login::show).attribute(Auth.PUBLIC, true);
		post("/login", Login::submit).attribute(Auth.PUBLIC, true);

		get("/requests",  RequestController::list);             // 既定で要ログイン
		get("/approvals", ApprovalController::list).attribute(Auth.ROLE, "approver");
	}

}
```

`before(Auth::guard)` は**いちばん最初に**登録してください。
セッションを使うかどうかをここで決めるので、
**先に誰かが `session()` を触ると間に合いません。**

## 既定は「閉じている」

`Auth.PUBLIC` の既定は `false`（＝ログインが要る）です。

**ルートを足した人が何も書かなければ閉じています。**
逆にすると、書き忘れたルートが黙って開きます。
どちらも「書き忘れ」ですが、**倒れる先が違います。**

## ルート属性

| 属性 | 既定 | 何を決めるか |
| --- | --- | --- |
| `Auth.PUBLIC` | `false` | ログインが要らないか |
| `Auth.ROLE` | `""` | 要る役割。空なら問わない |
| `Auth.NO_SESSION` | `false` | セッションをまったく使わないか |
| `Auth.FULL_AUTH` | `false` | **いまパスワードを入れた人**だけが通れるか（下記） |
| `Auth.REALM` | `""` | ログインの種別。**同じブラウザで別々にログインさせる**とき（下記「ログインの種別でセッションを分ける」） |

ブロックに書けば、その中のルート全部に付きます（[ルーティング](./routing)）。
1本だけ違うなら、そのルートで上書きします。

> [!TRAP]
> **`PUBLIC` と `NO_SESSION` は別の判断です。**
> ログインの入口は**ログインが要らないが、セッションは要ります**——
> CSRF トークンも、ログイン後のセッションも、そこで持つからです。
>
> 一緒にすると**ログイン画面自身がセッションを持てず、誰もログインできなくなります**
> （302 は返るのに、次のリクエストで 401 になります。実際に踏みました）。
>
> `NO_SESSION` を付けてよいのは、**本当に公開のページだけ**です。

## ログインさせる

```java
Data staff = findStaff(loginId);

if (!Auth.checkPassword(password, staff.isEmpty() ? null : staff.getString("password_hash"))) {
	context.flash().put("message", "ログインIDかパスワードが違います");
	context.response().redirect("/login");
	return;
}

Auth.login(context, Principal.of(
	staff.getLong("id"), staff.getString("name"), staff.getString("role")));

context.response().redirect("/me");
```

`Auth.attemptLogin` が、**待たせる → 照合する → 成功なら数えたものを消す**までやります。
`Auth.login` は**セッション ID を振り直してから**入れて、**保存まで**します
（[セッションとセキュリティ](./session-security)）。

> [!TRAP]
> **`PasswordUtil.check` を直に呼ばないでください。**
> ハッシュが `null` のとき**即座に `false` を返す**ので、
> **利用者がいないほうが目に見えて速くなります**（パスワードのハッシュは遅いのが仕事です）。
> 応答時間で**どの ID が存在するかを外から数えられます。**
>
> `Auth.attemptLogin` は、相手がいなくても**1回まわしてから** `false` を返します。
> **メッセージも分けないでください**——分けたら時間を合わせた意味がありません。

## 何度も間違えられたとき

`Auth.attemptLogin` は**失敗した回数を数えていて、次の試行を待たせます。**
書くことはありません（上のコードのままです）。

```
失敗 1〜3 回目 … 待たせない（打ち間違い）
4 回目 … 1 秒
5 回目 … 2 秒
6 回目 … 4 秒     …… 上限（既定 300 秒）まで
```

まだ待ち時間が残っていれば **429 と `Retry-After`** を返します
（401 と同じく、画面へ飛ばすかどうかは `error()` が決めます）。
24 時間間が空けば数え直します。

**「N 回で M 分ロック」にはしていません。**
アカウント単位で止める仕組みは**そのまま嫌がらせの道具になる**からです——
わざと間違えるだけで、その人を締め出せます。
待ち時間を倍にしていく形なら、攻撃者から見た試行速度は実質ゼロになり、
**正規の利用者は数秒待つだけ**で済みます。

> [!TRAP]
> **数える単位は「入力されたログイン ID」です。**
> 見つかった利用者の DB 上の ID を渡すと、**居ない ID のときだけ数えられません。**
> 総当たりは居ない ID から始まりますし、
> **「待たされるかどうか」でどの ID が在るかが分かってしまいます。**

| | |
| --- | --- |
| 置き場 | `auth_attempt` テーブル。**DB が無ければ何もしません**（ログに1度だけ出ます） |
| 単位 | ログイン ID（**大小と前後の空白はそろえて** SHA-256 で保存します。平文では残りません） |
| 設定 | `auth.lockout.*`（[設定](./config)） |
| 掃除 | 自動です（失敗を数えたついでに、1時間に1度）。手で呼ぶなら `Lockout.cleanup()` |
| 解除 | `Lockout.clear(loginId)` |

**[流量制限](./ratelimit)の代わりにはなりません。**
流量制限は **IP ごと**なので、1つのアカウントに 1000 個の IP から1回ずつ来ると発火しません。
こちらは**アカウントごと**なので、誰から来ても数えます。**両方掛けてください。**

## いま誰か

```java
Principal me = Auth.principal(context);

me.id();                  // 0 なら未ログイン
me.name();
me.hasRole("approver");
```

**`null` は返りません。**ログインしていなければ `Principal.ANONYMOUS` です。

`Principal` が持つのは **id / 表示名 / 役割の3つだけ**です。
利用者のオブジェクトを丸ごとセッションに入れると、

- DB で名前を直しても**ログインし直すまで古いまま**
- 権限を剥奪しても**セッションが切れるまで効かない**
- Cookie セッションなら、**その全部がブラウザへ出ていく**

残りは要るときに DB から引いてください。引くのが重いなら[キャッシュ](./cache)の仕事です。

## ログアウト

```java
Auth.logout(context);
```

**セッションを丸ごと捨てます。**ログインの鍵だけ消すと、
買い物かごや下書きが**次の利用者に見えます**（共用の端末で効きます）。

`Auth.REALM` を付けたルートでは、**その種別のログインだけ**を終えます（下記）。

## 利用者を締め出す（ほかの端末からログアウトさせる）

```java
// パスワードを変えたあと：いまの端末だけ残して、ほかのログインを全部終わらせる
Auth.revokeOthers(context);

// 管理画面・バッチ・MQ から：その人のログインを全部終わらせる（WebContext は要りません）
Auth.revoke(staffId);
Auth.revoke("operator", staffId);   // 種別つき
```

**締め出された端末は、次のリクエストで `Auth.guard` が弾きます。**その種別のログインを消し、
ふつうのルートなら 401 です。**remember-me の記憶も一緒に消える**ので、Cookie で入り直すこともできません。

セッションを探して消すのではありません。**利用者ごとの番号（世代）を1つ上げ、それより古い番号でログインしたセッションを信じない**作りです。
そのため、中身が利用者のブラウザにある **Cookie セッションでも効きます。**

| | |
| --- | --- |
| 効くところ | `Auth.guard` を通るリクエスト。**`Auth.PUBLIC` のルートでも**、締め出された人をログイン中に見せません（`Auth.NO_SESSION` のルートはセッションを読まないので見ません） |
| 遅れ | 呼んだ台では即座に。**複数台では、ほかの台で効くまで最大 5 秒**（`auth.revocation.cache_ttl`。`0s` にすれば毎回 DB を引きます）。その間隔で見に行くのは「誰かが締め出されたか」の1行だけで、締め出しが無ければ利用者ごとには引き直しません（2.5.2 から。最長 1 分で引き直します） |
| 置き場 | `auth_revocation` テーブル（初めて要ったときに作ります）。**締め出したことのある人だけ**行ができます |
| 種別 | 種別つきの `revoke` は、**その種別のログインだけ**を終えます。同じセッションのほかの種別のログインは残ります |
| 上げたとき | 上げる前のセッションは、締め出さなければそのまま入れます（**上げた日に誰もログアウトされません**） |
| DB が無いとき | `revoke` は `IllegalStateException`。`guard` は比べません |
| 失敗 | 書けなければ `revoke` が、引けなければ `guard` が例外を投げます（**締め出した人を通さない**ため） |
| 設定 | `auth.revocation.*`（[設定](./config)） |

> [!TRAP]
> **これからのログインは止めません。**締め出したあとでも、パスワードを知っていれば入り直せます。
> 盗まれたアカウントを止めるなら、**先にパスワードを変えるかアカウントを止めてから** `revoke` を呼んでください。

> [!NOTE]
> **役割を変えたら `revoke` してください。**役割はログインのときにセッションへ写すので、
> そのままだと次にログインするまで古い役割のまま入れます。
>
> **張りっぱなしの WebSocket は切りません。**接続の一覧はアプリが持っているので、切るならそこから切ってください（[WebSocket](./websocket)）。
> 開いている SSE は、寿命の上限（既定 5 分）で必ず終わります。

## ログインの種別でセッションを分ける

運用者の画面と利用者の管理画面のように、**同じブラウザで両方にログインしたい**ときは、
ブロックに `Auth.REALM` を付けます。種別ごとにセッションの中の置き場所が分かれるので、
**片方にログインしても、もう片方のログインは消えません。**

```java
path("/ops", () -> {
	attribute(Auth.REALM, "operator");
	attribute(Auth.ROLE, "ops");
	post("/login", Ops::login).attribute(Auth.PUBLIC, true);
	post("/login/code", Ops::code).attribute(Auth.PUBLIC, true);
	post("/logout", Ops::logout);
	get("/me", Ops::me);
});

path("/admin", () -> {
	attribute(Auth.REALM, "member");
	attribute(Auth.ROLE, "member");
	// ...
});
```

コードは変わりません。`Auth.login` / `Auth.principal` / `Auth.guard` / `Auth.fullyAuthenticated` / `Auth.logout`、
二要素認証の途中の状態（`Mfa.pending` / `isPending` / `complete`）は、**いまのルートの種別で読み書きします。**

| | 種別を付けたルートでは |
| --- | --- |
| `Auth.login` | その種別の置き場所に入れる。セッション ID は振り直す（**ほかの種別のログインは持ち越す**） |
| `Auth.principal` / `guard` | その種別の置き場所だけを見る。別の種別にだけログインしていれば 401 |
| `Auth.logout` | **その種別だけ**を終える（remember-me・二要素認証の途中の状態も）。ほかの種別が残っていればセッション ID を振り直して保ち、残っていなければ丸ごと捨てる |
| `Auth.logoutAll` | すべての種別から出る（丸ごと捨てる） |

種別を決めたルートの外から扱うときは、`Auth.principal(context, "operator")` のように種別を渡します。

> [!TRAP]
> **ログインの入口・コードを入れる口・ログアウトも、同じ種別のブロックに置いてください。**
> 別のブロックに置くと、ログインした先と読みに行く先が食い違い、**入ったはずなのに 401** になります
> （閉じる側に倒れるので、漏れはしません）。

> [!TRAP]
> **remember-me を使うなら、`Remember` の種別も同じ名前にしてください。**
> `Auth.logout` は同じ名前の種別の記憶だけを消すので、名前が違うと記憶が残ります。
> そこで、**`Remember.issue` の種別がルートの種別と違えば `IllegalStateException` で止めます**（ログインのときに気づきます）。
> **`Remember.restore` は、種別が違えば何もしません。**アプリ全体に置いた `before(Remember.restore(...))`（種別なし）は
> 種別を付けたブロックには効かないので、そのブロックには同じ名前の `restore` を別に置いてください。
>
> **そのとき `before(Auth::guard)` もブロックの中に置いてください。**アプリ全体の `before` はブロックの `before` より先に走るので、
> アプリ全体に guard があると、**ブロックの `restore` が思い出す前に 401 になります**（覚えていても毎回ログインを求められます）。

```java
path("/ops", () -> {
	attribute(Auth.REALM, "operator");
	before(Remember.restore("operator", Ops::findStaff));    // guard より先に
	before(Auth::guard);
	// ...
});

path("", () -> {                                              // 種別なしの画面もブロックにまとめる
	before(Remember.restore(App::findMember));
	before(Auth::guard);
	// ...
});
```

> [!NOTE]
> **種別を付けなければ、これまでどおりです。**置き場所の鍵（`__auth_id` など）も、
> ログアウトで丸ごと捨てる動きも変わりません。上げる前のセッションも、そのまま読めます。
> 二要素認証と remember-me の種別（D-182 / D-183。ID の名前空間）とは別の設定ですが、
> ふつうは同じ名前にそろえます。

## 401 と 403 の返し方

`Auth.guard` は `HttpException` を投げるだけです。
**画面へ飛ばすか JSON を返すかは、アプリの `error()` が決めます。**

```java
error((context, cause, statusCode) -> {

	if (statusCode == 401 && !context.request().acceptJson()) {
		context.response().redirect("/login");
		return;
	}

	context.response().code(statusCode).json("error", (statusCode < 500 ? cause.getMessage() : "サーバーで問題が起きました"));

});
```

**役割が足りないときは 403 で、401 ではありません。**
ログインし直しても結果が変わらないことを、状態コードで言います。
401 を返すと、利用者は**入り直せば見られると思って何度も試します。**

## ログインしたままにする（remember-me）

```java
{
	before(Remember.restore(App::findPrincipal));   // 先に「思い出す」
	before(Auth::guard);                            // そのあと見張る

	post("/password", Password::change).attribute(Auth.FULL_AUTH, true);
}

// id から引き直す。役割をここで引くので、権限を剥奪すればすぐ効く
private static Principal findPrincipal (long id) {
	Data staff = findStaff(id);
	return staff.isEmpty() ? null
		: Principal.of(staff.getLong("id"), staff.getString("name"), staff.getString("role"));
}
```

ログインのときに、**印が付いていたときだけ**覚えます。

```java
Auth.login(context, principal);

if ("1".equals(request.getString("remember"))) {
	Remember.issue(context, principal);
}
```

> [!TRAP]
> **`before(Remember.restore(...))` は `before(Auth::guard)` より先に置いてください。**
> あとに置くと、**guard が「ログインしていない」と決めたあとで思い出す**ことになります。
>
> **いつも `issue` を呼ばないでください。**共用の端末で、**次の人が入れます。**

### Cookie を盗まれても、パスワードは変えられない

**これが remember-me を出せる理由です。**
思い出して戻ってきた人は「いまパスワードを入れた人」ではないので、
`attribute(Auth.FULL_AUTH, true)` を付けたルートでは **401** になります。

パスワードの変更・退会・決済・連絡先の変更に付けてください。
コードの中で見るなら `Auth.fullyAuthenticated(context)` ですが、
**ルート属性のほうが書き忘れが起きません。**

**パスワードを入れてからの時間で切るなら `auth.full_auth_max_age`**（既定 0s で切らない）。
`15m` にすると、ログインから 15 分を過ぎたセッションは、`Auth.FULL_AUTH` のルートで 401 になります（もう一度パスワードを入れさせてください）。
セッションを盗まれても、大事な操作ができる時間が限られます。

### 盗まれたら気づく

Cookie には **`selector:validator`** の2つが入っていて、
**validator は使うたびに作り直します。**
盗まれた Cookie と本物の Cookie は同時に生きられないので、
**回転前の値が使われたら、それが盗まれた合図**です。

合図を見つけたら、**その利用者の記憶を全部消します**（ログにも残ります）。
先に使ったのが本人か盗んだ側かは**区別できない**ので、
片方だけ消すと**本人だけが締め出されて盗んだ側が残る**ことがあります。

| | |
| --- | --- |
| 置き場 | `auth_remember` テーブル。**DB が無ければ何もしません** |
| Cookie | `selector:validator`。**validator は SHA-256 にして保存**します（selector は引くための鍵なのでそのまま） |
| 期限 | 最後に使ってから 30 日、**かつ**発行から 90 日（使い続けても、いつかは必ず切れます） |
| 猶予 | 回した直後の 60 秒は古いほうも通します（**並列のリクエストで勝手にログアウトさせない**ため） |
| ログアウト | `Auth.logout` が消します |
| パスワード変更 | **`Auth.revokeOthers(context)` を呼んでください**（下記。[利用者を締め出す](#利用者を締め出すほかの端末からログアウトさせる)） |
| 設定 | `auth.remember.*`（[設定](./config)） |

> [!TRAP]
> **パスワードを変えたら `Auth.revokeOthers(context)` を呼んでください。**
> 呼ばないと、**盗まれた Cookie とセッションはそのまま使えます**——変えた意味がありません。
> **`Remember.forgetAll(userId)` だけでは足りません。**消えるのは remember-me の記憶だけで、
> ほかの端末でいまログインしているセッションはそのまま入れます（`revokeOthers` は中で `forgetAll` も呼びます）。

### ログインの種別が複数あるとき

運用者の画面と利用者の管理画面のように、**別々の表から引く ID** があるなら、
**種別（realm）を渡してください。**渡さないと記憶は利用者 ID だけで持つので、
**運用者として覚えた Cookie が、利用者の画面で「同じ ID の利用者」として思い出されます**——
パスワードを入れずに、別の人として入れてしまいます。

```java
path("/ops", () -> {
	attribute(Auth.REALM, "operator");                // ログインの種別も同じにする
	before(Remember.restore("operator", Ops::findStaff));
	before(Auth::guard);
});

Remember.issue(context, principal, "operator");   // ログインのとき
Auth.revoke("operator", staffId);                 // 締め出すとき（記憶も消えます）
```

- **Cookie の名前が種別ごとに分かれます**（`remember_operator` のように、設定の名前 + `_` + 種別）。
  同じホストで両方にログインしていても、互いの Cookie を上書きしません
- **思い出すときは、記憶の種別も見ます。**Cookie の名前を取り違えても、別の種別の人としては入れません
- **思い出した人は、記憶の種別でログインします**（2.5.2 から）。種別の無いルートで `restore("operator", ...)` が走っても、
  種別なしの利用者としては入りません
- `forgetAll` と盗用の検知で消えるのは、**その種別のその人の記憶だけ**です
- **`Auth.logout` は、種別なしと、このアプリが使っている種別の記憶をすべて消します**
  （セッションごと捨てるので、どの種別のログインも終わります）
- **種別を渡さなければ、これまでどおりです。**Cookie の名前も変わらず、上げる前の記憶で上げたあとも入れます

## 「Google でログイン」（OpenID Connect）

```java
{
	before(Auth::guard);

	// どちらも「ログインは要らないが、セッションは要る」
	get("/auth/google", Oidc.start("google"))
		.attribute(Auth.PUBLIC, true);

	// 第3引数はコードを入れる画面。二要素認証を使うなら渡す
	get("/auth/google/callback", Oidc.callback("google", App::findOrCreate, "/login/code"))
		.attribute(Auth.PUBLIC, true);
}

// 名乗ってきた相手を、アプリの利用者に結び付ける。入れたくなければ null
private static Principal findOrCreate (OidcUser user) {

	Data staff = findByOidcKey(user.key());        // "google:1234567890"

	return staff.isEmpty() ? null
		: Principal.of(staff.getLong("id"), staff.getString("name"), staff.getString("role"));

}
```

設定は `auth.oidc.<名前>.*`（[設定](./config)）。**`client_secret` は環境変数から**入れてください。
`authorization_endpoint` などは書かなければ **discovery**（`issuer` + `/.well-known/openid-configuration`）で引きます。
**起動時には引きません**——引くと、プロバイダが落ちているあいだアプリが起動しなくなります。

> [!TRAP]
> **`Auth.NO_SESSION` を付けないでください。**`state` も `nonce` も PKCE の検証子も
> セッションに置くので、付けると**戻ってきたときに何も残っていません**。
>
> `Auth.PUBLIC` は要ります（まだログインしていない人が通る道なので）。
> **この2つが別の判断だという話は上のとおりです。**

### 認可コード + PKCE だけ

暗黙フローは持っていません。`start` が **state / nonce / PKCE の検証子**を作ってセッションに置き、
`callback` が突き合わせます。

| | 何を防ぐか |
| --- | --- |
| `state` | **ログイン CSRF。**攻撃者のコードを踏ませて、**被害者を攻撃者のアカウントでログインさせる**手 |
| `nonce` | **ID トークンの使い回し。**1度取れたトークンを何度でも持ち込む手 |
| **PKCE**（S256） | **認可コードの横取り。**検証子を知らないとトークンに換えられません |

`state` は**読んだ時点で捨てます**（1回だけにするのが役目なので）。

### ID トークンの検証

**外部のライブラリを入れていません。**JWKS が返す `n`/`e`（RSA）と `x`/`y`（EC）は
JDK の `KeyFactory` で公開鍵に戻せて、署名の検証も `java.security.Signature` がやります。

見ているのは次のとおりです。**どれも「見ていない」だけで通ってしまう**ところです。

| | |
| --- | --- |
| `alg` | **ヘッダを信じません。**表に載っている RS/ES だけを通します。`none` は「署名が空でも検証したことになる」、`HS256` は**公開鍵を共有鍵として渡すと誰でも署名できる** |
| `kid` | その鍵で検証します。JWKS 側が `alg` を名乗っていれば、それとも一致すること |
| `iss` | **1文字違わず一致。**前方一致にすると `https://accounts.google.com.evil.jp` が通ります |
| `aud` | 自分が入っていること。**複数あれば `azp` も**（別のクライアント宛てを持ち込ませない） |
| `exp` / `iat` / `nbf` | 時計のずれぶんだけ緩めます。**未来に発行されたことになっているものは通しません** |
| `nonce` | こちらが送ったものと一致すること |

**断る理由は返しません。**「nonce が合いません」と返すと、**どこまで通ったかを外から測れます**。
ログにだけ残して、返すのは 401 です。

> [!TRAP]
> **メールが同じでも、既存の利用者に自動で結び付けません。**
> 引くのは `provider + sub` の組（`user.key()`）だけです。
>
> メール一致で自動的に結び付けると、**メールを検証していないプロバイダが1つ混ざるだけで
> アカウント乗っ取りになります**。既存のアカウントに紐付けたいなら、
> **ログイン済みの状態で明示的に「連携する」**操作をさせてください。
>
> `user.emailVerified()` は見られますが、**それを信じるかどうかはアプリの判断**です。

### 二要素認証と一緒に使うとき

**コードを入れる画面のパスを、第3引数で渡してください。**

渡しておくと、二要素認証を有効にしている人が「Google でログイン」から来たときに、
パスワードで入るときと同じように `Mfa.pending` へ倒してその画面へ飛ばします。

> [!TRAP]
> **渡さないと、その人は入れません**（401 になります）。
> 0.6.0 では**黙ってログインさせていた**ので、
> **「Google でログイン」を選ぶだけで二要素が飛んでいました**。
> 素通りさせるくらいなら入れないほうがよい、という判断です（1.0）。

ログインの種別が複数あるなら（下の「ログインの種別が複数あるとき」）、**第4引数に種別**を渡します。

```java
get("/ops/auth/google/callback"
	, Oidc.callback("google", Ops::findStaff, "/ops/login/code", "operator"))
	.attribute(Auth.PUBLIC, true);
```

### やらないこと

| | |
| --- | --- |
| アクセストークンの保管 | しません。ここは「誰がログインしたか」までです。外部 API を叩くなら、返ってきたトークンをアプリが自分で持ってください（保管・暗号化・失効・スコープの追加同意まで面倒を見ることになります） |
| jimble が認可サーバーになる | ありません |
| ルートを自動で生やす | しません。`get("/auth/google", ...)` と自分で書きます（[原則](./principles)） |

## 二要素認証（TOTP）

パスワードが合ったあと、**まだログインさせずに**コードを待ちます。

```java
// パスワードが合ったあと
if (Mfa.isActive(staff.getLong("id"))) {
	Mfa.pending(context, principal);        // ログインさせない。セッションに預けるだけ
	context.response().redirect("/login/code");
	return;
}

Auth.login(context, principal);
```

```java
// POST /login/code
if (!Mfa.complete(context, request.getString("code"))) {
	context.flash().put("message", "コードが違います");
}

context.response().redirect(Mfa.isPending(context) ? "/login/code" : "/");
```

`complete` が true を返したときは、**中で `Auth.login` まで済んでいます。**

> [!TRAP]
> **コードを入れるまでは「ログインしていない」扱いです。**
> `Auth.principal(context)` は `Principal.ANONYMOUS` を返し、
> `/login/code` 以外のルートは通れません。
>
> つまり **`/login/code` には `Auth.PUBLIC` が要ります**（まだログインしていない人が通る道なので）。
> `Auth.NO_SESSION` は付けないでください——途中の人はセッションに預けてあります。

### 例外ではなく結果で受ける

`complete` は、試しすぎなら **429**、途中の人がいない・猶予を過ぎたなら **401** の `HttpException` を投げます。
例外にしたくなければ `Mfa.tryComplete` を使います（3.3.0 から）。

```java
MfaResult result = Mfa.tryComplete(context, request.getString("code"));

switch (result.status()) {
	case OK          -> context.response().redirect("/");              // 中で Auth.login まで済んでいる
	case WRONG       -> showError(context, "コードが違います");
	case LOCKED      -> showError(context, "%d 秒待ってからやり直してください".formatted(result.waitSeconds()));
	case NOT_PENDING -> context.response().redirect("/login");         // はじめからやり直し
}
```

ログインの途中でないところ（大事な操作の前の確かめ直しなど）で使う `Mfa.verify(userId, code)` にも、
同じ形の `Mfa.check(userId, code)` があります。返るのは `OK` / `WRONG` / `LOCKED` です。

- **違うのは伝え方だけです。**総当たりの数え（`verify` と `check` で1つ）も、同じコードを二度通さないことも、
  回復コードが一度だけなことも変わりません
- `LOCKED` のときは**コードを見ていません**。正しいコードでも、待ち時間が明けるまでは通りません
- 設定の間違い（`auth.mfa.enabled = false` など）と DB の失敗は、これまでどおり例外です

### 登録

```java
Mfa.Enrollment enrollment = Mfa.enroll(staffId, "member1@example.com");

// enrollment.uri() を QR にして見せる（otpauth://totp/...）
// enrollment.recoveryCodes() は「この一度だけ」見せる
```

**`enroll` だけでは有効になりません。**
認証アプリに入れてもらってから、出てきたコードで `Mfa.activate(staffId, code)` を呼びます。

```java
if (!Mfa.activate(staffId, request.getString("code"))) {
	context.flash().put("message", "コードが合いません。もう一度お試しください");
}
```

> [!TRAP]
> **2段階にしてあるのは、締め出さないためです。**
> `enroll` の時点で有効にすると、**QR の読み取りに失敗した人が二度と入れなくなります。**

### 登録し直すとき（端末を替えたなど）

**もう有効な人が `enroll` を呼んでも、いまの秘密鍵と回復コードはそのまま効きます**（2.2.4 から）。
新しい秘密鍵と回復コードは控えに置かれ、**新しいほうのコードで `activate` が通った時点で入れ替わります**。

| | いまの設定 | 新しい設定 |
| --- | --- | --- |
| `enroll` のあと | 使える | まだ使えない（`verify` も回復コードも通らない） |
| `activate` が通ったあと | 使えなくなる（回復コードも消える） | 使える |

途中でやめても、二要素認証は外れません。もう一度 `enroll` を呼ぶと、前の控えは捨てて新しく作り直します。

> 2.2.3 までは、`enroll` を呼んだ時点でいまの設定を消していました。途中でやめると外れたままになり、
> **セッションを盗んだ人が登録の画面を開くだけで、二要素認証を外せました。**
> 控えの列（`auth_mfa.staged_secret` など）は、上げたあと最初に使ったときに自動で足します。

### 秘密鍵は暗号化して持ちます

**`auth.mfa.secret_key` が設定されていなければ、`enroll` は例外を投げて断ります。**

TOTP の秘密鍵は、パスワードのハッシュとは違います。
ハッシュは漏れても解くのに手間がかかりますが、**秘密鍵は漏れたらその場でコードが作れます。**
平文で持つと、「2要素を入れてあるのに、DB が漏れたら全員突破される」ものになります。

> [!TRAP]
> **`cipher.key` を流用しないでください。**
> `cipher.*` を書くと、**`hash.password.encrypt` も書かないと起動しません**。
>
> **いま平文の BCrypt を保存しているアプリが、二要素認証のために `cipher.key` を
> 設定して `encrypt = true` と書くと、保存済みのパスワードが「暗号化済み」として読まれ、
> 全員入れなくなります。** 返るのは「IDかパスワードが違います」だけです。
> **鍵を分けてあるのはこのためです**——二要素には `auth.mfa.secret_key` を使ってください。

### 回復コード

認証アプリを入れた端末は失くします。回復コードはそのための逃げ道です。

| | |
| --- | --- |
| 出る場所 | `enroll` の戻り値だけ。**DB には `auth.mfa.secret_key` を鍵にした HMAC しか残りません**（2.2.3 までに出したものは SHA-256 のまま使えます） |
| 数 | 10 個（`auth.mfa.recovery_codes`） |
| 使い方 | コードの欄にそのまま入れます。`verify` が認証アプリ → 回復コードの順に見ます |
| 使ったら | **消えます。**1つは1回だけです |
| 残りの数 | `Mfa.remainingRecoveryCodes(userId)` |

**残りが 0 になっても知らせません。**画面に出すかどうかはアプリの判断です。

### 総当たりへの備え

| | |
| --- | --- |
| 待たせる | `Lockout` と同じ仕掛けです（鍵は `mfa:<利用者 ID>`）。**6桁は 100 万通りしかないので、抑えないと1日で当たります** |
| 待たせ方 | 3回までは待たせず、そのあと 1 → 2 → 4 … 秒。上限 300 秒。待っている間は **429**（`check` / `tryComplete` なら `LOCKED`） |
| 窓 | 前後1つ（`auth.mfa.window`）。**広げるほど当たりも増えます**——10 にすると当たりが 21 通りぶんになります |
| 使い回し | **一度通ったコードは、その窓が終わるまで通りません。**同じコードを覗き見て入れ直す手を止めます |
| 猶予 | パスワードが通ってからコードまで 300 秒（`auth.mfa.pending`）。過ぎたら**はじめからやり直し**です |

### やめるとき

```java
post("/mfa/disable", Mfa2::disable).attribute(Auth.FULL_AUTH, true);
```

> [!TRAP]
> **`Mfa.disable` を呼ぶ前に、本人であることを確かめてください。**
> ここが緩いと、**Cookie を盗んだ側が2要素を外せます**——入れた意味がなくなります。
> `attribute(Auth.FULL_AUTH, true)` を付けて、**いまパスワードを入れた人だけ**にしてください。

### 管理者がほかの人の設定を外すとき

`Mfa.disable` は、その時点の設定を無条件に消します。管理者が「外す」を確定してから消えるまでの間に
本人が設定し直すと、**新しい設定まで消えます**。確かめた設定だけを外すなら、目印を取っておいて渡します（3.3.0 から）。

```java
// 確かめる画面：目印を hidden などに入れておく
Optional<String> id = Mfa.enrollmentId(userId);   // 有効な設定が無ければ空

// 外す
if (!Mfa.disableIf(userId, request.getString("enrollment_id"))) {
	context.flash().put("message", "設定が変わっています。もう一度確かめてください");
}
```

- `false` のときは**何も消しません**（ロックアウトの記録も残します）。もう外れていた・目印が空のときも `false` です
- 目印は設定し直すたびに変わります。**登録し直しを始めた（`enroll`）だけでも変わります**——
  外すと控えも消えるので、始まっている登録し直しを黙って捨てないためです。ログインでは変わりません
- 目印から秘密鍵は割り出せません。比べるほかには使わないでください（形は決めていません）
- 照らし合わせと削除は1つのトランザクションです。設定と回復コードの片方だけが残ることはありません

### 一覧に「設定しているか」を出すとき

`Mfa.isActive` を1人ずつ呼ぶと、行の数だけ SQL が流れます。まとめて調べます（3.3.0 から）。

```java
Set<Long> active = Mfa.activeUserIds(userIds);   // 有効な人の ID だけ

boolean on = active.contains(row.getLong("id"));  // Long で比べる（Integer を渡すと必ず false）
```

- 答えは `isActive` と同じです（登録の途中の人は入りません。`auth.mfa.enabled = false` なら空）
- SQL は1本です（1000 人を超えたら 1000 人ごとに1本）。空の一覧なら流しません。秘密鍵と回復コードは読みません
- `null` の要素は飛ばし、重複は1人にまとめます。一覧そのものが `null` なら例外です

### ログインの種別が複数あるとき

運用者の画面と利用者の管理画面のように、**別々の表から引く ID** があるなら、
**種別（realm）を渡してください。**渡さないと、`staff.id = 1` と `member.id = 1` が
**同じ「利用者 1」として扱われます**——片方が登録すると**もう片方の秘密鍵を上書きし**、
片方のコードでもう片方のログインが通ります。

```java
// 運用者のログイン
if (Mfa.isActive("operator", staff.id())) {
	Mfa.pending(context, principal, "operator");   // 種別はセッションに預かる
	context.response().redirect("/ops/login/code");
	return;
}

// POST /ops/login/code — complete() は pending で預けた種別で確かめる
Mfa.complete(context, code);

// 登録・有効化・やめる・回復コードの数
Mfa.enroll("operator", staff.id(), staff.email());
Mfa.activate("operator", staff.id(), code);
Mfa.disable("operator", staff.id());
Mfa.remainingRecoveryCodes("operator", staff.id());

// まとめて調べる・結果で受ける・目印が同じときだけ外す
Mfa.activeUserIds("operator", staffIds);
Mfa.check("operator", staff.id(), code);
Mfa.disableIf("operator", staff.id(), enrollmentId);   // Mfa.enrollmentId("operator", staff.id()) で取ったもの
```

- **`complete()` に種別を渡す口はありません。**`pending` で預けた種別で確かめます——
  コードを受け取る側が種別を選べると、**別の種別の秘密鍵で確かめさせる道**ができるからです
- 種別に使えるのは**英数字・`_`・`-` の 64 文字まで**です。空文字は「種別なし」です
- **種別を渡さない呼び方は、これまでどおり動きます。**種別を入れる前に登録した人は「種別なし」になり、
  同じコードで入れます（表に列を足すのは、最初に使ったときに枠組みがやります）
- 総当たりの数え（`Lockout`）も種別ごとです

### 仕様と、やらないこと

| | |
| --- | --- |
| 方式 | TOTP（RFC 6238 / RFC 4226）。HMAC-SHA1、6桁、30 秒。**認証アプリが揃って読めるのがこれだけ**だからです |
| 置き場 | `auth_mfa` と `auth_mfa_recovery`。**DB が要ります**（無ければ `enroll` は例外） |
| QR 画像 | 作りません。`enrollment.uri()` を渡すので、画面側で描いてください（依存を増やさないため） |
| SMS / メール | ありません。SMS は SIM の乗っ取りで抜かれます |
| WebAuthn / パスキー | 2つ目の要素としては使いません。**パスキーだけでログインする形があります**（2.4.0。下の「パスキー」）。パスキーで入った人にはコードを聞きません |
| 「信頼した端末」 | ありません。remember-me が近いことをしますが、**別のものです**（あちらはパスワードの代わり） |


動いているものは `examples/approval-auth` にあります（ログイン → コード → 登録 → 解除まで）。

## API のトークン（Authorization: Bearer）

**連携やスクリプトのために、利用者が API のトークンを発行できます**（2.4.0 から）。
DB に持つ不透明なトークンです（JWT ではありません。すぐ失効でき、鍵の管理が要りません）。

```java
before(ApiToken.authenticate(App::findPrincipal));   // Remember.restore・Csrf::verify・Auth::guard より先に
before(Auth::guard);

path("/api", () -> {
	attribute(ApiToken.ACCEPT, true);                 // トークンを受けるのは、宣言したルートだけ
	get("/requests", Api::list).attribute(ApiToken.SCOPE, "requests:read");
	post("/requests", Api::create).attribute(ApiToken.SCOPE, "requests:write");
});
```

```bash
curl -H "Authorization: Bearer jbt_..." https://example.com/api/requests
```

### 発行・一覧・削除

```java
// パスワードを入れて入った人の画面から（FULL_AUTH のルート）
ApiToken.Issued issued = ApiToken.issue(me.id(), "経費の連携", Set.of("requests:read"), Duration.ofDays(90));
// issued.token() を「この一度だけ」見せる。DB にはハッシュしか残らない

List<Data> tokens = ApiToken.list("", me.id());     // id・name・scopes・created_at・expires_at・last_used_at（トークンそのものは無い）
ApiToken.revoke("", me.id(), id);                   // すぐ使えなくなる。ほかの人のものは消さない
```

| | |
| --- | --- |
| 形 | `jbt_` ＋ 256 ビットの乱数。頭が決まっているので、漏れたトークンを見つける道具（GitHub の secret scanning など）が拾えます |
| 期限 | 発行のときに決めます（`Duration.ZERO` で無期限。勧めません） |
| スコープ | 英小文字・数字・`: . _ -`。ルートの `ApiToken.SCOPE` がトークンに無ければ **403** |
| 置き場 | `auth_api_token` テーブル（SHA-256 だけ）。**DB が要ります** |

### トークンで入った人

| | |
| --- | --- |
| ログイン | **そのリクエストのあいだだけ**ログインしています。セッションの Cookie は出しません |
| 役割 | `Auth.ROLE` はふつうに効きます（`lookup` が返した、いまの役割） |
| `Auth.FULL_AUTH` | **入れません**（401）。パスワードの変更や退会は、トークンではさせません |
| スコープ | `ApiToken.scopes(context)` で読めます。**セッションで入った人には、スコープは関係ありません** |
| CSRF | `Csrf.verify` は見ません（ブラウザは Authorization を勝手に付けないので、別のサイトからは送れません） |

### 管理画面と顧客で分ける

トークンは**ログインの種別（`Auth.REALM`）ごと**に持ちます。管理画面のトークンで顧客の API には入れず、逆もできません。
**管理者と顧客で利用者の表が別なら、種別も受け取る `lookup` を渡します**（2.5.10 から）。
ID だけを受け取る形では、ID 1 のトークンが来たときに、管理者と顧客のどちらの ID 1 かを引き分けられません。

```java
before(ApiToken.authenticate((realm, id) -> realm.equals("operator") ? App.findStaff(id) : App.findMember(id)));

path("/admin", () -> {
	attribute(Auth.REALM, "operator");
	attribute(ApiToken.ACCEPT, true);
	...
});

path("/shop", () -> {
	attribute(Auth.REALM, "member");
	attribute(ApiToken.ACCEPT, true);
	...
});
```

発行・一覧・削除にも種別を渡します（`ApiToken.issue("operator", staff.id(), ...)`・`ApiToken.list("member", customer.id())`）。
パスキーも同じく種別ごとに持ちます（下の「パスキー」）。

### テナントで分ける（SaaS）

クライアントごとにドメインが違う SaaS では、**トークンの利用者のテナントと、リクエストのテナント（Host）を `lookup` の中で照合します**（2.5.11 から）。
リクエスト・種別・ID を受け取る `lookup` を渡し、テナントが違えば `null` を返します。

```java
before(ApiToken.authenticate((c, realm, id) -> {
	// クライアントの表から引く（下の「クライアントごとにドメインが違うとき（SaaS）」と同じ）
	Tenant tenant = Tenants.byHost(c.request().host()).orElse(null);
	Principal member = App.findMember(id);
	// ほかのテナントの利用者なら null（止めた人と同じ 401。テナントが違うことは応答で分からない）
	return tenant != null && member != null && App.tenantOf(id) == tenant.id() ? member : null;
}));
```

照合しないと、テナント A の利用者のトークンをテナント B のホストに送ったときに、`lookup` がテナント A の利用者を返して**通ってしまいます**。

| `lookup` の中で | |
| --- | --- |
| 使ってよい | `c.request()`（`host()`・ヘッダー・パス）、`c.route()`（ルートの属性） |
| 使えない | `c.session()`（例外になり 500。トークンのリクエストにセッションの Cookie を出さないため）、`c.response()`（断るときは `null` を返す）、`Auth.principal(c)`（まだログインしていない） |

`lookup` が例外を投げると 500 です（中身は返しません）。断るときは例外ではなく `null` を返します。

> [!NOTE]
> **セッションで入る人の照合は、これとは別に要ります。**セッションの Cookie も、ほかのテナントのホストへ送れるからです。
> `Auth::guard` のあとに、ログイン中の利用者のテナントと Host のテナントを比べる before を置いてください。
> パスキーは、ログインのハンドラの中で `Passkey.login(c, rp(c), credential, id -> ...)` を呼ぶので、その `lookup` で `c` を使って照合できます。

### 断るとき

| | 状態コード |
| --- | --- |
| `ApiToken.ACCEPT` の無いルートに Bearer が来た | 401 |
| トークンが違う・期限切れ・消した | 401（`WWW-Authenticate: Bearer error="invalid_token"`） |
| **`Auth.revoke` / `Auth.revokeOthers` のあと**（それより前に発行したもの） | 401。セッションと同じ世代で見るので、締め出した・パスワードを変えた瞬間に止まります |
| `lookup` が null を返した（利用者を止めた・消した） | 401 |
| スコープが足りない | 403（`error="insufficient_scope"`） |

> [!TRAP]
> **`ApiToken.authenticate` は before のいちばん先に置きます。**先にセッションを読まれると、
> トークンのリクエストにセッションの Cookie を出すことになるので、例外にして知らせます。
> 置き忘れて Bearer が来たときは、Auth.guard が1度だけ WARN を出します。
>
> **発行は `Auth.FULL_AUTH` のルートから。**セッションを盗んだ人にトークンを作らせないためです。

## パスキー（パスワードなしのログイン）

**パスキーだけでログインできます**（2.4.0 から）。ログイン ID も入れません——ブラウザが、このサイトのパスキーの候補を出します。
パスキーは端末の本人確認（指紋・顔・PIN）込みなので、通った人は `Auth.login` でログインさせます。
**二要素認証のコードは聞きません**（パスキーそのものが「持っている端末」と「本人確認」の2つを満たします）。`Auth.FULL_AUTH` のルートにも入れます。

```java
// 登録（ログインしている人。パスワードを入れ直した人だけ）
post("/passkey/register/options", c -> c.response().json(Passkey.registrationOptions(c, loginIdOf(c))))
	.attribute(Auth.FULL_AUTH, true);
post("/passkey/register", c -> {
	Passkey.register(c, c.request().bodyJson(), "ノート PC");   // 第3引数は利用者が見分ける名前
	c.response().json("ok", true);
}).attribute(Auth.FULL_AUTH, true);

// ログイン（誰でも。NO_SESSION は付けない）
post("/passkey/login/options", c -> c.response().json(Passkey.loginOptions(c))).attribute(Auth.PUBLIC, true);
post("/passkey/login", c -> {
	if (!Passkey.login(c, c.request().bodyJson(), App::findPrincipal)) {   // 利用者 ID → Principal（入れないなら null）
		throw new HttpException(401, "パスキーでログインできませんでした");
	}
	c.response().json("ok", true);
}).attribute(Auth.PUBLIC, true);

// ブラウザ側の JS
get("/passkey.js", Passkey.script()).attribute(Auth.PUBLIC, true);
```

ブラウザ側は、同梱の JS を読んで呼ぶだけです。

```html
<script src="/passkey.js"></script>
<script>
	// 登録
	await JimblePasskey.register("/passkey/register/options", "/passkey/register", { csrfToken });

	// ログイン（ボタンを押したとき）
	await JimblePasskey.login("/passkey/login/options", "/passkey/login", { csrfToken });
	location.href = "/";

	// 入力欄の候補にパスキーを出す（<input autocomplete="username webauthn"> を置いておく）
	JimblePasskey.login("/passkey/login/options", "/passkey/login", { csrfToken, conditional: true })
		.then(result => { if (result) location.href = "/"; });
</script>
```

失敗すると `Error` を投げます（`error.status` にサーバーの状態コード。利用者が取り消すと `error.name === "NotAllowedError"`）。
確かめるときに一緒に送りたいもの（ラベルなど）は `extra: { label: "ノート PC" }`、入力欄の候補を待っているのをボタンで止めるなら `signal`（`AbortController`）を渡します。
動く例は examples/approval-auth の `login.jte` と `passkeys.jte` です。
`csrf.bind_session = true` でログインのあとにトークンが変わっても、JS が `X-CSRF-Token` を読んで差し替えます（`onCsrfToken` で受け取れます）。

### 設定

```conf
auth {
	passkey {
		rp_id   = "example.com"             # パスキーを結びつけるドメイン（必須）
		rp_name = "承認ワークフロー"         # 登録のときにブラウザが出す名前（空なら rp_id）
		origins = ["https://example.com"]   # 受け付けるオリジン（空なら https:// + rp_id）
		timeout = 5m                         # 始めてから終えるまで
	}
}
```

> [!TRAP]
> **`rp_id` をあとから変えると、登録したパスキーが全部使えなくなります。**パスキーはドメインに結びついているためです。
> サブドメインで動かすなら、親のドメイン（`example.com`）を書いておくと、`app.example.com` からも `admin.example.com` からも使えます。
>
> 手元で試すなら `rp_id = "localhost"`、`origins = ["http://localhost:9000"]`（ブラウザは localhost だけ http を許します）。

### クライアントごとにドメインが違うとき（SaaS）

**`rp_id` を設定ではなく、ルートの中で渡せます。**`PasskeyRp` を作って、4つのメソッドに同じものを渡します。

```java
PasskeyRp rp(WebContext c) {
	// クライアントの表から引く。Host ヘッダをそのまま rp_id にしない（知らないドメインは 404）
	Tenant tenant = Tenants.byHost(c.request().host()).orElseThrow(() -> new HttpException(404, "見つかりません"));
	return PasskeyRp.of(tenant.domain(), tenant.name());          // オリジンは https://<domain>
}

post("/passkey/login/options", c -> c.response().json(Passkey.loginOptions(c, rp(c)))).attribute(Auth.PUBLIC, true);
post("/passkey/login", c -> {
	if (!Passkey.login(c, rp(c), c.request().bodyJson(), App::findPrincipal)) {
		throw new HttpException(401, "パスキーでログインできませんでした");
	}
	c.response().json("ok", true);
}).attribute(Auth.PUBLIC, true);
// 登録も Passkey.registrationOptions(c, rp(c), 名前) / Passkey.register(c, rp(c), credential, ラベル)
```

| | |
| --- | --- |
| 分け方 | パスキーは rp_id ごとに持ちます。**クライアント A で登録したパスキーは、クライアント B では使えません**（jimble が表の rp_id で断ります。認証器も rp_id ごとに鍵を分けます） |
| つなぎ間違い | options を出したときの rp_id をセッションに置き、確かめるときに違えば断ります（手続きのやり直し） |
| 形の確かめ | `PasskeyRp` は、rp_id がドメインの形か、オリジンのホストが rp_id かそのサブドメインか（http は localhost だけ）を作ったときに確かめます。別のクライアントのドメインを並べると例外です |
| 一覧 | `Passkey.list(realm, rp, id)` でそのクライアントのものだけ。`Passkey.list(id)` はどのクライアントのものも返します（`rp_id` が付きます） |

> クライアントが独自ドメイン（`login.client-a.co.jp`）と共通のサブドメイン（`client-a.saas.example`）の両方を持つなら、
> パスキーはどちらか1つの rp_id に結びつきます。ログインの画面をどちらのドメインで出すかを先に決めてください。

### 何を確かめるか

| | |
| --- | --- |
| チャレンジ | セッションに置き、**1度しか使えません**。`timeout` を過ぎたものは断ります。登録のチャレンジは、出したときにログインしていた人にしか使えません |
| オリジン | `origins` に無いものは断ります。**並べたものと完全に一致するものだけを通し、サブドメインは許しません**（rp_id が `example.com` でも、`origins` に無い `shop.example.com` からの呼び出しは断ります）。別のサイトの iframe の中からの呼び出し（`crossOrigin`）も断ります |
| 本人確認 | **端末の本人確認（UV）を必ず求めます。**押しただけ（UP）のセキュリティキーは通りません |
| 署名 | 登録した公開鍵で確かめます（ES256 / EdDSA / RS256。どれも JDK だけで確かめます） |
| 利用者 | ブラウザが返す利用者のハンドルが、登録したものと一致すること |
| 複製 | 署名の回数が戻っていたら断ります（同期するパスキーはいつも 0 なので、そのときは見ません） |

**認証器の証明書（attestation）は確かめません**（`attestation: "none"`）。パスキーのほとんどは証明書を出さず、
「どのメーカーの認証器か」で断る必要は、ふつうのアプリにはありません。

### 一覧と削除

```java
List<Data> passkeys = Passkey.list(me.id());          // id・rp_id・label・created_at・last_used_at・backed_up
Passkey.delete(me.id(), id);                           // FULL_AUTH のルートから。ほかの人のものは消さない
Passkey.deleteAll("", me.id());                        // 退会など
```

| | |
| --- | --- |
| 置き場 | `auth_passkey` テーブル。**DB とセッションが要ります**。使ったチャレンジは `auth_passkey_challenge` に残し、同じものは2度通しません（2.5.2 から。cookie のセッションで、取られた要求を送り直させないため）。索引は `(realm, rp_id, user_id)` と `(realm, user_id)` で、サイトを渡さない一覧と `deleteAll` も、その人の行だけを引きます（2.7.16 から。前の版の表には、次に使ったときに足します） |
| 種別 | ルートの `Auth.REALM` で分けます（登録もログインも、そのルートの種別。一覧と削除は種別を渡す形もあります） |
| 端末を失くした | 本人に別の手段（パスワードなど）でログインしてもらい、`Passkey.delete` で消します。`Auth.revoke` はいまのセッションを止めるだけで、パスキーは残ります |

> [!TRAP]
> **登録は `Auth.FULL_AUTH` を付けたルートから。**セッションを盗んだ人が自分のパスキーを足すと、
> パスワードを変えられても、そのパスキーで入り続けられます。
>
> **パスキーのログインの口には、流量制限を掛けてください**（`RateLimit`）。総当たりは効きませんが、チャレンジを出すたびにセッションを作ります。

### Auth を使わないアプリから使う

**ログインを自分のセッションで持ち、jimble の `Auth` を使わないアプリ**は、種別と利用者 ID を渡す口を使います（2.7.15 から）。
`Auth.principal` も `Auth.login` もルートの `Auth.REALM` も見ません。

```java
// 登録（本人であることは、アプリが確かめてから呼ぶ。パスワードの入れ直しなど）
post("/admin/passkey/register/options", c -> {
	long me = myLoggedInUserId(c);    // アプリのログイン
	c.response().json(Passkey.registrationOptions(c, rp(c), "admin", me, myLoginId(c)));
});
post("/admin/passkey/register", c -> {
	Passkey.register(c, rp(c), "admin", myLoggedInUserId(c), c.request().bodyJson(), "ノート PC");
	c.response().json("ok", true);
});

// ログイン（確かめるだけ。ログインはアプリがさせる）
post("/admin/passkey/login/options", c -> c.response().json(Passkey.loginOptions(c, rp(c), "admin")));
post("/admin/passkey/login", c -> {
	OptionalLong id = Passkey.authenticate(c, rp(c), "admin", c.request().bodyJson());
	Admin admin = id.isPresent() ? admins.findActive(id.getAsLong()).orElse(null) : null;   // 止めた・消した・テナント違いはアプリが断る
	if (admin == null) {
		throw new HttpException(401, "パスキーでログインできませんでした");
	}
	c.session().regenerateId();       // ID の振り直しもアプリがする
	myLogin(c, admin);
	c.response().json("ok", true);
});
```

| | |
| --- | --- |
| `registrationOptions(c, rp, realm, userId, userName)` | チャレンジをセッションに置き、種別・利用者 ID・サイトに結びつけます。その人がこのサイトで登録済みのパスキーは `excludeCredentials` に入ります。**ログインしているか・本人かは確かめません**（呼ぶ側の責任） |
| `register(c, rp, realm, userId, credential, label)` | options で渡した種別・利用者 ID・サイトと違えば 400 で断ります（ほかの人の登録の手続きを使わせない）。確かめられなければ 400、登録済みなら 409 です |
| `loginOptions(c, rp, realm)` | ルートの属性ではなく、渡した種別のチャレンジを出します |
| `authenticate(c, rp, realm, credential)` | 「何を確かめるか」の表のすべてを確かめ、通れば `last_used_at` と署名の回数を進めて**利用者 ID を返します**。**通らなければ空**（例外にしません）で、理由はログ（warn）にだけ出します。`Auth.login` もセッション ID の振り直しもしません |
| 種別 | `Auth.checkRealm` と同じ決まり（英数字・`_`・`-` の 64 文字まで。種別なしは空文字）。違えば `IllegalArgumentException` です。利用者 ID は 1 以上 |
| セッション | **チャレンジを置く・消すときに、中で `session().save()` します**。アプリが要求の終わりに保存し直してもかまいません。セッション（`session.store`）は要ります |
| 表 | `Auth` の口と同じ `auth_passkey` と `auth_passkey_challenge` です。**既定のデータソース（`DBUtil.getMainDB()`）に、初めて使ったときに作ります。**`db.<名前>.framework_tables` はデータソースごとに作る表（`db_lock` など）だけを絞るもので、パスキーの表には効きません。ほかのデータソースに作ることはできません |

`Auth` の口で登録したパスキーと同じ表に並び、種別で分かれます。一覧と削除は、種別を渡す `Passkey.list(realm, rp, userId)`・`Passkey.delete(realm, userId, id)`・`Passkey.deleteAll(realm, userId)` を使います。

> [!TRAP]
> **`authenticate` が ID を返しても、その人を入れてよいとは限りません。**止めた利用者・消した利用者・ほかのテナントの利用者かは、返った ID でアプリが引き直して確かめてください。
> **ログインさせるときは、セッション ID を振り直してください**（`session().regenerateId()`）。振り直さないと、ログインの前に渡したセッション ID を知っている人が、そのまま入れます。

## Basic 認証

運用向けの口には Basic 認証が使えます（[リクエストとレスポンス](./request-response)）。

```java
path("/ops", () -> {
	before(BasicAuth.of("ops", System.getenv("OPS_PASSWORD")));
	attribute(Auth.PUBLIC, true);      // セッションのログインとは別の仕組み
	get("/whoami", Ops::whoami);
});
```

## やらないこと

| | |
| --- | --- |
| 注釈（`@PreAuthorize` のようなもの） | [原則](./principles)のとおり使いません。ルート属性で宣言します |
| 「あと何日で切れるか」を利用者に見せる口 | ありません。行を自分で引いてください |
| JWT | **出しません。**失効できず鍵の管理が増えます。API の認証には、DB に持つ不透明なトークン（上の「API のトークン」）を使ってください |
| SAML | まだありません |
| 権限（permission）の対応表 | 役割の文字列だけです |

動いているものは `examples/approval-auth` にあります。
