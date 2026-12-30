package io.jimble.batch.manager;

import io.jimble.batch.BatchExecutor;
import io.jimble.batch.scheduler.CronSchedule;
import io.jimble.batch.scheduler.SchedulerControl;
import io.jimble.batch.scheduler.mq.ExecuteBatchExecutor;
import io.jimble.batch.scheduler.mq.SchedulerQueue;
import io.jimble.batch.scheduler.mq.ReExecuteBatchExecutor;
import io.jimble.batch.status.BatchHistoryStatus;
import io.jimble.batch.status.BatchMasterStatus;
import io.jimble.db.DB;
import io.jimble.db.Tx;
import io.jimble.mq.MqException;
import io.jimble.db.DBUtil;
import io.jimble.db.data.SQLParameterList;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import io.jimble.web.assets.AssetHandler;
import io.jimble.web.auth.BasicAuth;
import io.jimble.web.context.WebContext;
import io.jimble.web.router.Controller;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Function;

/**
 * バッチ管理画面（要件 F-B-11）
 *
 * <pre>
 * install(BatchManagerController::new);
 * </pre>
 *
 * <p>
 * 設定が揃っていなければ<b>何も登録しない</b>（{@link BatchManagerConf}）。
 * </p>
 *
 * <table>
 *   <caption>エンドポイント（{@code batch_manager.path} の下）</caption>
 *   <tr><th>メソッド</th><th>パス</th><th>内容</th></tr>
 *   <tr><td>GET</td><td>{@code /}</td><td>画面</td></tr>
 *   <tr><td>POST</td><td>{@code /api/history}</td><td>履歴一覧</td></tr>
 *   <tr><td>GET</td><td>{@code /api/history/{id}}</td><td>履歴詳細</td></tr>
 *   <tr><td>POST</td><td>{@code /api/history/{id}/cancel}</td><td>中断を指示する</td></tr>
 *   <tr><td>POST</td><td>{@code /api/history/{id}/re-execute}</td><td>同じ引数でやり直す</td></tr>
 *   <tr><td>POST</td><td>{@code /api/master}</td><td>バッチ一覧</td></tr>
 *   <tr><td>POST</td><td>{@code /api/master/{class_name}}</td><td>cron と設定を保存する</td></tr>
 *   <tr><td>POST</td><td>{@code /api/master/{class_name}/status}</td><td>有効・無効</td></tr>
 *   <tr><td>POST</td><td>{@code /api/master/{class_name}/execute}</td><td>いま動かす</td></tr>
 *   <tr><td>GET</td><td>{@code /api/status}</td><td>全体の状態</td></tr>
 *   <tr><td>POST</td><td>{@code /api/status/change}</td><td>全体の入り切り</td></tr>
 * </table>
 *
 * <h2>移送元から直したところ</h2>
 * <ol>
 *   <li><b>Basic 認証が任意だった。</b>{@code public static BasicAuthentication basicAuthentication = null;}
 *       という差し替え可能なフィールドで、<b>設定し忘れると管理 API が誰でも叩ける状態で
 *       公開されていた。</b>しかも何の警告も出ない。
 *       jimble は<b>認証情報が無ければ登録しない</b>（要件 F-B-11 は「Basic 認証つき」）</li>
 *   <li><b>状態を変える操作が GET だった</b>（中断・やり直し・実行）。
 *       リンクを踏んだだけで、あるいは<b>クローラが辿っただけでバッチが動く。</b>
 *       すべて POST にした</li>
 *   <li><b>cron を検証せずに保存していた。</b>打ち間違えるとスケジューラが黙って読み飛ばし、
 *       <b>そのバッチだけ動かなくなる。</b>保存時に確かめて 400 を返す</li>
 *   <li><b>ステータスに {@code nothing} を設定できた。</b>これは
 *       「コードから消えた」ことを表す内部の値で、人が付けるものではない</li>
 *   <li>知らない {@code kind} の状態変更を<b>黙って 200 で返していた</b></li>
 * </ol>
 */
public final class BatchManagerController extends Controller {

	/** 画面のリソース置き場 */
	public static final String ASSET_DIR = "jimble/batch-manager";

	/* 履歴の一覧：新しい順（id は一意で増えていく） */
	private static final CursorPaging HISTORY_PAGING = new CursorPaging("id", true);

	/* バッチの一覧：クラス名の順（主キー） */
	private static final CursorPaging MASTER_PAGING = new CursorPaging("class_name", false);

