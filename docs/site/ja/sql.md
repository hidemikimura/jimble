---
title: SQL DSL
summary: SQL.select / insert / update / delete
section: データベース
order: 2
---

# SQL DSL

文字列で SQL を書くこともできますが、DSL のほうが型が効きます。

## 引く

```java
List<Data> posts = db.selectList(
	SQL.select()
		.from(Post.instance())
		.where(Post.published.eq(true))
		.orderBy(Post.created_at.desc())
		.limit(20)
);
```

`limit` と `offset` があります。`select()` に何も渡さなければ全列です。列を選ぶなら渡します。

```java
SQL.select(Post.id, Post.title).from(Post.instance())
```

## 条件

```java
.where(Post.id.eq(1L))
.where(Post.title.like("%jimble%"))
.where(Post.created_at.ge(from).and(Post.created_at.lt(to)))
.where(Post.id.in(List.of(1L, 2L, 3L)))
```

`where` を複数回呼ぶと AND で繋がります。

OR や括弧は `Dsl.anyOf(...)` / `Dsl.allOf(...)` でまとめます（1.5.0 から）。

```java
.where(Post.shop_id.eq(shopId), Dsl.anyOf(Post.status.eq("draft"), Post.status.eq("review")))
// WHERE (shop_id = ?) AND ( status = ? OR status = ?)
```

`a.or(b).and(c)` のようにつなぐと、**左から読んだとおり** `(a OR b) AND c` になります（2.2.3 から）。
2.2.2 までは括弧を付けずに `a OR b AND c`（＝ `a OR (b AND c)`）と書いていたので、
「公開、または自分のもの」に「自分のテナント」を足したつもりが、ほかのテナントの公開データまで返りました。

> [!TRAP]
> **リクエストを `apply(Data)` / `setRow(Data)` / `valueRow(Data)` にそのまま渡さないでください。**どの列名でも受け付けるので、
> `?where[users][password_hash|starts_with]=...` で画面に出していない列を当てられたり、
> `role` などの書き換えてはいけない列を足されたりします。**許す列を渡す形**を使ってください（2.2.3 から）。
>
> ```java
> SQL.select(User.id, User.name).from(User.instance()).apply(context.request().bodyAll(), User.name, User.created_at)
> SQL.update(User.instance()).setRow(form, User.nickname, User.bio).where(User.id.eq(me))
> ```

> [!TRAP]
> **1つの条件に比較は1つだけです。**`Post.id.ge(1).le(9)` は組み立て時に落ちます——
> 1.4 までは**後ろの `le(9)` だけが残り、例外も出ませんでした**。範囲は `between(a, b)`、
> 別の条件は `.and(Post.id.le(9))` で書きます。
> 列に直接 `and(...)` / `or(...)` を付けるのも落ちます（1.4 までは `null` が返っていました）。

> [!NOTE]
> **`contains` / `starts_with` / `ends_with` は、渡した文字を「文字として」探します。**
> 検索欄に打たれた `50%` は「50 で始まる何か」ではなく **`50%` という文字列**として探し、
> `a_c` は `abc` に当たりません（`%` `_` を逃がし、`ESCAPE '!'` を付けています）。
> **`%` を自分で書きたいときは `like(...)` を使ってください**——あちらは値をそのまま渡します。

> [!NOTE]
> **`in(...)` には `List` でも配列でも渡せます。**`long[]` や `int[]` のような素の配列も通ります。
> **空の一覧（と `null`）は組み立て時に落ちます**——`IN ()` は壊れた SQL で、
> `IN (NULL)` に潰すと**どの行にも当たらないまま 0 件が返る**ためです。

> [!NOTE]
> **`NULL` との比較は `is_null()` / `is_not_null()` で書きます。**
> `eq(null)` / `not(null)` は組み立て時に `SqlBuildException` になります。`= NULL` はどの行にも当たらないためです。

### 列の型と合わない値は断ります（3.4.0）

```java
.where(Post.id.eq("abc"))        // SqlBuildException
.where(Post.id.eq("12"))         // 通る（数として読める文字）
.where(Post.published.eq("true")) // SqlBuildException
```

MySQL / MariaDB は数の列と文字を比べるとき、`'abc'` を **0**、`'12abc'` を **12** と読みます。例外にならないので、
誤った値が**黙って違う行に当たっていました**（MariaDB では `DELETE ... WHERE id = '12abc'` が 12 の行を消します）。
jimble は生成された列の型と照らし、DB に投げる前に `SqlBuildException` にします。

