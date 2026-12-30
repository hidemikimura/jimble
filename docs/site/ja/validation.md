---
title: 検証とページング
summary: ValidationRule / ValidationExecutor と、page・per の読み方
section: 基本
order: 4
---

# 検証とページング

## 検証は3段ある

| 段 | クラス | 何をするか |
| --- | --- | --- |
| 1項目 | `ValidationRule` | 「空でない」「1〜120 の整数」を積む |
| 1リクエスト | `ValidationRules` | 列ごとにルールを結びつけ、まとめて回す。`validate` は失敗したら **422 の例外** |
| 1ルート | `ValidationExecutor` | 失敗したら**後続の処理を止めて 422 を返す** |

下だけ、上だけ、どちらでも使えます。

## ルールを組み立てる

```java
ValidationRule rule = new ValidationRule()
	.empty()
	.textLengthMax(100);
```

積んだ順に走り、**最初に落ちたところで止まります**（1項目につきエラーは1件）。

| 分類 | メソッド |
| --- | --- |
| 必須 | `empty()` / `required()`（同じもの） |
| 文字数 | `textLength(min, max)` / `textLengthMin(min)` / `textLengthMax(max)` |
| バイト数 | `textByteLength(min, max[, charset])` / `textByteLengthMin` / `textByteLengthMax`（既定 UTF-8） |
| 数値 | `integer()` / `integer(min, max)` / `integerMin` / `integerMax` / `number()` / `number(min, max)` / `numberMin` / `numberMax` |
| 型を決めた数（3.6.0） | `int32()` / `int32(min, max)` / `int64()` / `int64(min, max)` / `decimal()` / `decimal(precision, scale[, min, max])` |
| 形式 | `bool()` / `email()` / `url()` / `domain()` / `date()` / `date(format)` / `regex(regex)` / `enumType(Class)` |
| 文字種 | `characterType(CharacterType[])` / `characterType(Character[])` / 両方 |
| 自作 | `custom(IValidator)` |
| 分岐 | `insertRequired()` |
| 値の数 | `single()`（3.2.0） / `multiple()`（3.6.0） |

> [!NOTE]
> **`integer()` は long の範囲まで通します。**`"2147483648"` は検査を通り、そのあとの `getInt` が落ちます（500）。
> `getInt` で読む項目には **`int32()`**、`getLong` には `int64()`、`getBigDecimal` には `decimal()` を積んでください（3.6.0）。
> 通った値は、対応する getter で必ず読めます。この3つは `single()` も兼ねるので、一覧で受けるなら続けて `multiple()` を積みます。
> 読む場所まで決めるなら、下の「型付きの入力」を使います。

> [!NOTE]
> **`empty()` 以外は、空を通します。**
> `textLengthMax(100)` は「入っているなら 100 文字以内」という意味で、
> 空文字や `null` はエラーにしません。**必須は必ず `empty()` で書いてください。**
> `empty()` は**キーごと送られてこないときも**落とします。

> [!NOTE]
> **規則はリストの要素を1つずつ見ます。**
> `?age=5&age=6` は `integer()` を通り、そのあと `getInt("age")` が `DataConversionException`（500）になります。
> **1つの値だけを受ける項目には `single()` を積んでください**（3.2.0）。2つ以上の値と入れ子を 422（種別 `Single`、文言「値は1つだけ指定してください」）で落とします。
> 1つの値だけのリスト（`["5"]`）は通し、空や送られない値も通します（必須にはしません）。

> [!NOTE]
> **形の検証は、値の全体と突き合わせます。**
> `email()` `url()` `domain()` `regex(...)` `characterType(...)` は、
> **中にそれらしい文字列が入っているだけでは通りません**——
> `こんにちは a@example.com です` は `email()` で落ちます。
> `regex("[0-9]{4}")` は「全体が4桁の数字」の意味なので、
> **部分一致させたいときは `.*` で挟んでください。**

> [!NOTE]
> **`email()` は、メールを送る側（simplejavamail の既定の検査）が断る形を通しません。**
> 通したアドレスへ送れずに、MQ のやり直しが重なることを防ぐためです。
> ローカル部はドットが続かず、最初と最後に来ません（`a..b@`・`.a@`・`a.@` は落ちます）。
> ドメインのラベルは英数字とハイフンで、最初と最後はハイフンではなく、63 文字までです。最後のラベルは数字だけではいけません。
> 通す文字は送る側より狭く、英数字と `+ _ % - .` だけです（引用符・空白・`Name <a@…>`・日本語は落ちます）。全体は 254 文字までです。

