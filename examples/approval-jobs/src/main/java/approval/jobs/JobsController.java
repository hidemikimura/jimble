package approval.jobs;

import approval.jobs.mq.JobsQueue;
import approval.jobs.mq.MailExecutor;
import approval.jobs.mq.NoticeExecutor;

import io.jimble.db.DB;
import io.jimble.db.TransactionException;
import io.jimble.db.Tx;
import io.jimble.db.DBUtil;
import io.jimble.mq.MqException;
import io.jimble.mq.MqQueue;
import io.jimble.mq.status.MqStatus;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import io.jimble.util.thread.VirtualThreadManager;
import io.jimble.web.context.WebContext;
import io.jimble.web.http.HttpException;
import io.jimble.web.input.Input;
import io.jimble.web.input.InputField;
import io.jimble.web.input.InputValues;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Future;

/**
 * 手で触るための口
 *
 * <p>
 * バッチとキューは、放っておくと<b>動いているのか止まっているのか分からない。</b>
 * ここは「動かしてみる」「覗いてみる」ためだけのルートである。
 * </p>
 *
 * <p>
 * <b>バッチのほうは書かなくてよい。</b>一覧・いま動かす・履歴・中断は
 * バッチ管理画面（要件 F-B-11）が持っている。{@link JobsApp} の {@code install} 1行で生える。
 * </p>
 */
public final class JobsController {

	/** キューの様子を数えるのを待つ上限 */
	private static final Duration STATUS_TIMEOUT = Duration.ofSeconds(10);

	/* 申請の入力 */
	private static final InputField<Long> STAFF_ID = InputField.int64("staff_id").required().min(1L);
	private static final InputField<Long> AMOUNT = InputField.int64("amount").required().min(1L);
	private static final InputField<Integer> IN_DAYS = InputField.int32("in_days").range(-3650, 3650);

	private JobsController () {
	}

	// region 積む

	/**
	 * 申請を1件作る
	 *
	 * <p>締切バッチが拾うものを手で足す。</p>
	 *
	 * @param context	コンテキスト
	 */
	static void createRequest (WebContext context) {

		// 型・範囲・必須は項目の定義にある。通らなければ 422（どの項目が、なぜかも返る）
		InputValues body = Input.of(context.request()).form(STAFF_ID, AMOUNT, IN_DAYS).validate();

		long staffId = body.get(STAFF_ID);
		long amount = body.get(AMOUNT);
		int inDays = body.get(IN_DAYS, 0);

		DB db = DBUtil.getMainDB();

		// 採番値が欲しいので insertKey（失敗は例外）
		long id = db.insertKey("""
				INSERT INTO request (staff_id, amount, needed_on, status, created_at)
				VALUES (?, ?, current_date + %d, 'pending', NOW())
			""".formatted(inDays)
			, staffId, amount);

		context.response().json("id", id);

	}

	/**
	 * 通知を1件積む
	 *
	 * <p>
	 * <b>{@code fail_until} を入れるとリトライが見られる。</b>
	 * </p>
	 * <pre>
	 * curl -XPOST localhost:8080/notices -d '{"kind":"mail","to":"a@example.co.jp","fail_until":1}'
	 * curl -XPOST localhost:8080/notices -d '{"kind":"mail","to":"a@example.co.jp","fail_until":99}'
	 * </pre>
	 *
	 * <p>
	 * 積むのは<b>トランザクションの中</b>である。キューは同じ DB のテーブルなので、
	 * ロールバックすれば積んだ行も消える（要件 F-M-03）。
	 * </p>
	 *
	 * @param context	コンテキスト
	 */
	static void queueNotice (WebContext context) {

		Data body = context.request().bodyAll();

		String kind = body.getStringOptional("kind");

		DB db = DBUtil.getMainDB();

		try (Tx tx = db.begin()) {

			long id = switch (kind) {

				case "mail" -> new MailExecutor().put(db, new Data()
					.putData("to", body.getStringOptional("to"))
					.putData("fail_until", body.getInt("fail_until")));

				case "notice" -> new NoticeExecutor().put(db, new Data()
					.putData("request_id", body.getLong("request_id"))
					.putData("to_staff_id", body.getLong("to_staff_id"))
					.putData("kind", NoticeExecutor.KIND_DUE_SOON));

				default -> throw new HttpException(400, "kind は mail か notice です: " + kind);

			};

			tx.commit();

			context.response().json("id", id);

		} catch (MqException | TransactionException ex) {

			Log.error(ex, "通知を積めませんでした");
			throw new HttpException(500, "積めませんでした");

		}

	}