| 列の型 | 通す値 | 断る値 |
| --- | --- | --- |
| `long` / `int` / `double` | 数の型すべて、`Boolean`、数として読める文字（`"12"` `" 12 "` `"+1.5"` `"1e3"`） | 空文字、`"abc"` `"12abc"` `"12,000"` `"NaN"`、全角の数字、日時、enum、`UUID`、`Data`、バイナリ |
| `boolean` | `Boolean`、数の型すべて、数として読める文字（`"1"` `"0"`） | **`"true"` `"false"`**（MySQL はどちらも 0 と読みます）、空文字、上と同じ型 |
| `Date` | `Date`・`Timestamp`・java.time の日付と日時、日時の形の文字（`"2026-12-01"` `"2026/12/01 10:00"` `"2026-12-01T10:00:00+09:00"` `"20261201"`）、同じ形の数、0 | `"abc"`、空文字、`"2026-12"`、`"2026-13-01"`、エポックの秒とミリ秒、時刻だけ、`Boolean`、enum、`UUID`、`Data`、バイナリ |
| `String` / `Data` | すべて | なし |

- `eq` `not` `gt` `lt` `ge` `le` `between`（両端）`in` `not_in`（要素ごと）を見ます。`like` などの文字の照合、列や式（`Dsl`）、副問い合わせは見ません
- `SQL.template` の値の印は、`bind` のときに見ます
- **値は変えません。**通した値は、これまでと同じ形で DB に渡ります（PostgreSQL が `bigint` の列と `"12"` を比べられず断るのも、これまでどおりです）
- 例外の文には列と型だけを書き、値は出しません

> [!TRAP]
> **リクエストの文字をそのまま渡すと、数でない入力（`?id=abc`）で 500 になります。**
> [検査](./validation)を先に通すか、`getLong` などで型を直してから渡してください。検索欄が空なら、条件ごと外します。

> [!NOTE]
> **見ないところがあります。**`apply(Data)`・`SQL.sub(...)` の列・`TemporaryColumn`・`Column` を継承した列・`UPDATE` の `SET` と `INSERT` の値です。
> `SET` と `INSERT` は、strict モードの MySQL / MariaDB と PostgreSQL なら DB が断ります（`sql_mode` から strict を外していると、黙って 0 が入ります）。
> **3.3.0 までの codegen で作った生成物が残っていると、正しい値も断ることがあります。**PostgreSQL の `interval`・範囲型・配列と、名前に `int` / `date` を含む独自の型（`fingerprint` など）が、
> `int` か `Date` の列になっているためです。`./gradlew codegen` を流し直すと `String`（ドメインは元の型）の列になり、正しい値は通ります（[型の対応](./codegen)）。
> **`String` の列に数を渡すのも通します。**MySQL では `code = 12` が `'12abc'` にも当たるので、文字にして渡してください。

上げてすぐに直せないときは、`sql.value_check = warn` で例外の代わりに WARN のログにできます（同じ列と型の組は 1 度だけ出ます）。
**その間は、これまでどおり違う行に当たります。**この設定は 4.0 でなくします。

## `EXISTS`（相関副問い合わせ）

`Dsl.exists(...)` / `Dsl.notExists(...)` に副問い合わせを渡します（3.3.0 から）。

```java
// 公開したコメントのある記事
SQL.select()
	.from(Post.instance())
	.where(Dsl.exists(SQL.select(Comment.id)
		.from(Comment.instance())
		.where(Comment.post_id.eq(Post.id), Comment.published.eq(true))))
// WHERE ( EXISTS (SELECT ... FROM comment WHERE (comment.post_id = post.id) AND (comment.published = ?)))
```

`and` / `or` / `Dsl.anyOf` の中にも、`UPDATE` / `DELETE` の `where` にも書けます。

> [!TRAP]
> **外の表との結びつき（`Comment.post_id.eq(Post.id)`）は、副問い合わせの `where` に書きます。**
> 書き忘れると「コメントが 1 件でもあれば全部の記事が当たる」になり、例外も出ません。

> [!TRAP]
> **`列.exists(...)` は使えません**（組み立てで `SqlBuildException`）。`EXISTS` に左辺は無いからです。
> 3.2.0 までは `列 EXISTS (...)` という SQL を組み立て、DB で必ず構文エラーになっていました。

> [!NOTE]
> `not_in(副問い合わせ)` は、副問い合わせの列に `NULL` が 1 つでもあると 0 件になります（SQL の決まりです）。
> 「1 件も無い」を探すなら `Dsl.notExists(...)` を使ってください。

## 結合

```java
SQL.select()
	.from(Post.instance())
	.left(Comment.instance()).on(Comment.post_id.eq(Post.id))
	.where(Post.id.eq(id))
```

内部結合は `inner(...)` です。`on()` は直前の結合に付きます。
2度呼ぶと AND で繋がります。**結合の無いところで `on()` を呼ぶと落ちます**
（1.4 までは、`from` がまだ素のテーブルのとき**ON が黙って消えていました**）。

結果はテーブル名でネストするので、`row.getData("comment")` で取れます。

### インデックスのヒント（MySQL）

