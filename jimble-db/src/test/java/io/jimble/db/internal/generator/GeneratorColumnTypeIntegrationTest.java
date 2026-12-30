package io.jimble.db.internal.generator;

import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.dialect.PostgreSqlDialect;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 実 DB が返す型名から、列の Java の型が正しく決まる
 *
 * <p>
 * 単体テスト（{@link ColumnTypesTest}）は型名を手で書いているので、
 * <b>DB が実際にその名前を返すか</b>と、ドメインを元の型まで辿れるかをここで見る。
 * </p>
 *
 * <p><b>開発用 DB が必要</b>（要件 D-16）。</p>
 */
@Tag("db")
class GeneratorColumnTypeIntegrationTest {

	/** 生成先 */
	@TempDir
	Path outputDir;

	/** 生成コードのパッケージ */
	private static final String PACKAGE = "gen";

	/** 表 */
	private static final String TABLE = "gen_column_type";

	/** 列の定義と、期待する Java の型 */
	private record Expected (String definition, Class<?> javaType) {}

	/** MySQL / MariaDB の列 */
	private static final Map<String, Expected> MYSQL = columns(
		"c_bigint", "bigint unsigned", long.class
		, "c_int", "int unsigned", int.class
		, "c_smallint", "smallint", int.class
		, "c_mediumint", "mediumint", int.class
		, "c_tinyint", "tinyint(1)", boolean.class
		, "c_tinyint_unsigned", "tinyint unsigned", boolean.class
		, "c_decimal", "decimal(10,2) unsigned", double.class
		, "c_float", "float", double.class
		, "c_double", "double precision", double.class
		, "c_date", "date", Date.class
		, "c_datetime", "datetime(3)", Date.class
		, "c_timestamp", "timestamp null", Date.class
		, "c_time", "time", String.class
		, "c_year", "year", String.class
		, "c_text", "tinytext", String.class
		, "c_enum", "enum('int','date')", String.class
		, "c_point", "point", String.class
		, "c_multipoint", "multipoint", String.class);

	/** PostgreSQL の列 */
	private static final Map<String, Expected> POSTGRESQL = columns(
		"c_bigserial", "bigserial", long.class
		, "c_serial", "serial", int.class
		, "c_smallserial", "smallserial", int.class
		, "c_bigint", "bigint", long.class
		, "c_integer", "integer default 5", int.class
		, "c_smallint", "smallint", int.class
		, "c_numeric", "numeric(10,2)", double.class
		, "c_real", "real", double.class
		, "c_double", "double precision", double.class
		, "c_boolean", "boolean", boolean.class
		, "c_date", "date", Date.class
		, "c_timestamp", "timestamp(3)", Date.class
		, "c_timestamptz", "timestamp(3) with time zone", Date.class
		, "c_jsonb", "jsonb", Data.class
		, "c_time", "time(3) with time zone", String.class
		, "c_interval", "interval default '1 day'", String.class
		, "c_interval_field", "interval day to second(3)", String.class
		, "c_int4range", "int4range", String.class
		, "c_daterange", "daterange", String.class
		, "c_int_array", "integer[] default '{1,2}'", String.class
		, "c_date_array", "date[]", String.class
		, "c_point", "point", String.class
		// 独自の型。名前に int / date を含むもの、組み込みと同じ名前のもの
		, "c_enum", "gen_print", String.class
		, "c_enum_same_name", "\"integer\"", String.class
		, "c_range", "gen_pointrange", String.class
		// ドメインは元の型で決まる（重ねたもの・別のスキーマのものも）
		, "c_domain_text", "gen_fingerprint", String.class
		, "c_domain_nested", "gen_fingerprint2", String.class
		, "c_domain_bigint", "gen_user_id default 7", long.class
		, "c_domain_numeric", "gen_price", double.class
		, "c_domain_boolean", "gen_flag default true", boolean.class
		, "c_domain_timestamp", "gen_moment", Date.class
		, "c_domain_array", "gen_tags", String.class
		, "c_domain_enum", "gen_print_domain", String.class
		, "c_domain_schema", "gen_other.gen_interval_id", int.class);

	/** 独自の型（作る順）。{@code CREATE} と {@code DROP} の両方で使う */
	private static final List<String> TYPES = List.of(
		"TYPE gen_print AS ENUM ('a')"
		, "TYPE \"integer\" AS ENUM ('a')"
		, "TYPE gen_pointrange AS RANGE (subtype = integer)"
		, "DOMAIN gen_fingerprint AS text"
		, "DOMAIN gen_fingerprint2 AS gen_fingerprint"
		, "DOMAIN gen_user_id AS bigint"
		, "DOMAIN gen_price AS numeric(10,2)"
		, "DOMAIN gen_flag AS boolean"
		, "DOMAIN gen_moment AS timestamp(3) with time zone"
		, "DOMAIN gen_tags AS integer[]"
		, "DOMAIN gen_print_domain AS gen_print"
		, "DOMAIN gen_other.gen_interval_id AS integer");

