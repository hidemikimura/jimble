---
title: バッチ
summary: cron で回る処理。中断指示、二重起動、管理画面
section: 実行基盤
order: 1
---

# バッチ

## 書く

```java snippet=batch-class
```

- `batchName()` は管理画面に出る名前です
- `cron()` は5フィールドの cron 式です。書けばスケジューラが拾います（`isEnableScheduler()` が既定で `true`）
- **`isScheduler()` は `true` にしません。**「スケジューラそのものか」を聞くメソッドで、`true` にするとマスタに載らず、cron で回りません
- `settings()` は DB に入れた設定（`defaultBatchSettings()` が初期値）です

## 登録する

走査はしないので、自分で登録します。

```java
BatchRegistry.add(PostCleanupBatch::new);

// DB の一覧を、いま登録されているものに合わせる
BatchRegistry.sync(DBUtil.getMainDB());
```

`sync` は、**コードから消えたバッチの行を `status = nothing` にします**（行は残すので履歴からたどれます）。
`nothing` の行は、バッチ管理の画面に出ず、スケジューラも動かしません。

**登録されているバッチの行が `nothing` なら、`sync` は元の状態（`enable` か `disable`）に戻します**（3.1.1）。
`enable` と `disable` の行の `status` は、`sync` で変わりません（画面で無効にしたバッチを、`sync` が勝手に有効にすることはありません）。

### 古い版が起動すると `nothing` になり、新しい版の起動で戻る

同じ DB で、新しい版（バッチ X を登録）と古い版（X を登録していない）の両方が起動することがあります。

- 新旧の版が同時に動くリリース
- 版を戻したとき
- 古いブランチを検証の環境に出したとき

古い版の `sync` は X を `nothing` にします。新しい版をもう一度起動すると、`sync` が X を戻します。

| 順番 | X の `status` |
|---|---|
| 新しい版が起動 | `enable` |
| 画面で X を無効にする | `disable` |
| 古い版が起動 | `nothing`（前の状態 `disable` を `status_before_nothing` 列に残す） |
| 新しい版が起動 | `disable`（前の状態に戻る） |

3.1.0 までは戻らず、X は黙って止まったまま画面からも消えていました（`sync` の upsert が `status` を書かないため）。

#### 戻す先を「`nothing` にする前の状態」にした理由

ほかに、いつも `enable` に戻す・いつも `disable` に戻して WARN を出す、を考えました。

- **いつも `enable`**：画面で無効にしていたバッチが、古い版と新しい版の起動を挟むだけで有効に戻ってしまいます。人が止めたものを止まったままにできません
- **いつも `disable`**：新しく入れたバッチが、気づかれないまま止まります。直したい問題が形を変えて残ります
- **前の状態に戻す（採った案）**：`batch_master` に列（`status_before_nothing`）が1つ要りますが、`BatchTables.install` が既存の表にも起動時に足します。無効にしていたバッチは無効のまま、有効だったバッチは有効のまま戻ります

`status_before_nothing` は、`nothing` にするとき（`sync`）・登録されている行を `sync` するたび・画面で有効と無効を切り替えたときに書きます。
**この列を書かない 3.1.0 までの jimble が同じ DB で `nothing` にしても**、新しい版が前に書いた状態に戻ります。

> [!NOTE]
> **前の状態が分からない行は `enable` に戻し、WARN を出します。**
> 3.1.1 に上げる前から `nothing` になっていた行です（列がまだ無かったので、前の状態を残せていません）。
> 無効にしていたバッチなら、ログを見て画面で無効にし直してください。

> [!WARNING]
> **`sync` は登録を済ませてから呼んでください。**
> 「1つも登録されていない」は「全部消えた」として扱うので、
> 登録し忘れたまま呼ぶと**全部の行が `nothing` になります**（スケジューラが何も回さなくなります）。
> バッチを持たないアプリは呼ばないでください。
>
> **`batch_master` を別のアプリと共有しないでください。**
> 消えた判定はクラス名で行うので、同じテーブルを見るアプリが2つあると
> **お互いの行を `nothing` にし合います。**

## 中断できるようにする

```java
while (!isCancelOrder()) {
	// 1件ずつ処理する
}
```

管理画面から中断を押すと `isCancelOrder()` が `true` になります。
**長く回る処理では必ず見てください。** 見ていないバッチは止められません。