テーブルに `forceIndex(...)` / `useIndex(...)` / `ignoreIndex(...)` を付けて、`from` や結合に渡します（2.5.0 から）。

```java
SQL.select()
	.from(Orders.instance().forceIndex("orders__created_at"))       // FROM `orders` FORCE INDEX (`orders__created_at`)
	.left(Customer.instance().useIndex("customer__code"))           // LEFT JOIN `customer` USE INDEX (`customer__code`)
	.on(Customer.id.eq(Orders.customer_id))
	.where(Orders.created_at.ge(from))
```

| | |
| --- | --- |
| `forceIndex` | その索引を使わせる（テーブル全体を読むより必ずこちら） |
| `useIndex` | その索引の中から選ばせる |
| `ignoreIndex` | その索引を使わせない。主キーは `"PRIMARY"` |

名前はいくつでも並べられます。名前に見えないもの（空白・引用符・括弧）は、組み立てる前に `SqlBuildException` です。

> [!TRAP]
> **最後の手段にしてください。**オプティマイザが索引を選び違えるのは、統計が古い（`ANALYZE TABLE`）・索引が足りない・条件が索引に合っていない、のどれかが多いです。
> ヒントを書くと、データが増えて別の索引のほうが速くなっても、ずっとこちらを使い続けます。使うなら、`EXPLAIN` で効いていることを確かめてください。
>
> **PostgreSQL にはヒントが無いので、組み立てたところで `DialectException` になります**（黙って外しません。外すと「MySQL では速いのに PostgreSQL では遅い」が気づかれないまま残ります）。

### オプティマイザヒント（MySQL）

`optimizerHint(...)` は、`SELECT` の直後に `/*+ ... */` を書きます（3.3.0 から）。

```java
SQL.select()
	.from(Post.instance())
	.where(Post.title.like(keyword))
	.optimizerHint("MAX_EXECUTION_TIME(1000)")      // SELECT /*+ MAX_EXECUTION_TIME(1000) */ ...
```

`MAX_EXECUTION_TIME(1000)` は、1 秒を超えたら MySQL が打ち切ります（`SqlExecuteException`）。重くなりうる検索の一覧に向きます。
複数回呼ぶと、呼んだ順に並びます。

> [!TRAP]
> **利用者の入力を渡さないでください。**文字がそのまま SQL に入ります（`?` では渡せません）。
> `*/`・`/*`・`?`・制御文字（改行など）を含むもの、空のものは、呼んだところで `SqlBuildException` です。ヒントの中身が正しいかは見ません。

- **綴りの違うヒントや効かないヒントは、MySQL はエラーにせず無視します**（警告だけ）。`EXPLAIN` で確かめてください
- **MariaDB 11.4 は、ヒントをただのコメントとして読み飛ばします**（`MAX_EXECUTION_TIME` も効きません）。接続先が MariaDB なら `max_statement_time` を使ってください
- 件数の SQL（`selectListWithRowCount`・`countUpTo`）にも付きます。外側と内側の `SELECT` の両方に書きます（`MAX_EXECUTION_TIME` は外側、索引や結合のヒントは内側でだけ効くためです）
- `copy()` と `SQL.template` でも残ります。ヒントに値の印（`Dsl.param`）は置けません
- **PostgreSQL では、組み立てたところで `DialectException`** です（黙って外しません）。実行時間を抑えるなら `statement_timeout` を使ってください

## `FROM` の副問い合わせ（`SQL.sub`）

`SQL.sub(副問い合わせ, "別名")` を `from` や結合に渡します（3.3.0 から）。

```java
SubQuery hits = SQL.sub(
	SQL.select(Comment.post_id, Dsl.count().as("n"))
		.from(Comment.instance())
		.where(Comment.published.eq(true))
		.groupBy(Comment.post_id), "hits");

List<Data> rows = db.selectList(SQL.select(Post.title, hits.column("n"))
	.from(Post.instance())
	.inner(hits).on(hits.column("post_id").eq(Post.id))
	.where(hits.column("n").ge(10L)));

rows.getFirst().getData("hits").getLong("n");      // 結果は別名でネストする
```

- **外側の列は `hits.column("名前")` で指し、`SELECT` 句に自分で並べます。**名前は、中の `SELECT` 句の列の名前か `as(...)` で付けた名前です。
  `SQL.select()` と列を省いて副問い合わせだけを `from` に置くと `SqlBuildException`、表と結合したときは表の列だけが出ます
