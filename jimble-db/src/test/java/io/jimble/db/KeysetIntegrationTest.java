package io.jimble.db;

import com.typesafe.config.ConfigValueFactory;
import io.jimble.db.sql.Keyset;
import io.jimble.db.sql.KeysetPage;
import io.jimble.db.sql.SQL;
import io.jimble.db.sql.SelectBuilder;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * キーセットのページングが実 DB で端から端まで歩けることの確認（3.1.0）
 *
 * <p>
 * <b>開発用 DB が必要</b>（要件 D-16）。MySQL と PostgreSQL の両方で流す。
 * </p>
 *
 * <pre>
 * ./gradlew :jimble-db:dbTest :jimble-db:pgTest
 * </pre>
 */
@Tag("db")
class KeysetIntegrationTest {

	/** 件数（同じ score が何行も並ぶようにする） */
	private static final int TOTAL = 47;

	/** 1 ページの件数（割り切れない数にして、最後のページを半端にする） */
	private static final int PER = 5;

	private static final LocalDateTime BASE = LocalDateTime.of(2026, 12, 4, 9, 0, 0);

	/** 点数の高い順、同点は新しい id から */
	private static final Keyset BY_SCORE = Keyset.of(KeysetItem.score.desc(), KeysetItem.id.desc());

	/** 古い順、同時刻は id の小さい順 */
	private static final Keyset BY_CREATED = Keyset.of(KeysetItem.created_at.asc(), KeysetItem.id.asc());

	@BeforeAll
	static void setUp () {

		Conf.reload();
		Conf.replace(Conf.conf().config().withValue(
			Keyset.KEY_CURSOR_SECRET, ConfigValueFactory.fromAnyRef("keyset-integration-secret-0123456789")));
		DBUtil.load(Conf.conf().config(), KeysetIntegrationTest.class);

		DB db = DBUtil.getMainDB();

		db.execute("DROP TABLE IF EXISTS keyset_item");
		TestDdl.execute(db, """
			CREATE TABLE keyset_item (
				id         bigint unsigned primary key,
				score      int not null,
				created_at datetime not null
			) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin
			""");

		for (int i = 1; i <= TOTAL; i++) {
			db.insert("INSERT INTO keyset_item (id, score, created_at) VALUES (?, ?, ?)",
				(long) i, i % 4, BASE.plusMinutes(i % 5));
		}

	}

	@AfterAll
	static void tearDown () {

		DBUtil.getMainDB().execute("DROP TABLE IF EXISTS keyset_item");
		DBUtil.stop();
		Conf.reload();

	}

	// region テスト

	@Test
	@DisplayName("次へで最後まで歩くと、ORDER BY で引いた全件と同じ並びになる")
	void walkForward () {

		DB db = DBUtil.getMainDB();

		KeysetPage page = db.selectKeyset(select(), BY_SCORE, null, PER);   // 1 ページ目はカーソルなし

		while (page.hasNext()) {
			page = db.selectKeyset(select(), BY_SCORE, page.nextCursor(), PER);
		}

		List<List<Long>> pages = walk(BY_SCORE);

		assertEquals(expected(KeysetItem.score.desc(), KeysetItem.id.desc()), flatten(pages));
		assertEquals((TOTAL + PER - 1) / PER, pages.size());
		assertEquals(TOTAL % PER, pages.getLast().size(), "最後のページは余りだけ");
		assertFalse(page.hasNext());

	}

	@Test
	@DisplayName("最後のページから前へで先頭まで戻ると、次へで見たページを逆にたどる")
	void walkBackward () {

		DB db = DBUtil.getMainDB();
		List<List<Long>> forward = walk(BY_SCORE);

		KeysetPage page = db.selectKeyset(select(), BY_SCORE, null, PER);
		while (page.hasNext()) {
			page = db.selectKeyset(select(), BY_SCORE, page.nextCursor(), PER);
		}

		List<List<Long>> backward = new ArrayList<>();
		backward.add(ids(page));
		while (page.hasPrevious()) {
			page = db.selectKeyset(select(), BY_SCORE, page.previousCursor(), PER);
			backward.add(ids(page));
		}

		Collections.reverse(backward);

		// 最後のページは半端なので、戻ったときに 1 ページ目が満杯になる位置までは同じ並び
		assertEquals(flatten(forward), flatten(backward));
		assertTrue(page.hasNext());
		assertFalse(page.hasPrevious());

	}

