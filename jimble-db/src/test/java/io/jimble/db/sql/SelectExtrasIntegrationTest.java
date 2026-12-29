package io.jimble.db.sql;

import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.SqlExecuteException;
import io.jimble.db.TestDdl;
import io.jimble.db.Tx;
import io.jimble.db.dialect.DialectException;
import io.jimble.db.dialect.PostgreSqlDialect;
import io.jimble.db.sql.query.dsl.Dsl;
import io.jimble.db.sql.query.dsl.FreeSQL;
import io.jimble.db.sql.query.select.SelectQuery;
import io.jimble.db.sqlcache.MemorySqlCacheStore;
import io.jimble.db.sqlcache.SqlCache;
import io.jimble.db.sqlcache.SqlCacheConf;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.paging.Paging;

import com.typesafe.config.ConfigValueFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * オプティマイザヒント・FROM の副問い合わせ・上限つきの件数・共有ロックを実際の DB で流す（3.3.0。MySQL / PostgreSQL）
 */
@Tag("db")
class SelectExtrasIntegrationTest {

	private static final int SITES = 200;

	@BeforeAll
	static void setUp () {

		Conf.reload();
		Conf.replace(Conf.conf().config().withValue(SqlCacheConf.KEY_ENABLED, ConfigValueFactory.fromAnyRef(true)));
		DBUtil.load(Conf.conf().config(), SelectExtrasIntegrationTest.class);
		SqlCache.replace(new MemorySqlCacheStore());

		DB db = DBUtil.getMainDB();

		dropTables(db);
		TestDdl.execute(db, """
			CREATE TABLE site (
				id         bigint unsigned auto_increment primary key,
				group_id   bigint unsigned not null,
				name       varchar(50)     null,
				feed_count bigint          not null,
				deleted_at datetime        null
			) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin
			""");
		TestDdl.execute(db, """
			CREATE TABLE feed (
				id      bigint unsigned auto_increment primary key,
				site_id bigint unsigned not null,
				title   varchar(50)     null
			) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin
			""");

		StringBuilder values = new StringBuilder();
		for (int i = 1; i <= SITES; i++) {
			values.append(i == 1 ? "" : ", ").append("(%d, %d, 's%d', %d)".formatted(i, i % 10, i, i));
		}
		db.execute("INSERT INTO site (id, group_id, name, feed_count) VALUES " + values);
		// site 1 に 3 件、site 2 に 2 件、site 3 に 1 件
		db.execute("INSERT INTO feed (id, site_id, title) VALUES (1,1,'a'), (2,1,'a'), (3,1,'b'), (4,2,'a'), (5,2,'a'), (6,3,'a')");

	}

	@AfterAll
	static void tearDown () {

		Conf.reload();
		dropTables(DBUtil.getMainDB());
		DBUtil.stop();

	}

	private static void dropTables (DB db) {

		db.execute("DROP TABLE IF EXISTS feed");
		db.execute("DROP TABLE IF EXISTS site");

	}

	private static boolean postgres () {

		return DBUtil.getMainDB().dialect() instanceof PostgreSqlDialect;

	}

	/* MariaDB か（方言は MySQL と同じ） */
	private static boolean mariaDb () {

		return !postgres() && DBUtil.getMainDB().select("SELECT VERSION() AS v").orElseThrow().getString("v").contains("MariaDB");

	}

	private static SelectBuilder sites () {

		return SQL.select(TestSchema.Site.id).from(TestSchema.Site.instance());

	}

	// region オプティマイザヒント

	@Test
	@DisplayName("B MySQL：MAX_EXECUTION_TIME が一覧でも件数でも効き、索引のヒントも内側で効く。PostgreSQL：DialectException")
	void optimizerHint () {

		DB db = DBUtil.getMainDB();

		// 200 の 4 乗の行を数えるので、上限が無ければ終わらない
		SelectBuilder heavy = SQL.select(Dsl.count().as("n"))
			.from(SQL.sub(sites(), "a"))
			.inner(SQL.sub(sites(), "b")).on(Dsl.value(1).eq(1))
			.inner(SQL.sub(sites(), "c")).on(Dsl.value(1).eq(1))
			.inner(SQL.sub(sites(), "d")).on(Dsl.value(1).eq(1))
			.where(Dsl.rand().ge(0))
			.optimizerHint("MAX_EXECUTION_TIME(50)");

		if (postgres()) {
			assertThrows(DialectException.class, () -> db.selectList(heavy));
			assertThrows(DialectException.class, () -> db.countUpTo(heavy, 10));
			return;
		}

		if (mariaDb()) {
			// ヒントはコメントとして読み飛ばされる。文が壊れないことだけを見る
			SelectBuilder light = sites().where(TestSchema.Site.id.le(3L)).optimizerHint("MAX_EXECUTION_TIME(1000)");
			assertEquals(3, db.selectList(light).size());
			assertEquals(3L, db.countUpTo(light, 10));
			return;
		}

		assertThrows(SqlExecuteException.class, () -> db.selectList(heavy));
		assertThrows(SqlExecuteException.class, () -> db.countUpTo(heavy, Long.MAX_VALUE));

		SelectBuilder noIndex = sites().where(TestSchema.Site.id.eq(1L)).optimizerHint("NO_INDEX(site PRIMARY)");
		assertEquals("ALL", db.select("EXPLAIN " + noIndex.sql(db.dialect()), noIndex.params()).orElseThrow().getString("type"));
		assertEquals("ALL", db.select("EXPLAIN " + noIndex.rowCountSql(db.dialect()), noIndex.rowCountParams()).orElseThrow().getString("type"));

	}