- 中の名前は重ねないでください（結合した 2 つの表の `id` など）。`as(...)` で分けます
- 別名は英数字と `_` `$` の 64 文字までです。`__` と末尾の `_` は使えません（結果を表の名前で分ける区切りのため）
- 値は書いた順に入ります。中の `where` / `having` / `limit` の値は、外の `where` の値より先です
- `selectCached` は、中の表が書き換わったときも消えます。中の `FROM` を `new FreeSQL(...)` で書いて表が分からないときは、キャッシュしません
- 渡したビルダーは写さずに持ちます。そのあと書き換えないでください
- `from` の先頭が副問い合わせのビルダーは、`selectKeyset` と `selectListPerformance` では引けません（主キーのある表が先頭に要ります）

## 上限つきの件数（`countUpTo`）

「1000 件以上」が分かれば足りるところで、全件を数えずに済ませます（3.3.0 から）。

```java
long hits = db.countUpTo(builder, 1001);
String text = hits > 1000 ? "1000 件以上" : hits + " 件";
// SELECT COUNT(...) FROM (SELECT 1 ... WHERE ... LIMIT ?) ...
```

ビルダーの条件・結合・`groupBy`・`having` をそのまま使い、当たる行が上限に届いたら読むのを止めます。ビルダーは書き換えません。

> [!TRAP]
> **ビルダーの `limit` / `offset` / `paging` / `orderBy` とロック（`forUpdate` など）は見ません。**
> ページを引くビルダーをそのまま渡して総件数を数えるためです（`selectListWithRowCount` の件数と同じ）。
> `limit` で絞ったあとの件数が要るなら、`SQL.sub` で包んで `Dsl.count()` を取ります。

- `groupBy` があれば、まとまりの数を数えます。まとめ終わるまでは読むので、早く止まらないことがあります
- **条件に当たる行が少ないと、上限に届かず最後まで読みます。**索引の無い条件が速くなるわけではありません
- 上限は 1 以上です（0 以下は `SqlBuildException`）。`SQL.template` で作ったものは渡せません

## 入れる・直す・消す

```java
long id = db.insertKey(
	SQL.insert(Post.instance())
		.value(Post.title, title)
		.value(Post.created_at, new Date())      // アプリ側の時計
);

int updated = db.update(
	SQL.update(Post.instance())
		.set(Post.published, true)
		.where(Post.id.eq(id))
);

int deleted = db.delete(
	SQL.delete(Post.instance()).where(Post.id.eq(id))
);
```

> [!NOTE]
> **時刻はどちらの時計で入れるかを決めてください。**`new Date()` は<b>アプリ側</b>の時計、
> `Dsl.now()` は<b>DB 側</b>の時計です。
>
> ```java
> .value(Post.created_at, Dsl.now())       // DB 側の時計
> ```
>
> **アプリを複数台で動かすなら DB 側にそろえるほうが安全です**——
> 台ごとに時計がずれていると、<b>あとから入れた行のほうが古い</b>ことが起こり、
> 作成日時で並べた一覧が入れ替わります。

`insertKey` は採番された ID を返します（採番されなければ例外）。ID が要らないときは
`insert` です（戻り値はありません）。件数が要る `INSERT ... SELECT` などは `execute(...)` で流します。

`update` / `delete` は当たった件数を返します。**失敗はどれも `SqlExecuteException`** で、
一意制約の違反だけ `DuplicateKeyException` です（[DB を使う](./db)）。

> [!NOTE]
> 現在時刻は `Dsl.now()` です。**文字列の `"now()"` はただの文字列として入ります**（1.x は現在時刻に置き換えていました）。

送られた項目だけ直す、という書き方はこうなります。

```java snippet=rest-patch
```

## 関数を使う

`Dsl` に関数が並んでいます。**どれも MySQL と PostgreSQL の両方で動きます。**

```java
SQL.select(Dsl.count(), Dsl.max(Post.created_at)).from(Post.instance())
```

`CASE WHEN` のように**値としても列としても使えるもの**は、
select に直接は渡せません。`SelectQuery` で包んでください。

```java
SQL.select(new SelectQuery().dsl(Dsl.caseWhen()...)).from(...)
```

包まずに渡すと、列ではなく**バインドされる値**として扱われます。

### 一覧

| 系統 | ある関数 |
| --- | --- |
| 文字列 | `lower` / `upper` / `trim` / `ltrim` / `rtrim` / `length` / `byteLength` / `substring` / `replace` / `left` / `right` / `lpad` / `rpad` / `reverse` / `repeat` / `concat` / `concatWs` / `md5` / `locate` |
| 数値 | `abs` / `mod` / `power` / `sqrt` / `sign` / `exp` / `ln` / `log10` / `ceiling` / `floor` / `round` / `truncate` / `greatest` / `least` |
| 日付 | `now` / `curDate` / `curTime` / `date` / `year` / `month` / `day` / `hour` / `minute` / `second` / `quarter` / `dayOfWeek` / `dayOfYear` / `weekOfYear` / `dateAdd` / `dateSub` / `dateDiff` / `secondsBetween` / `unixTimestamp` / `fromUnixTime` / `secondsAgo` … `yearsAfter` |
| 条件・型変換 | `caseWhen` / `ifThenElse` / `ifnull` / `coalesce` / `nullif` / `cast` / `castDecimal` / `regexp` / `regexpIgnoreCase` |
| 集約 | `count` / `countDistinct` / `sum` / `sumDistinct` / `min` / `max` / `avg` / `stddev` / `variance` / `groupConcat` / `groupConcatDistinct` |
| ウィンドウ | `rowNumber` / `rank` / `denseRank` / `nTile` / `lag` / `lead` / `firstValue` / `lastValue` / `over` |
| JSON・地理空間 | `jsonExtract` / `jsonUnquote` / `stGeomFromText` / `stDistanceSphere` / `stWithin` / `match` |

