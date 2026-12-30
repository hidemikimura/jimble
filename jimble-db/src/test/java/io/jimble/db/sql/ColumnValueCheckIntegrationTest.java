package io.jimble.db.sql;

import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.TestDdl;
import io.jimble.db.dialect.MySqlDialect;
import io.jimble.db.sql.ValueCheckSamples.Item;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.column.TemporaryColumn;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 検査を通した値の結果が、検査の無いときと同じか（D-308）
 *
 * <p>
 * 仮の列（{@link TemporaryColumn}）は検査をしないので、同じ条件を仮の列で組んだものが「今までの動き」になる。
 * 当たる行も、DB が断る（PostgreSQL の {@code bigint = varchar} など）ことも、同じでなければならない。
 * </p>
 */
@Tag("db")
class ColumnValueCheckIntegrationTest {

	private static final String FAILED = "DB のエラー";

	@BeforeAll
	static void createTable () {

		DBUtil.load(Conf.conf().config(), ColumnValueCheckIntegrationTest.class);

		try (DB db = DBUtil.getMainDB()) {

			db.execute("DROP TABLE IF EXISTS value_check");
			TestDdl.execute(db, """
				CREATE TABLE value_check (
					id        bigint primary key,
					c_long    bigint null,
					c_int     int null,
					c_double  decimal(20,2) null,
					c_boolean tinyint(1) null,
					c_string  varchar(50) null,
					c_date    datetime null,
					c_json    json null
				) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
				""");

			String t = isMySql(db) ? "1" : "true";
			String f = isMySql(db) ? "0" : "false";
			db.execute("INSERT INTO value_check VALUES (1, 12, 12, 12, " + t + ", '12', '2026-12-01 10:00:00', '{\"a\":1}')");
			db.execute("INSERT INTO value_check VALUES (2, 0, 0, 0, " + f + ", 'ACTIVE', '2026-12-01 00:00:00', '{}')");
			db.execute("INSERT INTO value_check VALUES (3, 1, 1, 1.5, " + t + ", '12abc', '1970-01-01 09:00:00', '{}')");
			db.execute("INSERT INTO value_check VALUES (4, 9007199254740993, -12, 5, " + f + ", '', '2026-12-01 01:00:00', '{}')");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@AfterAll
	static void dropTable () throws Exception {
		try (DB db = DBUtil.getMainDB()) {
			db.execute("DROP TABLE IF EXISTS value_check");
		}
	}

	private static boolean isMySql (DB db) {
		return MySqlDialect.NAME.equals(db.dialect().name());
	}

	private static String ids (DB db, io.jimble.db.sql.query.where.IWhere where) {
		try {
			return db.selectList(SQL.select(Item.id).from(Item.instance()).where(where).orderBy(Item.id.asc()))
				.stream().map(row -> row.getData("value_check").getLong("id")).toList().toString();
		} catch (io.jimble.db.SqlExecuteException ex) {
			return FAILED;
		}
	}

	private static int sameAsBefore (DB db, Column column, List<Object> values) {

		TemporaryColumn before = new TemporaryColumn("value_check", column.name());
		int answered = 0;

		for (Object value : values) {
			String what = column.name() + " / " + value + " (" + value.getClass().getSimpleName() + ")";
			String eq = ids(db, column.eq(value));
			assertEquals(ids(db, before.eq(value)), eq, what + " eq");
			assertEquals(ids(db, before.ge(value)), ids(db, column.ge(value)), what + " ge");
			assertEquals(ids(db, before.in(List.of(value))), ids(db, column.in(List.of(value))), what + " in");
			assertEquals(ids(db, before.between(value, value)), ids(db, column.between(value, value)), what + " between");
			if (!FAILED.equals(eq)) {
				answered++;
			}
		}

		return answered;

	}

	@Test
	@DisplayName("通す値は、当たる行も DB の失敗も、検査の無いときと同じ")
	void sameResults () throws Exception {

		try (DB db = DBUtil.getMainDB()) {
			assertTrue(sameAsBefore(db, Item.c_long, ValueCheckSamples.NUMBER_OK) > 0);
			assertTrue(sameAsBefore(db, Item.c_int, ValueCheckSamples.NUMBER_OK) > 0);
			assertTrue(sameAsBefore(db, Item.c_double, ValueCheckSamples.NUMBER_OK) > 0);
			assertTrue(sameAsBefore(db, Item.c_boolean, ValueCheckSamples.BOOLEAN_OK) > 0);
			assertTrue(sameAsBefore(db, Item.c_date, ValueCheckSamples.DATE_OK) > 0);
			assertTrue(sameAsBefore(db, Item.c_string, ValueCheckSamples.ANY) > 0);
			sameAsBefore(db, Item.c_json, List.of(new Data()));
		}

	}

	@Test
	@DisplayName("ふつうに使う値は、思ったとおりの行に当たる")
	void expectedRows () throws Exception {

		try (DB db = DBUtil.getMainDB()) {

			assertEquals("[1]", ids(db, Item.c_long.eq(12)));
			assertEquals("[1, 3]", ids(db, Item.c_boolean.eq(true)));
			assertEquals("[1]", ids(db, Item.c_date.eq(ValueCheckSamples.AT)));

			if (isMySql(db)) {
				// リクエストの値は文字で来る（PostgreSQL は bigint = varchar を DB が断る）
				assertEquals("[1]", ids(db, Item.c_long.eq("12")));
				assertEquals("[1, 3]", ids(db, Item.c_boolean.eq("1")));
				assertEquals("[1]", ids(db, Item.c_date.eq("2026-12-01 10:00:00")));
				assertEquals("[2]", ids(db, Item.c_date.eq(20261201)));
				// 断る値が、これまで何に当たっていたか
				assertEquals("[2]", ids(db, new TemporaryColumn("value_check", "c_long").eq("abc")));
				assertEquals("[2, 4]", ids(db, new TemporaryColumn("value_check", "c_boolean").eq("true")));
			}

		}

	}

}
