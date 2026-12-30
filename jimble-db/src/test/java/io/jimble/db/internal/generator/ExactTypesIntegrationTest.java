package io.jimble.db.internal.generator;

import com.typesafe.config.ConfigFactory;

import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.sql.InsertBuilder;
import io.jimble.db.sql.SQL;
import io.jimble.db.sql.SqlBuildException;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.table.Table;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.json.Dson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code codegen.exact_types}：正確な小数と null を失わない生成（D-318）
 *
 * <p>
 * 生成したソースを手書きの拡張クラスと一緒にコンパイルし、実 DB に書いて読む。
 * 既定（false）の生成物が、オプションを足す前と1バイトも変わらないことも見る。
 * </p>
 *
 * <p>開発用 DB が要る（要件 D-16）。</p>
 */
@Tag("db")
class ExactTypesIntegrationTest {

	/** 生成先 */
	@TempDir
	Path outputDir;

	/** 生成コードのパッケージ */
	private static final String PACKAGE = "gen";

	/** double を通すと変わる値 */
	private static final String BEYOND_DOUBLE = "9007199254740993.00";

	/** 手書きの拡張クラス（codegen の出力先の外に置く） */
	private static final String EXTENSION = """
		package app;

		import gen.jimble_test.table_data.gen_exact.AbstractGenExactData;

		public class ExactData extends AbstractGenExactData<ExactData> {

			/* アクセサの型がこのとおりでなければ、コンパイルできない */
			public static ExactData fill () {
				return new ExactData()
					.id(1L)
					.price(new java.math.BigDecimal("0.10"))
					.rate((java.math.BigDecimal) null)
					.qty(3).qty((Integer) null)
					.sizeN(5).sizeN(null)
					.ratio(1).isOn(true).isOn(null)
					.countN(7);
			}

			public java.math.BigDecimal total () {
				java.math.BigDecimal rate = rate();
				Integer qty = qty();
				Long size = sizeN();
				Double ratio = ratio();
				Boolean on = isOn();
				int count = countN();
				return rate == null || qty == null ? null : price().multiply(java.math.BigDecimal.valueOf(qty));
			}

		}
		""";

	@BeforeEach
	void setUp () {

		load(true);

		try (DB db = DBUtil.getMainDB()) {
			ExactTypesTable.create(db);
		}

	}

	@AfterEach
	void drop () {

		try (DB db = DBUtil.getMainDB()) {
			ExactTypesTable.drop(db);
		}

	}

	@AfterAll
	static void tearDown () {

		DBUtil.stop();
		Conf.reload();

	}

	// region 既定（false）

	@Test
	@DisplayName("既定では、オプションを足す前の生成物と1バイトも変わらない")
	void defaultOutputIsUnchanged () throws IOException {

		load(false);

		Generator.generate(outputDir.toFile(), PACKAGE);

		assertEquals(golden("GenExact.java"), generated("table/gen_exact/GenExact.java"));
		assertEquals(golden("AbstractGenExactData.java"), generated("table_data/gen_exact/AbstractGenExactData.java"));
		assertFalse(generated("JimbleTest.java").contains("exact_types"), "既定の生成物に印を足している");

		List<String> errors = GeneratedSources.compile(outputDir);
		assertTrue(errors.isEmpty(), String.join("\n", errors));

	}

	// endregion

	// region 正確な型

	@Test
	@DisplayName("手書きの拡張クラスと一緒にコンパイルでき、生成し直しても手書きのファイルは残る")
	void compilesWithExtension () throws Exception {

		// 旧方式で作ってあるところに、手書きのクラスを足し、新方式で作り直す（移行と同じ順）
		load(false);
		generate();
		Path extension = writeExtension();

		load(true);
		generate();

		assertEquals(EXTENSION, Files.readString(extension), "手書きの拡張クラスが変わっている");
		assertTrue(generated("JimbleTest.java").contains("codegen.exact_types = true"), "どちらの方式で作ったかが分からない");

		try (URLClassLoader loader = compile()) {

			Data data = (Data) loader.loadClass("app.ExactData").getMethod("fill").invoke(null);

			assertEquals(new BigDecimal("0.10"), read(data, "price"));
			assertNull(read(data, "sizeN"));
			assertNull(data.getClass().getMethod("total").invoke(data));

		}

	}

