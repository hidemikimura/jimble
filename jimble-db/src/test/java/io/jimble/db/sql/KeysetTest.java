package io.jimble.db.sql;

import com.typesafe.config.ConfigFactory;
import io.jimble.db.dialect.MySqlDialect;
import io.jimble.db.dialect.PostgreSqlDialect;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.paging.Paging;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * キーセットのページング（3.1.0）
 *
 * <p>
 * <b>DB 接続なし。</b>行を引くところを差し替えて、組んだ SQL とページの組み立てを見る。
 * 実 DB で端から端まで歩くのは {@code KeysetIntegrationTest}。
 * </p>
 */
class KeysetTest {

	private static final String SECRET = "keyset-test-secret-0123456789abcdef";

	private static final Column ID = TestSchema.Site.id;

	private static final Column GROUP_ID = TestSchema.Site.group_id;

	/** 新しいグループから、同じグループの中は id の大きい順 */
	private static final Keyset BY_GROUP = Keyset.of(GROUP_ID.desc(), ID.desc());

	/** id の昇順 */
	private static final Keyset BY_ID = Keyset.of(ID.asc());

	@BeforeEach
	void setUp () {

		useConf(Map.of(Keyset.KEY_CURSOR_SECRET, SECRET, Paging.KEY_MAX_PER, 200));

	}

	@AfterEach
	void tearDown () {

		Conf.reload();

	}

	// region 並びの決まり

	@Nested
	@DisplayName("Keyset.of の決まり")
	class Definition {

		@Test
		@DisplayName("並びが無いと断る")
		void empty () {

			assertThrows(SqlBuildException.class, () -> Keyset.of());

		}

		@Test
		@DisplayName("NULL になれる列は断る（NULL の行が抜け落ちるため）")
		void nullable () {

			SqlBuildException ex = assertThrows(SqlBuildException.class,
				() -> Keyset.of(TestSchema.Site.name.asc(), ID.asc()));

			assertTrue(ex.getMessage().contains("NULL"), ex.getMessage());

		}

		@Test
		@DisplayName("同じ列が 2 回あると断る")
		void duplicate () {

			assertThrows(SqlBuildException.class, () -> Keyset.of(ID.asc(), ID.desc()));

		}

		@Test
		@DisplayName("表の列でない並びは断る")
		void notColumn () {

			assertThrows(SqlBuildException.class,
				() -> Keyset.of(new io.jimble.db.internal.sql.query.order_by.OrderByQuery("RAND()")));

		}

		@Test
		@DisplayName("浮動小数の列は断る")
		void floatingPoint () {

			Column ratio = new Column(TestSchema.Site.instance(), "ratio", double.class, false, null, false);

			assertThrows(SqlBuildException.class, () -> Keyset.of(ratio.desc(), ID.desc()));

		}

		@Test
		@DisplayName("キーが多すぎると断る")
		void tooMany () {

			Column[] columns = { TestSchema.Site.id, TestSchema.Site.group_id, TestSchema.Site.feed_count };
			var orders = new io.jimble.db.internal.sql.query.order_by.IOrderBy[Keyset.MAX_KEYS + 1];
			for (int i = 0; i < orders.length; i++) {
				orders[i] = columns[i % columns.length].asc();
			}

			assertThrows(SqlBuildException.class, () -> Keyset.of(orders));

		}

	}

	// endregion

	// region ビルダーの決まり

	@Nested
	@DisplayName("ビルダーの決まり")
	class BuilderRules {

		@Test
		@DisplayName("ORDER BY を書いたビルダーは断る")
		void orderBy () {

			assertThrows(SqlBuildException.class,
				() -> BY_ID.fetch(site().orderBy(ID.desc()), null, 10, rows()));

		}

		@Test
		@DisplayName("LIMIT / OFFSET を書いたビルダーは断る")
		void limit () {

			assertThrows(SqlBuildException.class, () -> BY_ID.fetch(site().limit(5), null, 10, rows()));
			assertThrows(SqlBuildException.class, () -> BY_ID.fetch(site().offset(5), null, 10, rows()));

		}

