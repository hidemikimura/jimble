package io.jimble.util.conf;

import io.jimble.util.conf.ConfProblem.Kind;
import io.jimble.util.data.Data;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 設定の書き間違いを見つける（R06 / D-320）
 */
class ConfCheckTest {

	private static final ConfSchema SCHEMA = ConfSchema.of("sample", List.of(
		ConfKey.integer("server.port", "9000")
		, ConfKey.duration("server.idle_timeout", "60s")
		, ConfKey.bytes("server.max_request_size", "10MiB")
		, ConfKey.bool("server.compression", "true")
		, ConfKey.string("server.host", "")
		, ConfKey.list("server.names")
		, ConfKey.string("session.store", "none").oneOf("none", "db")
		, ConfKey.string("session.secret", "").asSecret()
		, ConfKey.duration("oidc.skew", "60s").withBareNumber()
		, ConfKey.integer("db.startup", "1")
		, ConfKey.integer("db.*.pool_size", "10").formerly("poolSize")
		, ConfKey.string("db.*.url", null).asSecret()
		, ConfKey.string("db.*.subs.*.url", null).asSecret()
	));

	private Config before;

	@BeforeEach
	void remember () {
		before = Conf.conf().config();
	}

	@AfterEach
	void restore () {
		Conf.replace(before);
	}

	private static List<ConfProblem> problems (String hocon) {
		return ConfCheck.inspect(new Conf(ConfigFactory.parseString(hocon).resolve()), SCHEMA).problems();
	}

	private static void assertProblem (Kind kind, String key, String hocon) {
		List<ConfProblem> found = problems(hocon);
		assertEquals(1, found.size(), found::toString);
		assertEquals(kind, found.getFirst().kind(), found::toString);
		assertEquals(key, found.getFirst().key());
	}

	@Test
	@DisplayName("綴りを間違えたキーを、近い名前つきで知らせる（server.prt = 12345 が既定の 9000 で動いていた）")
	void typo () {
		assertProblem(Kind.UNKNOWN, "server.prt", "server.prt = 12345");
		assertTrue(problems("server.prt = 12345").getFirst().message().contains("port"));
	}

	@Test
	@DisplayName("正しい設定では何も出ない")
	void clean () {
		assertEquals(List.of(), problems("""
			server { port = 1, idle_timeout = 5m, max_request_size = 1MiB, compression = off, host = x, names = [a, b] }
			session { store = db, secret = s }
			db { startup = 2, blog { pool_size = 3, url = u, subs { s1 { url = v } } } }
			"""));
	}

	@ParameterizedTest
	@CsvSource({
		"TYPE, server.port, server.port = abc"
		, "TYPE, server.compression, server.compression = maybe"
		, "TYPE, server.port, server.port { a = 1 }"
		, "TYPE, server.idle_timeout, server.idle_timeout = 5 apples"
		, "TYPE, server.names, server.names = one"
		, "UNIT, server.idle_timeout, server.idle_timeout = 60"
		, "UNIT, server.max_request_size, server.max_request_size = 1024"
		, "VALUE, session.store, session.store = redsi"
		, "SUSPICIOUS, session.store, session.store = DB"
		, "DEPRECATED, oidc.skew, oidc.skew = 60"
		, "DEPRECATED, db.blog.poolSize, db.blog.poolSize = 3"
	})
	@DisplayName("型・単位・書ける値・昔の書き方")
	void values (Kind kind, String key, String hocon) {
		assertProblem(kind, key, hocon);
	}

	@Test
	@DisplayName("環境変数から来た単位なしの数（文字列になる）も見つける")
	void bareNumberFromEnvironment () {
		Config config = ConfigFactory.parseString("server.idle_timeout = ${?TIMEOUT}")
			.resolveWith(ConfigFactory.parseMap(Map.of("TIMEOUT", "300")));
		List<ConfProblem> found = ConfCheck.inspect(new Conf(config), SCHEMA).problems();
		assertEquals(Kind.UNIT, found.getFirst().kind(), found::toString);
	}

	@Test
	@DisplayName("名前を書く人が決める段は断らず、その中の間違いは見つける")
	void variableNames () {
		assertProblem(Kind.UNKNOWN, "db.my_app.pool_sise", "db.my_app.pool_sise = 3");
		assertProblem(Kind.UNKNOWN, "db.my_app.subs.s1.ulr", "db.my_app.subs.s1.ulr = x");
		// 名前の段に値が直に書いてある = db のキーの書き間違い
		assertProblem(Kind.UNKNOWN, "db.startp", "db.startp = 3");
	}

	@Test
	@DisplayName("アプリのキーは断らない。jimble の名前に近いときだけ、間違いではなく注意にする")
	void applicationKeys () {
		assertEquals(List.of(), problems("shop { tax = 10 }, payment.key = x"));
		assertProblem(Kind.SUSPICIOUS, "sever", "sever.port = 1");
		assertFalse(Kind.SUSPICIOUS.isError());
	}

	@Test
	@DisplayName("アプリのキーを宣言すると、宣言していない最上位のキーも間違いになる")
	void declaredApplicationKeys () {
		assertEquals(List.of(), problems("jimble.app_keys = [shop, server.extra], shop.tax = 10, server.extra.a = 1"));
		assertProblem(Kind.UNKNOWN, "sever", "jimble.app_keys = [shop], sever.port = 1");
	}

