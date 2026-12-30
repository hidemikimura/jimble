package io.jimble.db;

import io.jimble.util.exception.CodeException;

import io.jimble.util.annotation.CheckReturnValue;

import io.jimble.util.internal.Docs;
import com.typesafe.config.Config;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import io.agroal.api.AgroalDataSource;
import io.agroal.api.configuration.AgroalConnectionFactoryConfiguration;
import io.agroal.api.configuration.AgroalConnectionPoolConfiguration;
import io.agroal.api.configuration.AgroalDataSourceConfiguration;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import io.agroal.api.exceptionsorter.MySQLExceptionSorter;
import io.agroal.api.exceptionsorter.PostgreSQLExceptionSorter;
import io.agroal.api.security.NamePrincipal;
import io.agroal.api.security.SimplePassword;
import io.jimble.util.conf.Conf;
import io.jimble.util.metrics.Metrics;
import io.jimble.util.io.IOUtil;
import io.jimble.util.data.Data;
import io.jimble.db.cache.DBCache;
import io.jimble.db.lock.DBLock;
import io.jimble.db.log.DBLog;
import io.jimble.db.value.DBValue;
import io.jimble.db.internal.version.DBVersion;
import io.jimble.core.lifecycle.Shutdown;
import io.jimble.util.log.Log;
import io.jimble.db.redis.RedisClient;
import io.jimble.db.redis.lock.RedisLock;
import io.jimble.db.sqlcache.SqlCacheConf;

import javax.sql.DataSource;
import java.util.concurrent.CopyOnWriteArrayList;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutionException;
import java.util.TreeSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

public class DBUtil {

	// region データソース

	/* データソース */
	private static final Map<String, DBSource> dataSources = new ConcurrentHashMap<>();

	/* メインデータソース */
	private static DBSource mainDataSource = null;

	/**
	 * データソース一覧を取得する
	 *
	 * @return  データソース一覧
	 */
	public static List<DBSource> getDataSourceList () {

		return new ArrayList<>(dataSources.values());

	}

	/**
	 * 設定に書いてあるデータソースの設定を、つながずに読む
	 *
	 * <p>
	 * CLI が「どのデータソースに当てるか」を決めるため（つながらない DB に引きずられないよう、
	 * 選んだものだけを {@link #load} する）。{@code schema} が空ならデータソース名で補う（{@link #load} と同じ）。
	 * 返す順は名前の順。
	 * </p>
	 *
	 * @param conf	設定全体
	 * @return	データソース名 → 設定
	 * @throws IllegalStateException	知らないキーがある場合
	 * @since 2.7.8
	 */
	public static SortedMap<String, DBConf> readDataSourceConfs (Config conf) {

		SortedMap<String, DBConf> confs = new TreeMap<>();

		if (!conf.hasPath("db")) {
			return confs;
		}

		checkAllKeys(conf.getConfig("db"));

		for (String dbName : conf.getConfig("db").root().keySet()) {

			Config configDb;
			try {
				configDb = conf.getConfig("db").getConfig(dbName);
			} catch (Exception ignore) {
				// データソースでない値（remove_all_null_table_data など）
				continue;
			}

			DBConf dbConf = new DBConf();
			read(dbConf, configDb);
			if (dbConf.schema() == null || dbConf.schema().isEmpty()) {
				dbConf.schema(dbName);
			}

			confs.put(dbName, dbConf);

		}

		return confs;

	}

	/**
	 * メインデータソースを取得する
	 *
	 * @return	メインデータソース
	 */
	public static DBSource getMainDataSource() {

		return mainDataSource;

	}

	/**
	 * データソースを取得する
	 *
	 * @param dbName	DB名
	 * @return	データソース
	 */
	public static DBSource getDataSource(String dbName) {

		return dataSources.get(dbName);

	}

	// endregion

	// region ヘルスチェック

	/**
	 * ヘルスチェック
	 *
	 * <p>
	 * 見るのは {@code db.<名前>.required = true}（既定）のデータソースだけ（2.7.8）。
	 * 店の DB が1つ落ちただけで、Web 全体がロードバランサーから外れないようにするため。
	 * {@code required = false} のデータソースの状態は {@link #healthCheckAll()} で見る。
	 * </p>
	 *
	 * @return	required のデータソースが一つでも利用できない場合 = false
	 */
	@CheckReturnValue
	public static boolean healthCheck () {

		if (!isUseDB()) {
			return true;
		}

		for (DBSource dbSource : dataSources.values()) {
			/*
			 * 1.4 までは、失敗してもログだけ出してループを続け、<b>最後に true（健康）を返していた</b>
			 * （要件 D-190）。落ちた DB を「健康」と答える死活監視になっていた。
			 */
			if (dbSource.conf().required() && !isAlive(dbSource)) {
				return false;
			}
		}

		return true;

	}

	/**
	 * データソースごとのヘルスチェック
	 *
	 * <p>{@code required = false} のものも含めて、全部を見る。メトリクスや管理画面に出すため。</p>
	 *
	 * @return	データソース名 → 利用できる場合 = true（名前の順）
	 * @since 2.7.8
	 */
	public static SortedMap<String, Boolean> healthCheckAll () {

		SortedMap<String, Boolean> results = new TreeMap<>();

		for (DBSource dbSource : dataSources.values()) {
			results.put(dbSource.name(), isAlive(dbSource));
		}

		return results;

	}

	/**
	 * 作る管理の表の一覧を確かめる（{@code db.<名前>.framework_tables}）
	 *
	 * @param tables	書いてある表の名前
	 * @return	表の名前
	 * @throws IllegalStateException	知らない名前がある場合、db_lock が無い場合
	 */
	private static List<String> frameworkTables (List<String> tables) {

		for (String table : tables) {
			if (!FrameworkTables.PER_DATA_SOURCE.contains(table)) {
				throw new IllegalStateException("framework_tables に書ける表は %s です: %s".formatted(FrameworkTables.PER_DATA_SOURCE, table));
			}
		}

		if (!tables.contains(FrameworkTables.DB_LOCK)) {
			throw new IllegalStateException("framework_tables から db_lock は外せません（マイグレーションのロックに使います）: " + tables);
		}

		return tables;

	}

	/**
	 * そのデータソースに、その管理の表を作っているか確かめる
	 *
	 * <p>
	 * {@code db.<名前>.framework_tables} で外した表を使う API（{@code DBValue}・{@code DBCache}・{@code RedisLock} の印・
	 * {@code DBLog}）を呼んだとき、「表が無い」という SQL のエラーではなく、設定の名前を言うために使う。
	 * </p>
	 *
	 * @param db	DB
	 * @param table	表の名前
	 * @throws IllegalStateException	作っていない場合
	 * @since 2.7.8
	 */
	public static void requireFrameworkTable (DB db, String table) {

		DBSource source = dataSources.get(db.getDBName());

		if (source != null && !source.conf().frameworkTables().contains(table)) {
			throw new IllegalStateException("データソース %s には %s を作っていません（db.%s.framework_tables）"
				.formatted(source.name(), table, source.name()));
		}

	}

