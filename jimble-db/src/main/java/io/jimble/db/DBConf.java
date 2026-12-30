package io.jimble.db;

import java.util.List;

/**
 * DB の接続設定
 *
 * <p>
 * <b>public フィールドではない（D-173）。</b>フィールドは 1.0 のあと
 * アクセサに置き換えられないので、<b>検証も、既定値の入れ替えも、
 * パスワードをログに出さない細工も、あとから入れられなくなる</b>。
 * </p>
 *
 * <p>
 * <b>書き込みはこのパッケージの中だけである。</b>設定は
 * {@code DBUtil} が段（全体 → 読み取り用 → サブ）に分けて重ね塗りするので、
 * 中身は組み立て中だけ動く。外から見えるのは読み取りだけにしてある。
 * </p>
 */
public final class DBConf {

	/** JDBC ドライバのクラス名 */
	private String driver;

	/** 接続先の URL */
	private String url;

	/** 接続する利用者 */
	private String user;

	/** 接続する利用者のパスワード */
	private String password;

	/** プールの上限の既定 */
	public static final int DEFAULT_MAXIMUM_POOL_SIZE = 10;

	/** 遊ばせておく本数の既定 */
	public static final int DEFAULT_MINIMUM_IDLE = 1;

	/*
	 * プールの上限と、遊ばせておく本数。
	 *
	 * <b>既定はここで持つ</b>（D-201）。かつては 0 のまま持っていて、0 ならプールに渡さなかった。
	 * そのため書かないと、HikariCP は自分の既定（上限 10・<b>最小も 10</b>）で動き、
	 * Agroal は上限が無いので<b>起動時に落ちていた</b>（max size attribute is mandatory）。
	 * ドキュメントの既定（上限 10・最小 1）は、どちらにも効いていなかった。
	 */

	/** プールの上限 */
	private int maximumPoolSize = DEFAULT_MAXIMUM_POOL_SIZE;

	/** 遊ばせておく本数 */
	private int minimumIdle = DEFAULT_MINIMUM_IDLE;

	/** 遊んでいる接続を切るまで（ミリ秒） */
	private long idleTimeout = 600000;

	/** 1本の接続の寿命（ミリ秒） */
	private long maxLifetime = 1800000;

	/** 接続を待つ上限（ミリ秒） */
	private long connectionTimeout = 30000;

	/** 接続した直後に流す SQL */
	private String connectionInitSql = null;

	/** 生きているか確かめる SQL */
	private String connectionTestQuery = null;

	/** 生存確認の間隔（ミリ秒） */
	private long keepaliveTime = 30000;

	/** これより長く握られた接続をリークの疑いとして警告する（ミリ秒。0 なら見ない） */
	private long leakTimeout = 0;

	/** 取り出すたびに生存確認するか（Agroal だけ。HikariCP はいつも確かめる） */
	private boolean validateOnBorrow = false;

	/** 1回に取り寄せる行数 */
	private int fetchSize = 100;

	/** スキーマ名 */
	private String schema;

	/** マイグレーションのフォルダ名（空なら schema） */
	private String migrationDir;

	/** 起動時にマイグレーションを当てるか（null なら migration.on_startup に従う） */
	private Boolean migrateOnStartup;

	/** 生成コードの名前（パッケージの末尾とクラス名の元。空ならデータソース名） */
	private String codegenName;

	/** 生成コードを作るか */
	private boolean codegen = true;

	/** MQ のキューを置くか */
	private boolean mq = true;

	/** つながらなければ起動を止めるか（死活監視に入れるか） */
	private boolean required = true;

	/** 読取り専用でつなぐか（{@link DBUtil#loadReadOnly}。設定には書けない） */
	private boolean readOnly = false;

	/** 作る管理の表 */
	private List<String> frameworkTables = FrameworkTables.PER_DATA_SOURCE;

	/** DB 製品（要件 F-D-30。mysql / postgresql） */
	private String product;

	/** データベースを作る SQL */
	private String createDatabaseSql;

	/** 接続プールの種類 */
	private String connectionPoolType;

	/** トランザクション分離レベル */
	private String transactionIsolation;

	/** 長く掴んだ接続をログに出すか */
	private boolean longConnectionLog = false;

	/** 「長い」とみなす時間（ミリ秒） */
	private long longConnectionTime = 0;

