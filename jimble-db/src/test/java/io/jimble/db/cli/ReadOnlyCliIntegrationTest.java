package io.jimble.db.cli;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;

import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.SqlExecuteException;
import io.jimble.db.TestDdl;
import io.jimble.db.internal.version.DBVersion;
import io.jimble.util.conf.Conf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 読取りだけの経路が、DB を何も変えないこと（D-322）
 *
 * <p>
 * 未適用のマイグレーションを置き、管理の表も消した DB で {@code codegenReadOnly} と {@code migrateCheck} を動かし、
 * 前後のスキーマ・データ・移行履歴を比べる。移行込みの経路では、同じ DB に変更が入ることも見る。
 * </p>
 *
 * <p>開発用 DB が要る（要件 D-16）。</p>
 */
@Tag("db")
class ReadOnlyCliIntegrationTest {

	/** データソース */
	private static final String[] NAMES = { "jimble_test", "jimble_test_sub" };

	/** 無いデータベースの名前 */
	private static final String MISSING = "jimble_read_only_missing";

	/** 起動時の処理が流れた回数（登録は消せないので、1つだけ登録して数える） */
	private static final AtomicInteger TASKS = new AtomicInteger();

	static {
		DBUtil.addStartupTask(TASKS::incrementAndGet);
		DBUtil.addDataSourceTask((dbSource, db, appCls) -> TASKS.incrementAndGet());
	}

	/** 生成先 */
	@TempDir
	Path outputDir;

	/** CLI の結果の一覧 */
	private final ByteArrayOutputStream out = new ByteArrayOutputStream();

	@BeforeEach
	void prepare () {

		withDatabases(db -> {
			clean(db);
			// 手元に前からある表と行。変わっていないことを見る
			db.execute("CREATE TABLE ro_kept (id int not null primary key, title varchar(20) null)");
			db.insert("INSERT INTO ro_kept (id, title) VALUES (1, 'そのまま')");
			// 管理の表も消しておく（読取りの経路が作り直さないことを見る）
			for (String table : List.of("migration_history", "migration", "db_lock", "db_value", "db_cache")) {
				db.execute("DROP TABLE IF EXISTS " + table);
			}
			DBVersion.reload(db);
		});

	}

	@AfterEach
	void reset () {

		withDatabases(ReadOnlyCliIntegrationTest::clean);
		DBUtil.stop();
		Conf.reload();

	}

	@Test
	@DisplayName("未適用があっても、codegenReadOnly と migrateCheck はスキーマ・データ・移行履歴を変えない")
	void readOnlyRouteChangesNothing () throws IOException {

		List<String> before = snapshot();
		int tasks = TASKS.get();

		assertEquals(JimbleDbCli.EXIT_SUCCESS, cli("codegenReadOnly", outputDir.toString()));
		assertEquals(JimbleDbCli.EXIT_FAILURE, cli("migrateCheck"), "未適用を成功にしている");

		assertEquals(tasks, TASKS.get(), "登録した起動時の処理を流している");
		assertTrue(output().contains("未適用: shared_1.sql"), output());
		assertEquals(before, snapshot());

		// いまの DB をそのまま映す（未適用の表は出ない）
		assertTrue(generated("RoKept.java"));
		assertFalse(generated("SharedItem.java"), "当てていない表を生成している");

	}

	@Test
	@DisplayName("移行込みの経路（migrate → codegen）では、同じ DB に変更を当ててから生成する。そのあとは読取りだけでも同じものができる")
	void migrateRouteApplies () throws IOException {

		assertEquals(JimbleDbCli.EXIT_SUCCESS, cli("migrate"));
		assertEquals(JimbleDbCli.EXIT_SUCCESS, cli("codegen", outputDir.resolve("a").toString()));
		assertEquals(JimbleDbCli.EXIT_SUCCESS, cli("codegenReadOnly", outputDir.resolve("b").toString()));
		assertEquals(JimbleDbCli.EXIT_SUCCESS, cli("migrateCheck"), output());

		assertTrue(generated("SharedItem.java"));
		assertEquals(contents(outputDir.resolve("a")), contents(outputDir.resolve("b")));

	}