	/**
	 * 読めるか
	 *
	 * @param dbSource	データソース
	 * @return	読める場合 = true
	 */
	private static boolean isAlive (DBSource dbSource) {

		try (
			DB db = new DB(dbSource)
		) {
			// 読めなければ例外（下で false）
			return db.select("SELECT 1").isPresent();
		} catch (Throwable ex) {
			Log.error("DB health check failed: " + dbSource.name(), ex);
			return false;
		}

	}

	// endregion

	// region DB

	/* READ存在 */
	private static boolean useRead = false;

	/**
	 * read DB存在判定
	 *
	 * @return	存在する場合 = true
	 */
	public static boolean isUseRead () {

		return useRead;

	}

	/**
	 * DB利用判定
	 *
	 * @return  利用する場合 = true
	 */
	public static boolean isUseDB () {

		return mainDataSource != null;

	}

	/**
	 * DB一覧を取得する
	 *
	 * @return  DB一覧
	 */
	public static List<DB> getDBList () {

		List<DB> list = new ArrayList<>();
		for (DBSource dbSource : dataSources.values()) {
			list.add(new DB(dbSource));
		}

		return list;

	}

	/**
	 * DBを取得する
	 *
	 * @return  DB
	 */
	public static DB getMainDB () {

		return new DB(require(getMainDataSource(), "main"));

	}

	/**
	 * データソースがあることを確かめる（要件 F-X-05 / D-130）
	 *
	 * <p>
	 * <b>null をそのまま {@link DB} に渡さない。</b>
	 * {@link #load} は繋がらなかったときに<b>原因をログに出して false を返す</b>が、
	 * 戻り値を見ずに先へ進むと、ここで {@code NullPointerException} になる——
	 * <b>プロセスを殺した例外は DB のことを何も言わず、本当の原因は何十行も上にある</b>。
	 * </p>
	 *
	 * @param dbSource	データソース
	 * @param name		名前（ログ用）
	 * @return	データソース
	 */
	private static DBSource require (DBSource dbSource, String name) {

		if (dbSource != null) {
			return dbSource;
		}

		throw new IllegalStateException(
			("DB「%s」が読み込めていません。DBUtil.load が失敗しています"
				+ "（このすぐ上のログに原因が出ています。設定は db.%s）")
				.formatted(name, name) + Docs.see("db"));

	}

	/**
	 * DBを取得する
	 *
	 * @param dbName    DB名
	 * @return  DB
	 */
	public static DB getDB (String dbName) {

		return new DB(require(getDataSource(dbName), dbName));

	}

	/**
	 * DBを取得する
	 *
	 * @param dbSource  DBソース
	 * @return  DB
	 */
	public static DB getDB (DBSource dbSource) {

		return new DB(dbSource);

	}

	// endregion


	// region DB設定を読み込む

	/**
	 * DB設定を読み込む
	 *
	 * <p>
	 * <b>繋がらなければ例外で止まる</b>（2.0。要件 D-193）。1.x は原因をログに出して {@code false} を返したので、
	 * <b>戻り値を見ずに先へ進むとサーバーは起動してしまい</b>、最初にリクエストが来たところで落ちていた（F-X-05 / D-130）。
	 * 設定に {@code db} が無ければ何もしない。
	 * </p>
	 *
	 * @param conf		Conf
	 * @param appCls	クラスパスの起点（マイグレーション SQL をここから探す）
	 * @throws SqlExecuteException	データソースを作れなかったとき（コード {@code DB_007}。元の例外は cause の cause）
	 * @throws IllegalStateException	{@code sql_cache.ttl} に単位が書いていないとき
	 */
	public static void load (Config conf, Class<?> appCls) {

		load(conf, appCls, false);

	}

	/**
	 * DB設定を、読取り専用で読み込む（D-322）
	 *
	 * <p>
	 * スキーマを見るだけの道具（生成物の確認・{@code migrateCheck}）のための入口。{@link #load} が裏でする書込みを何もしない。
	 * </p>
	 * <ul>
	 *   <li>データベースが無くても作らない（{@code create_database_sql} を流さず、無いことを例外で言う）</li>
	 *   <li>管理の表（{@code db_lock} など）を作らない・上げない</li>
	 *   <li>{@link #addDataSourceTask}・{@link #addStartupTask} で登録した処理（起動時のマイグレーションなど）を流さない</li>
	 *   <li><b>接続を読取り専用にする。</b>それでも書こうとした文は、DB が断って例外になる</li>
	 * </ul>
	 *
	 * <p>
	 * プールは {@code connection_pool_type} によらず HikariCP を使う。<b>アプリの起動には使わない</b>
	 * （管理の表が無いので、ロック・DB キャッシュなどが動かない）。接続に付ける印なので、
	 * PgBouncer のトランザクションモードのように、接続をほかの利用者と使い回すものを通さない。
	 * </p>
	 *
	 * @param conf		Conf
	 * @param appCls	クラスパスの起点
	 * @throws SqlExecuteException	データソースを作れなかったとき（データベースが無いときも。コード {@code DB_007}）
	 * @since 3.6.0
	 */
	public static void loadReadOnly (Config conf, Class<?> appCls) {

		load(conf, appCls, true);

	}

	/**
	 * DB設定を読み込む
	 *
	 * @param conf		Conf
	 * @param appCls	クラスパスの起点
	 * @param readOnly	読取り専用で読み込む場合 = true
	 */
	private static void load (Config conf, Class<?> appCls, boolean readOnly) {

		// 覚えた結果の列の読み方を忘れる（設定やデータソースが変わる。テストで表を作り直すときも。3.0.0）
		io.jimble.db.internal.data.FetchHints.clear();

		/*
		 * <b>Redis の設定の誤りも、起動のときに落とす</b>（2.7.12）。Redis は最初に使うときに繋ぐので、
		 * ここで見ないと、host と cluster.nodes の両方書きなどが起動のあとまで残る
		 */
		RedisClient.validate();

		if (!conf.hasPath("db")) {
			return;
		}

		/*
		 * <b>繋ぎにいく前に、書かれているキーを全部見る</b>（要件 D-159）。
		 *
		 * <b>読みながら見ると、投げた例外が下の catch に落ちる</b>——
		 * あそこは「そんなデータベースは無い」を拾う場所なので、
		 * <b>打ち間違いが「接続に失敗しました」に化ける</b>。
		 */
		checkAllKeys(conf.getConfig("db"));

		/*
		 * <b>sql_cache.ttl の書き間違いも、ここで落とす</b>（D-267）。
		 * 読むのは入れるときなので、{@code ttl = 300}（単位なし）は入れるたびに失敗してログに出るだけで、
		 * <b>キャッシュが黙って効かない</b>。切っているときも見る（あとで有効にした日に落ちないように）。
		 */
		SqlCacheConf.ttl();

		// 「全部止める」に預ける（要件 D-77）。プールは最後に閉じたい
		Shutdown.add("DB", DBUtil::stop);

		List<String> dbNames = new ArrayList<>(conf.getConfig("db").root().keySet());
		int parallelism = startupParallelism(conf);

		if (parallelism <= 1) {

			for (String dbName : dbNames) {
				loadDataSource(conf, dbName, appCls, readOnly);
			}

		} else {

			/*
			 * <b>主を先に1つで読み、残りを並べて読む</b>（db.startup_parallelism。2.7.8）。
			 * データソースごとの処理（マイグレーションなど）が主を当てにしても、主はもう読み込んである
			 */
			String main = mainCandidate(conf, dbNames);
			loadDataSource(conf, main, appCls, readOnly);

			List<String> rest = new ArrayList<>(dbNames);
			rest.remove(main);

			loadInParallel(conf, rest, appCls, parallelism, readOnly);

		}

		/*
		 * 主は required = false にできない（主が無いとスケジューラもセッションも動かない）。
		 * main = true を書いていなければ最初に読んだものが主になり、あとで main = true が来れば替わるので、読み終えてから見る
		 */
		if (mainDataSource != null && !mainDataSource.conf().required()) {
			throw new IllegalStateException("主のデータソースは required = false にできません: db.%s".formatted(mainDataSource.name()));
		}

		// 接続プールの使用率をメトリクスへ（要件 NF-O-04）
		registerPoolMetrics();

		if (mainDataSource != null && !readOnly) {
			// DB sticky
			DBSticky.init();

			// 全データソースの初期化後の処理
			// （バッチ・スケジューラ・コードマイグレーションなど、上位モジュールが登録する）
			for (Runnable task : STARTUP_TASKS) {
				task.run();
			}
		}

	}

