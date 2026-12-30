---
name: jimble-db-select
description: jimble の SQL ビルダーで行を引くときに使う。select（Optional）と selectList、where の重ね方と NULL の比較、OR と括弧（Dsl.anyOf・a.or(b).and(c) の読み方）、in と空のリスト、1つの値の場所にリストを渡さない、EXISTS と相関副問い合わせ（Dsl.exists / Dsl.notExists）、結合と on、ヒント（MySQL。インデックス・optimizerHint）、FROM の副問い合わせ（SQL.sub）、上限つきの件数（countUpTo）、ページング、キーセット（カーソル）方式のページング（selectKeyset・次があるか）、DB のカーソル（selectListWithFetcher）の閉じ方を含む。形の決まった SELECT の使い回し（SQL.template）は jimble-db-template。
---

# jimble の DB で引く

全体の決まりと、ほかの skill への案内は `jimble-db`。結果の `Data` の読み方は `jimble-db-data`、形の決まった SELECT の使い回し（`SQL.template`）は `jimble-db-template`。

```java
DB db = BlogExample.db();          // 生成されたスキーマクラスが入口

List<Data> posts = db.selectList(  // 0件は空のリスト。null は返らない
	SQL.select()
		.from(Post.instance())
		.where(Post.published.eq(true))
		.orderBy(Post.created_at.desc())
		.limit(20));

Data post = db.select(SQL.select().from(Post.instance()).where(Post.id.eq(id)))
	.orElseThrow(() -> new HttpException(404, "記事がありません: " + id));   // select は Optional<Data>
```

**`select` は `Optional<Data>`**（`selectCached` も同じ）。0件は空、読めなければ例外。
「無ければ 404」は `.orElseThrow(() -> new HttpException(404, "..."))`、
「無ければ null で続ける」は `.orElse(null)`、有無だけなら `.isPresent()` / `.isEmpty()`。
**`select(...).get()` を書かない**（0件で `NoSuchElementException` → 500）。

## 条件

条件は重ねると AND。

```java
.where(Post.title.like("%jimble%"))
.where(Post.created_at.ge(from).and(Post.created_at.lt(to)))
.where(Post.id.in(List.of(1L, 2L, 3L)))
.where(Post.deleted_at.is_null())          // eq(null) は SqlBuildException。is_null() / is_not_null()
```

- **`列.eq(null)` / `not(null)` は `SqlBuildException`。**NULL の比較は `is_null()` / `is_not_null()`。
  値が null かもしれない変数を `eq(x)` に渡すところは、分けて書く

- **列の型と合わない値は `SqlBuildException`**（3.4.0）。数の列に `"abc"`・`""`・日時、`boolean` の列に `"true"`、`Date` の列にエポックのミリ秒など。
  `"12"` や `"2026-12-01"` は通る。**リクエストの文字は検査してから `getLong` / `getBoolean` で渡す**（`apply` と `SET` / `INSERT` は見ない）

OR や括弧は `Dsl.anyOf(...)` / `Dsl.allOf(...)` でまとめる。

```java
.where(Post.shop_id.eq(shopId), Dsl.anyOf(Post.status.eq("draft"), Post.status.eq("review")))
```

**`a.or(b).and(c)` とつなぐと `(a OR b) AND c`**（左から読んだとおり。2.2.3）。
2.2.2 までは括弧なしの `a OR b AND c`（＝ `a OR (b AND c)`）で、テナントの条件を足したつもりが効いていなかった。
`a OR (b AND c)` にしたいなら `a.or(b.and(c))`。迷ったら `Dsl.anyOf` / `Dsl.allOf` で書く。

**1つの値を書く場所（`eq` / `gt` / `like` / `set` / `value` など）にリストや配列を渡すと `SqlBuildException`**（2.2.2）。
かつては値だけが増えて後ろのプレースホルダーとずれ、MySQL では**別の行を書き換えていた**。
リクエストの JSON の配列や `a[]=` はそのままリストになるので、検査で弾く。一覧で比べるなら `in(...)`（中の入れ子も断る）。
`byte[]` は1つの値として渡る。

**`in()` に空のリストを渡すと組み立てた時点で例外。**「空なら条件を外す」はしない——
外すと**全件**になる。呼び出し側で `if (ids.isEmpty()) return List.of();` と分ける。

