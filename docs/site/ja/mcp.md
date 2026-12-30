---
title: MCP
summary: Model Context Protocol のサーバーを立てる（2026-07-28 / Streamable HTTP と stdio）
section: プロトコル
order: 3
---

# MCP

アプリの機能を、AI から呼べる形で公開します。
jimble が実装しているのは **2026-07-28** 版で、
トランスポートは **Streamable HTTP** と **stdio** の2つです。

## 公開するものを並べる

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

**上から読めば、このサーバーが何を公開しているかが全部分かります。**
注釈もクラスパスの走査もありません。Java の MCP 実装はたいてい注釈で宣言して
起動時に走査しますが、それだと「どのクラスが拾われているか」が実行するまで分かりません。

## ツールを書く

```java snippet=mcp-tool
```

`description()` は**モデルが読みます**。人間向けのコメントではありません。
いつ使うか、そして**何ができないか**を書いてください。
「過去や予報は返せない」の一文が、無駄な呼び出しを減らします。

入力の形は JSON Schema で宣言します。

```java snippet=mcp-input-schema
```

## 引数はツールの前に確かめる

**宣言に合わない引数では、ツールは動きません**（3.6.0 から。3.5 までは `required` の有無だけを見ていました）。
違反は位置と直し方を付けて、まとめて（20 件まで）`isError` で返ります。**引数の値は載せません**（型名と長さまで）。

```text
引数が正しくないので、ツールは実行していません。次を直して呼び直してください:
- page: integer が要りますが string（1 文字） です。引用符を付けずに数で渡してください
- items[2].count: 1 以上にしてください
- kind: 決まった値のどれかにしてください: new, used
```

| 宣言 | 確かめること |
| --- | --- |
| `string` / `integer` / `number` / `bool` / `array` / `object` | 型。**読み替えない**（`"1"` は integer ではない）。`1.0` は integer |
| `required()` | キーがあること |
| `nullable()` | 付けたものだけ `null` を通す。付けなければ `null` は違反（省くのはよい） |
| `min` / `max` | 数の範囲（境目を含む）。**文字列の長さには効かない** |
| `options(...)` | 文字列の値の一致 |
| `additionalProperties(false)` | 宣言に無いキーを断る。書かなければ通す（`JsonSchema.empty()` は断る）。入れ子の中には及ばない |

配列の中身が文字列や数なら `JsonSchema.ofString()` / `ofInteger()` / `ofNumber()` / `ofBool()` を渡します。

```java
JsonSchema.object()
	.array("tags", "タグ", JsonSchema.ofString().options("java", "db")).required()
	.string("note", "メモ").nullable()
	.additionalProperties(false);
```

`pattern`・`format`・`maxLength`・`oneOf`・`$ref` は書けません（確かめないものを宣言させないため）。
要るならツールの中で見て、`ToolResult.error` を返してください。

**書いてあるのに効かない宣言は、最初に一覧か呼び出しが来たときに WARN で出ます**（`RouteTool` は登録したとき）。文字列に付けた `max`、整数に付けた `options`、`input` に無いパスの `{name}` などです。
テストで空であることを確かめるか、`mcp.strict_schema = true` で登録ごと止められます。

```java snippet=mcp-schema-problems
```

`arguments` がオブジェクトでなければ、引数の間違いではなくプロトコルのエラー（`-32602`）です。

### 小数を丸めずに受け取る

JSON の小数は、既定では `Double` で読みます。`12345678901234.5678` は `12345678901234.568` になり、`max` ちょうどの値が上限を超えたと断られることもあります。
金額を扱うなら、`mcp.exact_decimals = true` にしてください（3.6.0 から。既定は `false`）。