```java
// 名前を整えて、空なら「（無名）」
Dsl.coalesce(Dsl.trim(Post.title), "（無名）").as("title")

// 月ごとの件数
SQL.select(Dsl.year(Post.created_at).as("y"), Dsl.month(Post.created_at).as("m"), Dsl.count())
    .from(Post.instance())
    .groupBy(Dsl.year(Post.created_at), Dsl.month(Post.created_at))

// 30 日後
Dsl.dateAdd(Post.created_at, 30, DateUnit.DAY)

// タグをまとめて1つの文字列に
Dsl.groupConcat(Tag.name, "/").as("tags")
```

単位（`DateUnit`）と型（`CastType`）は enum です。**文字列では渡せません。**
SQL にそのまま入るところなので、外から来た文字列を通せないようにしてあります。

## まとめた値で絞る（`having`）

**集計した値は、そのまま条件にできます。**列と同じ書き方です。

```java
SQL.select(
        Department.id
        , Dsl.sum(Request.amount).as("total"))
    .from(Request.instance())
    .groupBy(Department.id)
    // 合計が 50 万を超える部署だけ
    .having(Dsl.sum(Request.amount).ge(500_000L));
```

`CASE` の条件にも置けます。

```java
new SelectQuery().dsl(Dsl.caseWhen()
        .when(Dsl.sum(Request.amount).ge(500_000L)).then("大")
        .elseCase("小")).as("size")
```

書けるのは**比べるもの**だけです
（`eq` / `not` / `gt` / `lt` / `ge` / `le` / `between` / `is_null` / `is_not_null`）。
`like` や `contains` は足していません。集計に対しては、書けても意味がないためです。

> [!TRAP]
> **`where` には書けません。**SQL の決まりで、`WHERE` は集計より前に評価されます。
> まとめたあとの値で絞るのは `having` の仕事です。

## ウィンドウ関数

**行をまとめずに、まとめた結果を各行に付けます。**`GROUP BY` と違って行が減りません。

```java
SQL.select(
        Sale.shop_id
        , Sale.amount
        // 店ごとの売上順位
        , Dsl.rank().partitionBy(Sale.shop_id).orderBy(Sale.amount.desc()).as("rank")
        // 累計
        , Dsl.over(Dsl.sum(Sale.amount))
            .orderBy(Sale.sold_at.asc())
            .rowsBetween(WindowFrame.unboundedPreceding(), WindowFrame.currentRow())
            .as("total"))
    .from(Sale.instance());
```

`Dsl.over(...)` には集約（`sum` / `count` / `avg` など）を渡します。
別名や計算を中に入れると例外になります（`OVER` のあとに付けてください）。

> [!WARNING]
> **ウィンドウ関数は `where` にも `having` にも書けません。**
> SQL の決まりで、評価されるのがどちらより後だからです。
> `Dsl.rowNumber().over(...).eq(1)` と書くと**組み立てた時点で例外**になります。
> 順位で絞るなら、いったん副問い合わせで出してから外側で絞ってください。

## `in` に空の一覧は渡せません

```java
where(Site.id.in(List.of()))   // ← 組み立てた時点で例外
```

`IN ()` は構文エラーです。**黙って DB に投げると、
エラーメッセージからどこで空を渡したのか辿れません**（要件 F-D-07）。

**「空なら条件を外す」ことはしません。**
`in(空)` は「どれにも当たらない」で、条件を外すと**全件**です。
どちらの意味かは呼び出し側にしか分からないので、呼び出し側で分けてください。

```java
if (ids.isEmpty()) {
	return List.of();          // 「どれにも当たらない」
}
where(Site.id.in(ids));
```

## 形の決まった SELECT を使い回す（`SQL.template`）

同じ形（同じ表・同じ列・同じ WHERE の形で、値だけ違う）の SELECT を要求のたびに引くなら、
**形を一度だけ作って、値だけを差し替えます**（3.0.0）。