	/**
	 * JDBC ドライバのクラス名
	 *
	 * @return	JDBC ドライバのクラス名
	 */
	public String driver () {

		return driver;

	}

	/**
	 * 接続先の URL
	 *
	 * @return	接続先の URL
	 */
	public String url () {

		return url;

	}

	/**
	 * 接続する利用者
	 *
	 * @return	接続する利用者
	 */
	public String user () {

		return user;

	}

	/**
	 * 接続する利用者のパスワード
	 *
	 * @return	接続する利用者のパスワード
	 */
	public String password () {

		return password;

	}

	/**
	 * プールの上限
	 *
	 * @return	プールの上限
	 */
	public int maximumPoolSize () {

		return maximumPoolSize;

	}

	/**
	 * 遊ばせておく本数
	 *
	 * @return	遊ばせておく本数
	 */
	public int minimumIdle () {

		return minimumIdle;

	}

	/**
	 * 遊んでいる接続を切るまで（ミリ秒）
	 *
	 * @return	遊んでいる接続を切るまで（ミリ秒）
	 */
	public long idleTimeout () {

		return idleTimeout;

	}

	/**
	 * 1本の接続の寿命（ミリ秒）
	 *
	 * @return	1本の接続の寿命（ミリ秒）
	 */
	public long maxLifetime () {

		return maxLifetime;

	}

	/**
	 * 接続を待つ上限（ミリ秒）
	 *
	 * @return	接続を待つ上限（ミリ秒）
	 */
	public long connectionTimeout () {

		return connectionTimeout;

	}

	/**
	 * 接続した直後に流す SQL
	 *
	 * @return	接続した直後に流す SQL
	 */
	public String connectionInitSql () {

		return connectionInitSql;

	}

	/**
	 * 生きているか確かめる SQL
	 *
	 * @return	生きているか確かめる SQL
	 */
	public String connectionTestQuery () {

		return connectionTestQuery;

	}

	/**
	 * リークの疑いとみなすまでの時間（ミリ秒。0 なら見ない）
	 *
	 * @return	ミリ秒
	 */
	public long leakTimeout () {

		return leakTimeout;

	}

	/**
	 * 取り出すたびに生存確認するか（Agroal だけ）
	 *
	 * @return	確かめる場合 = true
	 */
	public boolean validateOnBorrow () {

		return validateOnBorrow;

	}

	/**
	 * 生存確認の間隔（ミリ秒）
	 *
	 * @return	生存確認の間隔（ミリ秒）
	 */
	public long keepaliveTime () {

		return keepaliveTime;

	}

	/**
	 * 1回に取り寄せる行数
	 *
	 * @return	1回に取り寄せる行数
	 */
	public int fetchSize () {

		return fetchSize;

	}

	/**
	 * スキーマ名
	 *
	 * @return	スキーマ名
	 */
	public String schema () {

		return schema;

	}

	/**
	 * マイグレーションのフォルダ名
	 *
	 * <p>
	 * {@code migration.resource_dir} の下の、このデータソースの SQL を置くフォルダである。
	 * {@code migration_dir} を書けばそれ、書かなければ {@link #schema()}（それも無ければデータソース名）。
	 * 同じ表の作りの DB を何本も並べるときは、どれにも同じ {@code migration_dir} を書けば、同じ SQL が当たる。
	 * </p>
	 *
	 * @return	フォルダ名
	 * @since 2.7.8
	 */
	public String migrationDir () {

		return migrationDir == null || migrationDir.isEmpty() ? schema : migrationDir;

	}

	/**
	 * DB 製品（要件 F-D-30。mysql / postgresql）
	 *
	 * @return	DB 製品（要件 F-D-30。mysql / postgresql）
	 */
	public String product () {

		return product;

	}

	/**
	 * データベースを作る SQL
	 *
	 * @return	データベースを作る SQL
	 */
	public String createDatabaseSql () {

		return createDatabaseSql;

	}

	/**
	 * 接続プールの種類
	 *
	 * @return	接続プールの種類
	 */
	public String connectionPoolType () {

		return connectionPoolType;

	}

	/**
	 * トランザクション分離レベル
	 *
	 * @return	トランザクション分離レベル
	 */
	public String transactionIsolation () {

		return transactionIsolation;

	}

