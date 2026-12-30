---
name: jimble-db-template
description: jimble で形の決まった SELECT を、値だけ差し替えて使い回すときに使う。SQL.template と bind、値の印（Dsl.param・Dsl.params）を置ける場所、null と空の一覧を渡せないこと、渡したビルダーをそのあと使わないこと、ページング（limit / offset の印）、向かない文を含む。
---

# jimble の SELECT の template

条件の書き方と、ふつうの引き方は `jimble-db-select`。

## 形の決まった SELECT（`SQL.template`。3.0.0）

要求のたびに同じ形（値だけ違う）で引く SELECT は、形を一度だけ作って値を差し替える。SQL の字面は方言ごとに 1 回だけ作る。

```java
static final SelectTemplate POST_BY_ID = SQL.template(SQL.select()
	.from(Post.instance())
	.where(Post.id.eq(Dsl.param("id"))));                  // 値の場所
static final SelectTemplate POSTS_IN = SQL.template(SQL.select()
	.from(Post.instance())
	.where(Post.id.in(Dsl.params("ids"))));                // in / not_in の値の並び

Optional<Data> post = db.select(POST_BY_ID.bind("id", id));
List<Data> posts    = db.selectListCached(POSTS_IN.bind("ids", ids));
```

- 出る SQL・パラメータ・結果の形（テーブル名でネスト）・キャッシュのキーは、同じ形のビルダーと同じ。`select` / `selectList` / `selectCached` / `selectListCached` に渡せる
- **`bind` に `null` と空の一覧は渡せない**（`SqlBuildException`。`eq(null)`・`in(空)` と同じ理由）。名前の過不足と、列などの SQL の部品も例外
- **列の型と合わない値も `bind` で `SqlBuildException`**（3.4.0。決まりは `jimble-db-select`）
- **`starts_with` / `contains` / `ends_with` に印は置けない**。`like(Dsl.param("q"))` にして `%` を付けた値を bind する
- **`Dsl.param` / `Dsl.params` は template の中でだけ。**印を置いたビルダーをそのまま投げると `SqlBuildException`
- **`SQL.template(...)` に渡したビルダーはそのあと使わない**（FROM や条件の部品を分け合う）。`SQL.template(SQL.select()...)` とその場で組む
- 条件で WHERE を足したり足さなかったりする文には使わない（形が毎回変わる）。ビルダーで書く
- **ページングは `limit(Dsl.param("per"))`・`offset(Dsl.param("skip"))`**（3.0.2）。`bind` には 0 以上の整数（負・小数・文字列・`null` は `SqlBuildException`）。全件（`perAll()`）と件数（`Dsl.count()`）は別の template を作る。`offset` だけに印を置いて `limit` が無いと作るときに例外

詳しくは <https://jimble.io/ja/sql.md>。