- ツールには、書かれた桁とスケールのままの `BigDecimal` が届きます。`arguments.getBigDecimal("amount")` で読みます。`min` / `max` も丸めずに見ます
- `RouteTool` は、API へ渡す値も、`structuredContent` に返す値も丸めません。**ただし先の API が `bodyJson()` で読めば、そこで `Double` になります。**`Input` の `InputField.decimal(...)` で読んでください
- 整数の型は変わりません（`1.0` と `1e1` だけは `BigDecimal` です。`getInt` でそのまま読めます）
- `(Double) arguments.get("amount")` と受けているツールは `ClassCastException` になります。`getDouble` か `getBigDecimal` に直してから変えてください

### 3.5 から上げるとき

これまで通っていた次の呼び出しが、断られるようになります。

| 送っていたもの | 直し方 |
| --- | --- |
| 数や真偽を文字列で（`"page":"2"`） | 送る側を直す。文字列でもよいなら `string` で宣言する |
| 省略のつもりの `null` | キーごと省くか、`nullable()` を付ける |
| 文字列の配列なのに、中身を `JsonSchema.object()` と宣言していた | `JsonSchema.ofString()` にする |
| `input(...)` を書いていない `RouteTool` への引数 | `input(...)` に書く |

すぐに直せないツールは、そのツールだけ前の見方に戻せます。`RouteTool` なら `.validatesInput(false)`、
自分で書いたツールなら `validatesInput()` で `false` を返します。全部戻すなら `mcp.validate_input = false` です。

### 結果を宣言と照らす

`outputSchema()` を書いたツールは、成功した結果の `structuredContent` を宣言と照らせます。

| `mcp.validate_output` | 合わないとき |
| --- | --- |
| `off` | 見ない |
| `warn` | ログに WARN。結果はそのまま返す |
| `error` | ログに ERROR。結果の代わりに `isError` を返す（テスト向け） |

書かなければ、**ローカル環境では `warn`、それ以外は `off`** です。照らすのはツールが動いたあとなので、
本番で断っても副作用は戻らず、結果を JSON にする手間が1回増えるだけだからです。

## 失敗の返し方

失敗には2種類あります。

| どちらか | 返し方 |
| --- | --- |
| モデルが読んで直せる（引数が変、対象が無い） | `ToolResult.error("...")` |
| 直せない（DB が落ちている、設定が無い） | 例外を投げる |

`ToolResult.error()` は `isError` を立てて**正常な応答として**返します。
モデルはそれを読んで、引数を変えてもう一度呼べます。
例外にしてしまうと、モデルには「壊れた」としか見えません。

## すでにある API をそのまま出す

API を先に作って、あとから MCP でも提供することがあります。
そのときツールの中に同じ処理をもう一度書くと、**必ずどちらかが古くなります**。

`RouteTool` は、**登録済みのルートをそのままツールにします**。

```java
public class BlogMcp extends McpController {

	{
		tool("list_posts", RouteTool.of("GET", "/api/posts")
			.description("記事の一覧を返す。page で頁を指定する")
			.input(JsonSchema.object()
				.integer("page", "ページ番号（1から）").min(1)));

		tool("get_post", RouteTool.of("GET", "/api/posts/{id}")
			.description("記事を1件返す")
			.input(JsonSchema.object()
				.string("id", "記事ID").required()));

		tool("create_post", RouteTool.of("POST", "/api/posts")
			.description("記事を1件登録する")
			.input(JsonSchema.object()
				.string("title", "題名").required()
				.string("body", "本文").required()));
	}

}
```

HTTP は通りません。ディスパッチャが**そのルートを直接呼びます**。

> [!note]
> **`before` も `after` も効きます。**
> 認証を `before` に置いている API は、MCP から呼んでも認証を通ります
> （MCP リクエストのヘッダと Cookie をそのまま引き継ぎます）。
> 内部専用の別経路を作らないので、**認証を足したときに片方だけ忘れる**ことがありません。

### 引数がどこへ行くか

| 引数 | 行き先 |
| --- | --- |
| パスの `{name}` と同じ名前 | パスに埋まる |
| 残り（`GET` / `DELETE` / `HEAD`） | クエリ文字列 |
| 残り（それ以外） | JSON の本文 |