```java
// 一度だけ作る（static final に置く）
static final SelectTemplate POST_BY_ID = SQL.template(SQL.select()
	.from(Post.instance())
	.where(Post.id.eq(Dsl.param("id")))
	.where(Post.deleted_at.is_null()));

static final SelectTemplate POSTS_IN = SQL.template(SQL.select()
	.from(Post.instance())
	.where(Post.site_id.eq(Dsl.param("site")))
	.where(Post.id.in(Dsl.params("ids")))       // IN の値の並び
	.orderBy(Post.id.asc()));

// 要求のたびに値を入れて投げる
Optional<Data> post = db.select(POST_BY_ID.bind("id", id));
List<Data> posts    = db.selectListCached(POSTS_IN.bind("site", siteId, "ids", ids));
```

- **値の場所には `Dsl.param("名前")`、`in` / `not_in` の値の並びには `Dsl.params("名前")` を置きます。**
  `bind("名前", 値, ...)`（または `Map`）で値を入れます。名前の過不足は `SqlBuildException` です
- **SQL の字面は方言ごとに 1 回だけ作ります。**要求のたびの組み立て（ビルダーを作る・SQL を書き出す・値を集める）が無くなります。
  列の多い表の全列の SELECT ほど効きます
- **出る SQL・パラメータ・結果の形（テーブル名でネストした `Data`）は、同じ形をビルダーに値を入れて引いたときと同じです。**
  `selectCached` / `selectListCached` も使え、キャッシュのキーも同じになります
- `in` の値の数で文は変わります。値の数だけ `?` を並べます（同じ template で、値の数がいくつでも引けます）
- 値の印でない値（`status.eq(1)` の `1` など）は、決まった値のまま毎回送ります
- 作った template は変わらないので、スレッドをまたいで同時に使えます