	/**
	 * 長く掴んだ接続をログに出すか
	 *
	 * @return	長く掴んだ接続をログに出すか
	 */
	public boolean longConnectionLog () {

		return longConnectionLog;

	}

	/**
	 * 「長い」とみなす時間（ミリ秒）
	 *
	 * @return	「長い」とみなす時間（ミリ秒）
	 */
	public long longConnectionTime () {

		return longConnectionTime;

	}

	/**
	 * JDBC ドライバのクラス名 を決める
	 *
	 * @param driver	JDBC ドライバのクラス名
	 */
	void driver (String driver) {

		this.driver = driver;

	}

	/**
	 * 接続先の URL を決める
	 *
	 * @param url	接続先の URL
	 */
	void url (String url) {

		this.url = url;

	}

	/**
	 * 接続する利用者 を決める
	 *
	 * @param user	接続する利用者
	 */
	void user (String user) {

		this.user = user;

	}

	/**
	 * 接続する利用者のパスワード を決める
	 *
	 * @param password	接続する利用者のパスワード
	 */
	void password (String password) {

		this.password = password;

	}

	/**
	 * プールの上限 を決める
	 *
	 * @param maximumPoolSize	プールの上限
	 */
	void maximumPoolSize (int maximumPoolSize) {

		this.maximumPoolSize = maximumPoolSize;

	}

	/**
	 * 遊ばせておく本数 を決める
	 *
	 * @param minimumIdle	遊ばせておく本数
	 */
	void minimumIdle (int minimumIdle) {

		this.minimumIdle = minimumIdle;

	}

	/**
	 * 遊んでいる接続を切るまで（ミリ秒） を決める
	 *
	 * @param idleTimeout	遊んでいる接続を切るまで（ミリ秒）
	 */
	void idleTimeout (long idleTimeout) {

		this.idleTimeout = idleTimeout;

	}

	/**
	 * 1本の接続の寿命（ミリ秒） を決める
	 *
	 * @param maxLifetime	1本の接続の寿命（ミリ秒）
	 */
	void maxLifetime (long maxLifetime) {

		this.maxLifetime = maxLifetime;

	}

	/**
	 * 接続を待つ上限（ミリ秒） を決める
	 *
	 * @param connectionTimeout	接続を待つ上限（ミリ秒）
	 */
	void connectionTimeout (long connectionTimeout) {

		this.connectionTimeout = connectionTimeout;

	}

	/**
	 * 接続した直後に流す SQL を決める
	 *
	 * @param connectionInitSql	接続した直後に流す SQL
	 */
	void connectionInitSql (String connectionInitSql) {

		this.connectionInitSql = connectionInitSql;

	}

	/**
	 * 生きているか確かめる SQL を決める
	 *
	 * @param connectionTestQuery	生きているか確かめる SQL
	 */
	void connectionTestQuery (String connectionTestQuery) {

		this.connectionTestQuery = connectionTestQuery;

	}

	/**
	 * 生存確認の間隔（ミリ秒） を決める
	 *
	 * @param keepaliveTime	生存確認の間隔（ミリ秒）
	 */
	void keepaliveTime (long keepaliveTime) {

		this.keepaliveTime = keepaliveTime;

	}

	/**
	 * リークの疑いとみなすまでの時間（ミリ秒） を決める
	 *
	 * @param leakTimeout	ミリ秒。0 なら見ない
	 */
	void leakTimeout (long leakTimeout) {

		this.leakTimeout = leakTimeout;

	}

	/**
	 * 取り出すたびに生存確認するか を決める
	 *
	 * @param validateOnBorrow	確かめる場合 = true
	 */
	void validateOnBorrow (boolean validateOnBorrow) {

		this.validateOnBorrow = validateOnBorrow;

	}

	/**
	 * 1回に取り寄せる行数 を決める
	 *
	 * @param fetchSize	1回に取り寄せる行数
	 */
	void fetchSize (int fetchSize) {

		this.fetchSize = fetchSize;

	}

	/**
	 * スキーマ名 を決める
	 *
	 * @param schema	スキーマ名
	 */
	void schema (String schema) {

		this.schema = schema;

	}

	/**
	 * マイグレーションのフォルダ名 を決める
	 *
	 * @param migrationDir	マイグレーションのフォルダ名（空なら schema）
	 */
	void migrationDir (String migrationDir) {

		this.migrationDir = migrationDir;

	}