		@Test
		@DisplayName("paging を渡したビルダーは断る")
		void paging () {

			Paging paging = new Paging();
			paging.load(1, 10);

			assertThrows(SqlBuildException.class, () -> BY_ID.fetch(site().paging(paging), null, 10, rows()));

		}

		@Test
		@DisplayName("キーに主キーが無いと断る（境目で行がこぼれるため）")
		void withoutPrimaryKey () {

			Keyset byGroupOnly = Keyset.of(GROUP_ID.desc());

			SqlBuildException ex = assertThrows(SqlBuildException.class,
				() -> byGroupOnly.fetch(site(), null, 10, rows()));

			assertTrue(ex.getMessage().contains("主キー"), ex.getMessage());

		}

		@Test
		@DisplayName("FROM が無いビルダーは断る")
		void withoutFrom () {

			assertThrows(SqlBuildException.class, () -> BY_ID.fetch(SQL.select(ID), null, 10, rows()));

		}

		@Test
		@DisplayName("渡したビルダーは書き換えない")
		void builderUntouched () {

			SelectBuilder builder = site().where(GROUP_ID.eq(1L));
			String before = builder.sql(MySqlDialect.INSTANCE);
			List<Object> paramsBefore = builder.params();

			KeysetPage first = BY_GROUP.fetch(builder, null, 2, rows(row(3, 30), row(3, 20), row(2, 10)));
			KeysetPage unused = BY_GROUP.fetch(builder, first.nextCursor(), 2, rows());

			assertEquals(before, builder.sql(MySqlDialect.INSTANCE));
			assertEquals(paramsBefore, builder.params());
			assertNotNull(unused);

		}

	}

	// endregion

	// region 1 ページ目

	@Nested
	@DisplayName("1 ページ目")
	class FirstPage {

		@Test
		@DisplayName("並びはキーのとおりで、1 件多く引く。WHERE は足さない")
		void query () {

			Recorder recorder = new Recorder(row(3, 30), row(3, 20), row(2, 10));

			BY_GROUP.fetch(site().where(GROUP_ID.gt(0L)), null, 2, recorder);

			String sql = recorder.sql();
			assertTrue(sql.contains("ORDER BY `site`.`group_id` DESC, `site`.`id` DESC"), sql);
			assertTrue(sql.contains("LIMIT ?"), sql);
			assertEquals(List.of(0L, 3L), recorder.params());

		}

		@Test
		@DisplayName("per + 1 件返れば次がある。前は無い")
		void hasNext () {

			KeysetPage page = BY_GROUP.fetch(site(), null, 2, rows(row(3, 30), row(3, 20), row(2, 10)));

			assertEquals(List.of(30L, 20L), ids(page));
			assertTrue(page.hasNext());
			assertNotNull(page.nextCursor());
			assertFalse(page.hasPrevious());
			assertNull(page.previousCursor());
			assertFalse(page.invalidCursor());

		}

		@Test
		@DisplayName("per 件以下なら次は無い")
		void lastPage () {

			KeysetPage page = BY_GROUP.fetch(site(), null, 2, rows(row(3, 30), row(3, 20)));

			assertEquals(2, page.list().size());
			assertFalse(page.hasNext());
			assertNull(page.nextCursor());

		}

		@Test
		@DisplayName("0 件でも落ちない")
		void empty () {

			KeysetPage page = BY_GROUP.fetch(site(), "", 2, rows());

			assertTrue(page.list().isEmpty());
			assertFalse(page.hasNext());
			assertFalse(page.hasPrevious());
			assertFalse(page.invalidCursor(), "空のカーソルは 1 ページ目の指定で、読めなかったのではない");

		}