`AbstractBatch` を継承していないところ（呼び出した先の Domain 層など）からは、
コンテキスト越しに同じものが見られます。

```java
BatchContext context = Context.current(BatchContext.class);

for (Data row : rows) {
	if (context.isCancelOrdered()) { break; }
	// ...
}
```

**どちらも同じ指示を見ています。**DB を引くのは
`batch.cancel_check` に1回だけなので、ループの中で毎回呼んで構いません。

> [!TRAP]
> **0.6.0 まで `BatchContext.isCancelOrdered()` は常に false でした。**
> 中断の判定は `AbstractBatch` の側にあり、コンテキストには何も繋がっていませんでした。
> 例外も警告も出ないので、**本番で中断ボタンを押すまで分かりません**（1.0 で繋ぎました）。

## 一定件数ずつ読んでまとめて書く

100万件を1つのトランザクションで抱えたくないときは `AbstractChunkBatch` を継承します。
**読む → 加工する → まとめて書く**を繰り返し、`chunkSize()` 件ごとに確定します。

```java
public class RequestArchiveBatch extends AbstractChunkBatch<Data> {

	@Override public String batchName ()   { return "古い申請の書庫入れ"; }
	@Override public String cron ()        { return "0 4 * * *"; }
	@Override public int chunkSize ()      { return 500; }

	@Override
	protected Iterator<Data> reader (BatchArgs args, DB db) {

		// キー順に少しずつ読む
		return KeyPagingReader.of("id", 0L, chunkSize(), (lastKey, limit) -> db.selectList("""
				SELECT id, amount FROM request
				WHERE status = ? AND id > ?
				ORDER BY id ASC
				LIMIT ?
			""", "approved", lastKey, limit));

	}

	@Override
	protected Data process (Data item) {

		// 書かないものは null を返す（既定は素通し）
		return item.getLong("amount") == 0 ? null : item;

	}

	@Override
	protected void write (List<Data> items, DB db) {

		for (Data item : items) {
			db.update("UPDATE request SET status = 'archived' WHERE id = ?", item.getLong("id"));
		}

	}

}
```

登録の仕方も、管理画面での見え方も、ふつうのバッチと同じです。

- **1回の `write()` が1トランザクション**です。抜けた時点で確定します
- **中断はかたまりの切れ目で見ます。**`isCancelOrder()` を自分で呼ぶ必要はありません
- `execute()` は `final` です。手を入れるのは `reader()` / `process()` / `write()` の3つだけです

### 途中で落ちたとき

**そのかたまりだけ戻して、バッチ全体を失敗にします。**黙って次へ進むことはしません。

どこまで確定したかは `batch_history.execute_info` に残ります。

| キー | 中身 |
|---|---|
| `chunk_read` | 読んだ件数 |
| `chunk_filtered` | `process()` が `null` を返してよけた件数 |
| `chunk_written` | 確定した件数 |
| `chunk_committed` | 確定したかたまりの数 |
| `chunk_failed_at` | 何かたまり目で落ちたか |
| `chunk_canceled` | 中断で抜けたか |

`chunk_written` は **`batch.progress`（既定5秒）ごとに書き換わる**ので、
走っている最中でも管理画面から「いま何件目か」が見えます。

### 読む DB と書く DB は別です

`reader()` に渡る `db` と `write()` に渡る `db` は**別のインスタンス**です。
**渡されたものをそのまま使ってください。**

かたまりのトランザクション（`Tx`）が終わるとコネクションがプールへ返るので、
同じ `DB` で読んでいると**最初のかたまりを確定した時点で読みかけが死にます。**

> [!TIP]
> **カーソル（`selectListWithFetcher`）ではなく `KeyPagingReader` を勧めます。**
> カーソルは開いているあいだ、ずっとコネクションを1本押さえます。
> 数時間かかるバッチではそれが効いてきます。
> ページングはページとページの間はコネクションを持ちません。

`KeyPagingReader` に渡すキーは、**一意で、`ORDER BY` と揃っていて、走っているあいだ書き換わらない**列にしてください。
キーが進まないまま満杯のページが返ってきたときは例外になります（黙って無限に回るより落ちたほうがよいためです）。