	// endregion

	// region FROM の副問い合わせ

	@Test
	@DisplayName("C FROM と結合に置けて、結果は別名でネストする。パラメータは書いた順に入る")
	void subQuery () {

		DB db = DBUtil.getMainDB();

		SubQuery hits = SQL.sub(SQL.select(TestSchema.Feed.site_id, Dsl.count().as("n"))
			.from(TestSchema.Feed.instance())
			.where(TestSchema.Feed.title.eq("a"))
			.groupBy(TestSchema.Feed.site_id), "hits");

		List<Data> joined = db.selectList(SQL.select(TestSchema.Site.name, hits.column("n"))
			.from(TestSchema.Site.instance())
			.inner(hits).on(hits.column("site_id").eq(TestSchema.Site.id).and(hits.column("n").ge(2L)))
			.where(TestSchema.Site.id.le(2L))
			.orderBy(TestSchema.Site.id.desc()));

		assertEquals(List.of("s2", "s1"), joined.stream().map(row -> row.getString(TestSchema.Site.name)).toList());
		assertEquals(List.of(2L, 2L), joined.stream().map(row -> row.getData("hits").getLong("n")).toList());

		// 絞ったあとの件数・合計（中の LIMIT の値が、外の WHERE より先）
		Data total = db.select(SQL.select(Dsl.count().as("rows_n"), Dsl.max(hits.column("n")).as("max_n"))
			.from(SQL.sub(SQL.select(TestSchema.Feed.site_id, Dsl.count().as("n")).from(TestSchema.Feed.instance())
				.groupBy(TestSchema.Feed.site_id).orderBy(TestSchema.Feed.site_id.asc()).limit(2), "hits"))
			.where(hits.column("n").gt(2L))).orElseThrow();
		assertEquals(1L, total.getLong("rows_n"));
		assertEquals(3L, total.getLong("max_n"));

		// 全列の副問い合わせ
		SubQuery all = SQL.sub(SQL.select().from(TestSchema.Site.instance()).where(TestSchema.Site.id.eq(7L)), "s");
		assertEquals("s7", db.select(SQL.select(all.column("name")).from(all)).orElseThrow().getData("s").getString("name"));

		assertThrows(SqlBuildException.class, () -> db.selectListPerformance(SQL.select(all.column("id")).from(all)));

	}

	@Test
	@DisplayName("C 結果キャッシュは、FROM の副問い合わせの中の表の更新で消える")
	void subQueryCache () {

		DB db = DBUtil.getMainDB();
		SubQuery f = SQL.sub(SQL.select(TestSchema.Feed.id).from(TestSchema.Feed.instance()).where(TestSchema.Feed.site_id.eq(9L)), "f");
		SelectBuilder count = SQL.select(Dsl.count().as("n")).from(f);

		assertEquals(0L, db.selectCached(count).orElseThrow().getLong("n"));
		assertTrue(SqlCache.get(SqlCache.key("jimble_test", count.sql(db.dialect()), count.params())) != null, "キャッシュに入っていない");

		db.insert(SQL.insert(TestSchema.Feed.instance()).value(TestSchema.Feed.id, 100L).value(TestSchema.Feed.site_id, 9L).value(TestSchema.Feed.title, "z"));
		try {
			assertEquals(1L, db.selectCached(count).orElseThrow().getLong("n"), "古い結果が返った");
		} finally {
			db.delete(SQL.delete(TestSchema.Feed.instance()).where(TestSchema.Feed.id.eq(100L)));
		}

	}