	@Test
	@DisplayName("日時のキーでも歩ける（DB が返した型のままカーソルに入り、戻る）")
	void dateTimeKey () {

		assertEquals(expected(KeysetItem.created_at.asc(), KeysetItem.id.asc()), flatten(walk(BY_CREATED)));

	}

	@Test
	@DisplayName("ビルダーの WHERE はそのまま効く")
	void withCondition () {

		DB db = DBUtil.getMainDB();

		KeysetPage first = db.selectKeyset(select().where(KeysetItem.score.eq(2)), BY_SCORE, null, PER);
		KeysetPage second = db.selectKeyset(select().where(KeysetItem.score.eq(2)), BY_SCORE, first.nextCursor(), PER);

		assertTrue(first.list().stream().allMatch(row -> row.getInt(KeysetItem.score) == 2));
		assertTrue(second.list().stream().allMatch(row -> row.getInt(KeysetItem.score) == 2));
		assertNotNull(second.previousCursor());

	}

	@Test
	@DisplayName("ちょうど割り切れる件数でも、最後のページで次は無い")
	void exactMultiple () {

		DB db = DBUtil.getMainDB();

		// score = 0 は 4, 8, ..., 44 の 11 件
		KeysetPage page = db.selectKeyset(select().where(KeysetItem.score.eq(0)), BY_SCORE, null, 11);

		assertEquals(11, page.list().size());
		assertFalse(page.hasNext());

	}

	// endregion

	// region 道具

	private static SelectBuilder select () {

		return SQL.select().from(KeysetItem.instance());

	}

	private static List<List<Long>> walk (Keyset keyset) {

		DB db = DBUtil.getMainDB();
		List<List<Long>> pages = new ArrayList<>();

		KeysetPage page = db.selectKeyset(select(), keyset, null, PER);
		pages.add(ids(page));

		while (page.hasNext()) {
			page = db.selectKeyset(select(), keyset, page.nextCursor(), PER);
			assertFalse(page.invalidCursor());
			pages.add(ids(page));
		}

		return pages;

	}

	private static List<Long> expected (io.jimble.db.internal.sql.query.order_by.IOrderBy... orderBy) {

		return DBUtil.getMainDB().selectList(select().orderBy(orderBy)).stream()
			.map(row -> row.getLong(KeysetItem.id)).toList();

	}

	private static List<Long> ids (KeysetPage page) {

		return page.list().stream().map(row -> row.getLong(KeysetItem.id)).toList();

	}

	private static List<Long> flatten (List<List<Long>> pages) {

		return pages.stream().flatMap(List::stream).toList();

	}

	// endregion

	// region テーブル定義

	/** スキーマ */
	public static class KeysetSchema extends io.jimble.db.sql.definition.schema.AbstractSchema {

		@Override
		public String name () {

			return "keyset";

		}

	}

	/**
	 * keyset_item（本番では codegen が作る形）
	 */
	public static class KeysetItem extends io.jimble.db.sql.definition.table.Table {

		/** ID */
		public static final Column id = new Column(instance(), "id", long.class, false, null, true);

		/** 点数 */
		public static final Column score = new Column(instance(), "score", int.class, false, null, false);

		/** 作成日時 */
		public static final Column created_at = new Column(instance(), "created_at", LocalDateTime.class, false, null, false);

		private static final List<Column> COLUMNS = List.of(id, score, created_at);

		@Override
		protected List<Column> declareColumns () {

			return COLUMNS;

		}

		public KeysetItem (io.jimble.util.data.definition.ISchema schema, String tableName) {

			super(schema, tableName);

		}

		public static KeysetItem instance () {

			return new KeysetItem(new KeysetSchema(), "keyset_item");

		}

	}

	// endregion

}