	/**
	 * データソースを1つ読み込む
	 *
	 * @param conf		設定全体
	 * @param dbName	データソース名（データソースでない値なら何もしない）
	 * @param appCls	クラスパスの起点
	 * @param readOnly	読取り専用で読み込む場合 = true
	 */
	private static void loadDataSource (Config conf, String dbName, Class<?> appCls, boolean readOnly) {


		Log.info("load DB: " + dbName);

		DBSource dbSource = new DBSource();
		dbSource.name(dbName);

		Config configDb;
		try {
			configDb = conf.getConfig("db").getConfig(dbName);
		} catch (Exception ignore) {
			// データソースでない値（remove_all_null_table_data・startup_parallelism など）
			return;
		}

		long start = 0;
		long end = 0;

		// write
		DBConf writeDbConf = new DBConf();
		writeDbConf.readOnly(readOnly);
		boolean isCreated = false;

		// 起動時につながったか（required = false のデータソースは、つながらなくても続ける。2.7.8）
		boolean available = true;

		try {
			while (true) {
				try {
					start = System.currentTimeMillis();
					read(writeDbConf, configDb);
					dbSource.conf(writeDbConf);
					if (dbSource.conf().schema() == null || dbSource.conf().schema().isEmpty()) {
						dbSource.conf().schema(dbName);
					}
					dbSource.dataSource(createDataSource(writeDbConf));
					end = System.currentTimeMillis();

					{
						/*
						 * 移送元はここで new Exception("Unknown database") に潰していた。
						 * <b>パスワード違いも「データベースが無い」に見えてしまい、</b>
						 * 作りにいって二度失敗する。元の例外をそのまま上げる。
						 */
						dbSource.dataSource().getConnection().close();
					}

					String version = "unknown";
					try (
						Connection connection = dbSource.dataSource().getConnection();
						PreparedStatement st = connection.prepareStatement(dbSource.dialect().versionSql());
						ResultSet resultSet = st.executeQuery()
					) {
						resultSet.next();
						version = resultSet.getString("version");
					} catch (Exception ex) {
						Log.error(ex);
					}
					Log.info("success create write datasource: " + dbName + ":" + version + " (" + (end - start) +"ms)");
					break;
				} catch (Exception ex) {
					/*
					 * 「そんなデータベースは無い」の文言は製品ごとに違う（要件 F-D-30）。
					 * MySQL は Unknown database、PostgreSQL は database "x" does not exist。
					 */
					if (dbSource.dialect().isUnknownDatabase(ex.getMessage())) {
						if (readOnly) {
							throw loadFailed("データベースがありません。読取りだけの経路では作りません。先に migrate を実行してください", dbName, ex);
						}
						if (writeDbConf.createDatabaseSql() == null || writeDbConf.createDatabaseSql().isEmpty()) {
							throw loadFailed("failed create write datasource", dbName, ex);
						}
						if (isCreated) {
							throw loadFailed("failed create write datasource", dbName, ex);
						}
						isCreated = true;
						String url = writeDbConf.url();
						writeDbConf.url(dbSource.dialect().maintenanceUrl(url));
						try {
							DataSource dataSource = createDataSource(writeDbConf);
							PreparedStatement st = null;
							try (
								Connection connection = dataSource.getConnection()
							) {
								st = connection.prepareStatement(writeDbConf.createDatabaseSql());
								st.execute();
							} catch (Exception ex3) {
								throw loadFailed("failed create write datasource", dbName, ex);
							} finally {
								writeDbConf.url(url);
								if (st != null) {
									IOUtil.close(st);
								}
							}
						} catch (Exception ex2) {
							throw loadFailed("failed create write datasource", dbName, ex);
						}
					} else {
						throw loadFailed("failed create write datasource", dbName, ex);
					}
				}
			}
		} catch (SqlExecuteException ex) {

			if (writeDbConf.required()) {
				throw ex;
			}

			available = false;

			Log.warn(("データソース %s につながりませんでした。required = false なので起動を続けます"
				+ "（DB が戻れば使えます。管理の表とマイグレーションは当てていません）: %s").formatted(dbName, ex.getMessage()));

			// required = false のプールは作る時点ではつながないので、作れば残る
			if (dbSource.dataSource() == null) {
				dbSource.dataSource(createDataSource(writeDbConf));
			}

		}

		// read
		if (configDb.hasPath("read")) {
			try {
				start = System.currentTimeMillis();
				DBSource readDbSource = new DBSource();
				readDbSource.name(dbName);
				DBConf readDbConf = DBConf.from(writeDbConf);
				read(readDbConf, configDb.getConfig("read"));
				readDbSource.conf(readDbConf);
				if (readDbSource.conf().schema() == null || readDbSource.conf().schema().isEmpty()) {
					readDbSource.conf().schema(dbName);
				}
				readDbSource.dataSource(createDataSource(readDbConf));
				dbSource.readSource(readDbSource);
				useRead = true;
				end = System.currentTimeMillis();
				Log.info("success create read datasource: " + dbName + " (" + (end - start) +"ms)");
			} catch (Exception ex) {
				throw loadFailed("failed create read datasource", dbName, ex);
			}
		}

		// subs
		if (configDb.hasPath("subs")) {
			for (String subDbName : configDb.getConfig("subs").root().keySet()) {
				Config subConfig = configDb.getConfig("subs").getConfig(subDbName);

				try {
					start = System.currentTimeMillis();
					DBSource subDbSource = new DBSource();
					subDbSource.parent(dbSource);
					subDbSource.name(dbName);
					DBConf subDbConf = DBConf.from(writeDbConf);
					read(subDbConf, subConfig);
					subDbSource.conf(subDbConf);
					if (subDbSource.conf().schema() == null || subDbSource.conf().schema().isEmpty()) {
						subDbSource.conf().schema(dbName);
					}
					subDbSource.dataSource(createDataSource(subDbConf));

					if (subConfig.hasPath("read")) {
						DBSource readDbSource = new DBSource();
						readDbSource.name(dbName);
						DBConf readDbConf = DBConf.from(subDbConf);
						read(readDbConf, subConfig.getConfig("read"));
						readDbSource.conf(readDbConf);
						if (readDbSource.conf().schema() == null || readDbSource.conf().schema().isEmpty()) {
							readDbSource.conf().schema(dbName);
						}
						readDbSource.dataSource(createDataSource(readDbConf));
						subDbSource.readSource(readDbSource);
					}

					subDbSource.cacheName(subCacheName(dbSource, writeDbConf, subDbName, subDbConf));
					dbSource.putSubDBSource(subDbName, subDbSource);
					end = System.currentTimeMillis();
					Log.info("success create sub datasource: " + dbName + " (" + (end - start) +"ms)");
				} catch (Exception ex) {
					throw loadFailed("failed create subs datasource", dbName, ex);
				}
			}
		}

		dataSources.put(dbName, dbSource);

		// 並べて読むときは主を先に1つで読むが、念のため取り合わないようにする
		synchronized (DBUtil.class) {
			if (mainDataSource == null || (configDb.hasPath("main") && configDb.getBoolean("main"))) {
				mainDataSource = dbSource;

				/*
				 * データソースが分からないところで使う既定の方言（要件 F-D-30）。
				 * builder.sql() を引数なしで呼んだとき、主データソースの製品になる。
				 */
				io.jimble.db.dialect.Dialects.defaultDialect(dbSource.dialect());
			}
		}

		if (readOnly) {
			// 管理の表もマイグレーションも、読むだけの経路では流さない（D-322）
			return;
		}

		if (!available) {
			// つながってから起動し直すか、CLI の migrate で当てる
			return;
		}

		// DB version
		DBVersion.load(getDB(dbName));

		// 管理の表（db.<名前>.framework_tables で絞れる。2.7.8）
		List<String> frameworkTables = dbSource.conf().frameworkTables();

		// DB log
		if (frameworkTables.contains(FrameworkTables.DB_LOG)) {
			DBLog.init(getDB(dbName));
		}

		// DB value
		if (frameworkTables.contains(FrameworkTables.DB_VALUE)) {
			DBValue.init(getDB(dbName));
		}

		// DB lock（外せない）
		DBLock.init(getDB(dbName));

		// Redis Lock
		if (frameworkTables.contains(FrameworkTables.REDIS_LOCK)) {
			RedisLock.init(getDB(dbName));
		}

		// DB cache
		if (frameworkTables.contains(FrameworkTables.DB_CACHE)) {
			DBCache.init(getDB(dbName));
		}

		// データソースごとの追加処理
		// （マイグレーション・レートリミットなど、上位モジュールが登録する）
		for (DataSourceTask task : DATA_SOURCE_TASKS) {
			task.run(dbSource, getDB(dbName), appCls);
		}

	}

