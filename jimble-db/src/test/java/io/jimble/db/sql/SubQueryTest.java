package io.jimble.db.sql;

import com.typesafe.config.ConfigFactory;
import io.jimble.db.dialect.MySqlDialect;
import io.jimble.db.dialect.PostgreSqlDialect;
import io.jimble.db.sql.query.dsl.Dsl;
import io.jimble.util.conf.Conf;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FROM の副問い合わせと、上限つきの件数の SQL（3.3.0。DB 接続なし）
 */
class SubQueryTest {

	@AfterEach
	void restore () {

		Conf.reload();

	}

	private static SelectBuilder feeds () {

		return SQL.select(TestSchema.Feed.site_id, Dsl.count().as("n"))
			.from(TestSchema.Feed.instance())
			.where(TestSchema.Feed.title.eq("a"))
			.groupBy(TestSchema.Feed.site_id);

	}

	@Test
	@DisplayName("FROM (SELECT ...) 別名 と書き、列は 別名.列 で指す")
	void from () {

		SubQuery hits = SQL.sub(feeds(), "hits");

		assertEquals("SELECT `hits`.`n` FROM (SELECT `feed`.`site_id`, COUNT(*) AS `n` FROM `feed` WHERE ( `feed`.`title` = ?) GROUP BY `feed`.`site_id`) `hits` WHERE ( `hits`.`n` > ?)"
			, SQL.select(hits.column("n")).from(hits).where(hits.column("n").gt(1L)).sql(MySqlDialect.INSTANCE));
		assertTrue(SQL.select(hits.column("n")).from(hits).sql(PostgreSqlDialect.INSTANCE).endsWith(") \"hits\""));

	}

	@Test
	@DisplayName("パラメータは SELECT → 副問い合わせ → ON → WHERE の順（書いた順）")
	void paramOrder () {

		SubQuery hits = SQL.sub(feeds().having(Dsl.count().gt(0L)).limit(5), "hits");

		SelectBuilder builder = SQL.select(Dsl.value("s"), TestSchema.Site.id)
			.from(TestSchema.Site.instance())
			.inner(hits).on(hits.column("site_id").eq(TestSchema.Site.id).and(hits.column("n").ge(1L)))
			.where(TestSchema.Site.group_id.eq(9L));

		assertEquals(List.of("s", "a", 0L, 5L, 1L, 9L), builder.params(), builder.sql());
		assertEquals(List.of("a", 0L, 5L, 1L, 9L), builder.rowCountParams());

	}

	@Test
	@DisplayName("sql.select_alias = true でも、中の列は 表__列 の別名にしない（外から 別名.列 で引けなくなる）")
	void ignoresSelectAlias () {

		Conf.replace(ConfigFactory.parseString("sql.select_alias = true"));

		SubQuery hits = SQL.sub(SQL.select().from(TestSchema.Feed.instance()), "hits");
		String sql = SQL.select(hits.column("id")).from(hits).sql(MySqlDialect.INSTANCE);

		assertFalse(sql.contains("feed__id"), sql);
		assertTrue(sql.contains("`hits`.`id` AS `hits__id`"), sql);

	}

	@Test
	@DisplayName("一度組み立てた全列のビルダーを copy() しても、中の列は 表__列 の別名にしない（流した順で変わらない）")
	void copiedAllColumns () {

		SelectBuilder fresh = SQL.select().from(TestSchema.Feed.instance());
		String expected = SQL.select(Dsl.value(1)).from(SQL.sub(fresh, "f")).sql(MySqlDialect.INSTANCE);

		SelectBuilder used = SQL.select().from(TestSchema.Feed.instance());
		used.sql();
		SelectBuilder copy = used.copy();
		String plain = copy.sql(MySqlDialect.INSTANCE);

		assertEquals(expected, SQL.select(Dsl.value(1)).from(SQL.sub(copy, "f")).sql(MySqlDialect.INSTANCE));
		assertEquals(expected, SQL.select(Dsl.value(1)).from(SQL.sub(copy.copy(), "f")).sql(MySqlDialect.INSTANCE));
		assertEquals(plain, copy.sql(MySqlDialect.INSTANCE), "ふつうに組み立てた字面が変わった");

	}

	@Test
	@DisplayName("別名と副問い合わせの形、列を並べない SELECT は組み立てで断る。主表は無い扱い")
	void rejects () {

		assertThrows(SqlBuildException.class, () -> SQL.sub(null, "hits"));
		for (String alias : new String[] { null, "", "a b", "a`", "a__b", "a_" }) {
			assertThrows(SqlBuildException.class, () -> SQL.sub(feeds(), alias), "通ってしまった: " + alias);
		}

		SelectBuilder all = SQL.select().from(SQL.sub(feeds(), "hits"));
		SqlBuildException ex = assertThrows(SqlBuildException.class, all::sql);
		assertTrue(ex.getMessage().contains("副問い合わせ"), ex.getMessage());
		assertNull(all.mainTable());
		assertNull(all.inner(TestSchema.Site.instance()).mainTable(), "結合した表を主表と取り違えた");

	}

	@Test
	@DisplayName("上限つきの件数：where / 結合 / group by / having を使い、並び・limit・offset・ロックは付けない。元は変わらない")
	void countUpToSql () {

		SelectBuilder builder = SQL.select(TestSchema.Site.id)
			.from(TestSchema.Site.instance())
			.left(TestSchema.Feed.instance()).on(TestSchema.Feed.site_id.eq(TestSchema.Site.id).and(TestSchema.Feed.title.eq("a")))
			.where(TestSchema.Site.group_id.eq(1L))
			.groupBy(TestSchema.Site.id)
			.having(Dsl.count().gt(2L))
			.orderBy(TestSchema.Site.id.desc()).limit(20).offset(40).forShare();
		String before = builder.sql();

		String sql = builder.countUpToSql(MySqlDialect.INSTANCE);

		assertTrue(sql.startsWith("SELECT COUNT(__count_table.cnt) AS cnt FROM (SELECT 1 AS cnt FROM `site` LEFT JOIN `feed`"), sql);
		assertTrue(sql.endsWith(" HAVING ( COUNT(*) > ?) LIMIT ?) __count_table") || sql.endsWith(" HAVING (COUNT(*) > ?) LIMIT ?) __count_table"), sql);
		assertFalse(sql.contains("ORDER BY") || sql.contains("OFFSET") || sql.contains("SHARE"), sql);
		assertEquals(List.of("a", 1L, 2L, 1001L), builder.countUpToParams(1001));

		assertEquals(before, builder.sql());
		assertEquals(List.of("a", 1L, 2L, 20L, 40L), builder.params());

		assertThrows(SqlBuildException.class, () -> builder.countUpToParams(0));

	}

}