パスの `{name}` は `input(...)` に書いて `required()` を付けてください。
書かないと、モデルは何を渡せばいいか分かりません。

ワイルドカード（`/files/*`）を含むルートは**登録した時点で断ります**。
埋める手立てが無いまま通すと、エラーも出ずに毎回 404 になるためです。

### 結果がどうなるか

| API が返したもの | ツールの結果 |
| --- | --- |
| 2xx で JSON のオブジェクト | `structuredContent` と本文テキストの両方 |
| 2xx でそれ以外 | 本文テキスト |
| 4xx | `isError`（**本文をそのまま渡す**） |
| 5xx | `isError`（**本文は渡さない**） |

4xx の本文は API がクライアントに読ませるために書いたものなので、
そのままモデルに渡せば直せます（「その記事はありません: 999」）。

5xx の本文は誰にも読ませるつもりで書かれていません。
エラーハンドラ次第でスタックトレースが入るので、**渡しません**（ログには残ります）。

### 気をつけること

- アップロードを受ける API は呼べません（一時ファイルの持ち主が曖昧になるため、ファイルは空です）
- 大きなファイルを返す API は、そのぶんメモリに載ります
- 圧縮したまま返す API（`response().cache(...)`）は、読めないので `isError` になります

> [!trap]
> **ドメイン層を共有できるなら、そちらが先です。**
> `RouteTool` は「検証・整形・権限まで含めて **API として組み上がったもの**を
> そのまま出したい」ときの道具です。
> 内側は**外側とは別のトランザクション**になるので、
> 1つのツールで複数の API を呼んでまとめてコミットしたいときは使えません。

### ツールを通さずに呼ぶ

同じ仕組みは、ふつうのハンドラからも使えます。

```java
CallResponse response = context.dispatcher().call(context
	, CallRequest.of("GET", "/api/posts").query("page", "2"));

Data json = response.json();
```

入れ子には上限（8）があります。
自分を呼ぶルートを作ると無限に潜るので、そこで止めて例外にします。

## リソースとプロンプト

```java
resource("blog://latest", LatestPostsResource::new);
prompt("summarize", SummarizePrompt::new);
```

リソースは読み取り専用のデータ、プロンプトは定型の指示です。

## 標準入出力で動かす

HTTP を立てずに、**クライアントにプロセスを起こしてもらう**形でも動きます。
手元で使う道具や、ポートを開けたくないところで使います。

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

**ポートは開きませんが、ルート表は組みます。**
`RouteTool`（すでにある API をそのまま出すもの）も `before` の認証も、
HTTP のときとまったく同じに動きます。

アプリを渡さない `McpStdio.run(registry)` もあります。
こちらは `RouteTool` が使えません（ルート表が無いので、呼ばれたらその旨を返します）。

### 標準出力に何も書かないでください

仕様は「**サーバーは標準出力に MCP のメッセージ以外を書いてはならない**」と決めています。
ログが1行混ざるだけで、クライアントは「壊れた JSON が来た」として接続を切ります。

`McpStdio.run` は、これを**気をつけて避けるのではなく、書けなくします**。
本物の標準出力は `McpStdio` だけが持ち、`System.out` は標準エラーに差し替えます。
アプリが `System.out.println` を書いても、logback がそこへ出しても、
全部が標準エラーへ流れます（クライアントは標準エラーを無視してよいと決まっています）。

**終わり方は標準入力が閉じたときです。** 開いている購読をきれいに閉じてから、
`Shutdown` に預けたものを止めます。

## 変わったことを知らせる

クライアントは `subscriptions/listen` で購読を開きます。
これは**終わらない要求**で、HTTP なら SSE、stdio なら同じ標準出力に流れます。

アプリ側は、変わったときに1行呼ぶだけです。