	/**
	 * 起動時の確かめを並べる数（{@code db.startup_parallelism}。既定 1 で、これまでどおり1つずつ）
	 *
	 * @param conf	設定全体
	 * @return	並べる数
	 * @throws IllegalStateException	1 より小さい場合
	 */
	private static int startupParallelism (Config conf) {

		if (!conf.hasPath(KEY_STARTUP_PARALLELISM)) {
			return 1;
		}

		int parallelism = conf.getInt(KEY_STARTUP_PARALLELISM);

		if (parallelism < 1) {
			throw new IllegalStateException("%s は 1 以上にしてください: %d".formatted(KEY_STARTUP_PARALLELISM, parallelism));
		}

		return parallelism;

	}

	/** 起動時の確かめを並べる数 */
	public static final String KEY_STARTUP_PARALLELISM = "db.startup_parallelism";

	/**
	 * 主になるデータソースの名前（main = true のもの。無ければ最初に書いたもの。1つずつ読むときと同じ）
	 *
	 * @param conf		設定全体
	 * @param dbNames	db の中の名前（書いた順）
	 * @return	名前
	 */
	private static String mainCandidate (Config conf, List<String> dbNames) {

		String first = null;
		String main = null;

		for (String dbName : dbNames) {
			Config configDb;
			try {
				configDb = conf.getConfig("db").getConfig(dbName);
			} catch (Exception ignore) {
				continue;
			}
			if (first == null) {
				first = dbName;
			}
			if (configDb.hasPath("main") && configDb.getBoolean("main")) {
				main = dbName;
			}
		}

		return main != null ? main : first;

	}

	/**
	 * データソースを並べて読み込む
	 *
	 * <p>
	 * 1つでも失敗したら、全部が終わるのを待ってから、最初の失敗を投げる（1つずつ読むときと同じく、起動は止まる）。
	 * ログはデータソースの名前を付けて出しているので、並べても、どのデータソースの話かは分かる。
	 * </p>
	 *
	 * @param conf			設定全体
	 * @param dbNames		データソース名
	 * @param appCls		クラスパスの起点
	 * @param parallelism	並べる数
	 * @param readOnly		読取り専用で読み込む場合 = true
	 */
	private static void loadInParallel (Config conf, List<String> dbNames, Class<?> appCls, int parallelism, boolean readOnly) {

		AtomicInteger threads = new AtomicInteger();
		ExecutorService executor = Executors.newFixedThreadPool(Math.min(parallelism, Math.max(1, dbNames.size())), runnable -> {
			Thread thread = new Thread(runnable, "jimble-db-load-" + threads.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		});

		try {

			List<Future<?>> futures = new ArrayList<>();
			for (String dbName : dbNames) {
				futures.add(executor.submit(() -> loadDataSource(conf, dbName, appCls, readOnly)));
			}

			RuntimeException first = null;

			for (Future<?> future : futures) {
				try {
					future.get();
				} catch (ExecutionException ex) {
					Throwable cause = ex.getCause();
					if (first == null) {
						first = cause instanceof RuntimeException runtime ? runtime : new IllegalStateException(cause.getMessage(), cause);
					}
				} catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("データソースの読み込みを待っているあいだに割り込まれました", ex);
				}
			}

			if (first != null) {
				throw first;
			}

		} finally {
			executor.shutdownNow();
		}

	}

