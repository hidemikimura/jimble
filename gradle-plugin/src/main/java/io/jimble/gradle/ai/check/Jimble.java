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

	/** SQL ビルダーの入口 */
	public static final String SQL = "io.jimble.db.sql.SQL";

	/** SELECT のビルダー */
	public static final String SELECT_BUILDER = "io.jimble.db.sql.SelectBuilder";

	/** INSERT のビルダー */
	public static final String INSERT_BUILDER = "io.jimble.db.sql.InsertBuilder";

	/** FROM に置く副問い合わせ */
	public static final String SUB_QUERY = "io.jimble.db.sql.SubQuery";

	/** 表（生成コードの親） */
	public static final String TABLE = "io.jimble.db.sql.definition.table.Table";

	/** 名前だけの表 */
	public static final String TEMPORARY_TABLE = "io.jimble.db.sql.definition.table.TemporaryTable";

	/** 式の部品 */
	public static final String DSL = "io.jimble.db.sql.query.dsl.Dsl";

	/** 列 */
	public static final String COLUMN = "io.jimble.db.sql.definition.column.Column";

	/** 列（表の行から読むときの形） */
	public static final String I_COLUMN = "io.jimble.util.data.definition.IColumn";

	/** SELECT の項目にできる式（{@code Dsl.lower(...)} など） */
	public static final String SELECT_ITEM = "io.jimble.db.sql.query.select.ISelect";

	/** 式の部品の親（{@code Dsl.daysAgo(...)} など） */
	public static final String DSL_ITEM = "io.jimble.db.sql.query.dsl.IDsl";

	/** 条件 */
	public static final String WHERE = "io.jimble.db.sql.query.where.IWhere";

	/** バッチの登録 */
	public static final String BATCH_REGISTRY = "io.jimble.batch.BatchRegistry";

	/** バッチのテーブル */
	public static final String BATCH_TABLES = "io.jimble.batch.BatchTables";

	/** バッチの結果 */
	public static final String BATCH_RESULT = "io.jimble.batch.BatchResult";

	/** 常駐スケジューラ */
	public static final String DB_SCHEDULER = "io.jimble.batch.scheduler.DbScheduler";

	/** ログ */
	public static final String LOG = "io.jimble.util.log.Log";

	/** 行・入力 */
	public static final String DATA = "io.jimble.util.data.Data";

	/** メール */
	public static final String MAILER = "io.jimble.util.mail.Mailer";

	/** メールの送り口 */
	public static final String MAIL_TRANSPORT = "io.jimble.util.mail.MailTransport";

	/** MQ に積むもの */
	public static final String MQ_EXECUTOR = "io.jimble.mq.MqExecutor";

	/** Cookie */
	public static final String COOKIES = "io.jimble.web.cookie.Cookies";

	/** 応答 */
	public static final String RESPONSE = "io.jimble.web.response.Response";

	/** 流量制限 */
	public static final String RATE_LIMITS = "io.jimble.web.ratelimit.RateLimits";

	/** 流量制限の置き場 */
	public static final String RATE_LIMIT_STORE = "io.jimble.web.ratelimit.RateLimitStore";

	/** 検査の規則 */
	public static final String VALIDATION_RULES = "io.jimble.web.validation.ValidationRules";

	/** ルートを登録するメソッド（入れ子の path も、中にルートがあるものとして数える） */
	public static final Set<String> ROUTES = Set.of(
		"get", "post", "put", "delete", "patch", "head", "options", "any", "ws", "sse", "install", "path", "route", "mount");

	private Jimble () {
	}

}