	/**
	 * コンストラクタ（設定から組み立てる）
	 */
	public BatchManagerController () {

		this(BatchManagerConf.enabled()
			, BatchManagerConf.path()
			, BatchManagerConf.username()
			, BatchManagerConf.password()
			, BatchManagerConf.realm());

	}

	/**
	 * コンストラクタ（手で全部決める）
	 *
	 * <p>
	 * <b>{@code batch_manager.enabled} は見ない（D-173）。</b>
	 * 引数で全部渡している以上、<b>ここで設定を混ぜると
	 * 「渡したのに生えない」が起きる</b>——それはそれで分かりにくい。
	 * </p>
	 *
	 * <p>
	 * <b>設定で切り替えたいなら、引数無しの
	 * {@link #BatchManagerController()} を使うこと。</b>
	 * かつてはこの違いが書かれていなかったので、
	 * <b>{@code batch_manager.enabled = false} を全環境に配っても、
	 * この書き方のアプリだけ管理画面が開いたままだった</b>。
	 * </p>
	 *
	 * @param basePath	パス
	 * @param username	ユーザー名
	 * @param password	パスワード
	 * @param realm		realm
	 */
	public BatchManagerController (String basePath, String username, String password, String realm) {

		this(true, basePath, username, password, realm);

	}

	/**
	 * コンストラクタ
	 *
	 * @param enabled	組み込むか
	 * @param basePath	パス
	 * @param username	ユーザー名
	 * @param password	パスワード
	 * @param realm		realm
	 */
	private BatchManagerController (boolean enabled, String basePath, String username, String password, String realm) {

		if (!enabled) {
			Log.info("バッチ管理画面は無効です: %s".formatted(BatchManagerConf.KEY_ENABLED));
			return;
		}

		if (username == null || username.isEmpty() || password == null || password.isEmpty()) {
			/*
			 * 認証が無いなら公開しない。
			 * 移送元は「認証を付け忘れたまま公開」ができてしまっていた。
			 */
			Log.error("バッチ管理画面を組み込みませんでした: %s と %s を設定してください"
				.formatted(BatchManagerConf.KEY_USERNAME, BatchManagerConf.KEY_PASSWORD));
			return;
		}

		BasicAuth auth = BasicAuth.of(username, password, realm);

		AssetHandler assets = new AssetHandler(ASSET_DIR);

		path(basePath, () -> {

			before(auth::handle);
			before(BatchManagerController::requireJson);

			get("/", context -> assets.send(context, "/" + ASSET_DIR + "/index.html"));

			post("/api/history", this::historyList);
			get("/api/history/{id}", this::historyDetail);
			post("/api/history/{id}/cancel", this::historyCancel);
			post("/api/history/{id}/re-execute", this::historyReExecute);

			post("/api/master", this::masterList);
			get("/api/master/{class_name}", this::masterDetail);
			post("/api/master/{class_name}", this::masterSave);
			post("/api/master/{class_name}/status", this::masterStatus);
			post("/api/master/{class_name}/execute", this::masterExecute);

			get("/api/status", this::status);
			post("/api/status/change", this::statusChange);

		});

		Log.info("バッチ管理画面を組み込みました: %s".formatted(basePath));

	}

