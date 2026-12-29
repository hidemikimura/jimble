package io.jimble.db.sql;

import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.TestDdl;
import io.jimble.db.sql.query.dsl.Dsl;
import io.jimble.db.sql.query.where.IWhere;
import io.jimble.util.conf.Conf;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code Dsl.exists} / {@code Dsl.notExists} が実際の DB で流れる（MySQL / PostgreSQL）
 */
@Tag("db")
class ExistsIntegrationTest {

	@BeforeAll
	static void setUp () {

		Conf.reload();
		DBUtil.load(Conf.conf().config(), ExistsIntegrationTest.class);

		DB db = DBUtil.getMainDB();

		db.execute("DROP TABLE IF EXISTS feed");
		db.execute("DROP TABLE IF EXISTS site");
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

		for (int i = 1; i <= 4; i++) {
			db.execute("INSERT INTO site (id, group_id, name, feed_count) VALUES (?, ?, ?, ?)", i, i <= 2 ? 1 : 2, "s" + i, i);
		}
		// site 1 に a と b、site 3 に a
		db.execute("INSERT INTO feed (id, site_id, title) VALUES (1, 1, 'a'), (2, 1, 'b'), (3, 3, 'a')");

	}

	@AfterAll
	static void tearDown () {

		DB db = DBUtil.getMainDB();
		db.execute("DROP TABLE IF EXISTS feed");
		db.execute("DROP TABLE IF EXISTS site");
		DBUtil.stop();

	}

	/** この site の、題が title の feed（外の表の列を参照する） */
	private static SelectBuilder feedOf (String title) {

		return SQL.select(TestSchema.Feed.id)
			.from(TestSchema.Feed.instance())
			.where(TestSchema.Feed.site_id.eq(TestSchema.Site.id), TestSchema.Feed.title.eq(title));

	}

	private static List<Long> ids (IWhere... where) {

		return DBUtil.getMainDB().selectList(SQL.select(TestSchema.Site.id)
				.from(TestSchema.Site.instance())
				.where(where)
				.orderBy(TestSchema.Site.id.asc()))
			.stream().map(row -> row.getLong(TestSchema.Site.id)).toList();

	}

	@Test
	@DisplayName("外の表の列を参照する EXISTS / NOT EXISTS")
	void correlated () {

		assertEquals(List.of(1L, 3L), ids(Dsl.exists(feedOf("a"))));
		assertEquals(List.of(2L, 4L), ids(Dsl.notExists(feedOf("a"))));
		assertEquals(List.of(1L), ids(Dsl.exists(feedOf("b"))));

	}

	@Test
	@DisplayName("and / or / 括弧と組み合わせても、値が正しい場所に入る")
	void combined () {

		// group_id = 1 AND EXISTS(b) → 1
		assertEquals(List.of(1L), ids(TestSchema.Site.group_id.eq(1L).and(Dsl.exists(feedOf("b")))));
		// (EXISTS(b) OR name = s4) AND feed_count >= 2 → 4
		assertEquals(List.of(4L), ids(Dsl.exists(feedOf("b")).or(TestSchema.Site.name.eq("s4")).and(TestSchema.Site.feed_count.ge(2L))));
		// group_id = 2 AND (EXISTS(a) OR NOT EXISTS(b)) AND name <> s4 → 3
		assertEquals(List.of(3L), ids(
			TestSchema.Site.group_id.eq(2L)
			, Dsl.anyOf(Dsl.exists(feedOf("a")), Dsl.notExists(feedOf("b")))
			, TestSchema.Site.name.not("s4")));

	}

	@Test
	@DisplayName("UPDATE / DELETE の WHERE・SELECT 句の IF・template でも書ける")
	void otherPlaces () {

		DB db = DBUtil.getMainDB();

		assertEquals(2, db.update(SQL.update(TestSchema.Site.instance())
			.set(TestSchema.Site.feed_count, 9L).where(Dsl.exists(feedOf("a")))));
		db.execute("UPDATE site SET feed_count = id");

		assertEquals(0, db.delete(SQL.delete(TestSchema.Site.instance())
			.where(TestSchema.Site.id.eq(2L), Dsl.exists(feedOf("a")))));

		assertEquals(List.of("y", "n", "y", "n"), db.selectList(SQL.select(
					Dsl.ifThenElse(Dsl.exists(feedOf("a")), Dsl.value("y"), Dsl.value("n")).as("has"))
				.from(TestSchema.Site.instance()).orderBy(TestSchema.Site.id.asc()))
			.stream().map(row -> row.getString("has")).toList());

		SelectTemplate template = SQL.template(SQL.select(TestSchema.Site.id)
			.from(TestSchema.Site.instance())
			.where(TestSchema.Site.group_id.eq(Dsl.param("group")), Dsl.exists(SQL.select(TestSchema.Feed.id)
				.from(TestSchema.Feed.instance())
				.where(TestSchema.Feed.site_id.eq(TestSchema.Site.id), TestSchema.Feed.title.eq(Dsl.param("title"))))));

		assertEquals(List.of(1L), db.selectList(template.bind("title", "b", "group", 1L))
			.stream().map(row -> row.getLong(TestSchema.Site.id)).toList());
		assertEquals(List.of(), db.selectList(template.bind("title", "b", "group", 2L)));

	}

}
