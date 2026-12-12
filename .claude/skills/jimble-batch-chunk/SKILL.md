---
name: jimble-batch-chunk
description: jimble で大量の行を分けて確定するバッチ（チャンク処理）を書くときに使う。AbstractChunkBatch（reader / process / write・chunkSize・execute は final）、1回の write が1トランザクション・中断はかたまりの切れ目、KeyPagingReader（カーソルを使わない・キーの決まり）、reader と write の DB を混ぜない、店の DB ごとに回す（db(BatchArgs) の差し替え）、write の中で SQL の失敗を catch しない、を含む。
---

# jimble のチャンク処理（大量の行を分けて確定する）

全体の決まりと、ほかの skill への案内は `jimble-batch`。`AbstractBatch` の書き方・登録（`sync()`）・cron は `jimble-batch-write`。

```java
import io.jimble.batch.AbstractChunkBatch;
import io.jimble.batch.BatchArgs;
import io.jimble.batch.KeyPagingReader;
import io.jimble.db.DB;
import io.jimble.util.data.Data;

import java.util.Iterator;
import java.util.List;
```

## 書く

100万件を1トランザクションで抱えたくないときは `AbstractChunkBatch<T>`。
**読む → 加工する → まとめて書く**を `chunkSize()` 件ごとに確定する。

```java
public class RequestArchiveBatch extends AbstractChunkBatch<Data> {

	@Override public String batchName () { return "古い申請の書庫入れ"; }
	@Override public int chunkSize ()    { return 500; }

	@Override
	protected Iterator<Data> reader (BatchArgs args, DB db) {

		return KeyPagingReader.of("id", 0L, chunkSize(), (lastKey, limit) -> db.selectList("""
			SELECT id, amount FROM request WHERE status = ? AND id > ? ORDER BY id ASC LIMIT ?
			""", "approved", lastKey, limit));

	}

	@Override
	protected Data process (Data item) {
		return item.getLong("amount") == 0 ? null : item;   // null なら書かない
	}

	@Override
	protected void write (List<Data> items, DB db) {
		for (Data item : items) {
			db.update("UPDATE request SET status = 'archived' WHERE id = ?", item.getLong("id"));
		}
	}

}
```

- **1回の `write()` が1トランザクション**。SQL の失敗は例外のまま抜けさせる
- **中断はかたまりの切れ目で見る。**`isCancelOrder()` を自分で呼ぶ必要はない
- `execute()` は `final`。触るのは `reader()` / `process()` / `write()` の3つだけ
- 登録・`cron()`・設定・引数は `AbstractBatch` と同じ（`BatchRegistry.add(RequestArchiveBatch::new)`。`jimble-batch-write`）
- 途中で落ちたら**そのかたまりだけ戻して、バッチ全体を失敗にする**（黙って次へ進まない）
- **店の DB ごとに回すなら `db(BatchArgs args)` を上書きする**（2.7.8。既定は主）。`DBUtil.getDB(args.cliArgs().getString("data_source"))` のように引数で選び、
  **1 回の実行で1つのデータソース**（実行の記録・失敗・再開の位置がデータソースごとに分かれる）。実行の記録は主に書く

> **`reader()` の `db` と `write()` の `db` は別のインスタンス。渡されたものを使う（混ぜない）。**
> 同じ `DB` で読んでいると、**最初のかたまりを確定した時点で読みかけが死ぬ**
> （トランザクションを閉じるとコネクションがプールへ返るため）。

> **カーソル（`selectListWithFetcher`）ではなく `KeyPagingReader` を使う。**
> カーソルは開いているあいだコネクションを1本押さえ続ける。数時間のバッチでは効いてくる。
> キーは**一意で、`ORDER BY` と揃っていて、走っているあいだ書き換わらない**列にする。

> **`write()` やトランザクションの中で SQL の失敗を `catch` して続けない。**続けても確定は
> `TransactionException`（`DB_004`）で断られ、そのかたまりは巻き戻る。1件ずつ飛ばしたいなら、失敗しない形に先に弾く
> （`onDuplicateKeyUpdate` や存在確認）。

詳しくは <https://jimble.io/ja/batch.md>（チャンク）。
