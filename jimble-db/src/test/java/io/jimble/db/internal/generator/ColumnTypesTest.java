package io.jimble.db.internal.generator;

import io.jimble.util.data.Data;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 列の型名から Java の型を決める（{@link ColumnTypes}）
 *
 * <p>
 * かつては型名に {@code int} や {@code date} を<b>含むか</b>で決めていたので、
 * {@code interval} や {@code point} が {@code int} になっていた。
 * </p>
 */
class ColumnTypesTest {

	@ParameterizedTest(name = "{0} → {1}")
	@DisplayName("MySQL / MariaDB の型は、桁数と飾りを除いて照らす")
	@CsvSource(delimiter = '|', textBlock = """
		bigint                       | long
		bigint(20) unsigned          | long
		BIGINT UNSIGNED              | long
		tinyint(1)                   | boolean
		tinyint(4)                   | boolean
		tinyint(3) unsigned zerofill | boolean
		int                          | int
		int(10) unsigned             | int
		smallint(6)                  | int
		mediumint(8) unsigned        | int
		decimal(10,2)                | double
		decimal(10,2) unsigned       | double
		float                        | double
		double unsigned              | double
		date                         | Date
		datetime(3)                  | Date
		timestamp                    | Date
		json                         | Data
		""")
	void mySql (String type, String expected) {

		assertEquals(javaType(expected), ColumnTypes.mySql(type));

	}

	@Test
	@DisplayName("D-318 正確な型では decimal / numeric だけが BigDecimal になり、ほかは変わらない")
	void exactTypes () {

		assertEquals(BigDecimal.class, ColumnTypes.mySql("decimal(10,2) unsigned", true));
		assertEquals(BigDecimal.class, ColumnTypes.postgreSql("numeric(10,2)", true));
		assertEquals(BigDecimal.class, ColumnTypes.postgreSql("numeric", true));

		assertEquals(double.class, ColumnTypes.mySql("double", true));
		assertEquals(double.class, ColumnTypes.postgreSql("real", true));
		assertEquals(int.class, ColumnTypes.mySql("int(10) unsigned", true));
		assertEquals(String.class, ColumnTypes.postgreSql("numeric[]", true));
		assertEquals(double.class, ColumnTypes.mySql("decimal(10,2)", false));

	}

	@ParameterizedTest(name = "{0} → String")
	@DisplayName("MySQL / MariaDB で対応の無い型は String（名前に int や date を含んでいても）")
	@ValueSource(strings = {
		"varchar(255)", "char(3)", "tinytext", "longtext", "blob", "varbinary(16)"
		, "time", "time(3)", "year", "year(4)", "bit(1)"
		, "point", "multipoint", "linestring", "geometry", "uuid", "inet6"
		, "enum('int','date')", "enum('bigint')", "set('json','bool')"
	})
	void mySqlFallsBackToString (String type) {

		assertEquals(String.class, ColumnTypes.mySql(type));

	}

	@ParameterizedTest(name = "{0} → {1}")
	@DisplayName("PostgreSQL の型は、桁数を除いて照らす")
	@CsvSource(delimiter = '|', textBlock = """
		bigint                         | long
		integer                        | int
		smallint                       | int
		numeric                        | double
		numeric(10,2)                  | double
		numeric(3,-2)                  | double
		real                           | double
		double precision               | double
		boolean                        | boolean
		date                           | Date
		timestamp without time zone    | Date
		timestamp(3) without time zone | Date
		timestamp with time zone       | Date
		timestamp(6) with time zone    | Date
		json                           | Data
		jsonb                          | Data
		""")
	void postgreSql (String type, String expected) {

		assertEquals(javaType(expected), ColumnTypes.postgreSql(type));

	}

	@ParameterizedTest(name = "{0} → String")
	@DisplayName("PostgreSQL で対応の無い型は String（interval・範囲型・配列・point・独自の型）")
	@ValueSource(strings = {
		"text", "character varying(50)", "character(3)", "\"char\"", "uuid", "bytea", "inet", "money", "oid"
		, "interval", "interval day to second(3)", "time without time zone", "time(3) with time zone"
		, "int4range", "int8multirange", "daterange", "datemultirange", "tsrange", "numrange"
		, "integer[]", "bigint[]", "numeric(10,2)[]", "date[]", "boolean[]", "jsonb[]", "timestamp(3) with time zone[]"
		, "point", "jsonpath"
		// 独自の型。組み込みと同じ名前なら、引用符かスキーマの名前が付いて返る
		, "fingerprint", "mandate", "tinyint", "datetime", "\"integer\"", "public.date", "other.\"bigint\""
	})
	void postgreSqlFallsBackToString (String type) {

		assertEquals(String.class, ColumnTypes.postgreSql(type));

	}

	private static Class<?> javaType (String name) {

		return switch (name) {
			case "long" -> long.class;
			case "int" -> int.class;
			case "double" -> double.class;
			case "boolean" -> boolean.class;
			case "Date" -> Date.class;
			case "Data" -> Data.class;
			default -> throw new IllegalArgumentException(name);
		};

	}

}