	/**
	 * サブの SQL 結果キャッシュの名前
	 *
	 * <p>
	 * 親と同じ URL なら親の名前（同じ表なので、サブで書いたら親のキャッシュも消える）。
	 * 別の DB なら「親.サブ」。先に読んだサブと同じ URL なら、そのサブと同じ名前（2.7.8）。
	 * </p>
	 *
	 * @param parent		親
	 * @param parentConf	親の設定
	 * @param subName		サブの名前
	 * @param subConf		サブの設定
	 * @return	名前
	 */
	private static String subCacheName (DBSource parent, DBConf parentConf, String subName, DBConf subConf) {

		if (Objects.equals(parentConf.url(), subConf.url())) {
			return parent.name();
		}

		for (DBSource other : parent.subsDbSourceMap().values()) {
			if (Objects.equals(other.conf().url(), subConf.url())) {
				return other.cacheName();
			}
		}

		return parent.name() + "." + subName;

	}

	/**
	 * データソースを作れなかった
	 *
	 * @param what		何をしていたか
	 * @param dbName	DB名
	 * @param ex		元の例外
	 * @return	投げる例外
	 */
	private static SqlExecuteException loadFailed (String what, String dbName, Exception ex) {

		return new SqlExecuteException(
			"データソースを作れませんでした（" + what + "）: " + dbName + ": " + ex.getMessage(),
			new CodeException("DB_007", ex.getMessage(), ex));

	}

	// endregion

	// region 起動タスク

	/**
	 * データソースごとに1回実行する処理
	 *
	 * <p>
	 * マイグレーションやレートリミットのテーブル作成など、<b>DB より上位のモジュールが登録する。</b>
	 * これにより jimble-db が上位モジュールを知らずに済む。
	 * </p>
	 */
	@FunctionalInterface
	public interface DataSourceTask {

		/**
		 * 実行する
		 *
		 * @param dbSource	データソース
		 * @param db		DB
		 * @param appClass	アプリケーションクラス
		 */
		void run (DBSource dbSource, DB db, Class<?> appClass);

	}

	/* データソースごとの処理 */
	private static final List<DataSourceTask> DATA_SOURCE_TASKS = new CopyOnWriteArrayList<>();

	/* 全データソース初期化後の処理 */
	private static final List<Runnable> STARTUP_TASKS = new CopyOnWriteArrayList<>();

	/**
	 * データソースごとの処理を登録する
	 *
	 * <p><b>{@link #load(Config, Class)} より前に呼ぶこと。</b></p>
	 *
	 * @param task	処理
	 */
	public static void addDataSourceTask (DataSourceTask task) {

		DATA_SOURCE_TASKS.add(task);

	}

	/**
	 * 全データソース初期化後の処理を登録する
	 *
	 * <p><b>{@link #load(Config, Class)} より前に呼ぶこと。</b></p>
	 *
	 * @param task	処理
	 */
	public static void addStartupTask (Runnable task) {

		STARTUP_TASKS.add(task);

	}

	// endregion

	// region 接続プールのメトリクス

	/** 接続プールのメトリクスの名前の頭 */
	private static final String POOL_METRICS_PREFIX = "db.pool.";

	/**
	 * 接続プールの使用率をメトリクスに登録する（要件 NF-O-04）
	 *
	 * <p>
	 * <b>読むだけで、SQL は打たない。</b>プールが自分で持っている数を引くだけである
	 * （{@code Metrics.snapshot()} が DB を触ると、<b>DB が詰まっているときに限って
	 * メトリクスも取れなくなる</b>）。
	 * </p>
	 */
	private static void registerPoolMetrics () {

		for (DBSource source : dataSources.values()) {

			registerPoolMetrics(source.name(), source);

			for (Map.Entry<String, DBSource> sub : source.subsDbSourceMap().entrySet()) {
				registerPoolMetrics("%s.%s".formatted(source.name(), sub.getKey()), sub.getValue());
			}

		}

	}

	/**
	 * 1つ登録する（読み取り用があればそれも）
	 *
	 * @param name		名前
	 * @param source	データソース
	 */
	private static void registerPoolMetrics (String name, DBSource source) {

		registerPoolMetrics(name, source.dataSource());

		if (source.readSource() != null) {
			registerPoolMetrics("%s.read".formatted(name), source.readSource().dataSource());
		}

	}

	/**
	 * プールの数をゲージにする
	 *
	 * @param name			名前
	 * @param dataSource	データソース
	 */
	private static void registerPoolMetrics (String name, DataSource dataSource) {

		String prefix = POOL_METRICS_PREFIX + name + ".";

		if (dataSource instanceof HikariDataSource hikari) {

			Metrics.gauge(prefix + "active", () -> hikariValue(hikari, HikariPoolMXBean::getActiveConnections));
			Metrics.gauge(prefix + "idle", () -> hikariValue(hikari, HikariPoolMXBean::getIdleConnections));
			Metrics.gauge(prefix + "total", () -> hikariValue(hikari, HikariPoolMXBean::getTotalConnections));
			Metrics.gauge(prefix + "waiting", () -> hikariValue(hikari, HikariPoolMXBean::getThreadsAwaitingConnection));

			return;

		}

		if (dataSource instanceof AgroalDataSource agroal) {

			Metrics.gauge(prefix + "active", () -> agroal.getMetrics().activeCount());
			Metrics.gauge(prefix + "idle", () -> agroal.getMetrics().availableCount());
			Metrics.gauge(prefix + "total", () -> agroal.getMetrics().activeCount() + agroal.getMetrics().availableCount());
			Metrics.gauge(prefix + "waiting", () -> agroal.getMetrics().awaitingCount());

		}

	}

	/**
	 * Hikari から1つ引く
	 *
	 * <p>
	 * <b>プールが立ち上がる前と閉じたあとは MXBean が null になる。</b>
	 * そのまま呼ぶと、メトリクスを見るたびに警告が出る
	 * </p>
	 *
	 * @param hikari	データソース
	 * @param reader	引くもの
	 * @return 値。取れなければ 0
	 */
	private static long hikariValue (HikariDataSource hikari, java.util.function.ToIntFunction<HikariPoolMXBean> reader) {

		HikariPoolMXBean pool = hikari.getHikariPoolMXBean();

		return pool == null ? 0 : reader.applyAsInt(pool);

	}

	/**
	 * 登録したゲージを外す
	 */
	private static void removePoolMetrics () {

		for (String name : Metrics.gaugeNames()) {
			if (name.startsWith(POOL_METRICS_PREFIX)) {
				Metrics.removeGauge(name);
			}
		}

	}

	// endregion

	// region 終了処理

	/**
	 * 終了処理
	 */
	public static void stop () {

		for (DBSource source : dataSources.values()) {
			try {
				((HikariDataSource) source.dataSource()).close();
			} catch (Exception ignore) {}
			try {
				((AgroalDataSource) source.dataSource()).close();
			} catch (Exception ignore) {}
			if (source.readSource() != null) {
				try {
					((HikariDataSource) source.readSource().dataSource()).close();
				} catch (Exception ignore) {}
				try {
					((AgroalDataSource) source.readSource().dataSource()).close();
				} catch (Exception ignore) {}
			}
			for (DBSource sub : source.subsDbSourceMap().values()) {
				try {
					((HikariDataSource) sub.dataSource()).close();
				} catch (Exception ignore) {}
				try {
					((AgroalDataSource) sub.dataSource()).close();
				} catch (Exception ignore) {}
				if (sub.readSource() != null) {
					try {
						((HikariDataSource) sub.readSource().dataSource()).close();
					} catch (Exception ignore) {}
					try {
						((AgroalDataSource) sub.readSource().dataSource()).close();
					} catch (Exception ignore) {}
				}
			}
		}

		removePoolMetrics();

		dataSources.clear();

		Log.info("DB stoppped");

	}

