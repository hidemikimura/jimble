package io.jimble.db.sql;

import io.jimble.db.dialect.Dialect;
import io.jimble.db.dialect.MySqlDialect;
import io.jimble.db.dialect.PostgreSqlDialect;
import io.jimble.db.sql.query.dsl.Dsl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 共有ロック（{@code FOR SHARE}。3.3.0。DB 接続なし）
 */
class ForShareTest {

	private static final List<UnaryOperator<SelectBuilder>> SHARE = List.of(
		SelectBuilder::forShare, SelectBuilder::forShareNoWait, SelectBuilder::forShareSkipLocked);

	private static final List<UnaryOperator<SelectBuilder>> UPDATE = List.of(
		SelectBuilder::forUpdate, SelectBuilder::forUpdateNoWait, SelectBuilder::forUpdateSkipLocked);

	/* MySQL と MariaDB の両方が読める書き方（MariaDB に FOR SHARE は無い） */
	private static final List<String> MYSQL = List.of(" LOCK IN SHARE MODE",
		" /*!80000 FOR SHARE NOWAIT */ /*M! LOCK IN SHARE MODE NOWAIT */",
		" /*!80000 FOR SHARE SKIP LOCKED */ /*M! LOCK IN SHARE MODE SKIP LOCKED */");

	private static final List<String> POSTGRES = List.of(" FOR SHARE", " FOR SHARE NOWAIT", " FOR SHARE SKIP LOCKED");

	private static SelectBuilder select () {

		return SQL.select(TestSchema.Site.id).from(TestSchema.Site.instance()).where(TestSchema.Site.id.eq(1L)).limit(1);

	}

	@Test
	@DisplayName("文の最後に書く。copy・template でも引き継ぎ、件数の SQL には出ない")
	void writes () {

		for (Dialect dialect : List.of(MySqlDialect.INSTANCE, PostgreSqlDialect.INSTANCE)) {
			for (int i = 0; i < SHARE.size(); i++) {
				SelectBuilder builder = SHARE.get(i).apply(select());
				assertEquals(select().sql(dialect) + (dialect == MySqlDialect.INSTANCE ? MYSQL : POSTGRES).get(i), builder.sql(dialect));
				assertEquals(builder.sql(dialect), builder.copy().sql(dialect));
				assertFalse(builder.rowCountSql(dialect).contains("SHARE"));
				SelectTemplate template = SQL.template(SHARE.get(i).apply(SQL.select(TestSchema.Site.id)
					.from(TestSchema.Site.instance()).where(TestSchema.Site.id.eq(Dsl.param("id")))));
				assertTrue(template.bind("id", 1L).sql(dialect).endsWith((dialect == MySqlDialect.INSTANCE ? MYSQL : POSTGRES).get(i)));
			}
		}

	}

	@Test
	@DisplayName("forUpdate 系と forShare 系を両方指定したら、どちらが先でも断る")
	void rejectsBoth () {

		for (UnaryOperator<SelectBuilder> share : SHARE) {
			for (UnaryOperator<SelectBuilder> update : UPDATE) {
				assertThrows(SqlBuildException.class, () -> share.apply(update.apply(select())));
				assertThrows(SqlBuildException.class, () -> update.apply(share.apply(select())));
				assertThrows(SqlBuildException.class, () -> update.apply(share.apply(select()).copy()));
			}
		}

	}

	@Test
	@DisplayName("待ち方の違う forShare 系を 2 つ指定したら断る（どちらかを黙って捨てない）。同じものは 2 度呼べる")
	void rejectsTwoWays () {

		assertThrows(SqlBuildException.class, () -> select().forShare().forShareNoWait());
		assertThrows(SqlBuildException.class, () -> select().forShareSkipLocked().forShareNoWait());
		assertTrue(select().forShareNoWait().forShareNoWait().sql(MySqlDialect.INSTANCE).endsWith(MYSQL.get(1)));

	}

}
