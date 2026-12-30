package io.jimble.db.internal.generator;

import io.jimble.db.DB;
import io.jimble.db.dialect.PostgreSqlDialect;

/**
 * 正確な小数と null を試すための表（{@code gen_exact}）
 *
 * <p>
 * 小数・null を許す数値と真偽・負の既定値・関数の既定値を、製品ごとの書き方で持つ。
 * </p>
 */
final class ExactTypesTable {

	/** 表 */
	static final String NAME = "gen_exact";

	/** MySQL / MariaDB */
	private static final String MYSQL = """
		CREATE TABLE gen_exact (
			id          bigint         not null primary key,
			price       decimal(20,2)  not null comment '価格',
			discount    decimal(10,2)  not null default -1.50,
			rate        decimal(30,10) null,
			big         decimal(38,0)  null default 12345678901234567890,
			qty         int            null,
			qty_default int            null default 5,
			size_n      bigint         null,
			ratio       double         null,
			is_on       tinyint(1)     null,
			count_n     int            not null default 0,
			title       varchar(50)    null
		) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin
		""";

	/** PostgreSQL */
	private static final String POSTGRESQL = """
		CREATE TABLE gen_exact (
			id          bigint           not null primary key,
			price       numeric(20,2)    not null,
			discount    numeric(10,2)    not null default -1.50,
			rate        numeric(30,10)   null,
			big         numeric(38,0)    null default 12345678901234567890,
			qty         integer          null,
			qty_default integer          null default 5,
			size_n      bigint           null,
			ratio       double precision null,
			is_on       boolean          null,
			count_n     integer          not null default 0,
			title       varchar(50)      null,
			free        numeric          null,
			computed    numeric(10,2)    null default (1.5 + random())
		)
		""";

	private ExactTypesTable () {}

	/**
	 * 作り直す
	 *
	 * @param db	DB
	 */
	static void create (DB db) {

		drop(db);
		db.execute(isPostgreSql(db) ? POSTGRESQL : MYSQL);

		if (isPostgreSql(db)) {
			db.execute("COMMENT ON COLUMN gen_exact.price IS '価格'");
		}

	}

	/**
	 * 消す
	 *
	 * @param db	DB
	 */
	static void drop (DB db) {

		db.execute("DROP TABLE IF EXISTS gen_exact");

	}

	/**
	 * PostgreSQL か
	 *
	 * @param db	DB
	 * @return	PostgreSQL の場合 = true
	 */
	static boolean isPostgreSql (DB db) {

		return db.dialect() instanceof PostgreSqlDialect;

	}

}
