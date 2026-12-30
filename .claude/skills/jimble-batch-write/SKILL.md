---
name: jimble-batch-write
description: バッチのクラスを書いて登録するとき。AbstractBatch、設定と引数、BatchRegistry と sync() の順番、中断（isCancelOrder）。大量の行を分けて確定するなら jimble-batch-chunk。
---

# jimble のバッチを書く

全体の決まりと、ほかの skill への案内は `jimble-batch`。入口の `main` とスケジューラは `jimble-batch-run`。

```java
import io.jimble.batch.AbstractBatch;
import io.jimble.batch.BatchArgs;
import io.jimble.batch.BatchRegistry;
import io.jimble.util.data.Data;
```

## バッチを書く

```java
public class PostCleanupBatch extends AbstractBatch {

	@Override public String batchName () { return "記事の掃除"; }
	@Override public String cron ()      { return "15 3 * * *"; }   // 5フィールド。書けばスケジューラが拾う

	@Override
	public Data defaultBatchSettings () {
		return new Data().putData("days", 30);      // 設定の初期値
	}

	@Override
	public void execute (BatchArgs args) {

		long days = args.cliArgs().containsKey("days")   // 引数があればそちら
			? args.cliArgs().getLong("days")
			: settings().getLong("days");                // 無ければ DB に入れた設定

		while (!isCancelOrder()) {                   // 長い処理では必ず見る
			// 1件ずつ処理する
		}

	}

}
```

- **cron で回すのに要るのは `cron()` だけ**（`isEnableScheduler()` は既定で `true`）。
  **`isScheduler()` は `true` にしない**——スケジューラ自身の印で、`true` にすると `sync()` が飛ばし、マスタに行ができない（スケジューラから見えない）
- `settings()` は DB の設定（初期値は `defaultBatchSettings()`。管理画面から変えられる）
- `args.cliArgs()` に `key=value` で渡したものが入る（メソッド。フィールドではない）
- 失敗は例外で抜ければよい（SQL の失敗も `SqlExecuteException` で抜ける）。履歴は `error` になる
- **`settings()` / `args.cliArgs()` は人が入れた値。**`getLong("days")` は読めない値（`"abc"`）で `DataConversionException`、
  バッチが失敗になる（黙って 0 にはならない）。キーが無い・空なら 0 のままなので、0 を「未設定」として扱うなら自分で分ける

## 登録する。順番が効く

```java
BatchRegistry.add(PostCleanupBatch::new);
BatchRegistry.add(MqWorkerBatch::new);
BatchRegistry.sync(DBUtil.getMainDB());        // ← 登録が全部済んでから
```

> **`sync()` を登録より先に呼ぶと、全部の行が `status = nothing` になる。**
> 「1つも登録されていない」を「全部消えた」として扱うので、
> **スケジューラが何も回さなくなる。**例外も警告も出ない。
> **バッチを持たないアプリは `sync()` を呼ばない。**
>
> **`nothing` になった行は、登録した版で `sync()` すると元の状態に戻る（3.1.1）。**
> 新旧の版が同時に動くリリース・版を戻したときに、古い版（そのバッチを登録していない版）の起動で `nothing` になる。
> 戻す先は `nothing` にする前の状態（`status_before_nothing` 列）で、**無効にしていたバッチは無効のまま戻る**。
> 前の状態が分からない行（3.1.1 以上が一度も起動しないうちに `nothing` になった行）だけは `enable` に戻り、WARN が出る。
> 3.1.1 以上が一度起動していれば、そのあと古い版（3.1.0 以前）の起動で `nothing` になった行も前の状態に戻る。
> `enable` / `disable` の行の `status` は `sync()` で変わらない。
> **3.1.0 までは戻らなかった**（`sync()` の upsert が `status` を書かない）。手で戻すなら SQL で `status = 'enable'`。

> **コードの `cron()` / `allowConcurrentExecutionCount()` / `defaultBatchSettings()` が効くのは、最初に行を作ったときだけ。**
> あとで書き換えても変わるのは `default_cron` などの `default_*` 列で、動くときに見る
> `cron` / `allow_concurrent_execution` / `settings` は変わらない。
> `cron` と `settings` は管理画面で、同時実行数は SQL で変える。

> **`batch_master` を別のアプリと共有しない。**
> 消えた判定はクラス名でやるので、同じテーブルを見るアプリが2つあると
> **お互いの行を `nothing` にし合う。**

## 中断できるようにする

```java
while (!isCancelOrder()) { ... }
```

管理画面から中断を押すと `true` になる。
**見ていないバッチは止められない**（チャンクは自動）。
`AbstractBatch` の外（Domain 層など）からは `Context.current(BatchContext.class).isCancelOrdered()` で同じ指示が見られる。

## 並べて走らせる

```java
import io.jimble.util.thread.VirtualThreadManager;

try (VirtualThreadManager threads = new VirtualThreadManager(4)) {   // 同時に4本まで
	Future<Integer> a = threads.submit(() -> importFrom("a"));
	Future<Integer> b = threads.submit(() -> importFrom("b"));
	threads.joinOrThrow(Duration.ofMinutes(10));     // 1つでも失敗・時間切れなら例外（3.6.0〜）
	Log.info("取り込みました: %d 件".formatted(a.resultNow() + b.resultNow()));
}
```

- **`waitThread()` / `awaitTermination(...)` は、処理が失敗していても正常に戻る。**続きが成功を前提にするなら `joinOrThrow`
- 例外は `TaskFailedException`（投入した順で最初の失敗が `getCause()`、全部は `failures()`）・`TaskTimeoutException`・`TaskInterruptedException`（後の2つは残りを取り消す）
- **`Context.current()` もトランザクションも引き継がない。**要る値は投入する前に取り出して渡し、`DB` は処理の中で取る（並べた数だけ接続を使う）
- `isCancelOrder()` は処理の中でも見る（バッチのメソッドなのでそのまま呼べる）

## 大量に処理する（チャンク）

100万件を1トランザクションで抱えたくないときは `AbstractChunkBatch<T>`。**書く前に `jimble-batch-chunk` を読む**
（`reader()` と `write()` の `DB` を混ぜない・カーソルではなく `KeyPagingReader`・`write()` の中で SQL の失敗を `catch` しない）。

詳しくは <https://jimble.io/ja/batch.md>。