	@Test
	@DisplayName("C 副問い合わせの SELECT 句に値を含むと、値ごとの型で返る（前の値の型で読んで null の行にしない）")
	void subQueryValueTypes () {

		DB db = DBUtil.getMainDB();

		for (Object value : new Object[] { 5L, "abc", 7L }) {

			SubQuery inner = SQL.sub(SQL.select(TestSchema.Site.id, Dsl.value(value).as("v")).from(TestSchema.Site.instance())
				.where(TestSchema.Site.id.eq(1L)), "a");
			SubQuery outer = SQL.sub(SQL.select(inner.column("v")).from(inner), "b");

			assertEquals(String.valueOf(value), db.selectList(SQL.select(inner.column("v")).from(inner))
				.getFirst().getData("a").getString("v"));
			assertEquals(String.valueOf(value), db.selectList(SQL.select(outer.column("v")).from(outer))
				.getFirst().getData("b").getString("v"));

		}

	}

	@Test
	@DisplayName("C 中の表が分からない副問い合わせ（FreeSQL の FROM）を含むなら、結合していても結果キャッシュに入れない")
	void unknownSubQueryIsNotCached () {

		DB db = DBUtil.getMainDB();
		String from = postgres() ? "\"site_id\" FROM \"feed\"" : "`site_id` FROM `feed`";
		SubQuery unknown = SQL.sub(SQL.select(new SelectQuery().dsl(new FreeSQL(from))), "u");
		SubQuery nested = SQL.sub(SQL.select(unknown.column("site_id")).from(unknown), "w");

		for (SubQuery sub : List.of(unknown, nested)) {

			SelectBuilder joined = SQL.select(TestSchema.Site.id, sub.column("site_id")).from(TestSchema.Site.instance())
				.inner(sub).on(sub.column("site_id").eq(TestSchema.Site.id));

			assertEquals(6, db.selectListCached(joined).size());
			assertNull(SqlCache.get(SqlCache.key("jimble_test", joined.sql(db.dialect()), joined.params())), "キャッシュに入った");

		}

	}

	// endregion

	// region 上限つきの件数

	@Test
	@DisplayName("C countUpTo：上限までを返す。結合・group by・having を使い、limit / offset / paging は見ない")
	void countUpTo () {

		DB db = DBUtil.getMainDB();

		assertEquals(11L, db.countUpTo(sites(), 11));
		assertEquals(SITES, db.countUpTo(sites(), SITES + 1));
		assertEquals(SITES, db.countUpTo(sites(), SITES));
		assertEquals(20L, db.countUpTo(sites().where(TestSchema.Site.group_id.eq(3L)), 1001));
		assertEquals(0L, db.countUpTo(sites().where(TestSchema.Site.id.eq(-1L)), 1001));

		Paging paging = new Paging();
		paging.load(3, 5);

		SelectBuilder paged = sites().orderBy(TestSchema.Site.id.asc()).paging(paging).forShare();
		String before = paged.sql(db.dialect());
		assertEquals(100L, db.countUpTo(paged, 100));
		assertEquals(before, paged.sql(db.dialect()));
		assertEquals(5, db.selectList(paged).size());

		// 「a が 2 件以上ある site」は 2 つ
		SelectBuilder grouped = sites()
			.inner(TestSchema.Feed.instance()).on(TestSchema.Feed.site_id.eq(TestSchema.Site.id).and(TestSchema.Feed.title.eq("a")))
			.where(TestSchema.Site.id.le(100L))
			.groupBy(TestSchema.Site.id)
			.having(Dsl.count().ge(2L));
		assertEquals(2L, db.countUpTo(grouped, 10));
		assertEquals(1L, db.countUpTo(grouped, 1));

		assertThrows(SqlBuildException.class, () -> db.countUpTo(sites(), 0));

	}

	@Test
	@DisplayName("C countUpTo は、上限の行で読むのを止める（EXPLAIN ANALYZE の実際の行数）")
	void countUpToStops () {

		DB db = DBUtil.getMainDB();
		SelectBuilder builder = sites().where(TestSchema.Site.feed_count.ge(0L));

		if (mariaDb()) {
			// MariaDB は ANALYZE 文。表ごとの実際の行数が r_rows に出る
			Data site = db.selectList("ANALYZE " + builder.countUpToSql(db.dialect()), builder.countUpToParams(11)).stream()
				.filter(row -> "site".equals(row.getString("table"))).findFirst().orElseThrow();
			assertEquals(11.0, Double.parseDouble(site.getString("r_rows")), site.toString());
			return;
		}

		List<Data> plan = db.selectList("EXPLAIN ANALYZE " + builder.countUpToSql(db.dialect()), builder.countUpToParams(11));
		String text = String.join("\n", plan.stream().map(row -> String.valueOf(row.values().iterator().next())).toList());

		// いちばん下の、表を読むところ
		String scan = text.lines().filter(line -> line.contains("scan on site") || line.contains("Scan on site") || line.contains("on site using")).findFirst().orElseThrow(() -> new AssertionError(text));
		Matcher rows = Pattern.compile("actual time=\\S+ rows=([\\d.]+)").matcher(scan);
		assertTrue(rows.find(), text);
		assertEquals(11.0, Double.parseDouble(rows.group(1)), text);

	}