	@Test
	@DisplayName("適用済みの履歴とデータがある DB でも、行は1つも変わらない（移行中のロックや実行回数も）")
	void appliedHistoryIsKept () {

		assertEquals(JimbleDbCli.EXIT_SUCCESS, cli("migrate", "--data-source", NAMES[0]));

		List<String> before = snapshot();

		assertEquals(JimbleDbCli.EXIT_SUCCESS, cli("codegenReadOnly", outputDir.toString()));
		assertEquals(JimbleDbCli.EXIT_FAILURE, cli("migrateCheck"));

		assertEquals(before, snapshot());

	}

	@Test
	@DisplayName("読取り専用の接続では、行の書込みも DDL も DB が断る（トランザクションの中でも、プールの別の接続でも）")
	void databaseRejectsWrites () {

		DBUtil.stop();
		DBUtil.loadReadOnly(config(""), ReadOnlyCliIntegrationTest.class);

		try (DB db = DBUtil.getMainDB(); DB other = DBUtil.getMainDB()) {

			for (DB target : List.of(db, other)) {
				assertThrows(SqlExecuteException.class, () -> target.insert("INSERT INTO ro_kept (id) VALUES (2)"));
				assertThrows(SqlExecuteException.class, () -> target.execute("CREATE TABLE ro_new (id int)"));
				assertThrows(SqlExecuteException.class, () -> target.execute("ALTER TABLE ro_kept ADD COLUMN extra int"));
				assertThrows(SqlExecuteException.class, () -> target.execute("DROP TABLE ro_kept"));
			}
			assertThrows(SqlExecuteException.class, () -> db.transaction(tx -> db.update("UPDATE ro_kept SET title = 'x'")));

			assertEquals("そのまま", db.select("SELECT title FROM ro_kept WHERE id = 1").orElseThrow().getString("title"));

		}

		// 読取り専用は、次に普通に読み込んだときに残らない
		withDatabases(db -> db.insert("INSERT INTO ro_kept (id) VALUES (3)"));

	}

	@Test
	@DisplayName("connection_init_sql に書込みが書いてあっても、読取り専用にしたあとなので DB が断る")
	void initSqlCannotWrite () {

		assertEquals(JimbleDbCli.EXIT_FAILURE, cliWith(
			"db.jimble_test.connection_init_sql = \"INSERT INTO ro_kept (id) VALUES (9)\"", "codegenReadOnly", outputDir.toString()));

		withDatabases(db -> assertTrue(db.select("SELECT id FROM ro_kept WHERE id = 9").isEmpty()));

	}

	@Test
	@DisplayName("データベースが無ければ、create_database_sql があっても作らずに、無いことを言って失敗する")
	void missingDatabaseIsNotCreated () {

		String url = Conf.conf().config().getString("db.jimble_test.url").replaceFirst("/jimble_test(?=$|\\?)", "/" + MISSING);
		String hocon = "db.jimble_test { url = \"%s\", create_database_sql = \"CREATE DATABASE %s\" }".formatted(url, MISSING);

		DBUtil.stop();
		SqlExecuteException ex = assertThrows(SqlExecuteException.class
			, () -> DBUtil.loadReadOnly(config(hocon), ReadOnlyCliIntegrationTest.class));
		assertTrue(ex.getMessage().contains("データベースがありません"), ex.getMessage());
		DBUtil.stop();

		assertEquals(JimbleDbCli.EXIT_FAILURE, cliWith(hocon, "codegenReadOnly", outputDir.toString()));
		assertEquals(JimbleDbCli.EXIT_FAILURE, cliWith(hocon, "migrateCheck"));

		withDatabases(db -> assertTrue(db.selectList(isPostgres()
			? "SELECT datname AS name FROM pg_database" : "SELECT schema_name AS name FROM information_schema.schemata")
			.stream().noneMatch(row -> MISSING.equals(row.getString("name"))), "データベースを作った"));

	}

