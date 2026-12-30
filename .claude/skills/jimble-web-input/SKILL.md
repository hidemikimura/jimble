---
name: jimble-web-input
description: リクエストの値とアップロードを読むとき。bodyAll / bodyPath / bodyQuery / bodyForm、同じ名前の値が複数、DataConversionException、bodyFile、paging()。
---

# jimble の Web で入力を読む

全体の決まりと、ほかの skill への案内は `jimble-web`。

## 型を決めて読む（3.6.0。利用者の入力はまずこれ）

検査と取り出しに同じ定義を使い、書いた口からしか読まない。違反は全部まとめて 422（`{"validation": {"items[2].count": [...]}}`）。

```java
import io.jimble.web.input.*;   // Input / InputField / InputValues

static final InputField<Long> ID = InputField.int64("id").required().min(1L);
static final InputField<BigDecimal> PRICE = InputField.decimal("price", 10, 2).required();
static final InputField<String> TITLE = InputField.string("title").rule(new ValidationRule().textLengthMax(100));

InputValues in = Input.of(context.request()).path(ID).json(TITLE, PRICE).validate();   // query(...) / form(...) もある
long id = in.get(ID);           // 本文に {"id": 9} があってもパスの値（bodyAll() だと 9 になる）
```

- 任意の項目は、無い・`null`・空欄なら `get` が `null`。`in.get(PAGE, 1)` で取る。`0` は値。PATCH は `in.isSent(TITLE)`、区別は `state(...)`
- 一覧は `.multiple()`（範囲・規則はその前、`.count(1, 100)` はその後）、入れ子は `InputField.object("items", NAME, COUNT).multiple()`。名前に `.` や `[` は書けない
- **JSON の小数を桁のまま受けるのはこれだけ**（`bodyAll()` では `Double`）。DB を引く検査は、読んだあとに `ValidationRules`

## 入力を読む

| | 中身 |
| --- | --- |
| `bodyPath()` | パスパラメータ（`/users/{id}`） |
| `bodyQuery()` | クエリ文字列 |
| `bodyForm()` | フォーム / multipart |
| `bodyJson()` | JSON の本文 |
| `bodyAll()` | 全部重ねたもの（**path → query → form → json** の順で上書き） |

```java
Data input = context.request().bodyAll();
String title = input.getString("title");
```

**`Request` は `Data` ではない。**`context.request().getString("x")` は書けない（コンパイルエラー）。
値は `bodyAll()` / `body()` / `bodyQuery()` などから読む（`query()` はクエリの生の文字列）。
本文が `application/json` なのに読めなければ、`bodyAll()` などが **400 の `HttpException`** を投げる。
**512 段より深く入れ子になった JSON も 400**（2.2.4。読まずに断る）。

入れ子は `user.name=taro` でも `user[name]=taro` でも同じ。
`items[0].price` は添字、`items[].price` は末尾に追加。
**添字は 10,000 まで**（1回のリクエストで伸ばせる配列は合わせて 100,000 要素まで）。超えると 400（2.2.2）。
**キーの入れ子（`a.b.c` / `a[b][c]`）は 32 段まで**。超えると 400（2.5.2）。

**JSON の小数は `Double` で返る**（2.5.6。それまでは `Float`。`Double` に収まらなければ `BigDecimal`）。
`(Float) input.get("price")` は落ちる。`getDouble` / `getBigDecimal` で読む。

### クエリとフォームの値の型

| 送ったもの | `bodyQuery()` / `bodyForm()` | `bodyAll()` |
| --- | --- | --- |
| `?s=a` | `["a"]`（**1つでもリスト**） | `"a"` |
| `?s=a&s=b` | `["a", "b"]` | `["a", "b"]` |
| `?e=` | `[""]` | `""` |
| `?t[]=1` / `?b[0]=x&b[1]=y` | キーは `t[]` / `b[0]` のまま、値は `["1"]` / `["x"]` | `t=["1"]`（1つでもリスト）/ `b=["x", "y"]` |

- クエリとフォームは同じ形（値はいつも `List<String>`）。入れ子に組むのは `bodyAll()` だけ。JSON は書いたままの型で、最後に上書き
- **getter は、1つの値だけのリストをその値として読む**（`getString` は前から、`getInt` / `getLong` / `getBoolean` / `getDate` / `getEnum` などは 3.2.0 から。
  3.1.1 までは `bodyQuery().getInt("page")` が `?page=5` でも `DataConversionException` → 500）