> [!NOTE]
> **`bool()` が通すのは `true` / `false` / `1` / `0` だけです**（大小は問いません）。
> `yes` や `はい` は落ちます——**読み出し側が同じ規則で読む**ので、
> ここを広げると「はい」と答えた人が `false` として保存されます。

> [!WARN]
> **`date()` と `date(format)` は「読めるかどうか」しか見ていません。**
> `2026-13-01`（13月）も `2026-02-31`（2月31日）も、
> `2026-09-12x`（後ろにゴミ）も **通ります**。
> `date()` は DB の読み出しやリクエスト変換と同じ共通変換を通っているためです。
> **暦として正しいことまで見たいときは、`regex(...)` を重ねるか `custom(...)` を書いてください。**

## 列にまとめる

```java snippet=validation
```

- **項目をまたいだエラーは全部集めます**（1件ずつ言われるのが、入力し直す人にはいちばん困るため）
- **送られてこなかった項目は、`empty()`（`required()`）を積んだルールだけ落とします。**ほかのルールは見ません
- `insertRequired()` を付けたルールは「登録のときだけ必須、更新は送られたときだけ見る」です（下の「登録のときだけ必須」）
- 1つの列に配列が来たら、要素ごとに回します
- `put(rule)`（列なし）で、項目に紐づかない相関チェックも書けます。どの列の誤りかは `InvalidInputException` で決めます（下の「検証器を自作する」）。決めなければ項目名は `unknown` です

### 検証器を自作する

`custom(...)` は、**入力の誤りなら `false`** を返します。理由や列を添えたいときは `InvalidInputException` を投げます（3.6.0）。文言は 422 の本文にそのまま載ります。

```java
rules.put(new ValidationRule().custom((db, req, insert, value) -> {
	if (req.getInt("start") >= req.getInt("end")) {
		throw new InvalidInputException(Event.end, "終わりは始まりより後にしてください");
	}
	return true;
}));
```

**ほかの例外は、入力の誤りとして扱いません**（3.6.0）。

| 検証器が出したもの | 結果 |
| --- | --- |
| `false` / `InvalidInputException` | 422 |
| `DataConversionException`（**リクエストの値**を `req.getInt(...)` などで読めなかった） | 422（その項目の誤り） |
| `ValidationException`（中で別の `rules.validate(...)` を回した） | 422（中のエラーを重ねる） |
| ほかの `HttpException`（403 など） | そのまま |
| そのほか（検証器のバグ、DB の失敗、DB の行を読めなかった `DataConversionException`） | **500**。`ValidatorFailedException` に項目・検証器・元の例外が入り、実行 ID つきでログに出る |

> [!WARN]
> 3.5 までは、検証器のバグも DB の失敗も 422（「検証できませんでした」）になり、原因がどこにも残りませんでした。
> **`Integer.parseInt(...)` の `NumberFormatException` などを 422 の代わりに使っていた検証器は、`false` を返すように直してください。**
> 直すまでのあいだは `validation.internal_error = "invalid"` で 3.5 までの 422 に戻せます（原因は ERROR でログに出ます）。
> 対象列の無い `put(rule)` が `false` を返しても素通りしていたのも直しました。こちらは設定では戻りません。

### 生のエラーの形

`errors(...)` が返すのは**文言ではありません。**「どの種別で落ちたか」と「そのときの設定」です。

```java
{ "validation_type": Empty, "validation_setting": {}, "input": "" }
```

これを人が読む形に変えるのが `ValidationMessages.toMessages(errors)` で、
**項目名 → メッセージの一覧**になります。

```json
{ "title": ["入力してください"], "age": ["1 以上 120 以下の整数で入力してください"] }
```

> [!TIP]
> 文言を持たずに種別で返しているので、**同じ検証結果を日本語にも英語にも API のコードにも変えられます。**

### 文言を差し替える

```java snippet=validation-message
```

> [!TRAP]
> `ValidationMessages` は **static でグローバル**です。テストで差し替えたら
> `finally` で `ValidationMessages.reset()` してください。
> 忘れると、**あとから走ったテストだけが落ちます。**

## 型付きの入力（Input）

**検査と取り出しに同じ定義を使う**読み方です（3.6.0）。項目を `InputField` で決め、**どこから読むか**を書きます。

```java snippet=typed-input
```