> [!TRAP]
> **`bind` に `null` は渡せません**（`SqlBuildException`）。ビルダーの `eq(null)` と同じく、`= NULL` はどの行にも当たらないからです。
> NULL と比べるなら `is_null()` を使う template を別に作ってください。
> **空の一覧も渡せません**（`in` に空の一覧を渡せないのと同じ）。
> **列や式などの SQL の部品も渡せません**（印の場所はもう `?` なので、部品のオブジェクトがそのまま送られてしまいます）。
> 列と比べるなら、印ではなくその列を置いた template を作ってください。
> **列の型と合わない値も渡せません**（3.4.0。[列の型と合わない値](#列の型と合わない値は断ります340)と同じ決まりを `bind` のときに見ます）。
> **`starts_with` / `contains` / `ends_with` には印を置けません**（値に `%` を付けて文字列にするためです）。
> `like(Dsl.param("q"))` にして、`%` を付けてエスケープした値を `bind` してください。

> [!TRAP]
> **値の印（`Dsl.param` / `Dsl.params`）は、template の中でだけ使えます。**
> 印を置いたビルダーをそのまま `db.select(...)` に渡すと、DB に送る前に `SqlBuildException` になります。
> **`SQL.template(...)` に渡したビルダーは、そのあと使わないでください。**
> 句の並びは写して持ちますが、FROM や条件の部品は元のビルダーと分け合うので、あとから `inner(...)` を足すと template も変わります。
> `SQL.template(SQL.select()...)` と、その場で組み立てて渡すのが安全です。

**条件によって WHERE を足したり足さなかったりする文には向きません**（形が毎回変わります）。それは今までどおりビルダーで書きます。

### ページングする一覧（`limit` / `offset` に印を置く）

`limit` と `offset` にも `Dsl.param` を置けます（3.0.2）。SQL は数を入れたときと同じ `LIMIT ? OFFSET ?` です。

```java
static final SelectTemplate POSTS_PAGE = SQL.template(SQL.select()
	.from(Post.instance())
	.where(Post.site_id.eq(Dsl.param("site")))
	.orderBy(Post.id.desc())
	.limit(Dsl.param("per"))
	.offset(Dsl.param("skip")));

static final SelectTemplate POSTS_COUNT = SQL.template(SQL.select(Dsl.count().as("cnt"))
	.from(Post.instance())
	.where(Post.site_id.eq(Dsl.param("site"))));

List<Data> posts = db.selectList(POSTS_PAGE.bind("site", siteId, "per", paging.per(), "skip", paging.start() - 1));
long total = db.select(POSTS_COUNT.bind("site", siteId)).map(d -> d.getLong("cnt")).orElse(0L);
```

- **`bind` には 0 以上の整数（`long` / `int`）を渡します。**負の数・小数・文字列・`null` は `SqlBuildException` です
- **全件を出す（`LIMIT` を付けない）のは別の形です。**`paging.perAll()` のときに使う template を別に作ります
- 件数は template では数えません（`selectListWithRowCount` は template を受けません）。件数の template を別に作ります
- `offset` だけに印を置いて `limit` が無いと、`SQL.template(...)` で `SqlBuildException` です（今のビルダーでも、`LIMIT` が無いと `OFFSET` は SQL に出ません）

## キーセットでページングする（`selectKeyset`。3.1.0）

`limit` / `offset` のページングは、**後ろのページほど遅くなります。**`OFFSET 100000` は読み飛ばす 10 万行を毎回読むからです。
大きい一覧や「もっと見る」・無限スクロールには、**前のページの最後の行のキーより後ろ**を WHERE で引くキーセット方式を使います。
並びと同じインデックスがあれば、何ページ目でも同じ速さです。

```java
// 並びは定数にしておく（カーソルはこの並びに結びつく）
static final Keyset NEWEST = Keyset.of(Post.created_at.desc(), Post.id.desc());

KeysetPage page = db.selectKeyset(
	SQL.select().from(Post.instance()).where(Post.site_id.eq(siteId)),   // ORDER BY / LIMIT は書かない
	NEWEST,
	context.request().bodyQuery().getString("cursor"),                    // 1 ページ目は null
	20);

context.response().put("page", page);
```

レスポンスはこうなります。画面は `nextCursor` / `previousCursor` を次のリクエストの `?cursor=` に付けるだけです。

```json
{
  "page": { "list": [ ... ], "hasNext": true, "hasPrevious": true,
            "nextCursor": "1.n.t…~…", "previousCursor": "1.p.t…~…", "invalidCursor": false }
}
```

| | |
| --- | --- |
| `list()` | このページの行（前へ戻ったときも画面の順） |
| `hasNext()` / `nextCursor()` | 次のページがあるか / 「次へ」のカーソル（無ければ `null`） |
| `hasPrevious()` / `previousCursor()` | 前のページがあるか / 「前へ」のカーソル（無ければ `null`） |
| `invalidCursor()` | 渡したカーソルが読めなかったか（そのときは 1 ページ目を返しています） |

**次があるかは 1 件多く引いて確かめます**（`LIMIT 21`）。件数を数える SQL は投げません。
その代わり、**総件数・最終ページ番号・ページ番号で飛ぶことはできません。**それが要る画面は `paging` を使います。

### 鍵を設定する

カーソルはキーの値に署名した文字列です。**鍵が無いと `IllegalStateException` です。**

```hocon
paging {
  cursor_secret = ${?PAGING_CURSOR_SECRET}          # 32 文字以上の推測できない値
  # cursor_previous_secrets = [${?PAGING_CURSOR_OLD}]   # 鍵を入れ替える間だけ、古い鍵も読む
}
```

- **中身は隠れません。**カーソルからキーの値（日時や id）は読めます。隠したい値はキーにしないでください
- 書き換えられたカーソル、別の並びのカーソル、外した古い鍵で作ったカーソルは、**例外にせず 1 ページ目を返し**、`invalidCursor()` が `true` になります（`?page=abc` を 1 ページ目にするのと同じ扱い）
- 件数は `paging.max_per`（既定 200）までに丸めます。0 以下なら 10 件です

### キーの決まり

> [!TRAP]
> **キーには主キーを必ず入れます。**`Keyset.of(Post.created_at.desc())` だけだと、同じ日時の行がページの境目でこぼれるか、二重に出ます。
> 最後に主キーを足してください（`created_at DESC, id DESC`）。主キーが無いと `selectKeyset` が `SqlBuildException` で断ります。

- **NULL になれる列はキーにできません**（`Keyset.of` で `SqlBuildException`）。NULL の行は大小を比べられず、黙って抜け落ちます。浮動小数（FLOAT / DOUBLE）の列も同じく断ります
- **子の表との 1 対多の結合（記事にコメントを付けるなど）はしないでください。**同じ主キーが何行にも出るので、ページの境目で子の行がこぼれます。多対 1 の結合（記事に書き手を付けるなど）は問題ありません
- 長い文字列の列はキーにしないでください。カーソルが 2048 文字を超えると `IllegalStateException` です
- **ビルダーに `orderBy` / `limit` / `offset` / `paging` を書くと `SqlBuildException` です。**並びは `Keyset.of`、件数は `per` で決めます
- 昇順と降順は混ぜられます（`Keyset.of(Post.pinned.desc(), Post.id.asc())`）
- 速さには、**WHERE の列とキーを並べたインデックス**が要ります（上の例なら `(site_id, created_at, id)`）
- 結果の `SELECT` にキーの列を含めてください（無いと `IllegalStateException`）

> [!NOTE]
> 前へ戻ったとき、その前の行が消されていて 1 ページに満たなければ、1 ページ目を引き直して返します。
> 次へ進んだ先の行がすべて消されていたときは、空のページに `hasPrevious() = true` を付けて返します（「最初へ」を出してください）。

## 製品の違いで気をつけること

**名前が同じでも意味が違う**ものは DSL が揃えます。

| | どう揃えているか |
| --- | --- |
| `length` | **文字数**です（MySQL の `LENGTH` はバイト数）。バイト数は `byteLength` |
| `dayOfWeek` | **日曜が 1**（PostgreSQL の `DOW` は 0 なので +1 しています） |
| `weekOfYear` | **ISO 週**（MySQL の `WEEK` は既定が ISO ではないので `WEEKOFYEAR`） |
| `second` | 小数秒は**切り捨て**（PostgreSQL は素だと四捨五入して 60 を返すことがあります） |
| `unixTimestamp` | **接続のタイムゾーン**で読みます（PostgreSQL の `timestamp` は素だと UTC 扱い） |
| `stddev` / `variance` | **標本**（`STDDEV_SAMP` / `VAR_SAMP`） |
| `concat` | 1つでも NULL なら NULL（PostgreSQL では `\|\|` になります） |

**揃えていない**ものもあります。

| | 違い |
| --- | --- |
| `greatest` / `least` | **MySQL は1つでも NULL なら NULL、PostgreSQL は NULL を無視します。**NULL が入りうるなら `ifnull` で埋めてから渡してください |
| `regexp` | 正規表現の方言が違います（MySQL 8 は ICU、PostgreSQL は POSIX）。`^` `$` `[]` `+` は同じですが、**`\d` は片方でしか効きません。**`[0-9]` と書いてください |
| 0 除算・負の長さ | MySQL は NULL を返し、**PostgreSQL は落ちます**（`mod(x, 0)`、`left(x, -1)` など） |
| 数値を文字列関数に渡す | MySQL は暗黙に変換し、**PostgreSQL は「関数が無い」で落ちます。**`cast` を挟んでください |
| `groupConcat` | MySQL は `group_concat_max_len`（既定 1024 バイト）を超えると**黙って切ります** |
| `cast` で数にできない文字列 | MySQL は **0** を返し、PostgreSQL は落ちます |

**その製品に無いものは、SQL を組み立てたところで例外**（`DialectException`）になります。
[DB を使う](./db) にまとめてあります。

## DB 製品が違うとき

**同じコードのまま、`db.xxx.product` に応じた SQL が出ます。**
識別子の囲み（`` ` `` と `"`）、`ON DUPLICATE KEY UPDATE` と `ON CONFLICT`、
`INSERT IGNORE` と `ON CONFLICT DO NOTHING`、`RAND()` と `RANDOM()` などは
ビルダーが吸収します。

**その製品で書けないものは、SQL を組み立てたところで例外**（`DialectException`）になります。
どれが書けないかは [DB を使う](./db) にまとめてあります。

```java
// PostgreSQL では DialectException（to_char は書式の言語が違う）
SQL.select(Dsl.dateFormat(Post.created_at, "%Y-%m-%d")).from(Post.instance());
```

## まとめて流す

```java
List<Integer> counts = db.executeBatch(builderList);   // 件数のリスト
List<Long>    ids    = db.insertBatch(builderList);    // 採番値のリスト
```

**2つで戻り値が違います。**`executeBatch` は件数（`List<Integer>`）、
`insertBatch` は採番値（`List<Long>`）です。
**失敗は例外です。**空の一覧を渡すと空のリストが返ります。

> [!TRAP]
> **積んだビルダーの SQL は、全部同じでなければなりません。**
> 1本の文にパラメータだけを積み替えて流すためです。
> `value()` を積む順が途中で変わると SQL も変わるので、
> **ループの中で順を揃えてください**。
> 揃っていなければ `DB_998` の `SqlExecuteException` になります
> （直すまでは、例外も警告も無しに**値が横にずれて入っていました**）。

## 大きい結果

全部をリストに載せたくないときは、カーソルで1行ずつ受け取ります。

```java
try (DB db = BlogExample.db();
	 ResultSetFetcher fetcher = new ResultSetFetcher()) {

	db.selectListWithFetcher(fetcher, SQL.select().from(Post.instance()));

	for (Data row : fetcher) {
		// 1行ずつ来る
	}

}
```

> [!TRAP]
> **`DB` も一緒に畳んでください。**
> ふつうの SQL は<b>1文ごとにコネクションをプールへ返す</b>ので、`DB` を閉じ忘れても
> 何も残りません（`DBUtil.getMainDB()` を使い捨てにする書き方は、これで成り立っています）。
> **カーソルだけは違います。**読み終わるまで `ResultSet` を開けておく必要があるので、
> <b>`close()` までコネクションを握ったまま</b>です。
> `fetcher` だけ畳んで `DB` を畳まないと、<b>呼ばれるたびにプールから1本ずつ消えます</b>——
> SQL は成功し、例外も警告も出ないので、**プールが枯れるまで誰も気づきません**。
> 畳み忘れは実行の終わりに拾いますが（要件 F-D-16）、そのときは<b>エラーログが出ます</b>。