	// endregion

	// region データソースを作成する

	/**
	 * データソースを作成する
	 *
	 * @param dbConf	DB設定
	 * @return	データソース
	 */
	private static DataSource createDataSource (DBConf dbConf) {

		// 読取り専用は、つなぐたびに SQL を流す入れ物が要る。道具が短く使うだけなので、プールは HikariCP に決めている
		if (!dbConf.readOnly() && "agroal".equalsIgnoreCase(dbConf.connectionPoolType())) {
			try {
				return AgroalDataSource.from(new AgroalDataSourceConfigurationSupplier()
					.dataSourceImplementation(AgroalDataSourceConfiguration.DataSourceImplementation.AGROAL)
					/*
					 * 接続プールの使用率を出すため（要件 NF-O-04）。
					 * Agroal は<b>これを切ると getMetrics() が 0 しか返さない</b>。
					 * 中身は取得・返却のたびのカウンタで、費用は無視できる
					 */
					.metricsEnabled(true)
					.connectionPoolConfiguration(cp -> {
							cp
								/*
								 * <b>生存確認の SQL は validator に渡す。</b>かつては initialSql（接続直後に1度だけ流す SQL）に
								 * 入れていたので生存確認には使われず、しかも connection_init_sql を押しのけていた。
								 */
								.connectionValidator(dbConf.connectionTestQuery() != null && !dbConf.connectionTestQuery().isEmpty()
									? AgroalConnectionPoolConfiguration.ConnectionValidator.sqlValidator(dbConf.connectionTestQuery(), 5)
									: AgroalConnectionPoolConfiguration.ConnectionValidator.defaultValidator())
								.validateOnBorrow(dbConf.validateOnBorrow())
								.exceptionSorter(exceptionSorter(dbConf))
								.connectionFactoryConfiguration(cf -> {
										cf
											.autoCommit(true)
										;
										if (dbConf.url() != null && !dbConf.url().isEmpty()) {
											cf.jdbcUrl(dbConf.url());
										}
										if (dbConf.driver() != null && !dbConf.driver().isEmpty()) {
											cf.connectionProviderClassName(dbConf.driver());
										}
										if (dbConf.user() != null && !dbConf.user().isEmpty()) {
											cf.principal(new NamePrincipal(dbConf.user()));
										}
										if (dbConf.password() != null) {
											cf.credential(new SimplePassword(dbConf.password()));
										}
										if (dbConf.transactionIsolation() != null) {
											try {
												AgroalConnectionFactoryConfiguration.TransactionIsolation transactionIsolation = AgroalConnectionFactoryConfiguration.TransactionIsolation.valueOf(dbConf.transactionIsolation());
												cf.jdbcTransactionIsolation(transactionIsolation);
											} catch (Exception ignore) {}
										}
										if (dbConf.connectionTimeout() > 0) {
											cf.loginTimeout(Duration.ofMillis(dbConf.connectionTimeout()));
										}
										if (dbConf.connectionInitSql() != null && !dbConf.connectionInitSql().isEmpty()) {
											cf.initialSql(dbConf.connectionInitSql());
										}
										return cf;
									}
								)
							;
							// 大きさは必ず渡す（既定は DBConf が持つ。D-201）
							cp.maxSize(dbConf.maximumPoolSize());
							cp.minSize(dbConf.minimumIdle());
							cp.initialSize(dbConf.minimumIdle());
							if (dbConf.connectionTimeout() > 0) {
								cp.acquisitionTimeout(Duration.ofMillis(dbConf.connectionTimeout() + 1000));
							}
							/*
							 * <b>keepalive_time は keepalive_time の値で渡す。</b>かつては idleValidationTimeout に
							 * idle_timeout（既定 10 分）を入れていた。HikariCP の keepaliveTime に当たるのは
							 * 裏の定期確認（validationTimeout）で、あわせて「それより長く寝ていた接続は渡す前に確かめる」
							 * （idleValidationTimeout）にも同じ値を使う
							 */
							if (dbConf.keepaliveTime() > 0) {
								cp.validationTimeout(Duration.ofMillis(dbConf.keepaliveTime()));
								cp.idleValidationTimeout(Duration.ofMillis(dbConf.keepaliveTime()));
							}
							if (dbConf.leakTimeout() > 0) {
								cp.leakTimeout(Duration.ofMillis(dbConf.leakTimeout()));
							}
							if (dbConf.idleTimeout() > 0) {
								cp.reapTimeout(Duration.ofMillis(dbConf.idleTimeout()));
							}
							if (dbConf.maxLifetime() > 0) {
								cp.maxLifetime(Duration.ofMillis(dbConf.maxLifetime()));
							}
							return cp;
						}
					)
				);
			} catch (Exception ex) {
				/*
				 * <b>黙って HikariCP に切り替えない。</b>かつては catch して捨てていたので、
				 * agroal と書いたのに、何も言わずに別のプールで動いていた。
				 */
				throw new IllegalStateException("Agroal の接続プールを作れませんでした: " + ex.getMessage(), ex);
			}
		}

		HikariConfig hikariConfig = new HikariConfig();
		if (dbConf.readOnly()) {
			hikariConfig.setDataSource(new ReadOnlyDataSource(dbConf));
		} else {
			if (dbConf.driver() != null && !dbConf.driver().isEmpty()) {
				hikariConfig.setDriverClassName(dbConf.driver());
			}
			if (dbConf.url() != null && !dbConf.url().isEmpty()) {
				hikariConfig.setJdbcUrl(dbConf.url());
			}
			if (dbConf.user() != null && !dbConf.user().isEmpty()) {
				hikariConfig.setUsername(dbConf.user());
			}
			if (dbConf.password() != null) {
				hikariConfig.setPassword(dbConf.password());
			}
		}
		/*
		 * 大きさは必ず渡す（D-201）。かつては 0 なら渡さなかったので、書かないと
		 * HikariCP の既定（最小も上限と同じ 10）になり、ドキュメントの既定（最小 1）と違っていた。
		 */
		hikariConfig.setMaximumPoolSize(dbConf.maximumPoolSize());
		hikariConfig.setMinimumIdle(dbConf.minimumIdle());
		if (dbConf.idleTimeout() > 0) {
			hikariConfig.setIdleTimeout(dbConf.idleTimeout());
		}
		if (dbConf.maxLifetime() > 0) {
			hikariConfig.setMaxLifetime(dbConf.maxLifetime());
		}
		if (dbConf.connectionTimeout() > 0) {
			hikariConfig.setConnectionTimeout(dbConf.connectionTimeout());
		}
		// 読取り専用のときは、読取り専用にしたあとで ReadOnlyDataSource が流す
		if (!dbConf.readOnly() && dbConf.connectionInitSql() != null && !dbConf.connectionInitSql().isEmpty()) {
			hikariConfig.setConnectionInitSql(dbConf.connectionInitSql());
		}
		if (dbConf.connectionTestQuery() != null && !dbConf.connectionTestQuery().isEmpty()) {
			hikariConfig.setConnectionTestQuery(dbConf.connectionTestQuery());
		}
		if (dbConf.keepaliveTime() > 0) {
			hikariConfig.setKeepaliveTime(dbConf.keepaliveTime());
		}
		if (dbConf.leakTimeout() > 0) {
			hikariConfig.setLeakDetectionThreshold(dbConf.leakTimeout());
		}
		if (!dbConf.required()) {
			/*
			 * <b>作る時点ではつながない</b>（required = false。2.7.8）。HikariCP の既定（1）は、作るときに1本つないで、
			 * つながらなければ例外にし、プールが残らない（あとで DB が戻っても使えない）。
			 * 負にすると、作るときには試さず、借りるときにつなぎに行く
			 */
			hikariConfig.setInitializationFailTimeout(-1);
		}

		return new HikariDataSource(hikariConfig);

	}