> [!WARNING]
> **`write()` の中の SQL が失敗すると `SqlExecuteException` が飛びます。**そのかたまりは巻き戻り、バッチは失敗になります（上の「途中で落ちたとき」）。
> 1文ごとに結果を確かめる必要はありません。
> **失敗を `catch` して続けないでください。**そのかたまりの確定が `TransactionException`（`DB_004`）で断られ、全部巻き戻ります。

### データソースごとに回す

同じ表の作りの DB を並べたとき、読み書きする DB は `db(args)` を上書きして選びます（2.7.8 から）。
既定は主の DB です。**引数でデータソースを受け取る**形を勧めます。

```java
@Override
protected DB db (BatchArgs args) {
	return DBUtil.getDB(args.cliArgs().getString("data_source"));
}
```

```bash
# 店の DB ごとに1回ずつ走らせる
java -cp app.jar ... class=com.example.ArchiveBatch data_source=shop_a
java -cp app.jar ... class=com.example.ArchiveBatch data_source=shop_b
```

- **1 回の実行で1つのデータソース**にします。実行の記録（`batch_history`）がデータソースごとに残り、どれが失敗したか、どこまで確定したかが分かります
- 1つのデータソースが失敗しても、ほかの実行には響きません（失敗したものだけ流し直します）
- 再開の位置もデータソースごとです。`KeyPagingReader` の開始キーを引数で渡せば、落ちたところから続けられます
- `db(args)` は**呼ぶたびに新しい `DB` を返してください**（読む DB と書く DB を分けるため。`DBUtil.getDB` はそうなっています）。同じものを返すと例外になります
- 実行の記録・進み具合・中断の印は、これにかかわらず主の DB に書きます

> [!NOTE]
> 全データソースを1回の実行の中で順に回す部品は用意していません。1回の実行の中でまとめると、
> 1つの失敗で残りをどうするか（続けるか止めるか）・どこまで確定したかを、データソースごとに持つ仕組みがもう1つ要るからです。

## 二重起動

同じバッチが同時に走る本数は `allowConcurrentExecutionCount()` で決まります。
既定は1本です。前の実行がまだ終わっていなければ、次はスキップされます。

サーバーが複数台でも、**cron の1回で走るのは同時実行数まで**です（2.5.8 から）。

| 同時実行数 | cron の1回で走る数（3台で動かしたとき） |
|---|---|
| 1（既定） | 1（どれか1台） |
| 2 | 2 |
| 0（上限なし） | 3（台数分） |

どの台にも同じ回の時刻が来ますが、`batch_master` の「最後に走らせた回」と「その回で走らせた数」を進められた台だけが走らせます。
2.5.7 までは「いま走っている数」だけで止めていたので、**ほかの台より早く終わるバッチは、時刻が少し遅れて来た台でもう一度走ることがありました**（確かめる間隔は1秒、それに台どうしの時計のずれが加わります）。

**回を取った台は、ほかの台のほうが空いていても譲りません**（2.7.14 から）。2.7.13 までは、取った台がほかの台より多くのバッチを走らせていると、空いている台に譲ろうとしてその回を飛ばしていました。ほかの台はもうその回を取れないので、**その回はどの台でも走りませんでした**（「同時実行数の上限に達しています」とだけ出ます）。1台で動かしているときは起きません。

そのかわり、**空いている台に寄せるのは、回を取りにいく前に行います**（2.7.14 から）。いま走らせているバッチが、いちばん少ない台より多い台は、その差 × `scheduler.claim_stagger`（既定 1 秒。上限 5 秒）だけ待ってから取りにいきます。
どの台にも同じ回の時刻が `tick_interval`（既定 1 秒）以内に来るので、たいていは空いている台が先に取ります。空いている台が取らなければ（止まっているなど）、待ったあとで自分が取るので、回は消えません。
寄せるのは「たいてい」で、必ずではありません（時計のずれや、確かめる間隔のずれがあるため）。`0s` にすると待ちません。

**DB が止まって戻ったときも、同時実行数より多くは走りません**（2.7.18 から）。DB が止まっているあいだは心拍（`batch_execute_info.updated_at`。`batch.heartbeat` ごと）を打てないので、戻った直後の回には、動いているバッチの行が古く見えます（`batch.alive` より古い行は数に入らず、その 3 倍より古い行は消されます）。その回で 2 本目が起動したら、心拍が途切れていた 1 本目が、次に DB に届いたときに数え直して**退きます**（中断の指示が立ちます）。2.7.17 までは数え直さなかったので、止まるたびに 1 本ずつ増えていました。
退けるのは中断の指示を見て抜けるバッチだけです。**`isCancelOrder()` を見ないバッチは、終わるまで走ります**（数には入るので、それ以上は増えません）。