	// endregion

	// region 覗く

	/**
	 * キューの様子を返す
	 *
	 * <p>
	 * <b>滞留数は自分で数えにいく。</b>フレームワークは勝手にゲージにしない——
	 * {@code pendingCount()} は SQL を1本飛ばすので、
	 * <b>誰も見ていないのに毎回引かれる</b>形にしないためである。
	 * メトリクスに出したければ、アプリが
	 * {@code Metrics.gauge("mq.notice.pending", () -> queue.pendingCount())} と書く。
	 * </p>
	 *
	 * <p>
	 * 2本の数えは並べて投げる。<b>{@code joinOrThrow} が正常に戻ったときだけ返す</b>——
	 * 片方が落ちたのに「0件」と見せない。
	 * </p>
	 *
	 * @param context	コンテキスト
	 */
	static void queueStatus (WebContext context) {

		try (VirtualThreadManager threads = new VirtualThreadManager()) {

			// context は渡さない（リクエストの Context は、別のスレッドへ引き継がない）
			Future<Long> pending = threads.submit(() -> new MqQueue(JobsQueue.NOTICE).pendingCount());
			Future<Long> dead = threads.submit(JobsController::deadCount);

			threads.joinOrThrow(STATUS_TIMEOUT);

			context.response()
				.json("pending", pending.resultNow())
				.json("dead", dead.resultNow());

		}

	}

	/**
	 * 溜まったデッドレターを返す
	 *
	 * <p>
	 * <b>ここはフレームワークが持っていない。</b>
	 * {@code dead} になった行は<b>消えずに残り続ける</b>（{@code completed} だけが消える）。
	 * 掃除する仕組みも、やり直す口も無い。
	 * </p>
	 * <p>
	 * <b>それでよい。</b>デッドレターは「人が見て決めるもの」で、
	 * <b>自動でやり直してよいなら、そもそも dead にする必要がない。</b>
	 * どう見せて、どう戻すかはアプリが決める——というのがこの1画面である。
	 * </p>
	 *
	 * @param context	コンテキスト
	 */
	static void deadList (WebContext context) {

		DB db = DBUtil.getMainDB();

		List<Data> rows = db.selectList("""
				SELECT
					id, mq_key, retry_count, data, log_info, updated_at
				FROM
					%s
				WHERE
					status = ?
				ORDER BY
					id ASC
			""".formatted(db.dialect().identifier(JobsQueue.NOTICE))
			, MqStatus.dead.name());

		context.response().json("dead", rows);

	}

	/**
	 * デッドレターを1件やり直す
	 *
	 * <p>
	 * <b>{@code retry_count} を 0 に戻す。</b>戻さないと、
	 * 拾われた瞬間に上限を超えていてまた {@code dead} になる。
	 * </p>
	 *
	 * @param context	コンテキスト
	 */
	static void deadRetry (WebContext context) {

		long id = context.request().bodyAll().getLong("id");

		DB db = DBUtil.getMainDB();

		int updated = db.update("""
				UPDATE %s SET
					status = ?
					, retry_count = 0
					, scheduled_at = NULL
					, updated_at = NOW()
				WHERE
					id = ?
					AND status = ?
			""".formatted(db.dialect().identifier(JobsQueue.NOTICE))
			, MqStatus.waiting.name()
			, id
			, MqStatus.dead.name());

		if (updated == 0) {
			throw new HttpException(404, "そのデッドレターはありません: " + id);
		}

		Log.info("デッドレターをやり直します: id=%d".formatted(id));

		context.response().json("id", id).json("status", MqStatus.waiting.name());

	}

	/**
	 * デッドレターの数
	 *
	 * @return	件数
	 */
	private static long deadCount () {

		DB db = DBUtil.getMainDB();

		return db.select("SELECT COUNT(1) AS cnt FROM %s WHERE status = ?"
			.formatted(db.dialect().identifier(JobsQueue.NOTICE))
			, MqStatus.dead.name()).map(row -> row.getLong("cnt")).orElse(0L);

	}

	// endregion

}