		@Test
		@DisplayName("ページはそのまま JSON にできる（画面へ返す形）")
		void json () {

			KeysetPage page = BY_GROUP.fetch(site(), null, 1, rows(row(3, 30), row(3, 20)));

			String json = io.jimble.json.Json.write(page);

			assertTrue(json.contains("\"hasNext\":true"), json);
			assertTrue(json.contains("\"hasPrevious\":false"), json);
			assertTrue(json.contains("\"nextCursor\":\"" + page.nextCursor() + "\""), json);
			assertTrue(json.contains("\"list\":["), json);

		}

		@Test
		@DisplayName("結果は変更できない")
		void immutable () {

			KeysetPage page = BY_GROUP.fetch(site(), null, 2, rows(row(3, 30)));

			assertThrows(UnsupportedOperationException.class, () -> page.list().add(new Data()));

		}

	}

	// endregion

	// region 次へ・前へ

	@Nested
	@DisplayName("次へ・前へ")
	class Navigate {

		@Test
		@DisplayName("次へ：前のページの最後の行より後ろを、インデックスで読める形の WHERE で引く")
		void nextQuery () {

			KeysetPage first = BY_GROUP.fetch(site().where(GROUP_ID.gt(0L)), null, 2,
				rows(row(3, 30), row(3, 20), row(2, 10)));

			Recorder recorder = new Recorder();
			BY_GROUP.fetch(site().where(GROUP_ID.gt(0L)), first.nextCursor(), 2, recorder);

			String sql = recorder.sql();
			assertTrue(sql.contains("`site`.`group_id` <= ?"), sql);
			assertTrue(sql.contains("`site`.`group_id` < ?"), sql);
			assertTrue(sql.contains("`site`.`group_id` = ?"), sql);
			assertTrue(sql.contains("`site`.`id` < ?"), sql);
			assertTrue(sql.contains("ORDER BY `site`.`group_id` DESC, `site`.`id` DESC"), sql);

			// 元の条件 → 範囲の頭 → OR の枝 → LIMIT
			assertEquals(List.of(0L, 3L, 3L, 3L, 20L, 3L), recorder.params());

		}

		@Test
		@DisplayName("次へ：PostgreSQL でも同じ形")
		void nextQueryPostgres () {

			KeysetPage first = BY_ID.fetch(site(), null, 1, rows(row(1, 1), row(1, 2)));

			Recorder recorder = new Recorder(PostgreSqlDialect.INSTANCE);
			BY_ID.fetch(site(), first.nextCursor(), 1, recorder);

			String sql = recorder.sql();
			assertTrue(sql.contains("\"site\".\"id\" > ?"), sql);
			assertTrue(sql.contains("ORDER BY \"site\".\"id\" ASC"), sql);
			assertEquals(List.of(1L, 2L), recorder.params());

		}

		@Test
		@DisplayName("次へ進んだページは前があり、前へのカーソルは先頭の行から作る")
		void nextPage () {

			KeysetPage first = BY_ID.fetch(site(), null, 2, rows(row(1, 1), row(1, 2), row(1, 3)));
			KeysetPage second = BY_ID.fetch(site(), first.nextCursor(), 2, rows(row(1, 3), row(1, 4), row(1, 5)));

			assertEquals(List.of(3L, 4L), ids(second));
			assertTrue(second.hasNext());
			assertTrue(second.hasPrevious());
			assertNotNull(second.previousCursor());

			Recorder recorder = new Recorder(row(1, 2), row(1, 1));
			BY_ID.fetch(site(), second.previousCursor(), 2, recorder);
			assertEquals(List.of(3L, 3L), recorder.params(), "前へは先頭の行（id = 3）より前");

		}