- **口を混ぜません。**`bodyAll()` は path → query → form → json の順に上書きするので、`/items/1` に `{"id": 9}` を送ると id は 9 です。`path(ID)` はパスだけを見ます
- 違反は全部まとめて 422 です。項目名は位置つき（`items[2].count`）で、本文の形は `ValidationRules` と同じです
- 項目は変えられない値なので、`static final` で持って使い回します。`in.get(...)` には読むときに渡したものを渡します

| 作る | 取り出す型 |
| --- | --- |
| `InputField.string(名前)` | `String` |
| `InputField.int32(名前)` / `int64(名前)` | `Integer` / `Long` |
| `InputField.decimal(名前)` / `decimal(名前, precision, scale)` | `BigDecimal`（JSON の小数も double を通さず、書かれた桁のまま） |
| `InputField.bool(名前)` | `Boolean` |
| `InputField.object(名前, 項目...)` | `InputValues`（入れ子） |

| 条件 | 意味 |
| --- | --- |
| `required()` | 必須 |
| `range(min, max)` / `min` / `max` | 範囲（両端を含む。整数と小数） |
| `rule(ValidationRule)` | 文字数・メール・enum など、既存の規則を当てる（`db` は渡らない） |
| `multiple()` / `count(min, max)` | 一覧にする / 件数。範囲と規則は `multiple()` の前に書く |

無い値は、こう分かれます。

| 送ったもの | `state(field)` | 任意の `get(field)` | `required()` |
| --- | --- | --- | --- |
| キーが無い | `MISSING` | `null` | 422 |
| `null`（JSON） | `NULL` | `null` | 422 |
| `""` | `BLANK` | `null` | 422 |
| `0` / `false` | `VALUE` | `0` / `false` | 通る |
| `[]`（`multiple()`） | `VALUE` | 空の一覧 | 422 |
| 同じ名前が2つ | — | 422（`multiple()` なら一覧） | 422 |

任意の項目は `in.get(PAGE, 1)` と既定値つきで取ります（`int page = in.get(PAGE)` は、送られてこないと落ちます）。
部分更新では `in.isSent(TITLE)` で「送られてきたか」を見ます。
明細は `InputField.object("items", NAME, COUNT).multiple().count(1, 100)` です。

> [!NOTE]
> `ValidationRules` の `decimal()` も同じ変換ですが、**`bodyAll()` に入った JSON の小数は、もう `Double` です**（17 桁ほど）。
> 桁を落とせない金額などは `Input` の `json(...)` で読んでください。

## 止めるか、一覧を受け取るか

| メソッド | 通らなかったとき |
| --- | --- |
| `rules.validate(db, data)` | **`ValidationException`（422）を投げて止まる**。戻り値は無い |
| `rules.errors(db, data)` | エラーの一覧（`Data`）を返す。止めない。通れば空 |

ふつうは `validate` を文として書きます。

```java
rules.validate(db, context.request().bodyAll());   // 通らなければここで 422
db.insert(...);
```

何もしなければ枠組みが **422** で返し、本文は `{"validation": {"項目名": ["メッセージ"]}}` **＋ 送られてきた入力値**です
（`ValidationExecutor` と同じ形）。例外なので `error(...)` フックは通ります（[エラー処理](./errors)）。
`ValidationException` は `HttpException` の子で、`errors()` で一覧を取り出せます。

一覧を見て自分で分岐したいときは `errors(...)` です。複数の束をまとめるなら `Validator.validate(db, data, rules...)` / `Validator.errors(db, data, rules...)` です。

## 登録のときだけ必須

```java snippet=validation-insert-required
```

「登録リクエストかどうか」の判定は `insertRequestChecker` に渡します。
同じ判定が各バリデータの `isInsertRequest` にも届きます。

## 複数行を検証する

```java snippet=validation-list
```

**エラーのある行だけ**返り、各行に `index` が入ります（**1 始まり**）。

`validate(db, list)` は、通らない行が1つでもあれば `ValidationException` です（例外の `errors()` は `{"rows": [...]}`）。
422 の本文は `{"validation": {"rows": [{"index": 2, "name": ["入力してください"]}]}}` です（3.5 までは `{"validation": {}}` と空でした）。

## ルートにかける

`ValidationExecutor` を継承して `validate` だけ書きます。

```java snippet=validation-executor
```

ルートでは**いちばん先に積みます。**

```java snippet=validation-executor-route
```

失敗すると、こうなります。