**1つの条件に比較は1つ。**`Post.id.ge(1).le(9)` は組み立てで落ちる。
範囲は `between(a, b)`、別の条件は `.and(Post.id.le(9))`。列に直接 `.and(...)` も落ちる。

**リクエストを `apply` に渡すなら、許す列を並べる**（`jimble-db-write` の「許す列」）。

## EXISTS（`Dsl.exists` / `Dsl.notExists`。3.3.0）

```java
.where(Dsl.exists(SQL.select(Comment.id).from(Comment.instance())
	.where(Comment.post_id.eq(Post.id), Comment.published.eq(true))))   // 外の表との結びつきは中の where に書く
```

- **結びつき（`Comment.post_id.eq(Post.id)`）を書き忘れると、外の行が全部当たる**（`jimbleCheck` の J707）
- **`列.exists(...)` は使わない**（`EXISTS` に左辺は無い。`SqlBuildException`）。`new WhereQuery((IDsl) null).exists(...)` の回避も `Dsl.exists` に直す
- `and` / `or` / `Dsl.anyOf` の中でも、`UPDATE` / `DELETE` の `where` でも使える
- `selectCached` は、副問い合わせ（`in` / `exists`）の中の表の更新でも消える（3.3.0。3.2.0 までは古い結果が残った）

## 結合とヒント

結合は `left(...)` / `inner(...)` と `on(...)`。`on()` は**直前の結合に付く**。
結合の無いところの `on()` は落ちる。2度呼ぶと AND。

インデックスのヒント（MySQL。2.5.0）はテーブルに付けて渡す：`from(Orders.instance().forceIndex("orders__created_at"))`、`left(Customer.instance().useIndex("customer__code"))`、`ignoreIndex("PRIMARY")`。
**PostgreSQL では組み立てたところで `DialectException`**（黙って外さない）。最後の手段にし、`EXPLAIN` で効いていることを確かめる。

**オプティマイザヒント**（MySQL。3.3.0）は `.optimizerHint("MAX_EXECUTION_TIME(1000)")`。**利用者の入力を渡さない**（そのまま SQL に入る）。PostgreSQL は `DialectException`、MariaDB 11.4 は黙って読み飛ばす。

## FROM の副問い合わせと上限つきの件数（3.3.0）

`SubQuery hits = SQL.sub(SQL.select(Comment.post_id, Dsl.count().as("n"))....groupBy(Comment.post_id), "hits")` を `from` / 結合に渡す。
外の列は `hits.column("n")` で指し、**`SELECT` 句に自分で並べる**。結果は `row.getData("hits")`。

「1000 件以上」で足りるなら `db.countUpTo(builder, 1001)`（上限で読むのを止める）。
**`limit` / `offset` / `paging` は見ない**（ページのビルダーをそのまま渡せる）。`limit` 後の件数は `SQL.sub` で包む。

## ページングとカーソル

**ページングのページ番号は、開始位置があふれない数までに抑える**（2.2.4。`?page=9223372036854775807` でも `start()` は負にならない）。

**大きい一覧は `db.selectKeyset(builder, Keyset.of(列.desc(), 主キー.desc()), cursor, per)`**（キーセット。3.1.0）。
`OFFSET` と違い後ろのページでも遅くならない。結果の `KeysetPage` は `list`・`hasNext`・`nextCursor`・`hasPrevious`・`previousCursor` を持ち、
`context.response().put("page", page)` でそのまま JSON になる。総件数とページ番号は無い。
- **キーに主キーを必ず入れる**（無いと `SqlBuildException`）。NULL になれる列・浮動小数の列はキーにできない
- **子の表との 1 対多の結合をしない**（境目で子の行がこぼれる。多対 1 はよい）
- **ビルダーに `orderBy` / `limit` / `offset` / `paging` を書かない**（`SqlBuildException`）
- **`paging.cursor_secret` が要る**（無いと `IllegalStateException`）。読めないカーソルは例外にせず 1 ページ目＋`invalidCursor() == true`

**`selectListWithFetcher`（DB のカーソル）は、読み終わったら `db.close()` も呼ぶ。**
ふつうの SQL は1文ごとにコネクションを返すので閉じ忘れても漏れないが、
カーソルとトランザクション中は**握ったまま**。長いバッチでは `KeyPagingReader` を使う（`jimble-batch-chunk`）。

詳しくは <https://jimble.io/ja/sql.md>。