	@Test
	@DisplayName("桁とスケールを変えずに書いて読める（double を通すと変わる値・大きな値・0・負数）")
	void roundTrip () throws Exception {

		writeExtension();
		generate();

		try (URLClassLoader loader = compile(); DB db = DBUtil.getMainDB()) {

			Table table = table(loader);

			long id = 0;
			for (String value : new String[] { BEYOND_DOUBLE, "999999999999999999.99", "0.00", "-0.10", "-123456789012345678.91" }) {

				id++;
				Data req = new Data()
					.putData("price", new BigDecimal(value))
					.putData("discount", "-9007199.25")
					.putData("rate", "12345678901234567890.0123456789")
					.putData("big", "-99999999999999999999999999999999999999")
					.putData("qty", 0).putData("is_on", false);

				insert(loader, db, table, id, req);

				Data row = row(loader, db, table, id);

				assertEquals(new BigDecimal(value), read(row, "price"));
				assertEquals(new BigDecimal("-9007199.25"), read(row, "discount"));
				assertEquals(new BigDecimal("12345678901234567890.0123456789"), read(row, "rate"));
				assertEquals(new BigDecimal("-99999999999999999999999999999999999999"), read(row, "big"));
				assertEquals(0, read(row, "qty"), "本当の 0 が 0 で返らない");
				assertEquals(false, read(row, "isOn"), "本当の false が false で返らない");

				// 条件にも、そのままの値が渡る
				assertEquals(id, db.select(SQL.select().from(table)
					.where(column(table, "price").eq(new BigDecimal(value)))).orElseThrow().getLong(column(table, "id")));

			}

		}

	}

	@Test
	@DisplayName("SQL の NULL は null で返り、引いていない列とは contains で見分ける")
	void nullAndMissing () throws Exception {

		writeExtension();
		generate();

		try (URLClassLoader loader = compile(); DB db = DBUtil.getMainDB()) {

			Table table = table(loader);

			insert(loader, db, table, 1, new Data().putData("price", "1.00").putData("big", null).putData("qty_default", null));

			Data row = row(loader, db, table, 1);

			for (String name : new String[] { "rate", "big", "qty", "qtyDefault", "sizeN", "ratio", "isOn" }) {
				assertNull(read(row, name), name + " の NULL が null で返らない");
				assertEquals(true, contains(row, name), name + " は引いている");
			}

			// 引いていない列
			Data partial = wrap(loader, db.select(SQL.select(column(table, "id")).from(table)).orElseThrow());

			for (String name : new String[] { "rate", "qty", "isOn" }) {
				assertNull(read(partial, name));
				assertEquals(false, contains(partial, name), name + " は引いていない");
			}

			// NOT NULL の列は、これまでどおり「無ければ 0」
			assertEquals(BigDecimal.ZERO, read(partial, "price"));
			assertEquals(0, read(partial, "countN"));
			assertEquals(false, contains(partial, "price"));

		}

	}

	@Test
	@DisplayName("列の型・既定値・空の行も BigDecimal で、関数の既定値を 0 と書かない")
	void columnsAndDefaults () throws Exception {

		writeExtension();
		generate();

		try (URLClassLoader loader = compile(); DB db = DBUtil.getMainDB()) {

			Table table = table(loader);

			assertEquals(BigDecimal.class, column(table, "price").clazz());
			assertEquals(int.class, column(table, "qty").clazz(), "列の型は primitive のまま（null の可否は isNullable）");
			assertTrue(column(table, "qty").isNullable());

			assertEquals(new BigDecimal("-1.50"), column(table, "discount").defaultValue());
			assertEquals(new BigDecimal("12345678901234567890"), column(table, "big").defaultValue());
			assertEquals(5, column(table, "qty_default").defaultValue());

			Data empty = table.emptyData();
			assertEquals(BigDecimal.ZERO, empty.getObject(column(table, "price")));
			assertEquals(new BigDecimal("-1.50"), empty.getObject(column(table, "discount")));
			assertNull(empty.getObject(column(table, "rate")));

			// 既定値の行を、そのまま書いて読める
			Data req = table.defaultData().putData(column(table, "price"), BigDecimal.ONE);
			insert(loader, db, table, 1, req);
			assertEquals(new BigDecimal("12345678901234567890"), read(row(loader, db, table, 1), "big"));

			if (ExactTypesTable.isPostgreSql(db)) {
				assertNull(column(table, "computed").defaultValue());
				assertEquals(BigDecimal.class, column(table, "free").clazz());
			}

			// 値の検査（sql.value_check）は数の列として見る
			assertThrows(SqlBuildException.class, () -> column(table, "price").eq("12abc"));
			assertNotNull(column(table, "price").eq("12.50"));

		}

	}

	/** JSON から正確に受けるための形 */
	public record Price (BigDecimal price) {}