	// region ヘルパー

	private int cli (String... args) {

		return cliWith("", args);

	}

	private int cliWith (String hocon, String... args) {

		return JimbleDbCli.run(args, config(hocon), new PrintStream(out, true, StandardCharsets.UTF_8));

	}

	private String output () {

		return out.toString(StandardCharsets.UTF_8);

	}

	private static Config config (String hocon) {

		Conf.reload();
		Conf.replace(ConfigFactory.parseString(hocon + """

			migration.on_startup = false
			migration.resource_dir = "migration_shared_test"
			db.jimble_test.migration_dir = "shop"
			db.jimble_test_sub.migration_dir = "shop"
			""").withFallback(Conf.conf().config()).resolve());

		return Conf.conf().config();

	}

	/**
	 * 列・索引・行の全部（見るだけのために DB を変えないよう、読取り専用で開く）
	 */
	private static List<String> snapshot () {

		List<String> lines = new ArrayList<>();

		DBUtil.stop();
		DBUtil.loadReadOnly(config(""), ReadOnlyCliIntegrationTest.class);

		for (String name : NAMES) {
			try (DB db = DBUtil.getDB(name)) {

				String schema = TestDdl.currentSchema(db);

				db.selectList("""
					SELECT table_name AS t, column_name AS c, data_type AS d, is_nullable AS n, column_default AS v
					FROM information_schema.columns WHERE table_schema = %s ORDER BY table_name, ordinal_position
					""".formatted(schema)).forEach(row -> lines.add(name + " column " + row));

				db.selectList(isPostgres()
					? "SELECT indexdef AS i FROM pg_indexes WHERE schemaname = %s ORDER BY indexdef".formatted(schema)
					: """
						SELECT table_name AS t, index_name AS i, column_name AS c, seq_in_index AS s
						FROM information_schema.statistics WHERE table_schema = %s ORDER BY 1, 2, 4
						""".formatted(schema)).forEach(row -> lines.add(name + " index " + row));

				for (var table : db.selectList("""
					SELECT table_name AS t FROM information_schema.tables
					WHERE table_schema = %s AND table_type = 'BASE TABLE' ORDER BY table_name
					""".formatted(schema))) {
					List<String> rows = new ArrayList<>();
					db.selectList("SELECT * FROM " + table.getString("t")).forEach(row -> rows.add(row.toString()));
					rows.sort(null);
					rows.forEach(row -> lines.add(name + " row " + table.getString("t") + " " + row));
				}

			}
		}

		DBUtil.stop();

		assertTrue(lines.stream().anyMatch(line -> line.contains("ro_kept")), "見えていない");

		return lines;

	}

	private boolean generated (String fileName) throws IOException {

		return contents(outputDir).stream().anyMatch(line -> line.contains("/" + fileName + "\n"));

	}

	/** 生成物の相対パスと中身 */
	private static List<String> contents (Path root) throws IOException {

		try (Stream<Path> files = Files.walk(root)) {
			List<String> res = new ArrayList<>();
			for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
				res.add(root.relativize(file) + "\n" + Files.readString(file));
			}
			return res;
		}

	}

	private static void withDatabases (Consumer<DB> action) {

		DBUtil.stop();
		DBUtil.load(config(""), ReadOnlyCliIntegrationTest.class);

		for (String name : NAMES) {
			try (DB db = DBUtil.getDB(name)) {
				action.accept(db);
			}
		}

		DBUtil.stop();

	}

	private static void clean (DB db) {

		for (String table : List.of("ro_kept", "ro_new", "shared_tag", "shared_item", "migration_history", "migration")) {
			db.execute("DROP TABLE IF EXISTS " + table);
		}
		// 表の一覧は JVM で1度しか読まないので、消したことを伝える
		DBVersion.reload(db);

	}

	private static boolean isPostgres () {

		return Conf.conf().config().getString("db.jimble_test.url").startsWith("jdbc:postgresql:");

	}

	// endregion

}