```java
postDao.save(post);

McpNotify.resourceUpdated("blog://posts/" + post.getId());
```

- **頼まれたものにしか届きません。** 購読していない URI は飛ばします
- 誰も購読していなければ何も起きません
- 開いた直後に `notifications/subscriptions/acknowledged` が返ります。
  ここに**受け付けた種類だけ**が入るので、クライアントは頼んだものと突き合わせられます

**流せるのはリソースの2つだけです**（`resources/updated` と `resources/list_changed`）。
ツールとプロンプトは起動時に明示登録するので、動いているあいだに増えも減りもしません。
「対応している」と答えて一生届かないほうが困るので、
`toolsListChanged` を頼まれても `acknowledged` には入れません。

## 一覧が多いとき

`tools/list` などは、多いとページに分かれます。

```json
{"jsonrpc":"2.0","id":1,"method":"resources/list","params":{"cursor":"..."}}
```

- 続きがあるときだけ `nextCursor` が付きます
- **既定は 100 件です。** それ以下しか登録していないアプリの応答は今までと変わりません
- カーソルは**中身を読まないでください**（不透明な文字列です）
- **読めないカーソルは断ります**（`-32602`）。黙って先頭に戻すと、
  クライアントは同じページを永遠に読み続けることになります

```conf
mcp {
	page_size = 100
}
```

## キャッシュの目安

2026-07-28 では、`tools/list` / `prompts/list` / `resources/list` / `resources/read` の結果に
**`ttlMs`（新しいとみなしてよい長さ）と `cacheScope`（誰がキャッシュしてよいか）が必須**です。
jimble はいつも次の値を付けます。

```json
{"resultType":"complete","tools":[...],"ttlMs":0,"cacheScope":"private"}
```

- **`ttlMs` は 0**（要るたびに取り直してよい）。付けなかったときにクライアントが仮定する値と同じなので、
  動きは変わりません。ツールとプロンプトの一覧は配備し直すと変わるのに `list_changed` を出さないので、
  正の値にするとクライアントが古い一覧を持ち続けます
- **`cacheScope` は `private`**（頼んだ本人のクライアントだけ）。`resources/read` の中身はログイン中の人次第で変わりえますし、
  一覧をアプリが認証の奥に置いているかを jimble は知りません。`public` にすると、共有の中継が別の人にそのまま返せてしまいます
- **中身が変わらないリソースは、自分で長くできます。**`toContents` を差し替えて入れたものはそのまま返します

```java
@Override
public Data toContents (String uri, String text) {
	Data data = McpResource.super.toContents(uri, text);
	data.put("ttlMs", 3_600_000L);	// 1時間
	return data;
}
```

## 口は1本

HTTP で公開されるのは `POST /mcp` の1本だけです。

- **GET も DELETE も 405 で断ります。** どちらも 2026-07-28 で仕様から消えました
- **セッションはありません。** `Mcp-Session-Id` は使いません
- **サーバーから要求は出しません。** 送るのは応答だけです

パスを変えるなら設定します。

```conf
mcp {
	path            = "/mcp"
	name            = "blog"
	version         = "1.0.0"
	allowed_origins = ["https://example.com"]
	page_size       = 100
	instructions    = "記事の検索と投稿ができます"
	validate_input  = true      # ツールの前に引数を確かめる（既定 true）
	validate_output = warn      # 結果を outputSchema と照らす（off / warn / error。既定はローカルだけ warn）
	strict_schema   = false     # 効かない条件のある宣言を、登録で止めるか（既定 false。WARN だけ）
	exact_decimals  = false     # 小数を Double にせず、書かれた桁のまま扱うか（既定 false）
}
```

## Origin を必ず設定してください

**`allowed_origins` が空なら、`Origin` ヘッダの付いた要求は全部断ります**（ブラウザからは呼べません）。
ブラウザから呼ばせるなら、許すオリジンを書いてください。
ブラウザから叩ける MCP サーバーは、**DNS リバインディングの的になります**。
ローカルで動かすサーバーほど危険です（`localhost` は誰の手元にもあります）。