	/**
	 * 起動時にマイグレーションを当てるか
	 *
	 * <p>
	 * {@code db.<名前>.migrate_on_startup}。書いていなければ null で、{@code migration.on_startup} に従う。
	 * 並べた DB はデプロイの段で CLI から当て、起動では当てない、という使い方のためにある。
	 * </p>
	 *
	 * @return	当てる場合 = true、当てない場合 = false、書いていなければ null
	 * @since 2.7.8
	 */
	public Boolean migrateOnStartup () {

		return migrateOnStartup;

	}

	/**
	 * 生成コードの名前
	 *
	 * <p>
	 * {@code db.<名前>.codegen_name}。パッケージの末尾（{@code <codegen.package>.<これ>}）とクラス名の元になる。
	 * 同じ名前を書いたデータソースは、<b>生成コードを 1 組だけ共有する</b>（代表の DB から作る）。
	 * </p>
	 *
	 * @return	生成コードの名前（書いていなければ null。データソース名を使う）
	 * @since 2.7.8
	 */
	public String codegenName () {

		return codegenName;

	}

	/**
	 * 生成コードの名前 を決める
	 *
	 * @param codegenName	生成コードの名前
	 */
	void codegenName (String codegenName) {

		this.codegenName = codegenName;

	}

	/**
	 * 生成コードを作るか
	 *
	 * <p>{@code db.<名前>.codegen}。既定は true。</p>
	 *
	 * @return	作る場合 = true
	 * @since 2.7.8
	 */
	public boolean codegen () {

		return codegen;

	}

	/**
	 * 生成コードを作るか を決める
	 *
	 * @param codegen	作る場合 = true
	 */
	void codegen (boolean codegen) {

		this.codegen = codegen;

	}

	/**
	 * MQ のキューを置くか
	 *
	 * <p>
	 * {@code db.<名前>.mq}。既定は true。false のデータソースには、キューの表を作らず、取り出しにも行かない
	 * （共通の DB など、キューを使わない DB のため）。主だけに置くキュー（スケジューラのキュー）は、これにかかわらず主に置く。
	 * </p>
	 *
	 * @return	置く場合 = true
	 * @since 2.7.8
	 */
	public boolean mq () {

		return mq;

	}

	/**
	 * MQ のキューを置くか を決める
	 *
	 * @param mq	置く場合 = true
	 */
	void mq (boolean mq) {

		this.mq = mq;

	}

	/**
	 * つながらなければ起動を止めるか
	 *
	 * <p>
	 * {@code db.<名前>.required}。既定は true。false のデータソースは、起動時につながらなくても起動を続け、
	 * DB が戻れば使える（プールはつながるまで作り直し続ける）。{@link DBUtil#healthCheck()} も見ない。
	 * 主のデータソースは false にできない。
	 * </p>
	 *
	 * @return	止める場合 = true
	 * @since 2.7.8
	 */
	public boolean required () {

		return required;

	}

	/**
	 * つながらなければ起動を止めるか を決める
	 *
	 * @param required	止める場合 = true
	 */
	void required (boolean required) {

		this.required = required;

	}

	/**
	 * 読取り専用でつなぐか
	 *
	 * <p>{@link DBUtil#loadReadOnly} で読み込んだときだけ true。<b>設定には書けない。</b></p>
	 *
	 * @return	読取り専用の場合 = true
	 * @since 3.6.0
	 */
	public boolean readOnly () {

		return readOnly;

	}

	/**
	 * 読取り専用でつなぐか を決める
	 *
	 * @param readOnly	読取り専用の場合 = true
	 */
	void readOnly (boolean readOnly) {

		this.readOnly = readOnly;

	}

	/**
	 * 作る管理の表
	 *
	 * <p>
	 * {@code db.<名前>.framework_tables}。既定は {@link FrameworkTables#PER_DATA_SOURCE} の全部。
	 * 書けば、そのデータソースにはその表だけを作り、作らない表を使う API を呼ぶと例外にする。
	 * {@code db_lock} はマイグレーションのロックに使うので外せない。
	 * </p>
	 *
	 * @return	表の名前
	 * @since 2.7.8
	 */
	public List<String> frameworkTables () {

		return frameworkTables;

	}

