package io.jimble.db.sqlcache;

import io.jimble.db.TestDdl;
import io.jimble.core.context.BatchContext;
import io.jimble.db.DB;
import io.jimble.db.Tx;
import io.jimble.db.DBUtil;
import io.jimble.db.sql.SQL;
import io.jimble.db.sql.query.dsl.Dsl;
import io.jimble.db.sqlcache.SqlCacheSchema.Customer;
import io.jimble.db.sqlcache.SqlCacheSchema.OrderItem;
import io.jimble.db.sqlcache.SqlCacheSchema.Shop;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SQL 結果キャッシュを実 DB で確かめる（要件 F-D-28）
 *
 * <p>
 * <b>開発用 DB が必要</b>（要件 D-16）。
 * </p>
 *
 * <pre>
 * ./gradlew :jimble-db:dbTest
 * </pre>
 *
 * <p>
 * 「効いているか」は<b>飛んだ SQL の本数</b>で見る（要件 F-D-17）。
 * 値が合っているだけでは、引き直しているのか当たっているのか分からない。
 * </p>
 */
@Tag("db")
class SqlCacheIntegrationTest {

	@BeforeAll
	static void createTables () {

		enableSqlCache();

		DBUtil.load(Conf.conf().config(), SqlCacheIntegrationTest.class);

		try (DB db = DBUtil.getMainDB()) {

			db.execute("DROP TABLE IF EXISTS customer");
			db.execute("DROP TABLE IF EXISTS shop");
			db.execute("DROP TABLE IF EXISTS order_item");

			TestDdl.execute(db, """
				CREATE TABLE shop (
					id   bigint unsigned auto_increment primary key,
					name varchar(100) null
				) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
				""");

			TestDdl.execute(db, """
				CREATE TABLE customer (
					id      bigint unsigned auto_increment primary key,
					shop_id bigint unsigned not null,
					code    varchar(50) null,
					name    varchar(100) null,
					constraint customer_code unique (code)
				) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
				""");

			TestDdl.execute(db, """
				CREATE TABLE order_item (
					id          bigint unsigned auto_increment primary key,
					customer_id bigint unsigned not null,
					amount      bigint unsigned not null default 0
				) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
				""");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	/**
	 * SQL 結果キャッシュを有効にする
	 *
	 * <p>
	 * <b>既定は false</b>（D-95）。使わないアプリに更新のたびの後始末を払わせないためで、
	 * テストは明示的に入れる。
	 * </p>
	 */
	private static void enableSqlCache () {

		Conf.reload();

		Conf.replace(Conf.conf().config().withValue(
			SqlCacheConf.KEY_ENABLED, com.typesafe.config.ConfigValueFactory.fromAnyRef(true)));

	}

	@AfterAll
	static void dropTables () {

		Conf.reload();


		try (DB db = DBUtil.getMainDB()) {
			db.execute("DROP TABLE IF EXISTS customer");
			db.execute("DROP TABLE IF EXISTS shop");
			db.execute("DROP TABLE IF EXISTS order_item");
		} catch (Exception ignore) {
		}

	}

	@BeforeEach
	void reset () {

		enableSqlCache();
		SqlCache.replace(new MemorySqlCacheStore());

		try (DB db = DBUtil.getMainDB()) {

			db.execute("DELETE FROM order_item");
			db.execute("DELETE FROM customer");
			db.execute("DELETE FROM shop");

			db.execute("INSERT INTO shop (id, name) VALUES (1, '店1'), (2, '店2')");
			db.execute("INSERT INTO customer (id, shop_id, code, name) VALUES (1, 1, 'C1', '顧客1'), (2, 2, 'C2', '顧客2')");

			// id を明示して入れたので、採番の続きを合わせる（PostgreSQL は追いつかない）
			TestDdl.syncSequence(db, "shop", "id");
			TestDdl.syncSequence(db, "customer", "id");
			TestDdl.syncSequence(db, "order_item", "id");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	// region 小物

	/**
	 * ご提示の SELECT
	 *
	 * <pre>
	 * SELECT * FROM customer INNER JOIN shop ON (customer.shop_id = shop.id) WHERE customer.id = 1
	 * </pre>
	 *
	 * @param db	DB
	 * @return	結果
	 */
	private static Data selectCustomer1 (DB db) {

		return db.selectCached(
			SQL.select()
				.from(Customer.instance())
				.inner(Shop.instance()).on(Customer.shop_id.eq(Shop.id))
				.where(Customer.id.eq(1))).orElse(null);

	}

	/**
	 * 飛んだ SQL の本数を数える
	 *
	 * @param name	名前
	 * @param body	処理
	 * @return	本数
	 */
	private long countSql (String name, Runnable body) {

		try (BatchContext context = new BatchContext(name)) {
			context.run(body);
			return context.sqlExecuteCount();
		}

	}

	// endregion

	@Test
	@DisplayName("2回目はキャッシュに当たって SQL が飛ばない")
	void hitsCache () {

		try (DB db = DBUtil.getMainDB()) {

			long first = countSql("1回目", () -> assertNotNull(selectCustomer1(db)));
			long second = countSql("2回目", () -> assertNotNull(selectCustomer1(db)));

			assertEquals(1, first, "1回目で引いていない");
			assertEquals(0, second, "2回目で引き直している: " + second);

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("同じ id を更新したらキャッシュが消える")
	void updateSameCustomerClears () {

		try (DB db = DBUtil.getMainDB()) {

			assertEquals("顧客1", selectCustomer1(db).getData("customer").getString("name"));

			db.update(SQL.update(Customer.instance())
				.set(Customer.name, "name1")
				.where(Customer.id.eq(1)));

			long sql = countSql("引き直し", () ->
				assertEquals("name1", selectCustomer1(db).getData("customer").getString("name")));

			assertEquals(1, sql, "キャッシュが消えていない");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("違う id を更新してもキャッシュは消えない")
	void updateOtherCustomerKeeps () {

		try (DB db = DBUtil.getMainDB()) {

			selectCustomer1(db);

			db.update(SQL.update(Customer.instance())
				.set(Customer.name, "name2")
				.where(Customer.id.eq(2)));

			long sql = countSql("当たるはず", () -> assertNotNull(selectCustomer1(db)));

			assertEquals(0, sql, "関係ない行の更新でキャッシュが消えている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("結合先（shop）の同じ id を更新したらキャッシュが消える")
	void updateSameShopClears () {

		try (DB db = DBUtil.getMainDB()) {

			assertEquals("店1", selectCustomer1(db).getData("shop").getString("name"));

			db.update(SQL.update(Shop.instance())
				.set(Shop.name, "shop1")
				.where(Shop.id.eq(1)));

			long sql = countSql("引き直し", () ->
				assertEquals("shop1", selectCustomer1(db).getData("shop").getString("name")));

			assertEquals(1, sql, "結合先の更新でキャッシュが消えていない");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("結合先（shop）の違う id を更新してもキャッシュは消えない")
	void updateOtherShopKeeps () {

		try (DB db = DBUtil.getMainDB()) {

			selectCustomer1(db);

			db.update(SQL.update(Shop.instance())
				.set(Shop.name, "shop2")
				.where(Shop.id.eq(2)));

			long sql = countSql("当たるはず", () -> assertNotNull(selectCustomer1(db)));

			assertEquals(0, sql, "関係ない結合先の更新でキャッシュが消えている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("一意列で絞った更新も、同じ行なら消える")
	void updateByUniqueClears () {

		try (DB db = DBUtil.getMainDB()) {

			selectCustomer1(db);

			db.update(SQL.update(Customer.instance())
				.set(Customer.name, "コードで更新")
				.where(Customer.code.eq("C1")));

			long sql = countSql("引き直し", () ->
				assertEquals("コードで更新", selectCustomer1(db).getData("customer").getString("name")));

			assertEquals(1, sql, "一意列で絞った更新でキャッシュが消えていない");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("キーでない列で絞った更新は、そのテーブルに触るものを全部消す")
	void updateByNonKeyClearsTable () {

		try (DB db = DBUtil.getMainDB()) {

			selectCustomer1(db);

			db.update(SQL.update(Customer.instance())
				.set(Customer.name, "まとめて")
				.where(Customer.shop_id.eq(1)));

			long sql = countSql("引き直し", () -> assertNotNull(selectCustomer1(db)));

			assertEquals(1, sql, "絞れない更新でキャッシュが残っている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("INSERT は一覧のキャッシュを消す")
	void insertClearsList () {

		try (DB db = DBUtil.getMainDB()) {

			List<Data> before = db.selectListCached(
				SQL.select().from(Customer.instance()).where(Customer.shop_id.eq(1)));

			assertEquals(1, before.size());

			db.insert(SQL.insert(Customer.instance())
				.value(Customer.shop_id, 1)
				.value(Customer.code, "C3")
				.value(Customer.name, "顧客3"));

			List<Data> after = db.selectListCached(
				SQL.select().from(Customer.instance()).where(Customer.shop_id.eq(1)));

			assertEquals(2, after.size(), "INSERT のあとも古い一覧が返っている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("1対Nの結合は、子を足したら消える")
	void insertChildClearsJoin () {

		try (DB db = DBUtil.getMainDB()) {

			List<Data> before = db.selectListCached(
				SQL.select()
					.from(Customer.instance())
					.left(OrderItem.instance()).on(OrderItem.customer_id.eq(Customer.id))
					.where(Customer.id.eq(1)));

			assertEquals(1, before.size());

			db.insert(SQL.insert(OrderItem.instance())
				.value(OrderItem.customer_id, 1)
				.value(OrderItem.amount, 100));

			List<Data> after = db.selectListCached(
				SQL.select()
					.from(Customer.instance())
					.left(OrderItem.instance()).on(OrderItem.customer_id.eq(Customer.id))
					.where(Customer.id.eq(1)));

			assertEquals(1, after.size());
			assertEquals(100L, after.getFirst().getData("order_item").getLong("amount")
				, "子を足したのに古い結果が返っている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("生 SQL の更新は全部消す（どこに当たるか読めないため）")
	void rawSqlClearsAll () {

		try (DB db = DBUtil.getMainDB()) {

			selectCustomer1(db);

			db.update("UPDATE customer SET name = ? WHERE id = ?", "生SQL", 1);

			long sql = countSql("引き直し", () ->
				assertEquals("生SQL", selectCustomer1(db).getData("customer").getString("name")));

			assertEquals(1, sql, "生 SQL の更新でキャッシュが残っている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("D-273 キャッシュと関係ないテーブル（jimble 自身の表）への生 SQL では消えない")
	void rawSqlOnUncachedTableKeepsCache () {

		try (DB db = DBUtil.getMainDB()) {

			db.execute("DROP TABLE IF EXISTS sqlcache_internal");
			db.execute("CREATE TABLE sqlcache_internal (id bigint primary key, n bigint not null)");
			SqlCache.excludeTable("sqlcache_internal");

			selectCustomer1(db);

			// jimble のセッション・MQ・レート制限などが、リクエストのたびにこの形で書く
			db.insert("INSERT INTO sqlcache_internal (id, n) VALUES (?, ?)", 1, 1);
			db.update("UPDATE sqlcache_internal SET n = ? WHERE id = ?", 2, 1);
			db.executeBatch("UPDATE sqlcache_internal SET n = ? WHERE id = ?", List.of(List.of(3, 1)));
			db.transaction(tx -> db.execute("DELETE FROM sqlcache_internal"));

			long sql = countSql("当たるはず", () -> assertNotNull(selectCustomer1(db)));

			assertEquals(0, sql, "jimble 自身の表への生 SQL で、キャッシュが全部消えている");

			// アプリの表への生 SQL は、これまでどおり全部消す
			db.update("UPDATE customer SET name = ? WHERE id = ?", "生SQL", 1);
			assertEquals("生SQL", selectCustomer1(db).getData("customer").getString("name"));

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		} finally {
			try (DB db = DBUtil.getMainDB()) {
				db.execute("DROP TABLE IF EXISTS sqlcache_internal");
			}
		}

	}

	@Test
	@DisplayName("D-273 キャッシュを消すのは、コネクションを返してから（置き場が db でも2本目を待たない）")
	void invalidatesAfterReleasingConnection () {

		List<Integer> activeAtInvalidate = new ArrayList<>();

		MemorySqlCacheStore memory = new MemorySqlCacheStore();

		SqlCache.replace(new SqlCacheStore() {
			@Override
			public String get (String key) {
				return memory.get(key);
			}
			@Override
			public void put (String key, java.util.Set<String> tags, String value, java.time.Duration ttl) {
				memory.put(key, tags, value, ttl);
			}
			@Override
			public void invalidate (java.util.Set<String> tags) {
				activeAtInvalidate.add(activeConnections());
				memory.invalidate(tags);
			}
			@Override
			public void clear () {
				activeAtInvalidate.add(activeConnections());
				memory.clear();
			}
		});

		try (DB db = DBUtil.getMainDB()) {

			int before = activeConnections();

			selectCustomer1(db);
			db.update(SQL.update(Customer.instance()).set(Customer.name, "外").where(Customer.id.eq(1)));
			db.update("UPDATE customer SET name = ? WHERE id = ?", "生SQL", 1);
			db.transaction(tx ->
				db.update(SQL.update(Customer.instance()).set(Customer.name, "中").where(Customer.id.eq(1))));

			assertEquals(3, activeAtInvalidate.size(), "消していない: " + activeAtInvalidate);
			assertEquals(List.of(before, before, before), activeAtInvalidate, "コネクションを持ったまま消している");

			assertEquals("中", selectCustomer1(db).getData("customer").getString("name"));

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		} finally {
			SqlCache.replace(new MemorySqlCacheStore());
		}

	}

	/**
	 * プールで使っているコネクションの数
	 */
	private static int activeConnections () {

		if (DBUtil.getMainDataSource().dataSource() instanceof com.zaxxer.hikari.HikariDataSource hikari) {
			return hikari.getHikariPoolMXBean().getActiveConnections();
		}

		throw new AssertionError("Hikari ではないので本数が見られません");

	}

	@Test
	@DisplayName("ロールバックしたらキャッシュは消えない")
	void rollbackKeepsCache () {

		try (DB db = DBUtil.getMainDB()) {

			selectCustomer1(db);

			try (Tx tx = db.begin()) {
				db.update(SQL.update(Customer.instance()).set(Customer.name, "消える").where(Customer.id.eq(1)));
				tx.rollback();
			}

			long sql = countSql("当たるはず", () ->
				assertEquals("顧客1", selectCustomer1(db).getData("customer").getString("name")));

			assertEquals(0, sql, "ロールバックしたのにキャッシュが消えている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("コミットしたらまとめて消える")
	void commitClearsCache () {

		try (DB db = DBUtil.getMainDB()) {

			selectCustomer1(db);

			db.transaction(tx ->
				db.update(SQL.update(Customer.instance()).set(Customer.name, "確定").where(Customer.id.eq(1))));

			long sql = countSql("引き直し", () ->
				assertEquals("確定", selectCustomer1(db).getData("customer").getString("name")));

			assertEquals(1, sql, "コミットしたのにキャッシュが残っている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("トランザクションの中では未確定の値をキャッシュに入れない")
	void doesNotCacheInsideTransaction () {

		try (DB db = DBUtil.getMainDB()) {

			try (Tx tx = db.begin()) {

				db.update(SQL.update(Customer.instance()).set(Customer.name, "未確定").where(Customer.id.eq(1)));

				// トランザクションの中なので素通しで引く（自分の変更が見える）
				assertEquals("未確定", selectCustomer1(db).getData("customer").getString("name"));

				tx.rollback();

			}

			// 未確定の値が残っていたら、ここで「未確定」が返る
			assertEquals("顧客1", selectCustomer1(db).getData("customer").getString("name")
				, "未コミットの値がキャッシュに入っている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("キャッシュから戻しても値の型がそのまま")
	void typesSurviveTheCache () {

		try (DB db = DBUtil.getMainDB()) {

			Data first = selectCustomer1(db);
			Data second = selectCustomer1(db);

			assertEquals(1L, second.getData("customer").getLong("id"));
			assertEquals("顧客1", second.getData("customer").getString("name"));
			assertEquals("店1", second.getData("shop").getString("name"));

			/*
			 * <b>型そのものが変わらないことが要点。</b>
			 * JSON にして戻すと Long が Integer に、BigDecimal が Float に、
			 * byte[] が数値の配列に、"true" という文字列が Boolean になる。
			 * <b>キャッシュに当たったときだけ結果が変わる</b>という、
			 * いちばん気づけない形になる。
			 */
			for (String table : new String[]{"customer", "shop"}) {
				for (String column : first.getData(table).keySet()) {

					Object before = first.getData(table).get(column);
					Object after = second.getData(table).get(column);

					if (before == null) {
						assertNull(after, table + "." + column);
						continue;
					}

					assertEquals(before.getClass(), after.getClass()
						, "%s.%s の型が変わった".formatted(table, column));
					assertEquals(before, after, table + "." + column);

				}
			}

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("ON DUPLICATE KEY UPDATE で書き換えた行のキャッシュも消える")
	void upsertClearsRowCache () {

		try (DB db = DBUtil.getMainDB()) {

			selectCustomer1(db);

			db.insert(SQL.insert(Customer.instance())
				.value(Customer.id, 1)
				.value(Customer.shop_id, 1)
				.value(Customer.code, "C1")
				.value(Customer.name, "upsert")
				.onDuplicateKeyUpdate(Customer.name, "upsert"));

			assertEquals("upsert", selectCustomer1(db).getData("customer").getString("name")
				, "upsert で書き換えたのに古い行が返っている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	// region 切っているとき（要件 F-D-28 / D-95）

	@Test
	@DisplayName("切っていると selectCached は素通しで引く")
	void disabledBypassesCache () {

		try (DB db = DBUtil.getMainDB()) {

			Conf.reload();   // sql_cache.enabled を書いていない状態に戻す

			long first = countSql("1回目", () -> assertNotNull(selectCustomer1(db)));
			long second = countSql("2回目", () -> assertNotNull(selectCustomer1(db)));

			assertEquals(1, first);
			assertEquals(1, second, "切っているのにキャッシュに当たっている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("切っていると更新はキャッシュに触らない")
	void disabledDoesNotInvalidate () {

		MemorySqlCacheStore store = new MemorySqlCacheStore();
		SqlCache.replace(store);

		try (DB db = DBUtil.getMainDB()) {

			// 有効なうちに1件入れておく
			selectCustomer1(db);
			assertEquals(1, store.size());

			Conf.reload();   // ここから切る

			db.update(SQL.update(Customer.instance())
				.set(Customer.name, "切ってから更新")
				.where(Customer.id.eq(1)));

			db.insert(SQL.insert(Customer.instance())
				.value(Customer.shop_id, 1).value(Customer.code, "C9").value(Customer.name, "顧客9"));

			db.delete(SQL.delete(Customer.instance()).where(Customer.id.eq(2)));

			/*
			 * <b>1件も消えていないことが要点。</b>
			 * 消えていたら、切っているのに削除処理が走っている。
			 */
			assertEquals(1, store.size(), "切っているのにキャッシュを消しにいっている");

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}

	}

	@Test
	@DisplayName("切ったまま selectCached を呼んだら初回だけ警告する")
	void disabledWarnsOnce () {

		List<String> warns = new ArrayList<>();

		Log.sink((loggerName, level, message, data, throwable) -> {
			if (level == org.slf4j.event.Level.WARN) {
				warns.add(message);
			}
		});

		try (DB db = DBUtil.getMainDB()) {

			Conf.reload();
			SqlCache.resetWarning();

			selectCustomer1(db);
			selectCustomer1(db);
			selectCustomer1(db);

			long count = warns.stream().filter(text -> text.contains("sql_cache.enabled")).count();

			assertEquals(1, count, "警告が " + count + " 回出ている: " + warns);

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		} finally {
			Log.resetSink();
		}

	}

	// endregion

	@Test
	@DisplayName("置き場を DB にしても回り込まない（無限再帰しない）")
	void dbStoreDoesNotRecurse () {

		SqlCache.replace(new DbSqlCacheStore());

		try (DB db = DBUtil.getMainDB()) {

			/*
			 * 置き場が db_cache を書き換えるたびにキャッシュを消しにいくと、
			 * <b>消す処理がまた書き込みを起こして際限なく回る。</b>
			 */
			assertNotNull(selectCustomer1(db));

			long sql = countSql("2回目", () -> assertNotNull(selectCustomer1(db)));

			// 置き場が DB なので取り出しの1本は飛ぶ。引き直していないことが要点
			assertTrue(sql <= 1, "DB の置き場で引き直している: " + sql);

			db.update(SQL.update(Customer.instance())
				.set(Customer.name, "db置き場")
				.where(Customer.id.eq(1)));

			assertEquals("db置き場", selectCustomer1(db).getData("customer").getString("name"));

		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		} finally {
			SqlCache.replace(new MemorySqlCacheStore());
		}

	}

	// region 副問い合わせの中の表（3.3.0）

	/**
	 * 引いて覚えさせ、副問い合わせの中の表だけを書き換えて、もう一度引いたときに SQL が飛ぶか
	 */
	private void assertRefreshed (String name, java.util.function.Supplier<io.jimble.db.sql.SelectBuilder> select, int before, int after) {

		try (DB db = DBUtil.getMainDB()) {

			db.update(SQL.update(Shop.instance()).set(Shop.name, "店1").where(Shop.id.eq(1L)));

			assertEquals(before, db.selectListCached(select.get()).size(), name + ": 1回目");
			assertEquals(0, countSql(name, () -> assertEquals(before, db.selectListCached(select.get()).size())), name + ": 覚えていない");

			// 店1 だけを書き換える（customer には触らない）
			db.update(SQL.update(Shop.instance()).set(Shop.name, "閉店").where(Shop.id.eq(1L)));

			assertEquals(after, db.selectListCached(select.get()).size(), name + ": 副問い合わせの表を書き換えたのに、古い結果が返った");

		}

	}

	private static io.jimble.db.sql.SelectBuilder shopNamed (String name) {

		return SQL.select(Shop.id).from(Shop.instance()).where(Shop.id.eq(Customer.shop_id), Shop.name.eq(name));

	}

	@Test
	@DisplayName("IN / NOT IN（副問い合わせ）：中の表だけを書き換えても消える（3.2.0 までは古い結果が残った）")
	void subqueryInIsInvalidated () {

		assertRefreshed("in", () -> SQL.select().from(Customer.instance())
			.where(Customer.shop_id.in(SQL.select(Shop.id).from(Shop.instance()).where(Shop.name.eq("店1")))), 1, 0);

		assertRefreshed("not_in", () -> SQL.select().from(Customer.instance())
			.where(Customer.shop_id.not_in(SQL.select(Shop.id).from(Shop.instance()).where(Shop.name.eq("閉店")))), 2, 1);

	}

	@Test
	@DisplayName("EXISTS / NOT EXISTS・入れ子・SELECT 句の IF・template：中の表だけを書き換えても消える")
	void subqueryExistsIsInvalidated () {

		assertRefreshed("exists", () -> SQL.select().from(Customer.instance())
			.where(Dsl.exists(shopNamed("店1"))), 1, 0);

		assertRefreshed("notExists", () -> SQL.select().from(Customer.instance())
			.where(Dsl.notExists(shopNamed("閉店"))), 2, 1);

		// 主キーで 1 行に絞ってあっても消える
		assertRefreshed("pk", () -> SQL.select().from(Customer.instance())
			.where(Customer.id.eq(1L).and(Dsl.exists(shopNamed("店1")))), 1, 0);

		// order_item の中の、さらに中の shop
		try (DB db = DBUtil.getMainDB()) {
			db.insert(SQL.insert(OrderItem.instance()).value(OrderItem.customer_id, 1L).value(OrderItem.amount, 1L));
		}
		assertRefreshed("入れ子", () -> SQL.select().from(Customer.instance())
			.where(Dsl.exists(SQL.select(OrderItem.id).from(OrderItem.instance())
				.where(OrderItem.customer_id.eq(Customer.id), Dsl.exists(shopNamed("店1"))))), 1, 0);

		assertRefreshed("having", () -> SQL.select(Customer.shop_id).from(Customer.instance())
			.groupBy(Customer.shop_id).having(Customer.shop_id.in(SQL.select(Shop.id).from(Shop.instance()).where(Shop.name.eq("店1")))), 1, 0);

	}

	@Test
	@DisplayName("SELECT 句の IF の中の EXISTS と、template の副問い合わせも、中の表の書き換えで消える")
	void subqueryInSelectAndTemplate () {

		io.jimble.db.sql.SelectTemplate template = SQL.template(SQL.select().from(Customer.instance())
			.where(Customer.id.eq(Dsl.param("id")), Dsl.exists(shopNamed("店1"))));

		java.util.function.Supplier<io.jimble.db.sql.SelectBuilder> flag = () -> SQL.select(
				Customer.id, Dsl.ifThenElse(Dsl.exists(shopNamed("店1")), Dsl.value("y"), Dsl.value("n")).as("open"))
			.from(Customer.instance()).where(Customer.id.eq(1L));

		try (DB db = DBUtil.getMainDB()) {

			assertTrue(db.selectCached(template.bind("id", 1L)).isPresent());
			assertEquals("y", db.selectCached(flag.get()).orElseThrow().getString("open"));

			db.update(SQL.update(Shop.instance()).set(Shop.name, "閉店").where(Shop.id.eq(1L)));

			assertTrue(db.selectCached(template.bind("id", 1L)).isEmpty(), "template の古い結果が残った");
			assertEquals("n", db.selectCached(flag.get()).orElseThrow().getString("open"));

		}

	}

	// endregion

}
