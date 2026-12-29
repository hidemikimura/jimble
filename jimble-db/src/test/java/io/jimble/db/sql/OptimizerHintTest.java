package io.jimble.db.sql;

import io.jimble.db.dialect.DialectException;
import io.jimble.db.dialect.MySqlDialect;
import io.jimble.db.dialect.PostgreSqlDialect;
import io.jimble.db.sql.query.dsl.Dsl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * オプティマイザヒント（{@code SELECT /*+ ... *}{@code /}。3.3.0。DB 接続なし）
 */
class OptimizerHintTest {

	private static SelectBuilder select () {

		return SQL.select(TestSchema.Site.id).from(TestSchema.Site.instance()).where(TestSchema.Site.group_id.eq(3L));

	}

	private static String mysql (SelectBuilder builder) {

		return builder.sql(MySqlDialect.INSTANCE);

	}

	@Test
	@DisplayName("SELECT の直後に書く。複数回呼べば呼んだ順に並べる。ヒントのほかの字面とパラメータは変わらない")
	void writesAfterSelect () {

		String plain = mysql(select());
		SelectBuilder builder = select().optimizerHint("MAX_EXECUTION_TIME(1000)").optimizerHint(" NO_INDEX(site) ");
		String sql = mysql(builder);

		assertTrue(sql.startsWith("SELECT /*+ MAX_EXECUTION_TIME(1000) NO_INDEX(site) */ `site`.`id`"), sql);
		assertEquals(plain, sql.replace(" /*+ MAX_EXECUTION_TIME(1000) NO_INDEX(site) */", ""));
		assertEquals(List.of(3L), builder.params());

		// 全列の SELECT でも同じ場所
		String all = mysql(SQL.select().from(TestSchema.Site.instance()).optimizerHint("NO_INDEX(site)"));
		assertTrue(all.startsWith("SELECT /*+ NO_INDEX(site) */ `site`.`id`"), all);

	}

	@Test
	@DisplayName("コメントを閉じる文字・開く文字・? ・改行などの制御文字、空と null は、組み立てる前に断る")
	void rejects () {

		for (String hint : new String[] { null, "", "  ", "X() */ 1; --", "*/", "/* x", "a ? b", "a\nb", "a\u0000b" }) {
			assertThrows(SqlBuildException.class, () -> select().optimizerHint(hint), "通ってしまった: " + hint);
		}

		// 分けて渡しても、つないだところで閉じない（間に空白が入る）
		String sql = mysql(select().optimizerHint("a*").optimizerHint("/b"));
		assertEquals(sql.indexOf("*/"), sql.lastIndexOf("*/"), sql);

	}

	@Test
	@DisplayName("PostgreSQL では DialectException（黙って外さない）。件数の SQL も同じ")
	void postgres () {

		SelectBuilder builder = select().optimizerHint("MAX_EXECUTION_TIME(1000)");

		DialectException ex = assertThrows(DialectException.class, () -> builder.sql(PostgreSqlDialect.INSTANCE));
		assertTrue(ex.getMessage().contains("ヒント"), ex.getMessage());
		assertThrows(DialectException.class, () -> builder.rowCountSql(PostgreSqlDialect.INSTANCE));

	}

	@Test
	@DisplayName("copy() は引き継ぎ、写しに足しても元は変わらない。template と副問い合わせにも出る")
	void copyTemplateSubquery () {

		SelectBuilder builder = select().optimizerHint("A()");
		SelectBuilder copy = builder.copy().optimizerHint("B()");

		assertTrue(mysql(copy).startsWith("SELECT /*+ A() B() */ "), mysql(copy));
		assertTrue(mysql(builder).startsWith("SELECT /*+ A() */ "), mysql(builder));

		SelectTemplate template = SQL.template(SQL.select(TestSchema.Site.id).from(TestSchema.Site.instance())
			.where(TestSchema.Site.id.eq(Dsl.param("id"))).optimizerHint("A()"));
		assertTrue(template.bind("id", 1L).sql(MySqlDialect.INSTANCE).startsWith("SELECT /*+ A() */ "));

		assertTrue(mysql(SQL.select(TestSchema.Site.id).from(TestSchema.Site.instance())
			.where(TestSchema.Site.id.in(builder))).contains("IN (SELECT /*+ A() */ "));

	}

	@Test
	@DisplayName("件数の SQL は、外側と内側の両方の SELECT に書く（時間の上限は外側、索引のヒントは内側でだけ効くため）")
	void rowCount () {

		String sql = select().optimizerHint("A()").rowCountSql(MySqlDialect.INSTANCE);

		assertTrue(sql.startsWith("SELECT /*+ A() */ COUNT(__count_table.cnt) AS cnt FROM (SELECT /*+ A() */ 1 AS cnt FROM `site`"), sql);
		assertFalse(select().rowCountSql(MySqlDialect.INSTANCE).contains("/*+"));

	}

}