	/**
	 * 作る管理の表 を決める
	 *
	 * @param frameworkTables	表の名前
	 */
	void frameworkTables (List<String> frameworkTables) {

		this.frameworkTables = List.copyOf(frameworkTables);

	}

	/**
	 * 起動時にマイグレーションを当てるか を決める
	 *
	 * @param migrateOnStartup	当てる場合 = true（null なら migration.on_startup に従う）
	 */
	void migrateOnStartup (Boolean migrateOnStartup) {

		this.migrateOnStartup = migrateOnStartup;

	}

	/**
	 * 書いてあるマイグレーションのフォルダ名（schema で補わない）
	 *
	 * @return	書いてあるフォルダ名（無ければ null）
	 */
	String migrationDirSetting () {

		return migrationDir;

	}

	/**
	 * DB 製品（要件 F-D-30。mysql / postgresql） を決める
	 *
	 * @param product	DB 製品（要件 F-D-30。mysql / postgresql）
	 */
	void product (String product) {

		this.product = product;

	}

	/**
	 * データベースを作る SQL を決める
	 *
	 * @param createDatabaseSql	データベースを作る SQL
	 */
	void createDatabaseSql (String createDatabaseSql) {

		this.createDatabaseSql = createDatabaseSql;

	}

	/**
	 * 接続プールの種類 を決める
	 *
	 * @param connectionPoolType	接続プールの種類
	 */
	void connectionPoolType (String connectionPoolType) {

		this.connectionPoolType = connectionPoolType;

	}

	/**
	 * トランザクション分離レベル を決める
	 *
	 * @param transactionIsolation	トランザクション分離レベル
	 */
	void transactionIsolation (String transactionIsolation) {

		this.transactionIsolation = transactionIsolation;

	}

	/**
	 * 長く掴んだ接続をログに出すか を決める
	 *
	 * @param longConnectionLog	長く掴んだ接続をログに出すか
	 */
	void longConnectionLog (boolean longConnectionLog) {

		this.longConnectionLog = longConnectionLog;

	}

	/**
	 * 「長い」とみなす時間（ミリ秒） を決める
	 *
	 * @param longConnectionTime	「長い」とみなす時間（ミリ秒）
	 */
	void longConnectionTime (long longConnectionTime) {

		this.longConnectionTime = longConnectionTime;

	}

	/**
	 * 写しを作る
	 *
	 * <p>読み取り用やサブの設定は、全体の設定を写してから上書きする。</p>
	 *
	 * @param from	写す元
	 * @return	写し
	 */
	public static DBConf from (DBConf from) {

		DBConf conf = new DBConf();

		conf.driver = from.driver;
		conf.url = from.url;
		conf.user = from.user;
		conf.password = from.password;
		conf.maximumPoolSize = from.maximumPoolSize;
		conf.minimumIdle = from.minimumIdle;
		conf.idleTimeout = from.idleTimeout;
		conf.maxLifetime = from.maxLifetime;
		conf.connectionTimeout = from.connectionTimeout;
		conf.connectionInitSql = from.connectionInitSql;
		conf.connectionTestQuery = from.connectionTestQuery;
		conf.keepaliveTime = from.keepaliveTime;
		conf.leakTimeout = from.leakTimeout;
		conf.validateOnBorrow = from.validateOnBorrow;
		conf.fetchSize = from.fetchSize;
		conf.schema = from.schema;
		conf.migrationDir = from.migrationDir;
		conf.migrateOnStartup = from.migrateOnStartup;
		conf.codegenName = from.codegenName;
		conf.codegen = from.codegen;
		conf.mq = from.mq;
		conf.required = from.required;
		conf.readOnly = from.readOnly;
		conf.frameworkTables = from.frameworkTables;
		conf.product = from.product;
		conf.createDatabaseSql = from.createDatabaseSql;
		conf.connectionPoolType = from.connectionPoolType;
		conf.transactionIsolation = from.transactionIsolation;
		conf.longConnectionLog = from.longConnectionLog;
		conf.longConnectionTime = from.longConnectionTime;

		return conf;

	}

	/**
	 * 文字列にする
	 *
	 * <p><b>パスワードは出さない。</b>ログや例外に乗って外へ出る。</p>
	 *
	 * @return	接続先が分かるだけのもの
	 */
	@Override
	public String toString () {

		return "DBConf(" + product + " " + url + " user=" + user + ")";

	}

}