## 単体で走らせる

バッチの入口は**自分で書きます**。起動の順番がそのファイルに全部出ます。

```java
public class BlogBatch {

	public static void main (String[] args) {

		DBUtil.load(Conf.conf().config(), BlogBatch.class);   // 1. DB
		BatchTables.install(DBUtil.getMainDB());              // 2. バッチのテーブル

		BatchRegistry.add(PostCleanupBatch::new);             // 3. 登録
		BatchRegistry.sync(DBUtil.getMainDB());

		BatchResult result = BatchExecutor.start(args);       // 4. 実行

		DBUtil.stop();
		System.exit(result.exitCode(ExitCodePolicy.completed_only));

	}

}
```

```bash
java -Djimble.env=prod -cp app.jar blog.BlogBatch class=blog.batch.PostCleanupBatch days=30
```

`key=value` の形で渡したものが `args.cliArgs` に入ります。
環境は `-Djimble.env` で決めます（`env=` を渡しても環境は変わらず、いまの環境と違えば止まります）。

### 終了コード

終了コードは `result.exitCode(...)` に**方針を渡して**決めます（3.6.0 から）。0 か 1 です。

| 結果 | `isExecuted()` | `isSuccess()` | `completed_only` | `allow_skipped` |
| --- | --- | --- | --- | --- |
| `completed` | true | **true** | 0 | 0 |
| `error` | true | false | 1 | 1 |
| `canceled` | true | false | 1 | 1 |
| `skipped_disabled`（マスタで無効） | false | false | 1 | **0** |
| `skipped_concurrent`（同時実行数の上限） | false | false | 1 | **0** |
| `skipped_all_stopped`（全バッチ停止） | false | false | 1 | **0** |
| `skipped_not_registered`（登録されていない） | false | false | 1 | 1 |
| `skipped_no_master`（マスタに無い） | false | false | 1 | 1 |
| `invalid_args`（引数が足りない） | false | false | 1 | 1 |

- 迷ったら `ExitCodePolicy.completed_only`。走らなかったことにも、cron や監視が気づけます
- 運用で止めているだけのスキップで通知を鳴らしたくなければ `allow_skipped`。
  登録し忘れ・`class=` の綴り違い・引数の誤りは、待っても走らないので 0 にしません
- **`isExecuted()` で決めないでください。**「走ったか」なので、失敗（`error`）や中断（`canceled`）でも `true` です（`jimbleCheck` の J305）
- 結果ごとに違うコードを返したいなら、`switch (result)` で自分で決めます

3.5 までの `result == BatchResult.completed ? 0 : 1` も、`completed_only` と同じ結果なのでそのままで動きます。

cron で回すなら `DbScheduler` を入口にした常駐プロセスを別に立てます。

## 管理画面

`jimble-batch-manager` を入れると、Web からバッチの一覧・実行・中断・履歴が見られます。

```kotlin
implementation("io.jimble:jimble-batch-manager:<版>")
```

```java
install(BatchManagerController::new);
```

Basic 認証が組み込みで付きます。設定で有効にし、ユーザー名とパスワードを渡します。

```hocon
batch_manager {
  enabled  = true                                   # 既定は false
  username = "admin"
  password = ${?JIMBLE_BATCH_MANAGER_PASSWORD}
}
```

**ユーザー名かパスワードが空だと、画面は組み込まれません**（エラーのログが出るだけです）。認証の無いまま公開されることはありません。

履歴とバッチの一覧はカーソル型のページングです（3.1.2 から）。履歴は新しい順、バッチはクラス名の順に並び、
「前へ」「次へ」で辿ります。履歴がどれだけ溜まっても後ろのページが遅くならず、開いている間にバッチが動いても同じ行が二度出ません。
代わりにページ番号と総件数は出ません。

API をスクリプトから叩くときは、応答の `next`（無ければ `null`）を次の要求の `after` に、`previous` を `before` に渡します。

```json
POST /jimble/batch/manager/api/history   {"per": 50, "after": 1234}
→ {"rows": [...], "next": 1184, "previous": 1233}
```

`per` は 1〜100（省くと 20）で、外れると 400 です。`after` と `before` は片方だけ渡します。