	/**
	 * Agroal に渡す、接続を捨てる例外の見分け方（D-202）
	 *
	 * <p>
	 * <b>Agroal の既定は「どの例外でも捨てない」</b>（{@code emptyExceptionSorter}）。
	 * これを渡していなかったので、<b>DB が再起動すると、切れた接続をプールに戻しては渡し続け</b>、
	 * DB が戻ってからも裏の定期確認（{@code keepalive_time}、既定 30 秒）が回るまで、
	 * <b>すべての問い合わせが失敗していた</b>（手元で約 20 秒、12 万件）。HikariCP は自分で見分けて捨てるので起きない。
	 * </p>
	 *
	 * <p>
	 * Agroal に同梱の、製品ごとの見分け方を使う。どちらも SQLState が {@code 08}（接続の例外）なら捨て、
	 * MySQL のほうは MySQL / MariaDB の接続切れのエラーコードも見る。
	 * 取り出すたびに確かめる（{@code validate_on_borrow}）のと違い、<b>ふだんの速さは落ちない</b>
	 * （{@code validate_on_borrow} は手元で速さが半分になった）。
	 * </p>
	 *
	 * @param dbConf	DB設定
	 * @return	見分け方
	 */
	static AgroalConnectionPoolConfiguration.ExceptionSorter exceptionSorter (DBConf dbConf) {

		String product = io.jimble.db.dialect.Dialects.productNameOrNull(dbConf.product());

		if (io.jimble.db.dialect.PostgreSqlDialect.NAME.equals(product)) {
			return new PostgreSQLExceptionSorter();
		}

		// 書いていなければ mysql（方言の既定と同じ）
		return new MySQLExceptionSorter();

	}

	/**
	 * プールの大きさを確かめる（D-201）
	 *
	 * <p>
	 * 0 以下の上限は、これまで黙って無視していた（HikariCP は自分の既定 10 で動き、Agroal は落ちた）。
	 * 最小が上限より大きいときは、これまでどおりプールに任せる（HikariCP は上限に丸め、Agroal は断る）。
	 * </p>
	 *
	 * @param dbConf	DB設定
	 * @throws IllegalStateException	上限が 1 より小さいか、最小が 0 より小さい場合
	 */
	static void checkPoolSize (DBConf dbConf) {

		if (dbConf.maximumPoolSize() < 1) {
			throw new IllegalStateException("db の maximum_pool_size は 1 以上にしてください（既定 %d）。いまの値: %d"
				.formatted(DBConf.DEFAULT_MAXIMUM_POOL_SIZE, dbConf.maximumPoolSize()) + Docs.see("db"));
		}

		if (dbConf.minimumIdle() < 0) {
			throw new IllegalStateException("db の minimum_idle は 0 以上にしてください（既定 %d）。いまの値: %d"
				.formatted(DBConf.DEFAULT_MINIMUM_IDLE, dbConf.minimumIdle()) + Docs.see("db"));
		}

	}

	/**
	 * DB設定を読み込む
	 *
	 * @param dbConf	DB設定
	 * @param config	アプリ設定
	 */
	private static void read (DBConf dbConf, Config config) {

		Conf innerConf = new Conf(config);

		checkKeys(config);

		dbConf.driver(string(innerConf, config, "driver", dbConf.driver()));
		dbConf.url(string(innerConf, config, "url", dbConf.url()));
		dbConf.user(string(innerConf, config, "username", dbConf.user()));
		dbConf.password(string(innerConf, config, "password", dbConf.password()));

		if (has(config, "maximum_pool_size")) {
			dbConf.maximumPoolSize(innerConf.getInt(spelling(config, "maximum_pool_size")));
		}
		if (has(config, "minimum_idle")) {
			dbConf.minimumIdle(innerConf.getInt(spelling(config, "minimum_idle")));
		}
		checkPoolSize(dbConf);

		if (has(config, "fetch_size")) {
			dbConf.fetchSize(innerConf.getInt(spelling(config, "fetch_size")));
		}

		dbConf.idleTimeout(millis(innerConf, config, "idle_timeout", dbConf.idleTimeout()));
		dbConf.maxLifetime(millis(innerConf, config, "max_lifetime", dbConf.maxLifetime()));
		dbConf.connectionTimeout(millis(innerConf, config, "connection_timeout", dbConf.connectionTimeout()));
		dbConf.keepaliveTime(millis(innerConf, config, "keepalive_time", dbConf.keepaliveTime()));
		dbConf.leakTimeout(millis(innerConf, config, "leak_timeout", dbConf.leakTimeout()));
		dbConf.longConnectionTime(millis(innerConf, config, "long_connection_time", dbConf.longConnectionTime()));

		dbConf.connectionInitSql(string(innerConf, config, "connection_init_sql", dbConf.connectionInitSql()));
		dbConf.connectionTestQuery(string(innerConf, config, "connection_test_query", dbConf.connectionTestQuery()));
		dbConf.schema(string(innerConf, config, "schema", dbConf.schema()));
		dbConf.migrationDir(string(innerConf, config, "migration_dir", dbConf.migrationDirSetting()));

		// DB 製品（要件 F-D-30）。書かなければ mysql
		dbConf.product(string(innerConf, config, io.jimble.db.dialect.Dialects.KEY_PRODUCT, dbConf.product()));

		dbConf.createDatabaseSql(string(innerConf, config, "create_database_sql", dbConf.createDatabaseSql()));
		dbConf.connectionPoolType(string(innerConf, config, "connection_pool_type", dbConf.connectionPoolType()));
		dbConf.transactionIsolation(string(innerConf, config, "transaction_isolation", dbConf.transactionIsolation()));

		if (has(config, "long_connection_log")) {
			dbConf.longConnectionLog(innerConf.getBoolean(spelling(config, "long_connection_log")));
		}
		if (has(config, "validate_on_borrow")) {
			dbConf.validateOnBorrow(innerConf.getBoolean(spelling(config, "validate_on_borrow")));
		}
		if (has(config, "migrate_on_startup")) {
			dbConf.migrateOnStartup(innerConf.getBoolean(spelling(config, "migrate_on_startup")));
		}
		dbConf.codegenName(string(innerConf, config, "codegen_name", dbConf.codegenName()));
		if (has(config, "codegen")) {
			dbConf.codegen(innerConf.getBoolean(spelling(config, "codegen")));
		}
		if (has(config, "mq")) {
			dbConf.mq(innerConf.getBoolean(spelling(config, "mq")));
		}
		if (has(config, "required")) {
			dbConf.required(innerConf.getBoolean(spelling(config, "required")));
		}
		if (has(config, "framework_tables")) {
			dbConf.frameworkTables(frameworkTables(config.getStringList("framework_tables")));
		}

	}