		@Test
		@DisplayName("前へ：並びを逆にして引き、画面の順に戻す")
		void previousPage () {

			KeysetPage second = secondPage();

			Recorder recorder = new Recorder(row(1, 4), row(1, 3), row(1, 2));
			KeysetPage back = BY_ID.fetch(site(), second.previousCursor(), 2, recorder);

			String sql = recorder.sql();
			assertTrue(sql.contains("`site`.`id` < ?"), sql);
			assertTrue(sql.contains("ORDER BY `site`.`id` DESC"), sql);

			assertEquals(List.of(3L, 4L), ids(back), "逆順で引いたものを画面の順に戻す");
			assertTrue(back.hasNext());
			assertTrue(back.hasPrevious(), "per + 1 件返ったので、さらに前がある");
			assertNotNull(back.previousCursor());
			assertNotNull(back.nextCursor());

		}

		@Test
		@DisplayName("前へ：ちょうど per 件なら、それが先頭のページ")
		void previousReachesStart () {

			KeysetPage second = secondPage();

			KeysetPage back = BY_ID.fetch(site(), second.previousCursor(), 2, rows(row(1, 2), row(1, 1)));

			assertEquals(List.of(1L, 2L), ids(back));
			assertFalse(back.hasPrevious());
			assertNull(back.previousCursor());
			assertTrue(back.hasNext());

		}

		@Test
		@DisplayName("前へ：per 件に満たない（前の行が消された）なら 1 ページ目を引き直す")
		void previousShortRefetchesFirst () {

			KeysetPage second = secondPage();

			List<SelectBuilder> queries = new ArrayList<>();
			List<List<Data>> answers = new ArrayList<>(List.of(
				List.of(row(1, 1)),
				List.of(row(1, 1), row(1, 3), row(1, 4))));

			KeysetPage back = BY_ID.fetch(site(), second.previousCursor(), 2, query -> {
				queries.add(query);
				return answers.removeFirst();
			});

			assertEquals(2, queries.size());
			assertFalse(queries.get(1).sql(MySqlDialect.INSTANCE).contains("WHERE"), "2 回目は 1 ページ目");
			assertEquals(List.of(1L, 3L), ids(back));
			assertFalse(back.hasPrevious());
			assertTrue(back.hasNext());

		}

		@Test
		@DisplayName("次へ：カーソルの先が空なら、前があることだけ知らせる")
		void nextEmpty () {

			KeysetPage first = BY_ID.fetch(site(), null, 2, rows(row(1, 1), row(1, 2), row(1, 3)));

			KeysetPage page = BY_ID.fetch(site(), first.nextCursor(), 2, rows());

			assertTrue(page.list().isEmpty());
			assertFalse(page.hasNext());
			assertTrue(page.hasPrevious());
			assertNull(page.previousCursor());

		}

		@Test
		@DisplayName("結果にキーの列が無ければ、何を直せばよいかを言って落ちる")
		void keyMissingInResult () {

			Data withoutId = new Data();
			withoutId.putData(GROUP_ID, 1L);

			IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> BY_ID.fetch(site(), null, 1, rows(withoutId, row(1, 2))));

			assertTrue(ex.getMessage().contains("SELECT"), ex.getMessage());

		}

