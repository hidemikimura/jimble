package io.jimble.db.sql;

import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.schema.AbstractSchema;
import io.jimble.db.sql.definition.table.Table;
import io.jimble.util.data.Data;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * 列の型と比べる値の検査（D-308）のテストで使う、表と値
 *
 * <p>組み立てだけのテストと、DB に投げるテストが同じ値を見る。</p>
 */
final class ValueCheckSamples {

	private ValueCheckSamples () {}

	/** スキーマ */
	static final class Schema extends AbstractSchema {

		static final Schema INSTANCE = new Schema();

		@Override
		public String name () { return "jimble_test"; }

	}

	/** value_check（生成器が出す型をひととおり持つ） */
	static final class Item extends Table {

		static final Column id = new Column(instance(), "id", long.class, false, null, true);
		static final Column c_long = new Column(instance(), "c_long", long.class);
		static final Column c_int = new Column(instance(), "c_int", int.class);
		static final Column c_double = new Column(instance(), "c_double", double.class);
		static final Column c_boolean = new Column(instance(), "c_boolean", boolean.class);
		static final Column c_string = new Column(instance(), "c_string", String.class);
		static final Column c_date = new Column(instance(), "c_date", Date.class);
		static final Column c_json = new Column(instance(), "c_json", Data.class);

		private static final List<Column> COLUMNS = List.of(id, c_long, c_int, c_double, c_boolean, c_string, c_date, c_json);

		@Override
		protected List<Column> declareColumns () { return COLUMNS; }

		private Item () { super(Schema.INSTANCE, "value_check"); }

		static Item instance () { return new Item(); }

	}

	enum Status { ACTIVE }

	static final LocalDateTime AT = LocalDateTime.of(2026, 12, 1, 10, 0);

	/** 数の列に通す値 */
	static final List<Object> NUMBER_OK = List.of(
		12, 12L, (short) 12, (byte) 12, 1.5, 1.5f, new BigDecimal("12.0"), BigInteger.valueOf(12), true, false
		, "12", " 12", "12 ", "\t12\n", "+12", "-12", "-0", "12.0", "1.5", "12.", ".5", "1e0", "1.2E+1"
		, "9007199254740993", "99999999999999999999");

	/** 数の列で断る値 */
	static final List<Object> NUMBER_NG = List.of(
		"", " ", "abc", "12abc", "12,000", "0x0C", "１２", "NaN", "Infinity", "12L", "12d", "+", ".", "1e", "1e+", "1.2.3", "--1", "1 2", "\u000112", "12\u0000"
		, "true", "2026-12-01"
		, Status.ACTIVE, new UUID(1, 2), new Data(), "12".getBytes(), new ByteArrayInputStream(new byte[0])
		, new Date(0), LocalDate.of(2026, 12, 1), AT, LocalTime.of(10, 0), Month.MAY, Duration.ofHours(12), new StringReader("12"));

	/** boolean の列に通す値 */
	static final List<Object> BOOLEAN_OK = List.of(true, false, 1, 0, 2L, "1", "0", " 1 ");

	/** boolean の列で断る値 */
	static final List<Object> BOOLEAN_NG = List.of(
		"", "true", "false", "TRUE", "yes", "on", "t", Status.ACTIVE, new UUID(1, 2), new Data(), "1".getBytes(), new Date(0), AT);

	/** Date の列に通す値 */
	static final List<Object> DATE_OK = List.of(
		new Date(1764550800000L), new java.sql.Timestamp(1764550800000L), java.sql.Date.valueOf("2026-12-01")
		, LocalDate.of(2026, 12, 1), AT, Instant.ofEpochSecond(1764550800L), AT.atOffset(ZoneOffset.ofHours(9)), AT.atZone(ZoneOffset.UTC)
		, "2026-12-01", " 2026-12-01 ", "2026-12-1", "26-12-01", "2026-12-01 10:00", "2026-12-01 10:00:00", "2026-12-01 10:00:00.123"
		, "2026-12-01T10:00:00", "2026-12-01T01:00:00Z", "2026-12-01T10:00:00+09:00", "2026-12-01T01:00:00.000Z"
		, "2026/12/01", "2026/12/01 10:00:00", "2026.12.01", "20261201", "261201", "20261201100000", "20261201100000.123", "20261201T100000", "2026-12-01Z", "2026-12-01+09:00"
		, "0000-00-00", "0000-00-00 00:00:00"
		, 20261201, 20261201L, 20261201100000L, new BigDecimal("20261201100000.000"), 91201, 91201100000L, 0);

	/** Date の列で断る値 */
	static final List<Object> DATE_NG = List.of(
		"", "abc", "now()", "2026-12", "2026", "2026-13-01", "2026-12-45", "2026-12-01abc", "2026-12-01 abc", "2026年12月1日"
		, "２０２６-12-01", "10:00:00", "12", "1764550800000", "1764550800"
		, 12, -20261201, 1764550800L, 1764550800000L, 20261345, Double.NaN
		, true, Status.ACTIVE, new UUID(1, 2), new Data(), new byte[] {1}, LocalTime.of(10, 0), java.sql.Time.valueOf("10:00:00"), Duration.ofHours(1), OffsetDateTime.MIN.toOffsetTime());

	/** 型で断らない列（String / Data / Object）に渡す値 */
	static final List<Object> ANY = List.of(
		"", "abc", 12, 1.5, true, new Date(0), LocalDate.of(2026, 12, 1), Status.ACTIVE, new UUID(1, 2), new Data(), new byte[] {1});

}
