package io.jimble.db.internal.generator;

import io.jimble.util.data.Data;

import java.math.BigDecimal;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 列の型名から Java の型を決める
 *
 * <p>
 * <b>飾り（桁数・{@code unsigned} など）を除いた型名を、表と正確に照らす。</b>
 * 名前に {@code int} や {@code date} を<b>含むか</b>で決めていたころは、
 * {@code interval}・{@code point}・{@code integer[]} が {@code int} に、
 * {@code daterange} が {@code Date} になり、生成したアクセサが読むたびに例外を投げていた。
 * </p>
 *
 * <p>
 * <b>表に無い型は {@code String} にする。</b>独自の型・範囲型・配列・{@code interval} などは、
 * どれも文字の形で読めるためである。
 * </p>
 *
 * <p>
 * 表を製品ごとに分けるのは、<b>片方の組み込みの名前を、もう片方で独自の型に使える</b>ため
 * （PostgreSQL で {@code CREATE TYPE tinyint AS ENUM ...} と書ける）。
 * </p>
 */
final class ColumnTypes {

	/** 桁数（{@code (10,2)} / {@code (3)}） */
	private static final Pattern PRECISION = Pattern.compile("\\(\\s*\\d+\\s*(,\\s*-?\\d+\\s*)?\\)");

	/** MySQL の型名の終わり（桁数・enum の値の始まりか、{@code unsigned} などの前の空白） */
	private static final Pattern MYSQL_NAME_END = Pattern.compile("[\\s(]");

	/** MySQL / MariaDB（{@code SHOW FULL COLUMNS} が返す名前） */
	private static final Map<String, Class<?>> MYSQL = Map.ofEntries(
		Map.entry("bigint", long.class)
		, Map.entry("int", int.class)
		, Map.entry("mediumint", int.class)
		, Map.entry("smallint", int.class)
		// 桁数に関係なく真偽値にする（tinyint(4) も）
		, Map.entry("tinyint", boolean.class)
		, Map.entry("decimal", double.class)
		, Map.entry("float", double.class)
		, Map.entry("double", double.class)
		, Map.entry("date", Date.class)
		, Map.entry("datetime", Date.class)
		, Map.entry("timestamp", Date.class)
		, Map.entry("json", Data.class)
	);

	/** PostgreSQL（{@code format_type} が返す名前） */
	private static final Map<String, Class<?>> POSTGRESQL = Map.ofEntries(
		Map.entry("bigint", long.class)
		, Map.entry("integer", int.class)
		, Map.entry("smallint", int.class)
		, Map.entry("boolean", boolean.class)
		, Map.entry("numeric", double.class)
		, Map.entry("real", double.class)
		, Map.entry("double precision", double.class)
		, Map.entry("date", Date.class)
		, Map.entry("timestamp without time zone", Date.class)
		, Map.entry("timestamp with time zone", Date.class)
		, Map.entry("json", Data.class)
		, Map.entry("jsonb", Data.class)
	);

	/** MySQL / MariaDB の正確な小数 */
	private static final String MYSQL_DECIMAL = "decimal";

	/** PostgreSQL の正確な小数 */
	private static final String POSTGRESQL_DECIMAL = "numeric";

	private ColumnTypes () {}

	/**
	 * MySQL / MariaDB の型から決める
	 *
	 * @param type	型（{@code bigint(20) unsigned} など）
	 * @return	Java の型
	 */
	static Class<?> mySql (String type) {

		return mySql(type, false);

	}

	/**
	 * MySQL / MariaDB の型から決める（正確な小数の扱いを選ぶ。D-318）
	 *
	 * @param type			型（{@code decimal(10,2) unsigned} など）
	 * @param exactTypes	{@code decimal} を {@link BigDecimal} にする場合 = true（{@code codegen.exact_types}）
	 * @return	Java の型
	 */
	static Class<?> mySql (String type, boolean exactTypes) {

		// 型名は必ず 1 語なので、そのうしろ（桁数・enum の値・unsigned・zerofill）は全部飾り
		String name = MYSQL_NAME_END.split(type.trim(), 2)[0].toLowerCase(Locale.ROOT);

		if (exactTypes && MYSQL_DECIMAL.equals(name)) {
			return BigDecimal.class;
		}

		return MYSQL.getOrDefault(name, String.class);

	}

	/**
	 * PostgreSQL の型から決める
	 *
	 * <p>
	 * <b>大文字小文字は揃えない。</b>{@code format_type} は組み込みの型を必ず小文字で返し、
	 * 大文字の入った名前は引用符の付いた独自の型だけである。
	 * 組み込みと同じ名前の独自の型にも引用符かスキーマの名前が付くので、取り違えない。
	 * </p>
	 *
	 * @param type	型（ドメインは元の型まで辿ったもの。{@code timestamp(3) with time zone} など）
	 * @return	Java の型
	 */
	static Class<?> postgreSql (String type) {

		return postgreSql(type, false);

	}

	/**
	 * PostgreSQL の型から決める（正確な小数の扱いを選ぶ。D-318）
	 *
	 * @param type			型（ドメインは元の型まで辿ったもの）
	 * @param exactTypes	{@code numeric} を {@link BigDecimal} にする場合 = true（{@code codegen.exact_types}）
	 * @return	Java の型
	 */
	static Class<?> postgreSql (String type, boolean exactTypes) {

		String name = PRECISION.matcher(type).replaceAll("").trim();

		if (exactTypes && POSTGRESQL_DECIMAL.equals(name)) {
			return BigDecimal.class;
		}

		return POSTGRESQL.getOrDefault(name, String.class);

	}

}