- **同じ名前が2つ以上なら、`getString` は黙って先頭を返し、`getInt` などは `DataConversionException`（500）**。`get` は `List`
- **`get(...)` で受けて `instanceof String` で確かめない。**`bodyQuery()` では普通の `?status=published` も `List` なので、正しい値まで誤りになる。getter で読む
- 1つだけを受ける項目は、検査に **`single()`**（3.2.0。2つ以上・入れ子は 422。`jimble-web-validation`）を積む。
  決まった値と比べるだけ（`"published".equals(q.getString("status"))`）なら `getString` でよい（2つ以上でも先頭で比べて 500 にならない）
- 3.1.1 までで検査を通さずに読むなら、こう断る：

```java
static String one (Data in, String key) {   // 1つの値のリストはその値、2つ以上・入れ子は 422
	Object v = in.get(key) instanceof List<?> l && l.size() == 1 ? l.getFirst() : in.get(key);
	if (v != null && !(v instanceof String)) throw new HttpException(422, key + " は1つだけ指定してください");
	return v == null || ((String) v).isEmpty() ? null : (String) v;
}
```

### 読めない値

無いキー（キーが無い・空欄）は `getString` なら `null`、`getInt` なら `0`、`getBoolean` なら `false`。
「無い」と「0」を分けたいなら `getIntObject` か `isNull(key)`、既定値は `getInt("page", 1)`。
**あるのに読めない値（`"abc"`、int に `"1.5"`、真偽に `"yes"`）は `DataConversionException` → 500。**
黙って 0 にはならない。**利用者の入力は、getter で読む前に検査を通す**（`?id=abc` でも、先に `rules.validate(db, input);` を通せば 422 で返る。`?id=1&id=2` は `single()` が要る）。
キーが無い・空欄は 0 のままなので、必須は `required()` で落とす。

`paging()` は枠組みが寛容に読む（`?page=abc` は1ページ目）。
**`paging()` のあとに `paging(50)` を呼ぶと `IllegalStateException`。**件数を変えるなら最初から `paging(50)`。

**リクエストを `apply(Data)` / `setRow(Data)` / `valueRow(Data)` にそのまま渡さない**（隠れた列や `role` を当てられる。`jimble-db-write`）。
**JSON の配列や `a[]=` はそのままリストになる。**SQL の `eq` などに渡すと `SqlBuildException` なので、検査で弾く（`jimble-db-select`）。

### アップロード

ファイルは `bodyFile()`（項目名ごとに `UploadFile` のリスト。`bodyAll()` には載らない）。`UploadFile` は `io.jimble.util.convertor`。

- 日本語・`+`・`%`・`;` を含むファイル名も、送られたとおりに受け取る（2.5.1。それまでは日本語の名前が 400）
- **ファイルを選ばずに送った入力（`filename=""`）は捨てる**（`bodyFile()` に載らない。2.5.1）
- `fileName()` は最後の名前だけ、フォルダごとのアップロード（`webkitdirectory`）は `relativePath()`（`写真/2026/a.png`。2.5.1）
- `.` / `..` の段・空の段・制御文字・ドライブ指定（`C:evil.jsp`）・文字の向きを変える文字を含む名前は 400（2.5.2）。
  **それでも `fileName()` をそのまま保存先のパスにしない**（長すぎる名前や OS で使えない文字は入りうる）。
  `FileUtil.safeFileName(名前, 拡張子を含めるか, 置き換える文字)` を通す
- 上限を超えたら **413**（件数・1ファイル・合計・本文の `server.max_request_size`）。読めない multipart だけが 400。
  **部分は項目も含めて 1,000 個まで**（Helidon の固定値。`upload.max_files` は 1,000 以下でないと起動で落ちる。2.7.12）。
  2.7.11 までは、部分の数の超過と chunked の本文の超過が 400 で返っていた

詳しくは <https://jimble.io/ja/request-response.md> / <https://jimble.io/ja/upload.md>。検査（`ValidationRules`）は `jimble-web-validation`。