	@Test
	@DisplayName("定義を渡していない任意のモジュールは、確かめていないと言う（合格にしない）")
	void uncheckedModule () {
		assertProblem(Kind.UNCHECKED, "mq", "mq.pol_min = 10ms");
		assertTrue(problems("mq.pol_min = 10ms").getFirst().fix().contains("MqConfSchema"));
	}

	@Test
	@DisplayName("システムプロパティから混ざる java.* などは見ない")
	void systemProperties () {
		Config config = ConfigFactory.parseString("server.port = 1").withFallback(ConfigFactory.systemProperties()).resolve();
		assertEquals(List.of(), ConfCheck.inspect(new Conf(config), SCHEMA).problems());
	}

	@Test
	@DisplayName("環境別ファイルが include した共通の側の間違いも見つける")
	void layeredFiles () {
		Config config = ConfigFactory.parseString("server.port = 2")
			.withFallback(ConfigFactory.parseString("server.prt = 1")).resolve();
		assertEquals("server.prt", ConfCheck.inspect(new Conf(config), SCHEMA).problems().getFirst().key());
	}

	@Test
	@DisplayName("秘密も、秘密でない文字列の値も、診断に出ない")
	void secretsStayHidden () {
		String all = ConfCheck.inspect(new Conf(ConfigFactory.parseString("""
			session.secret = TOPSECRET
			db.blog.url = "jdbc:x?password=TOPSECRET"
			server { host = TOPSECRET, port = TOPSECRET, idle_timeout = TOPSECRET, prt = TOPSECRET, names = [TOPSECRET] }
			session.store = TOPSECRET
			""")), SCHEMA).toData().getJsonString();
		assertFalse(all.contains("TOPSECRET"), all);
		assertTrue(all.contains("session.secret"), all);
	}

	@Test
	@DisplayName("warn（既定）は続け、error は全部まとめて例外、off は何もしない")
	void modes () {
		Conf.replace(ConfigFactory.parseString("server { prt = 1, port = abc }"));
		assertDoesNotThrow(() -> ConfCheck.enforce(SCHEMA));

		Conf.replace(ConfigFactory.parseString("jimble.conf_check = error, server { prt = 1, port = abc }"));
		IllegalStateException ex = assertThrows(IllegalStateException.class, () -> ConfCheck.enforce(SCHEMA));
		assertTrue(ex.getMessage().contains("server.prt") && ex.getMessage().contains("server.port"), ex.getMessage());
		// 1回目で落ちたからといって、2回目を通さない
		assertThrows(IllegalStateException.class, () -> ConfCheck.enforce(SCHEMA));

		Conf.replace(ConfigFactory.parseString("jimble.conf_check = off, server.prt = 1"));
		assertDoesNotThrow(() -> ConfCheck.enforce(SCHEMA));
	}

	@ParameterizedTest
	@ValueSource(strings = {"strict", "eror"})
	@DisplayName("jimble.conf_check 自体の書き間違いは落とす")
	void unknownMode (String mode) {
		Conf.replace(ConfigFactory.parseString("jimble.conf_check = " + mode));
		assertThrows(IllegalStateException.class, () -> ConfCheck.enforce(SCHEMA));
	}

	@Test
	@DisplayName("あとから渡した定義も、設定を差し替えたあとも、確かめ直す")
	void enforceAgain () {
		Conf.replace(ConfigFactory.parseString("jimble.conf_check = error, extra.a = 1"));
		ConfCheck.enforce(SCHEMA);
		ConfSchema extra = ConfSchema.of("extra", List.of(ConfKey.integer("extra.b", "1")));
		assertThrows(IllegalStateException.class, () -> ConfCheck.enforce(extra));

		Conf.replace(ConfigFactory.parseString("jimble.conf_check = error, server.prt = 1"));
		assertThrows(IllegalStateException.class, () -> ConfCheck.enforce(SCHEMA));
	}

	@Test
	@DisplayName("同じキーを2回、違う中身で定義すると例外")
	void duplicatedDefinition () {
		ConfKey key = ConfKey.integer("a.b", "1");
		assertThrows(IllegalArgumentException.class, () -> ConfSchema.of("x", List.of(key, key)));
		ConfSchema one = ConfSchema.of("x", List.of(key));
		assertThrows(IllegalArgumentException.class, () -> one.and(ConfSchema.of("y", List.of(ConfKey.integer("a.b", "2")))));
	}

	@Test
	@DisplayName("エディタ向けの JSON Schema：名前の段・既定値・秘密・昔の名前")
	void jsonSchema () {
		Data schema = SCHEMA.toJsonSchema();
		Data db = schema.getData("properties").getData("db");
		Data dataSource = db.getData("additionalProperties").getData("properties");
		assertEquals("integer", dataSource.getData("pool_size").getString("type"));
		assertEquals(10, dataSource.getData("pool_size").getInt("default"));
		assertTrue(dataSource.getData("poolSize").getBoolean("deprecated"));
		assertTrue(dataSource.getData("url").getBoolean("x-jimble-secret"));
		assertEquals("integer", db.getData("properties").getData("startup").getString("type"));
	}

}