	@Test
	@DisplayName("JSON へは桁とスケールのまま出る。JSON からは文字か record で受ければ変わらない")
	void json () throws Exception {

		writeExtension();
		generate();

		try (URLClassLoader loader = compile(); DB db = DBUtil.getMainDB()) {

			Table table = table(loader);

			// 文字で受けた値は、そのまま DB まで届く
			insert(loader, db, table, 1, Dson.decodes("{\"price\": \"" + BEYOND_DOUBLE + "\"}"));

			String json = Dson.encodes(row(loader, db, table, 1).getData(table));
			assertTrue(json.contains("\"price\":" + BEYOND_DOUBLE), json);
			assertTrue(json.contains("\"rate\":null"), json);

			assertEquals(new BigDecimal(BEYOND_DOUBLE), Dson.decodes(json, Price.class).price());

			// Data で受けた JSON の小数は Double なので、ここで桁が落ちる（文書に書いてある制限）
			assertEquals(Double.class, Dson.decodes(json, Data.class).get("price").getClass());

		}

	}

	// endregion

	// region 補助

	private static void load (boolean exactTypes) {

		DBUtil.stop();
		Conf.reload();
		Conf.replace(ConfigFactory.parseString("migration.on_startup = false" + (exactTypes ? "\ncodegen.exact_types = true" : ""))
			.withFallback(Conf.conf().config()));
		DBUtil.load(Conf.conf().config(), ExactTypesIntegrationTest.class);

	}

	/** 生成先は、本番と同じくパッケージのフォルダ */
	private void generate () {

		Generator.generate(outputDir.resolve(PACKAGE).toFile(), PACKAGE);

	}

	private Path writeExtension () throws IOException {

		Path file = outputDir.resolve("app/ExactData.java");
		Files.createDirectories(file.getParent());

		return Files.writeString(file, EXTENSION);

	}

	private URLClassLoader compile () throws IOException {

		// 既定の生成物を先に置いたテストのぶんは消す（同じクラスが2つになる）
		io.jimble.util.io.FileUtil.delete(outputDir.resolve("jimble_test").toFile());
		io.jimble.util.io.FileUtil.delete(outputDir.resolve("jimble_test_sub").toFile());

		List<String> errors = GeneratedSources.compile(outputDir);
		assertTrue(errors.isEmpty(), String.join("\n", errors));

		return new URLClassLoader(new URL[] { outputDir.resolve("__classes").toUri().toURL() }, getClass().getClassLoader());

	}

	private String generated (String path) throws IOException {

		Path packaged = outputDir.resolve(PACKAGE).resolve("jimble_test").resolve(path);

		return Files.readString(Files.exists(packaged) ? packaged : outputDir.resolve("jimble_test").resolve(path));

	}

	private static String golden (String name) throws IOException {

		String product;
		try (DB db = DBUtil.getMainDB()) {
			product = ExactTypesTable.isPostgreSql(db) ? "postgresql" : "mysql";
		}

		try (InputStream in = ExactTypesIntegrationTest.class.getResourceAsStream("/golden/codegen/" + product + "/" + name + ".txt")) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}

	}

	private static Table table (ClassLoader loader) throws Exception {

		return (Table) Class.forName(PACKAGE + ".jimble_test.table.gen_exact.GenExact", true, loader).getMethod("instance").invoke(null);

	}

	private static Column column (Table table, String name) {

		return table.getColumnList().stream().filter(column -> column.name().equals(name)).findFirst().orElseThrow();

	}

	private static void insert (ClassLoader loader, DB db, Table table, long id, Data req) throws Exception {

		InsertBuilder builder = SQL.insert(table).value(column(table, "id"), id);

		Class.forName(PACKAGE + ".jimble_test.table_data.gen_exact.AbstractGenExactData", true, loader)
			.getMethod("setInsertSqlData", InsertBuilder.class, Data.class, Column[].class)
			.invoke(null, builder, req, new Column[0]);

		db.insert(builder);

	}

	private static Data row (ClassLoader loader, DB db, Table table, long id) throws Exception {

		return wrap(loader, db.select(SQL.select().from(table).where(column(table, "id").eq(id))).orElseThrow());

	}

	private static Data wrap (ClassLoader loader, Data row) throws Exception {

		Data data = (Data) loader.loadClass("app.ExactData").getConstructor().newInstance();
		data.putAll(row);

		return data;

	}

	private static Object read (Data data, String accessor) throws Exception {

		return data.getClass().getMethod(accessor).invoke(data);

	}

	private static Object contains (Data data, String accessor) throws Exception {

		return data.getClass().getMethod("contains" + accessor.substring(0, 1).toUpperCase() + accessor.substring(1)).invoke(data);

	}

	// endregion

}