	/**
	 * 書き換える要求は JSON に限る（D-218。CSRF）
	 *
	 * <p>
	 * <b>かつては CSRF を防いでいなかった。</b>認証は Basic なので、ブラウザが覚えた認証情報は
	 * 別のサイトから来たフォームの POST にも付く。パラメータは JSON でなくフォームでも読むので、
	 * 管理者が開いた罠のページから、バッチを止めたり、実行したり、予定を書き換えたりできた。
	 * </p>
	 *
	 * <p>
	 * {@code Content-Type: application/json} の POST は、別のサイトからは事前の確認（CORS のプリフライト）
	 * なしに送れないので、JSON に限れば防げる。画面（index.html）はもともと JSON で送っている。
	 * </p>
	 *
	 * @param context	コンテキスト
	 */
	static void requireJson (io.jimble.web.context.WebContext context) {

		String method = context.request().method();

		if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method) || "OPTIONS".equalsIgnoreCase(method)) {
			return;
		}

		String contentType = context.request().header().getStringOptional("content-type").toLowerCase(java.util.Locale.ROOT);

		if (!contentType.startsWith("application/json")) {
			throw new io.jimble.web.http.HttpException(415, "Content-Type: application/json で送ってください");
		}

	}


	// region 一覧のページング

	/**
	 * 一覧のリクエストのカーソル
	 *
	 * @param after		このキーより後ろ（「次へ」）
	 * @param before	このキーより前（「前へ」）
	 * @param per		件数
	 */
	private record Cursor (Object after, Object before, int per) {

		/**
		 * リクエストから読む（読めなければ 400 を返して null）
		 *
		 * @param context	コンテキスト
		 * @param request	リクエスト
		 * @param parseKey	キーの文字列を値にするもの（読めなければ IllegalArgumentException）
		 * @return	カーソル（読めなければ null）
		 */
		static Cursor read (WebContext context, Data request, Function<String, Object> parseKey) {

			String after = request.getStringOptional("after");
			String before = request.getStringOptional("before");

			if (!after.isEmpty() && !before.isEmpty()) {
				context.response().code(400).json("error", "after と before は片方だけ指定してください");
				return null;
			}

			try {
				return new Cursor(
					after.isEmpty() ? null : parseKey.apply(after),
					before.isEmpty() ? null : parseKey.apply(before),
					CursorPaging.per(request.getStringOptional("per")));
			} catch (IllegalArgumentException ex) {
				context.response().code(400).json("error", ex.getMessage());
				return null;
			}

		}

	}

	/**
	 * 履歴のキー（id）を読む
	 *
	 * @param value	文字列
	 * @return	id
	 * @throws IllegalArgumentException	数でないとき
	 */
	private static Object historyKey (String value) {

		try {
			return Long.parseLong(value);
		} catch (NumberFormatException ex) {
			throw new IllegalArgumentException("カーソルが履歴の id ではありません: " + value, ex);
		}

	}

	/**
	 * 1 ページを返す
	 *
	 * <p>
	 * {@code next} / {@code previous} は次・前のページを引くときに {@code after} / {@code before} へ渡す値。
	 * 無ければ null。総件数とページ番号は返さない（{@link CursorPaging}）。
	 * </p>
	 *
	 * @param context	コンテキスト
	 * @param page		ページ
	 */
	private static void sendPage (WebContext context, CursorPaging.Page page) {

		context.response()
			.json("rows", page.rows())
			.json("next", page.next())
			.json("previous", page.previous());

	}

	// endregion

	// region 履歴

	/**
	 * 履歴一覧
	 *
	 * @param context	コンテキスト
	 */
	private void historyList (WebContext context) {

		Data request = context.request().bodyAll();
		Cursor cursor = Cursor.read(context, request, BatchManagerController::historyKey);

		if (cursor == null) {
			return;
		}

		StringBuilder where = new StringBuilder();
		SQLParameterList params = new SQLParameterList();

		String className = request.getStringOptional("class_name");

		if (!className.isEmpty()) {
			where.append(where.isEmpty() ? " WHERE " : " AND ").append(" class_name = ? ");
			params.add(className);
		}

		List<String> statuses = request.findList("status", String.class).orElse(List.of());

		if (statuses != null && !statuses.isEmpty()) {

			where.append(where.isEmpty() ? " WHERE " : " AND ").append(" status IN (");

			for (int i = 0; i < statuses.size(); i++) {
				where.append(i > 0 ? ", ?" : "?");
				params.add(statuses.get(i));
			}

			where.append(") ");

		}

		Date from = request.getDate("starts_at_from");
		Date to = request.getDate("starts_at_to");

		if (from != null) {
			where.append(where.isEmpty() ? " WHERE " : " AND ").append(" starts_at >= ? ");
			params.add(from);
		}

		if (to != null) {
			where.append(where.isEmpty() ? " WHERE " : " AND ").append(" starts_at <= ? ");
			params.add(to);
		}

		String filter = where.toString();

		CursorPaging.Page page = HISTORY_PAGING.fetch((keyCondition, keyValue, order, limit) -> {

			List<Object> all = new ArrayList<>(params);
			String condition = filter;

			if (keyCondition != null) {
				condition += (condition.isEmpty() ? " WHERE " : " AND ") + keyCondition;
				all.add(keyValue);
			}

			all.add(limit);

			return DBUtil.getMainDB().selectList("""
					SELECT
						id, class_name, name, status, cancel_status, starts_at, ends_at, required_time
					FROM
						batch_history
					%s
					ORDER BY
						%s
					LIMIT ?
				""".formatted(condition, order)
				, all.toArray());

		}, cursor.after(), cursor.before(), cursor.per());

		sendPage(context, page);

	}

	/**
	 * 履歴詳細
	 *
	 * @param context	コンテキスト
	 */
	private void historyDetail (WebContext context) {

		Data row = DBUtil.getMainDB().select(
			"SELECT * FROM batch_history WHERE id = ?", context.request().bodyAll().getLong("id")).orElse(null);

		if (row == null) {
			context.response().code(404).json("error", "履歴がありません");
			return;
		}

		context.response().json("row", row);

	}

	/**
	 * 中断を指示する（要件 F-B-06）
	 *
	 * @param context	コンテキスト
	 */
	private void historyCancel (WebContext context) {

		long id = context.request().bodyAll().getLong("id");

		DB db = DBUtil.getMainDB();

		// return で抜けたら巻き戻る。SQL の失敗は例外のまま上へ（500）
		try (Tx tx = db.begin()) {

			Data row = db.select("SELECT status FROM batch_history WHERE id = ? FOR UPDATE", id).orElse(null);

			if (row == null) {
				context.response().code(404).json("error", "履歴がありません");
				return;
			}

			if (!BatchHistoryStatus.in_process.name().equals(row.getStringOptional("status"))) {
				context.response().code(409).json("error", "実行中ではありません");
				return;
			}

			db.update("UPDATE batch_history SET cancel_status = 1 WHERE id = ?", id);

			tx.commit();

			context.response().json("ok", true);

		}

	}

	/**
	 * 同じ引数でやり直す
	 *
	 * @param context	コンテキスト
	 */
	private void historyReExecute (WebContext context) throws Exception {

		long id = context.request().bodyAll().getLong("id");

		Data row = DBUtil.getMainDB().select("SELECT id FROM batch_history WHERE id = ?", id).orElse(null);

		if (row == null) {
			context.response().code(404).json("error", "履歴がありません");
			return;
		}

		if (!SchedulerControl.isRunning()) {
			context.response().code(409).json("error", "スケジューラが動いていません");
			return;
		}

		try (DB db = DBUtil.getMainDB()) {

			new ReExecuteBatchExecutor().request(db, id);

		} catch (MqException ex) {

			context.response().code(500).json("error", queueError(ex));
			return;

		}

		context.response().json("ok", true);

	}

	// endregion

	// region マスタ

	/**
	 * バッチ一覧
	 *
	 * @param context	コンテキスト
	 */
	private void masterList (WebContext context) {

		Cursor cursor = Cursor.read(context, context.request().bodyAll(), value -> value);

		if (cursor == null) {
			return;
		}

		CursorPaging.Page page = MASTER_PAGING.fetch((keyCondition, keyValue, order, limit) -> {

			List<Object> all = new ArrayList<>();
			all.add(BatchMasterStatus.nothing.name());

			if (keyCondition != null) {
				all.add(keyValue);
			}

			all.add(limit);

			return DBUtil.getMainDB().selectList("""
					SELECT
						*
					FROM
						batch_master
					WHERE
						status <> ?
						%s
					ORDER BY
						%s
					LIMIT ?
				""".formatted(keyCondition == null ? "" : "AND " + keyCondition, order)
				, all.toArray());

		}, cursor.after(), cursor.before(), cursor.per());

		sendPage(context, page);

	}

	/**
	 * バッチ詳細
	 *
	 * @param context	コンテキスト
	 */
	private void masterDetail (WebContext context) {

		Data row = DBUtil.getMainDB().select("SELECT * FROM batch_master WHERE class_name = ?"
			, context.request().bodyAll().getString("class_name")).orElse(null);

		if (row == null) {
			context.response().code(404).json("error", "バッチがありません");
			return;
		}

		context.response().json("row", row);

	}

	/**
	 * cron と設定を保存する
	 *
	 * @param context	コンテキスト
	 */
	private void masterSave (WebContext context) {

		Data request = context.request().bodyAll();

		String className = request.getString("class_name");
		String cron = request.getStringOptional("cron");
		Data settings = request.findData("settings").orElseGet(Data::new);

		/*
		 * 移送元は cron を確かめずに保存していた。
		 * 打ち間違えるとスケジューラが黙って読み飛ばし、そのバッチだけ動かなくなる。
		 */
		if (!cron.isEmpty() && CronSchedule.parse(cron) == null) {
			context.response().code(400).json("error", "cron を読めません: " + cron);
			return;
		}

		// 失敗は例外（500）
		DBUtil.getMainDB().update("UPDATE batch_master SET cron = ?, settings = ? WHERE class_name = ?"
			, cron, settings, className);

		context.response().json("ok", true);

	}

	/**
	 * 有効・無効を切り替える
	 *
	 * @param context	コンテキスト
	 */
	private void masterStatus (WebContext context) {

		Data request = context.request().bodyAll();

		String className = request.getString("class_name");
		String status = request.getStringOptional("status");

		/*
		 * nothing は「コードから消えた」ことを表す内部の値なので、人が付けるものではない。
		 * 移送元は valueOf() が通れば何でも受け付けていた。
		 */
		if (!BatchMasterStatus.enable.name().equals(status)
			&& !BatchMasterStatus.disable.name().equals(status)) {

			context.response().code(400).json("error", "指定できるのは enable か disable です");
			return;

		}

		/*
		 * status_before_nothing（nothing から戻すときの状態）もそろえる。
		 * 列を書かない古い jimble が、次の sync より前にこの行を nothing にしても、無効にしたまま戻すため。
		 * 失敗は例外（500）
		 */
		int count = DBUtil.getMainDB().update("UPDATE batch_master SET status = ?, status_before_nothing = ? WHERE class_name = ? AND status <> ?"
			, status, status, className, BatchMasterStatus.nothing.name());

		if (count <= 0) {
			context.response().code(404).json("error", "バッチがありません");
			return;
		}

		context.response().json("ok", true);

	}

	/**
	 * いま動かす
	 *
	 * @param context	コンテキスト
	 */
	private void masterExecute (WebContext context) throws Exception {

		String className = context.request().bodyAll().getString("class_name");

		Data row = DBUtil.getMainDB().select("SELECT class_name FROM batch_master WHERE class_name = ?", className).orElse(null);

		if (row == null) {
			context.response().code(404).json("error", "バッチがありません");
			return;
		}

		if (!SchedulerControl.isRunning()) {
			context.response().code(409).json("error", "スケジューラが動いていません");
			return;
		}

		try (DB db = DBUtil.getMainDB()) {

			new ExecuteBatchExecutor().request(db, className);

		} catch (MqException ex) {

			context.response().code(500).json("error", queueError(ex));
			return;

		}

		context.response().json("ok", true);

	}

	/**
	 * 依頼を積めなかった理由（要件 F-X-05 / D-74）
	 *
	 * <p>
	 * <b>「依頼を積めませんでした」だけ返さない。</b>
	 * これだけだと、画面には 500 が出るのに何をすればよいか分からず、
	 * <b>原因はサーバーのログにしか無い</b>。
	 * </p>
	 *
	 * <p>
	 * いちばん多いのは<b>スケジューラのキューのテーブルがまだ無い</b>ことである
	 * （{@code mq_scheduler}。{@code DbScheduler.start()} が作る）。
	 * ハートビートはテーブルを作る<b>前</b>に打つので、
	 * 「スケジューラは動いている」と見えていても、まだ無いことがある。
	 * </p>
	 *
	 * @param ex	積めなかった例外
	 * @return	理由
	 */
	private static String queueError (MqException ex) {

		// DB の元のエラー文（MqException ← SqlExecuteException ← CodeException）を出す
		Throwable root = ex;
		while (root.getCause() != null && root.getCause() != root) {
			root = root.getCause();
		}
		String reason = String.valueOf(root.getMessage());

		Log.error("バッチの実行依頼を積めませんでした: キュー=%s / 理由=%s"
			.formatted(SchedulerQueue.name(), reason.isEmpty() ? "不明" : reason));

		if (reason.isEmpty()) {
			return "依頼を積めませんでした（%s に入れられませんでした）".formatted(SchedulerQueue.name());
		}

		return "依頼を積めませんでした（%s）: %s".formatted(SchedulerQueue.name(), reason);

	}

	// endregion

	// region 全体

	/**
	 * 全体の状態
	 *
	 * @param context	コンテキスト
	 */
	private void status (WebContext context) {

		context.response().json("row", new Data()
			.putData("batch_enabled", !BatchExecutor.isAllNotStart())
			.putData("batch_running", BatchExecutor.isExecutingBatch())
			.putData("scheduler_enabled", SchedulerControl.isEnabled())
			.putData("scheduler_running", SchedulerControl.isRunning()));

	}

	/**
	 * 全体の入り切り
	 *
	 * @param context	コンテキスト
	 */
	private void statusChange (WebContext context) {

		Data request = context.request().bodyAll();

		String kind = request.getStringOptional("kind");
		boolean enable = request.getBoolean("enabled");

		boolean ok = switch (kind) {
			case "batch" -> enable ? BatchExecutor.releaseAll() : BatchExecutor.stopAll();
			case "scheduler" -> enable ? SchedulerControl.enable() : SchedulerControl.disable();
			// 移送元は知らない kind でも 200 を返していた
			default -> false;
		};

		if (!ok) {
			context.response().code(400).json("error", "変更できませんでした: kind=" + kind);
			return;
		}

		context.response().json("ok", true);

	}

	// endregion

}