| | |
| --- | --- |
| ステータス | **422** |
| 本文 | `{"validation": {"項目名": ["メッセージ"]}}` **＋ 送られてきた入力値** |
| 後続の Executor | **実行されない**（捨てられる） |
| `error(...)` フック | **通らない**（例外を投げていないため。[エラー処理](./errors)） |

`ValidationRules` の結果をそのまま積むこともできます。

```java
addErrors(rules.errors(db, context.request().bodyAll()));
```

> [!NOTE]
> 1.x の `validate(...)` は一覧を返すだけで、戻り値を捨てるとエラーがあっても素通りしていました。
> 2.0 で `void` にし、通らなければ例外にしました。一覧が要るところは `errors(...)` に書き換えます（[2.0 への移行](./migrate-2)）。

> [!NOTE]
> `ValidationExecutor` は **`WebContext` をフィールドに持ちません。**
> `validate(WebContext)` の引数で受け取ります。
> インスタンスを使い回したときに、**前のリクエストのコンテキストに書き込む**事故を避けるためです。

> [!WARN]
> **列定義からルールは自動生成されません。**
> 生成されたテーブルクラス（`Post.title` など）が持っているのは
> 型・NULL 可否・主キーだけで、**varchar の桁数を持っていません。**
> `textLengthMax` を自動で導く材料が無いので、ルールは手で書きます。

## ページング

### リクエストから読む

```java
Paging paging = context.request().paging();
```

| | |
| --- | --- |
| 読むキー | `page` / `per` |
| 既定 | `page = 1`、`per = 10` |
| 上限 | `paging.max_per`（既定 200）。**超える指定は上限に丸めます** |
| 全件 | `per=all`。**上限が効くので、既定では 200 件までです**（`paging.max_per = 0` で本当に全件） |
| キー名の変更 | `paging.name_page` / `paging.name_per`（設定） |
| 数値でない値 | 無視して既定を使います |

`context.request().paging(20)` と書けば、`per` が来ていないときの既定を変えられます。
`Paging` は1リクエストに1つで、最初に作ったものを使い回します。**先に `paging()` を呼んだあとで `paging(50)` と違う件数を渡すと `IllegalStateException` です**。件数は最初の1回で渡してください。

### SELECT にかける

```java snippet=paging-select
```

`selectListWithRowCount` が**総件数の COUNT も投げます。**
COUNT 文は FROM / WHERE / GROUP BY / HAVING だけを写すので、
SELECT 句や ORDER BY、LIMIT には影響されません。

> [!TRAP]
> **総件数を数えるのは `selectListWithRowCount` だけ**です。
> ふつうの `selectList(builder)` では `paging.totalCount()` が 0 のままで、
> **ページャが「1 / 1 ページ」になります。**

> [!WARN]
> 生 SQL 版（`selectListWithRowCount(sql, params...)`）は `Paging` を触りません。
> 自分で `paging.set(response.list.size(), response.rowCount)` を呼んでください。

### 取れるもの

| メソッド | 中身 |
| --- | --- |
| `page()` | 現在ページ |
| `per()` | 1ページの件数 |
| `perAll()` | 全件指定だったか |
| `totalCount()` | 総件数 |
| `maxPage()` | 総ページ数（**最低 1**） |
| `start()` | このページの先頭が何件目か（**1 始まり**） |
| `count()` | このページで実際に取れた件数 |

> [!NOTE]
> **「次がある / 前がある」のメソッドはありません。**
> `page() > 1` と `page() < maxPage()` で判定してください。
> 大きい一覧で後ろのページが遅いときは、総件数を数えずに「次があるか」を返すキーセット方式（`db.selectKeyset`）を使います。[SQL DSL](./sql) を見てください。

### レスポンスに載る

`context.request().paging()` を**呼んだ時点で**レスポンスに載ります。自分で詰め直す必要はありません。

```json
{
  "rows": [ ... ],
  "paging": { "page": 2, "per": 10, "perAll": false,
              "maxPage": 3, "totalCount": 25, "start": 11, "count": 10 }
}
```

テンプレートからも同じものが見えます（`${paging.page()}`）。

### 気をつけること

> [!TRAP]
> **`per` に上限がありません。**`?per=100000` を送られると
> `LIMIT 100000` がそのまま出ます。外に公開する一覧では、
> `paging(...)` の前後で自分で上限を決めてください。

範囲外のページ（`?page=999`）はエラーにならず、**0 件が返ります。**