	// region 準備

	@BeforeAll
	static void setUp () {

		Conf.reload();
		DBUtil.load(Conf.conf().config(), GeneratorColumnTypeIntegrationTest.class);

		try (DB db = DBUtil.getMainDB()) {

			drop(db);

			if (isPostgreSql(db)) {
				db.execute("CREATE SCHEMA gen_other");
				for (String type : TYPES) {
					db.execute("CREATE " + type);
				}
			}

			List<String> definitions = expected(db).entrySet().stream()
				.map(entry -> entry.getKey() + " " + entry.getValue().definition()).toList();

			db.execute("CREATE TABLE " + TABLE + " (" + String.join(", ", definitions) + ")");

		}

	}

	@AfterAll
	static void tearDown () {

		if (DBUtil.isUseDB()) {
			try (DB db = DBUtil.getMainDB()) {
				drop(db);
			}
		}
		DBUtil.stop();

	}

	// endregion

	@Test
	@DisplayName("列の型が、名前の一部ではなく型そのもので決まり、生成した Java がコンパイルできる")
	void columnTypes () throws Exception {

		Generator.generate(outputDir.toFile(), PACKAGE);

		List<String> errors = GeneratedSources.compile(outputDir);
		assertTrue(errors.isEmpty(), "生成コードがコンパイルできない:\n" + String.join("\n", errors));

		Map<String, Expected> expected;
		try (DB db = DBUtil.getMainDB()) {
			expected = expected(db);
		}

		Map<String, Class<?>> expectedTypes = new LinkedHashMap<>();
		Map<String, Class<?>> columnTypes = new LinkedHashMap<>();
		Map<String, Class<?>> accessorTypes = new LinkedHashMap<>();

		try (URLClassLoader loader = new URLClassLoader(
				new URL[] { outputDir.resolve("__classes").toUri().toURL() }, getClass().getClassLoader())) {

			Class<?> table = Class.forName(PACKAGE + ".jimble_test.table." + TABLE + ".GenColumnType", true, loader);
			Class<?> data = Class.forName(PACKAGE + ".jimble_test.table_data." + TABLE + ".AbstractGenColumnTypeData", true, loader);

			for (Map.Entry<String, Expected> entry : expected.entrySet()) {

				String name = entry.getKey();
				expectedTypes.put(name, entry.getValue().javaType());
				columnTypes.put(name, ((Column) table.getField(name).get(null)).clazz());
				accessorTypes.put(name, data.getMethod(lowerCamel(name)).getReturnType());

			}

		}

		// まとめて比べる（1つ落ちたら、ほかの列の結果も見えるように）
		assertEquals(expectedTypes, columnTypes);
		assertEquals(expectedTypes, accessorTypes);

	}

	// region 補助

	private static Map<String, Expected> expected (DB db) {

		return isPostgreSql(db) ? POSTGRESQL : MYSQL;

	}

	private static boolean isPostgreSql (DB db) {

		return db.dialect() instanceof PostgreSqlDialect;

	}

	private static void drop (DB db) {

		db.execute("DROP TABLE IF EXISTS " + TABLE);

		if (!isPostgreSql(db)) {
			return;
		}

		// あとに作ったものが先に作ったものを使っているので、逆の順に落とす
		for (String type : TYPES.reversed()) {
			String[] words = type.split(" ");
			if (words[1].startsWith("gen_other.")) {
				continue;	// スキーマごと落とす
			}
			db.execute("DROP " + words[0] + " IF EXISTS " + words[1]);
		}
		db.execute("DROP SCHEMA IF EXISTS gen_other CASCADE");

	}

	private static String lowerCamel (String name) {

		StringBuilder sb = new StringBuilder();
		for (String word : name.split("_")) {
			sb.append(sb.isEmpty() ? word : word.substring(0, 1).toUpperCase() + word.substring(1));
		}
		return sb.toString();

	}

	/** 列名・定義・Java の型の繰り返しを、列の順を保った Map にする */
	private static Map<String, Expected> columns (Object... values) {

		Map<String, Expected> columns = new LinkedHashMap<>();
		for (int i = 0; i < values.length; i += 3) {
			columns.put((String) values[i], new Expected((String) values[i + 1], (Class<?>) values[i + 2]));
		}
		return columns;

	}

	// endregion

}
