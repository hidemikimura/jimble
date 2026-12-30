---
name: jimble-batch-run
description: 定期処理（cron）とバッチの入口の main を書くとき。DbScheduler、二重起動と複数台、終了コード、-Djimble.env / -Djimble.conf、BatchTables.install、バッチ管理画面。
---

# jimble のバッチを動かす

全体の決まりと、ほかの skill への案内は `jimble-batch`。バッチのクラスの書き方は `jimble-batch-write`。

```java
import io.jimble.batch.BatchExecutor;
import io.jimble.batch.BatchRegistry;
import io.jimble.batch.BatchResult;
import io.jimble.batch.BatchTables;
import io.jimble.batch.ExitCodePolicy;
import io.jimble.batch.scheduler.DbScheduler;
import io.jimble.mq.MqRegistry;
```

## 入口は自分で書く

**起動の順番がそのファイルに全部出る**のが決まり（原則1）。

```java
public class BlogBatch {

	public static void main (String[] args) {

		Bootstrap.load();                                 // 1. DB とテーブル（アプリ側のクラス）

		MqRegistry.add(NoticeExecutor::new);              // 2. MQ の Executor

		BatchRegistry.add(PostCleanupBatch::new);         // 3. バッチの登録
		BatchRegistry.add(MqWorkerBatch::new);
		BatchRegistry.sync(DBUtil.getMainDB());

		BatchResult result = BatchExecutor.start(args);   // 4. 実行

		DBUtil.stop();
		System.exit(result.exitCode(ExitCodePolicy.completed_only));   // isExecuted() ではない

	}

}
```

> **終了コードは `result.exitCode(方針)` で決める**（3.6.0。3.5 までは `result == BatchResult.completed ? 0 : 1`）。
> `completed_only` は成功だけ 0。`allow_skipped` は無効・同時実行数の上限・全停止のスキップも 0
> （登録漏れ・マスタに無い・`invalid_args` は 0 にしない）。成功かどうかは `isSuccess()`。
> **`isExecuted()` は「走ったか」で、失敗でも `true`**（`jimbleCheck` の J305）。

```bash
java -Djimble.env=prod -cp app.jar blog.BlogBatch class=blog.batch.PostCleanupBatch days=30
```

- **環境は `-Djimble.env` で決める。引数の `env=` では変わらない**（設定はその前に読み終わっている）。
  `env=` を渡して、いま動いている環境と違えば `IllegalArgumentException` で止まる
- 環境は変えずに、読む設定ファイルだけ替えるなら `-Djimble.conf=application.batch`
  （クラスパスの `application.batch.conf` だけを読む。見つからなければ起動時に落ちる。2.5.3）

## バッチのテーブル

**バッチのテーブル（`batch_master` / `batch_history` / `batch_execute_info`）はマイグレーションでは作らない。**
`BatchTables.install(db)` が作る（無ければ作り、版が古ければ上げる）。**`DBUtil.load(...)` のあと、
`BatchRegistry.sync(...)` より前**に呼ぶ。サンプルは `Bootstrap.load()` の中で呼んでいる
（バッチ管理画面を載せる Web でも要るため）。`Bootstrap` に入れないなら、バッチとスケジューラの入口で
`Bootstrap.load()` のすぐあとに呼ぶ。

```java
Bootstrap.load();                                  // DBUtil.load まで
BatchTables.install(DBUtil.getMainDB());          // バッチのテーブル
BatchRegistry.add(PostCleanupBatch::new);
BatchRegistry.sync(DBUtil.getMainDB());
```

呼び忘れると **`sync()` が `IllegalStateException` を投げて起動が止まる**（メッセージに `BatchTables.install` が出る）。

`DbScheduler` の依頼を積む MQ の表（**`mq_scheduler`**）と、アプリの MQ の表は、codegen が自動では外さない。
`codegen.exclude_tables` に完全一致で1つずつ並べる（ワイルドカード不可。`jimble-db-migration` の skill）。

**jooby_base から移した `batch_master` や MQ の表を使うなら 2.5.9 以上にする。**2.5.8 では列が足されず、
起動は通るのに **cron のバッチがどれも走らない**（cron の回ごとに「この回を走らせてよいか確かめられませんでした」とエラーログ）。
MQ の表に `traceparent` が無いと**積むときに失敗する**。2.5.9 は起動時に足りない列を足す。

## cron で回す（常駐スケジューラ）

cron で回すなら、`DbScheduler` を入口にした**常駐プロセスを別に立てる**。

```java
new DbScheduler().start(noticeQueue);      // アプリの MQ も一緒に回る
```

Web・バッチ・スケジューラの**3つの入口が同じ `Bootstrap.load()` を呼ぶ**形にする（中身は `Startup.named("app").step(...)` に走らせる順で書く。`execution.md`）。

**二重起動は `allowConcurrentExecutionCount()`（既定1本。0 以下は上限なし）。**
サーバーが複数台でも DB のテーブルで排他するので、**cron の1回で走るのは同時実行数まで**
（2.5.8。既定の 1 なら1台だけ、0 なら台数分）。2.5.7 までは、すぐ終わるバッチが同じ回に台数分走ることがあった。
`batch_master` に足す列（`last_fired_at` / `fire_count` / `status_before_nothing`）は `BatchTables.install` が起動時に足す。
**回を取った台は譲らずに走らせる**（2.7.14。2.7.13 までは忙しい台が空いている台に譲ろうとして、その回がどの台でも走らないことがあった）。
空いている台に寄せるのは、回を取りにいく前に忙しい台が待つことで行う（`scheduler.claim_stagger`。既定 1 秒 × いちばん少ない台より多い本数、上限 5 秒。`0s` で待たない）。寄るのは「たいてい」で、回は消えない。
**DB が止まって戻ったあとの回で 2 本目が起動したら、心拍が途切れていた 1 本目が数え直して退く**（2.7.18。中断の指示が立つ）。2.7.17 までは止まるたびに 1 本ずつ増えた。
**長く回るバッチはループで `isCancelOrder()` を見る**（見ないと退けず、終わるまで 2 本走る）。

## バッチ管理画面

- `jimble-batch-manager` を入れて `install(BatchManagerController::new)`、`batch_manager.enabled = true` と `batch_manager.username` / `password` を書く
  （既定は無効。ユーザー名かパスワードが空だと組み込まず、エラーログだけ出る。Basic 認証は組み込み）
- **書き換える API は `Content-Type: application/json` でしか受けない**（2.2.3。CSRF 対策。フォームは 415）。
  スクリプトから叩くなら JSON で送る。Basic 認証の失敗は `Lockout` で数え、超えると 429
- **一覧（`/api/history`・`/api/master`）はカーソル型**（3.1.2）。`page` は読まず、総件数も返さない。
  応答の `next` / `previous` を次の要求の `after` / `before` に渡す（`per` は 1〜100。外れると 400）

詳しくは <https://jimble.io/ja/batch.md> / <https://jimble.io/ja/deploy.md> / <https://jimble.io/ja/config.md>（`batch.*`）。