## `/mcp` に認証を掛けてください

**`/mcp` そのものには認証がありません。**`Origin` の検査が止めるのはブラウザだけで、
`curl` や MCP のクライアントは `Origin` を付けずに直に呼べます。
DB を直に触るツールを書いたなら、ネットワークの誰からでも呼べることになります。
`before` で認証を掛けてください（`RouteTool` の先の API の認証とは別です）。

```java
public class BlogMcp extends McpController {
	{
		// MCP の口そのものに効く（このクラスのルートは POST /mcp だけ）
		before(context -> {
			if (!isValidToken(context.request().header().getStringOptional("authorization"))) {   // アプリの照合
				throw new HttpException(401, "認証が必要です");
			}
		});

		tool("search_posts", SearchPostsTool::new);
	}
}
```

> [!TRAP]
> **`path("/mcp", () -> before(...))` を別のブロックに書いても、`install(BlogMcp::new)` には効きません。**
> フィルタは書いたブロックの中のルートにしか付かないためです（パスが同じでも別のブロックなら効かない）。
> MCP のクラスの中に書くか、`before` と `install` を同じブロックに入れてください。

購読（`subscriptions/listen`）の取り消しは、**開いた相手と同じ接続元・`Authorization`・Cookie から来たものだけ**受けます（2.2.3 から）。
認証の無い `/mcp` を同じ接続元から叩かれると、見分けられません。

**引数の検査は認証の代わりになりません。**`inputSchema` で確かめるのは形だけです。その人が触ってよい記事かどうかは、ツールの中で見てください。

## つなぐ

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

クライアントは最初に `server/discover` を投げて、
話せる版と、そのサーバーが何を持っているかを見ます。
**この呼び出しにだけは版のヘッダが要りません**（版を知るための呼び出しなので）。

### LangChain4j からつなぐ

LangChain4j の MCP クライアントは 2026-07-28 版で話せます
（langchain4j-mcp 1.22.0-beta32 と jimble 2.7.6 で、一覧・呼び出し・リソース・プロンプト・購読・認証の失敗まで確かめています）。

```java
McpTransport transport = StreamableHttpMcpTransport.builder()
	.url("https://app.example.com/mcp")
	.customHeaders(() -> Map.of("Authorization", "Bearer " + tokens.current()))
	.build();

McpClient client = DefaultMcpClient.builder()
	.key("app")
	.transport(transport)
	.protocolVersion("2026-07-28")   // 版を決めておく（下を参照）
	.onResourceUpdated((c, uri) -> refresh(uri))
	.build();

long subscription = client.subscribeToResources(List.of("blog://latest"));
```

- **`protocolVersion("2026-07-28")` を書いてください。**
  書かなくても `server/discover` で 2026-07-28 を選びますが、`/mcp` の認証で 401 を返すと、
  古い版の `initialize` を送り直したうえで「どちらの版にも答えない」という例外になり、認証の失敗に見えません。
  書いておけば `dev.langchain4j.exception.HttpException` の `statusCode()` が 401 になります
  （401 の本文は捨てられます）
- **ツールの失敗は例外になります。**`ToolResult.error(...)` も、必須の引数が無いときも、ツールが例外を投げたときも、
  `McpApplicationErrorException` です。メッセージは `ToolResult.error(...)` に書いた文です
  （ツールが投げた例外の中身は出ません）。`executeTool` を直に呼ぶなら捕まえてください
- **`structured(...)` を付けた結果は、その JSON がモデルに渡ります。**`ToolResult.text(...)` の文は使われません。
  読ませたい説明があるなら、構造化した値に入れてください
- 一覧はページを最後までたどり、購読は頼んだ URI の通知だけを受け取ります。取り消し（`unsubscribeFromResources`）も効きます