	// region db.<name> のキー（要件 D-159）

	/**
	 * 書ける名前 → 昔の綴り
	 *
	 * <p>
	 * <b>同じブロックの中で camelCase と snake_case が混ざっていた。</b>
	 * HikariCP の設定名をそのまま持ってきたものと、jimble が足したものが並んでいて、
	 * <b>どちらで書けばよいのかは覚えるしかなかった</b>。
	 * </p>
	 *
	 * <p>
	 * <b>{@code scheme} は綴り違いである</b>（入る先のフィールドは {@code schema}）。
	 * 正しく {@code schema} と書いた人の設定は、<b>黙って無視されていた</b>。
	 * </p>
	 */
	private static final Map<String, String> OLD_SPELLINGS = Map.of(
		"maximum_pool_size", "maximumPoolSize"
		, "minimum_idle", "minimumIdle"
		, "idle_timeout", "idleTimeout"
		, "max_lifetime", "maxLifetime"
		, "connection_timeout", "connectionTimeout"
		, "connection_init_sql", "connectionInitSql"
		, "connection_test_query", "connectionTestQuery"
		, "keepalive_time", "keepaliveTime"
		, "fetch_size", "fetchSize"
		, "schema", "scheme");

	/** 書ける名前（昔の綴りは含まない） */
	private static final Set<String> KNOWN_KEYS = Set.of(
		"driver", "url", "username", "password"
		, "maximum_pool_size", "minimum_idle", "fetch_size"
		, "idle_timeout", "max_lifetime", "connection_timeout", "keepalive_time", "leak_timeout"
		, "validate_on_borrow"
		, "connection_init_sql", "connection_test_query"
		, "schema", "migration_dir", "migrate_on_startup", "codegen_name", "codegen", "mq", "required", "framework_tables", "product", "create_database_sql", "connection_pool_type"
		, "transaction_isolation", "long_connection_log", "long_connection_time"
		// 入れ子（値ではなく、中にまた db の設定が入るもの）
		, "main", "read", "subs");

	/* 昔の綴りの警告を出したキー（1回だけ出す） */
	private static final Set<String> WARNED_SPELLINGS = ConcurrentHashMap.newKeySet();

	/**
	 * {@code db} の下を全部見る（要件 D-159）
	 *
	 * @param db	{@code db} ブロック
	 */
	private static void checkAllKeys (Config db) {

		for (String dbName : db.root().keySet()) {

			Config one;

			try {
				one = db.getConfig(dbName);
			} catch (Exception ignore) {
				continue;
			}

			checkKeys(one);

			// つなぐ前に、作る管理の表の書き間違いも落とす
			if (one.hasPath("framework_tables")) {
				frameworkTables(one.getStringList("framework_tables"));
			}

			if (one.hasPath("read")) {
				checkKeys(one.getConfig("read"));
			}

			if (!one.hasPath("subs")) {
				continue;
			}

			Config subs = one.getConfig("subs");

			for (String subName : subs.root().keySet()) {

				Config sub = subs.getConfig(subName);

				checkKeys(sub);

				if (sub.hasPath("read")) {
					checkKeys(sub.getConfig("read"));
				}

			}

		}

	}

	/**
	 * 知らないキーが書かれていないか見る
	 *
	 * <p>
	 * <b>ここが無かったので、綴りを間違えたキーは何も言わずに無視されていた。</b>
	 * {@code maximum_pool_size} と書いたら<b>プールは既定のまま</b>で、
	 * 動くには動くので<b>誰も気づかない</b>——気づくのは、
	 * 負荷が上がって接続が足りなくなったときである。
	 * </p>
	 *
	 * @param config	{@code db.<name>} のブロック
	 */
	static void checkKeys (Config config) {

		List<String> unknown = new ArrayList<>();

		for (String key : config.root().keySet()) {

			if (KNOWN_KEYS.contains(key) || OLD_SPELLINGS.containsValue(key)) {
				continue;
			}

			unknown.add(key);

		}

		if (unknown.isEmpty()) {
			return;
		}

		throw new IllegalStateException(
			"db の設定に知らないキーがあります: %s。書けるのは %s です"
				.formatted(String.join(", ", unknown)
					, String.join(", ", new TreeSet<>(KNOWN_KEYS))) + Docs.see("db"));

	}

	/**
	 * その名前で書かれているか（昔の綴りも見る）
	 *
	 * @param config	ブロック
	 * @param key		いまの名前
	 * @return	書かれていれば true
	 */
	private static boolean has (Config config, String key) {

		return config.hasPath(key) || config.hasPath(OLD_SPELLINGS.getOrDefault(key, key));

	}

	/**
	 * 実際に書かれている綴りを返す
	 *
	 * <p>昔の綴りだったら、1度だけ警告する。</p>
	 *
	 * @param config	ブロック
	 * @param key		いまの名前
	 * @return	読むべき綴り
	 */
	private static String spelling (Config config, String key) {

		if (config.hasPath(key)) {
			return key;
		}

		String old = OLD_SPELLINGS.getOrDefault(key, key);

		if (WARNED_SPELLINGS.add(old)) {
			Log.warn("db の設定 %s は古い書き方です。%s に直してください".formatted(old, key));
		}

		return old;

	}

	/**
	 * 文字列を読む
	 *
	 * @param innerConf		ブロック
	 * @param config		ブロック
	 * @param key			いまの名前
	 * @param defaultValue	書かれていなければこれ
	 * @return	値
	 */
	private static String string (Conf innerConf, Config config, String key, String defaultValue) {

		return has(config, key) ? innerConf.getString(spelling(config, key)) : defaultValue;

	}

	/**
	 * 時間をミリ秒で読む（HikariCP がミリ秒しか受けないため）
	 *
	 * @param innerConf		ブロック
	 * @param config		ブロック
	 * @param key			いまの名前
	 * @param defaultValue	書かれていなければこれ（ミリ秒）
	 * @return	ミリ秒
	 */
	private static long millis (Conf innerConf, Config config, String key, long defaultValue) {

		if (!has(config, key)) {
			return defaultValue;
		}

		return innerConf.getDuration(spelling(config, key), Duration.ofMillis(defaultValue)).toMillis();

	}

	// endregion

	// endregion

}
