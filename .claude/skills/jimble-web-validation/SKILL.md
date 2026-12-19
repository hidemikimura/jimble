---
name: jimble-web-validation
description: jimble の Web で利用者の入力を検査するときに使う。ValidationRules（validate は void・422 の形・errors）、明細の一覧の検査、required と空の配列、部分更新の insertRequired、値は1つだけ（single()）、422 から落とす秘密の項目、url / email の長さ、error(...) と 422 を含む。
---

# jimble の Web で入力を検査する

入力の読み方（bodyAll など・値の型）は `jimble-web-input`。全体の決まりは `jimble-web`。

```java
new ValidationRules()
	.put(Post.title, new ValidationRule().required().textLengthMax(100))
	.put(Post.category_id, new ValidationRule().required().single().integer(1, 9999))
	.validate(db, input);                  // 通らなければ ValidationException（422）。戻り値は無い

long categoryId = input.getLong(Post.category_id);   // 検査を通したあとなら、読めない値・2つの値で 500 にならない
```

- **`validate(...)` は `void`。**`Data errors = rules.validate(...)` と書かない。通らなければ `ValidationException`（`HttpException` の子、422）を投げ、
  枠組みが `{"validation": {項目: [メッセージ]}}`（と入力値）で返す。自分で `if` を書かない
- **エラーの一覧が欲しいときだけ `errors(db, input)`**（`Data`。空なら通った）。本文を自分で作るならこちら
- 明細などの一覧は `validate(db, list)` / `errors(db, list)`（エラーのある行だけ、1始まりの `index` つき。`validate` の 422 は `{"rows": [...]}` を包む）
- **規則はリストの要素を1つずつ見る。**`?age=5&age=6` は `integer()` を通り、あとの `getInt("age")` が `DataConversionException`（500）。
  **1つの値だけを受ける項目には `single()` を積む**（3.2.0。2つ以上・入れ子を 422 の `Single` で落とす。1つの値だけのリスト `["5"]` は通す。必須にはしない）
- **`required()`（= `empty()`）はキーが送られてこなくても失敗する。**ほかの規則は空を通すので、必須には `required()` を積む。
  **空の配列（`{"name": []}`）も「値が無い」として見る**（2.2.3。それまでは1度も検証されず、必須も素通りした）
- **部分更新（PATCH）の規則に `required()` を付けると、送られてこない項目で 422 になる。**
  「登録のときだけ必須、更新は送られた項目だけ見る」は `insertRequired()` と `insertRequestChecker(...)`（登録かどうかを決める）
- `ValidationExecutor`（ルートに積む検査）も同じ 422 の形。こちらは `addError(...)` で積み、`error` は通らず `onCancel` で返す
- **422 に載せる入力値から、名前に `password` / `secret` / `token` などを含む項目を落とす**（2.2.4。リストの中の `users[0][password]` も落とすのは 2.5.2 から。64 段より深いところは写さない）。
  入力し直してもらう画面で、パスワードの欄を 422 の本文から埋め戻すことはできない
- **`url()` は 1,024 文字、`email()` は 254 文字まで**（2.2.4。超えたら検証の誤り）
- `error(...)` が `ValidationException` にも本文を組むと 422 の `{"validation": ...}` が消える（`jimble-web-response` の「エラー」）

詳しくは <https://jimble.io/ja/validation.md>。
