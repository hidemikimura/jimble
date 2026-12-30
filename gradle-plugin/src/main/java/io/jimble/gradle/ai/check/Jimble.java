package io.jimble.gradle.ai.check;

import java.util.Set;

/**
 * 規則が照らす jimble の型
 *
 * <p>
 * <b>本体で型を動かしたら、ここも直す。</b>jimble-docs の {@code CheckTypesTest} が、どれも本体にあることを確かめる。
 * </p>
 */
public final class Jimble {

	/** リクエスト */
	public static final String REQUEST = "io.jimble.web.request.Request";

	/** ルーター */
	public static final String ROUTER = "io.jimble.web.router.Router";

	/** コントローラ（JimbleApp の親） */
	public static final String CONTROLLER = "io.jimble.web.router.Controller";

	/** ログイン */
	public static final String AUTH = "io.jimble.web.auth.Auth";

	/** remember-me */
	public static final String REMEMBER = "io.jimble.web.auth.Remember";

	/** ロックアウト */
	public static final String LOCKOUT = "io.jimble.web.auth.Lockout";

	/** DB */
	public static final String DB = "io.jimble.db.DB";

	/** トランザクション */
	public static final String TX = "io.jimble.db.Tx";

	/** データソース */
	public static final String DB_UTIL = "io.jimble.db.DBUtil";

	/** SQL の失敗（TransactionException・DuplicateKeyException の親） */
	public static final String SQL_EXCEPTION = "io.jimble.db.SqlExecuteException";

	/** 確定できなかった */
	public static final String TX_EXCEPTION = "io.jimble.db.TransactionException";

	/** マイグレーション */
	public static final String MIGRATION = "io.jimble.db.migration.Migration";

	/** SQL ビルダーの親 */
	public static final String SQL_BUILDER = "io.jimble.db.sql.AbstractBuilder";

	/** バッチの登録 */
	public static final String BATCH_REGISTRY = "io.jimble.batch.BatchRegistry";

	/** バッチのテーブル */
	public static final String BATCH_TABLES = "io.jimble.batch.BatchTables";

	/** 常駐スケジューラ */
	public static final String DB_SCHEDULER = "io.jimble.batch.scheduler.DbScheduler";

	/** ログ */
	public static final String LOG = "io.jimble.util.log.Log";

	/** ルートを登録するメソッド（入れ子の path も、中にルートがあるものとして数える） */
	public static final Set<String> ROUTES = Set.of(
		"get", "post", "put", "delete", "patch", "head", "options", "any", "ws", "sse", "install", "path", "route", "mount");

	private Jimble () {
	}

}
