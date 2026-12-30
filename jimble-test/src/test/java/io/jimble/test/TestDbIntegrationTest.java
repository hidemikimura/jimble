package io.jimble.test;

import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.SqlExecuteException;
import io.jimble.db.dialect.PostgreSqlDialect;
import io.jimble.db.sql.SQL;
import io.jimble.db.sql.SelectBuilder;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.schema.AbstractSchema;
import io.jimble.db.sql.definition.table.Table;
import io.jimble.util.conf.Conf;
import io.jimble.web.auth.Principal;
import io.jimble.web.session.SessionStores;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 実 DB で確かめる（要件 D-310）
 *
 * <pre>
 * ./gradlew :jimble-test:dbTest :jimble-test:pgTest
 * </pre>
 */
@Tag("db")
@DisplayName("D-310 DB の後始末・SQL の本数・DB セッションでのログイン")
class TestDbIntegrationTest {

	private static DB db;

	private static boolean postgres;

	private static String databaseName;

	@BeforeAll
	static void load () {

		Conf.reload();
		SessionStores.reset();
		DBUtil.load(Conf.conf().config(), TestDbIntegrationTest.class);

		db = DBUtil.getMainDB();
		postgres = db.dialect() instanceof PostgreSqlDialect;
		databaseName = db.select(postgres ? "SELECT current_database() AS name" : "SELECT DATABASE() AS name")
			.orElseThrow().getString("name");

	}

	@AfterAll
	static void stop () {

		db.close();
		DBUtil.stop();
		SessionStores.reset();

	}

	@BeforeEach
	void createTables () {

		dropTables();

		String id = postgres ? "id bigserial primary key" : "id bigint auto_increment primary key";
		db.execute("CREATE TABLE kit_parent (" + id + ", name varchar(50))");
		db.execute("CREATE TABLE kit_child (" + id + ", parent_id bigint, name varchar(50))");
		insert();

	}

	@AfterEach
	void dropTables () {

		db.execute("DROP TABLE IF EXISTS kit_child");
		db.execute("DROP TABLE IF EXISTS kit_parent");

	}

	private static void insert () {

		db.execute("INSERT INTO kit_parent (name) VALUES (?)", "ひみつ");
		db.execute("INSERT INTO kit_child (parent_id, name) VALUES (?, ?)", 1, "ひみつ");

	}

	private static long count (String table) {

		return db.select("SELECT COUNT(*) AS n FROM " + table).orElseThrow().getLong("n");

	}

	@Test
	@DisplayName("渡した表だけを空にし、連番も戻す")
	void truncates () {

		TestDb testDb = TestDb.named(databaseName, db);

		testDb.truncate("kit_parent");
		assertEquals(0, count("kit_parent"));
		assertEquals(1, count("kit_child"), "渡していない表まで空にした");

		testDb.truncate("kit_child", "kit_parent");
		insert();
		assertEquals(1, db.select("SELECT MAX(id) AS n FROM kit_child").orElseThrow().getLong("n"));

	}

	@Test
	@DisplayName("空にしたあと、キャッシュから古い行が返らない")
	void clearsTheSqlCache () {

		SelectBuilder parents = SQL.select().from(Parent.instance());

		assertEquals(1, db.selectListCached(parents).size());
		SqlCount.atMost(0, () -> db.selectListCached(parents));   // キャッシュに乗っている

		TestDb.named(databaseName, db).truncate("kit_parent");

		assertEquals(0, db.selectListCached(parents).size());

	}

	@Test
	@DisplayName("外部キーで参照されている表だけを渡すと断られ、参照している側は消えない")
	void doesNotCascade () {

		db.execute("ALTER TABLE kit_child ADD CONSTRAINT kit_fk FOREIGN KEY (parent_id) REFERENCES kit_parent (id)");

		assertThrows(SqlExecuteException.class, () -> TestDb.named(databaseName, db).truncate("kit_parent"));
		assertEquals(1, count("kit_child"));

		if (postgres) {
			TestDb.named(databaseName, db).truncate("kit_parent", "kit_child");
			assertEquals(0, count("kit_child"));
		}

	}

	@Test
	@DisplayName("DB の名前が違えば断る（一部だけ合っていても、空でも）")
	void refusesOtherDatabase () {

		IllegalStateException ex = assertThrows(IllegalStateException.class, () -> TestDb.named(databaseName + "x", db));

		assertTrue(ex.getMessage().contains(databaseName), ex.getMessage());
		assertThrows(IllegalStateException.class, () -> TestDb.named(databaseName.substring(1), db));
		assertThrows(IllegalArgumentException.class, () -> TestDb.named(" ", db));
		assertThrows(IllegalArgumentException.class, () -> TestDb.named(databaseName, db).truncate());

	}

	@Test
	@DisplayName("本番とステージングでは断る。作ったあとで環境が変わっても断る")
	void refusesSharedEnvironments () {

		TestDb made = TestDb.named(databaseName, db);

		for (String env : new String[] { "production", "prd", "staging" }) {
			Envs.during(env, () -> {
				assertThrows(IllegalStateException.class, () -> TestDb.named(databaseName, db));
				assertThrows(IllegalStateException.class, () -> made.truncate("kit_parent"));
			});
		}

		assertEquals(1, count("kit_parent"));

	}

	@Test
	@DisplayName("表の名前に SQL を混ぜても、名前として扱う")
	void quotesTableNames () {

		assertThrows(SqlExecuteException.class
			, () -> TestDb.named(databaseName, db).truncate("kit_parent; DROP TABLE kit_child"));
		assertEquals(1, count("kit_child"));

	}

	@Test
	@DisplayName("本物の SQL を数え、バインドした値は出さない")
	void countsRealSql () {

		AssertionError error = assertThrows(AssertionError.class, () -> SqlCount.atMost(1, () -> {
			for (int i = 0; i < 3; i++) {
				db.select("SELECT * FROM kit_parent WHERE name = ?", "ひみつ");
			}
		}));

		assertTrue(error.getMessage().contains("3 回: SELECT * FROM kit_parent WHERE name = ?"), error.getMessage());
		assertFalse(error.getMessage().contains("ひみつ"), error.getMessage());

	}

	@Test
	@DisplayName("session.store = db でも、ログイン済みで始められる")
	void loginWithDbSession () {

		try (TestServer server = TestServer.start(new KitApp())) {
			TestClient client = server.client().loginAs(Principal.of(3, "db の人", ""));
			assertEquals("3:db の人", client.get("/me").body());
			assertTrue(SqlCount.capture(() -> client.get("/me")).stream().anyMatch(sql -> sql.contains("kit_session"))
				, "サーバーの側の SQL を数えていない");
		}

	}

	/** 生成コードと同じ形の表 */
	private static final class KitSchema extends AbstractSchema {

		private static final KitSchema INSTANCE = new KitSchema();

		@Override
		public String name () { return databaseName; }

	}

	/** kit_parent */
	private static final class Parent extends Table {

		private static final Column id = new Column(instance(), "id", long.class, false, null, true);

		private static final Column name = new Column(instance(), "name", String.class, true, null, false);

		private static final List<Column> COLUMNS = List.of(id, name);

		private Parent () { super(KitSchema.INSTANCE, "kit_parent"); }

		@Override
		protected List<Column> declareColumns () { return COLUMNS; }

		private static Parent instance () { return new Parent(); }

	}

}