		private KeysetPage secondPage () {

			KeysetPage first = BY_ID.fetch(site(), null, 2, rows(row(1, 1), row(1, 2), row(1, 3)));
			return BY_ID.fetch(site(), first.nextCursor(), 2, rows(row(1, 3), row(1, 4), row(1, 5)));

		}

	}

	// endregion

	// region カーソル

	@Nested
	@DisplayName("カーソル")
	class Cursor {

		@Test
		@DisplayName("URL にそのまま載せられる文字だけでできている")
		void urlSafe () {

			KeysetPage page = BY_GROUP.fetch(site(), null, 1, rows(row(3, 30), row(3, 20)));

			assertTrue(page.nextCursor().matches("[A-Za-z0-9._~-]+"), page.nextCursor());

		}

		@Test
		@DisplayName("書き換えられたカーソルは 1 ページ目にして、そのことを知らせる")
		void tampered () {

			KeysetPage first = BY_ID.fetch(site(), null, 1, rows(row(1, 1), row(1, 2)));
			String cursor = first.nextCursor();
			String tampered = cursor.replaceFirst("\\.l[A-Za-z0-9_-]+", ".l" + base64("999"));

			Recorder recorder = new Recorder(row(1, 1));
			KeysetPage page = BY_ID.fetch(site(), tampered, 1, recorder);

			assertTrue(page.invalidCursor());
			assertFalse(recorder.sql().contains("WHERE"), recorder.sql());

		}

		@Test
		@DisplayName("壊れた文字列・長すぎる文字列も 1 ページ目")
		void garbage () {

			for (String cursor : List.of("abc", "~", "1.n~", "x".repeat(KeysetCursor.MAX_LENGTH + 1))) {
				KeysetPage page = BY_ID.fetch(site(), cursor, 1, rows(row(1, 1)));
				assertTrue(page.invalidCursor(), cursor);
			}

		}

		@Test
		@DisplayName("別の並びのカーソルは通らない")
		void otherKeyset () {

			KeysetPage page = BY_GROUP.fetch(site(), null, 1, rows(row(3, 30), row(3, 20)));
			Keyset sameColumnsAscending = Keyset.of(GROUP_ID.asc(), ID.asc());

			KeysetPage other = sameColumnsAscending.fetch(site(), page.nextCursor(), 1, rows(row(1, 1)));

			assertTrue(other.invalidCursor());

		}

		@Test
		@DisplayName("鍵を入れ替えても、古い鍵で作ったカーソルは読める")
		void rotation () {

			KeysetPage page = BY_ID.fetch(site(), null, 1, rows(row(1, 1), row(1, 2)));

			useConf(Map.of(
				Keyset.KEY_CURSOR_SECRET, "new-secret-abcdefghijklmnopqrstuvwxyz",
				Keyset.KEY_CURSOR_PREVIOUS_SECRETS, List.of(SECRET)));

			KeysetPage next = BY_ID.fetch(site(), page.nextCursor(), 1, rows(row(1, 2)));
			assertFalse(next.invalidCursor());

			useConf(Map.of(Keyset.KEY_CURSOR_SECRET, "new-secret-abcdefghijklmnopqrstuvwxyz"));

			KeysetPage dropped = BY_ID.fetch(site(), page.nextCursor(), 1, rows(row(1, 1)));
			assertTrue(dropped.invalidCursor(), "古い鍵を外したら読めない");

		}

		@Test
		@DisplayName("鍵が無ければ、どの設定を書けばよいかを言って落ちる")
		void noSecret () {

			useConf(Map.of());

			IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> BY_ID.fetch(site(), null, 1, rows(row(1, 1), row(1, 2))));

			assertTrue(ex.getMessage().contains(Keyset.KEY_CURSOR_SECRET), ex.getMessage());

		}

		@Test
		@DisplayName("値は DB が返した型に戻る")
		void roundTripTypes () {

			List<Object> values = List.of(
				42L, 7, (short) 3, "日本語 / ~.|", new BigDecimal("12.3400"),
				LocalDateTime.of(2026, 12, 4, 10, 20, 30, 123_456_000), LocalDate.of(2026, 1, 2),
				UUID.fromString("123e4567-e89b-12d3-a456-426614174000"), true);

			String cursor = KeysetCursor.encode("scope", KeysetCursor.Direction.PREVIOUS, values);
			KeysetCursor.Decoded decoded = KeysetCursor.decode("scope", cursor, values.size()).orElseThrow();

			assertEquals(KeysetCursor.Direction.PREVIOUS, decoded.direction());
			assertEquals(values, decoded.values());

		}

		@Test
		@DisplayName("JDBC の Timestamp は LocalDateTime にそろえる")
		void normalizeTimestamp () {

			LocalDateTime time = LocalDateTime.of(2026, 12, 4, 10, 20, 30);

			assertEquals(time, KeysetCursor.normalize(Timestamp.valueOf(time)));
			assertTrue(KeysetCursor.supports(KeysetCursor.normalize(Timestamp.valueOf(time))));

		}

		@Test
		@DisplayName("JDBC の Time は小数秒も残す（落とすと境目の行が二重に出る）")
		void normalizeTimeKeepsMillis () {

			java.sql.Time time = new java.sql.Time(java.sql.Time.valueOf("10:00:00").getTime() + 500);

			assertEquals(java.time.LocalTime.of(10, 0, 0, 500_000_000), KeysetCursor.normalize(time));

		}

		@Test
		@DisplayName("読めないほど長いカーソルは、作る時点で断る（画面が 1 ページ目を回り続けないように）")
		void tooLongToEncode () {

			String longValue = "あ".repeat(600);

			assertThrows(IllegalStateException.class,
				() -> KeysetCursor.encode("scope", KeysetCursor.Direction.NEXT, List.of(longValue, 1L)));

		}

		@Test
		@DisplayName("キーの数が違うカーソルは読めない")
		void wrongKeyCount () {

			String cursor = KeysetCursor.encode("scope", KeysetCursor.Direction.NEXT, List.of(1L, 2L));

			assertTrue(KeysetCursor.decode("scope", cursor, 1).isEmpty());

		}

	}

	// endregion

	// region 件数

	@Nested
	@DisplayName("1 ページの件数")
	class Per {

		@Test
		@DisplayName("0 以下なら既定の件数")
		void defaultPer () {

			assertEquals(Paging.DEFAULT_PER, Keyset.resolvePer(0));
			assertEquals(Paging.DEFAULT_PER, Keyset.resolvePer(-5));

		}

		@Test
		@DisplayName("paging.max_per を超えたら上限まで")
		void maxPer () {

			useConf(Map.of(Keyset.KEY_CURSOR_SECRET, SECRET, Paging.KEY_MAX_PER, 50));

			assertEquals(50, Keyset.resolvePer(1000));

			Recorder recorder = new Recorder();
			BY_ID.fetch(site(), null, 1000, recorder);
			assertEquals(List.of(51L), recorder.params());

		}

		@Test
		@DisplayName("上限なしでも 1 件多く引く数があふれない")
		void noOverflow () {

			useConf(Map.of(Keyset.KEY_CURSOR_SECRET, SECRET, Paging.KEY_MAX_PER, 0));

			assertTrue(Keyset.resolvePer(Long.MAX_VALUE) < Long.MAX_VALUE);

		}

	}

	// endregion

	// region 道具

	private static void useConf (Map<String, ?> values) {

		Conf.replace(ConfigFactory.parseMap(values));

	}

	private static SelectBuilder site () {

		return SQL.select(ID, GROUP_ID).from(TestSchema.Site.instance());

	}

	private static Data row (long groupId, long id) {

		Data row = new Data();
		row.putData(GROUP_ID, groupId);
		row.putData(ID, id);
		return row;

	}

	private static List<Long> ids (KeysetPage page) {

		return page.list().stream().map(row -> row.getLong(ID)).toList();

	}

	private static Function<SelectBuilder, List<Data>> rows (Data... rows) {

		return query -> List.of(rows);

	}

	private static String base64 (String value) {

		return java.util.Base64.getUrlEncoder().withoutPadding()
			.encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));

	}

	/**
	 * 組んだ SQL を覚えて、決めた行を返す
	 */
	private static final class Recorder implements Function<SelectBuilder, List<Data>> {

		private final io.jimble.db.dialect.Dialect dialect;

		private final List<Data> answer;

		private SelectBuilder query;

		Recorder (Data... answer) {

			this(MySqlDialect.INSTANCE, answer);

		}

		Recorder (io.jimble.db.dialect.Dialect dialect, Data... answer) {

			this.dialect = dialect;
			this.answer = List.of(answer);

		}

		@Override
		public List<Data> apply (SelectBuilder query) {

			this.query = query;
			return answer;

		}

		String sql () {

			return query.sql(dialect);

		}

		List<Object> params () {

			return query.params();

		}

	}

	// endregion

}