	// endregion

	// region 共有ロック

	private static SelectBuilder site (long id) {

		return sites().where(TestSchema.Site.id.eq(id));

	}

	@Test
	@DisplayName("D 2 つの Tx が同じ行を forShare で同時に読める。別の Tx の UPDATE は両方が終わるまで待つ")
	void shareAndUpdate () throws Exception {

		try (DB a = DBUtil.getMainDB(); DB b = DBUtil.getMainDB(); DB c = DBUtil.getMainDB()) {

			Tx ta = a.begin();
			Tx tb = b.begin();
			CompletableFuture<Integer> update = null;

			try {

				assertTrue(a.select(site(1).forShare()).isPresent());
				assertTrue(b.select(site(1).forShareNoWait()).isPresent(), "共有ロックどうしが待ち合った");

				update = CompletableFuture.supplyAsync(() -> c.update(SQL.update(TestSchema.Site.instance())
					.set(TestSchema.Site.name, "s1").set(TestSchema.Site.feed_count, 1000L).where(TestSchema.Site.id.eq(1L))));

				CompletableFuture<Integer> waiting = update;
				assertThrows(TimeoutException.class, () -> waiting.get(500, TimeUnit.MILLISECONDS), "UPDATE が待たなかった");
				ta.commit();
				assertThrows(TimeoutException.class, () -> waiting.get(300, TimeUnit.MILLISECONDS), "片方が残っているのに UPDATE が通った");

			} finally {
				ta.close();
				tb.close();
			}

			assertEquals(1, update.get(5, TimeUnit.SECONDS));

		}

	}

	@Test
	@DisplayName("D forUpdate された行：forShareNoWait は失敗し、forShareSkipLocked は飛ばす。forShare された行を forUpdateNoWait は取れない")
	void noWaitAndSkipLocked () {

		try (DB a = DBUtil.getMainDB(); DB b = DBUtil.getMainDB()) {

			a.transaction(tx -> {

				assertTrue(a.select(site(2).forUpdate()).isPresent());
				assertTrue(a.select(site(4).forShare()).isPresent());

				assertThrows(SqlExecuteException.class, () -> b.transaction(t -> b.select(site(2).forShareNoWait()).isPresent()));
				assertThrows(SqlExecuteException.class, () -> b.transaction(t -> b.select(site(4).forUpdateNoWait()).isPresent()));

				b.transaction(t -> assertEquals(List.of(3L, 4L), b.selectList(sites()
						.where(TestSchema.Site.id.in(List.of(2L, 3L, 4L))).orderBy(TestSchema.Site.id.asc()).forShareSkipLocked())
					.stream().map(row -> row.getLong(TestSchema.Site.id)).toList()));

			});

		}

	}

	@Test
	@DisplayName("D トランザクションの外と selectCached の扱いは forUpdate と同じ（外では流れるだけ・Tx の中の selectCached は DB で引いてロックを取る）")
	void sameAsForUpdate () {

		for (boolean share : new boolean[] { true, false }) {

			try (DB a = DBUtil.getMainDB(); DB b = DBUtil.getMainDB()) {

				SelectBuilder builder = share ? site(5).forShare() : site(5).forUpdate();

				// 外：ロックは文の終わりで外れる
				assertTrue(a.select(builder).isPresent());
				b.transaction(t -> assertTrue(b.select(site(5).forUpdateNoWait()).isPresent()));

				// 外の selectCached：キャッシュに入る（ロックは残らない）
				assertTrue(a.selectCached(builder).isPresent());
				assertTrue(SqlCache.get(SqlCache.key("jimble_test", builder.sql(a.dialect()), builder.params())) != null);

				// 中の selectCached：キャッシュにあっても DB で引き、ロックを取る
				a.transaction(tx -> {
					assertTrue(a.selectCached(builder).isPresent());
					assertThrows(SqlExecuteException.class, () -> b.transaction(t -> b.select(site(5).forUpdateNoWait()).isPresent()));
				});

			}

		}

	}

	// endregion

}
