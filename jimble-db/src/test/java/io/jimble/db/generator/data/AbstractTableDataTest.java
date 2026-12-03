package io.jimble.db.generator.data;

import io.jimble.db.sql.InsertBuilder;
import io.jimble.db.sql.SQL;
import io.jimble.db.sql.TestSchema;
import io.jimble.db.sql.UpdateBuilder;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.table.Table;
import io.jimble.db.sql.query.dsl.Dsl;
import io.jimble.util.data.Data;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生成コードの詰め替え（setInsertSqlData / setUpdateSqlData）が要求から入れる列
 *
 * <p>
 * 3.0.2 までは、更新（{@code setUpdateData}）が作成・更新・削除の日時の列を外していなかった。
 * 要求の本文をそのまま渡すと、本文に {@code created_at}・{@code updated_at}・{@code deleted_at} を入れるだけで
 * 日時を書き換えられ、{@code deleted_at} で削除の手続きを通らずに論理削除できた。
 * </p>
 */
class AbstractTableDataTest {

	/* 要求の日時（日時の列に入ってはいけない値） */
	private static final Date FORGED = new Date(0L);

	/**
	 * 日時の列を持つテスト用のテーブル
	 */
	static final class Item extends Table {

		/** id */
		static final Column id = new Column(instance(), "id", long.class, false, null, true);

		/** name */
		static final Column name = new Column(instance(), "name", String.class, false, null, false);

		/** note */
		static final Column note = new Column(instance(), "note", String.class, true, null, false);

		/** created_at */
		static final Column created_at = new Column(instance(), "created_at", Date.class, false, null, false);

		/** updated_at */
		static final Column updated_at = new Column(instance(), "updated_at", Date.class, false, null, false);

		/** deleted_at */
		static final Column deleted_at = new Column(instance(), "deleted_at", Date.class, true, null, false);

		/**
		 * コンストラクタ
		 */
		private Item () {

			super(TestSchema.INSTANCE, "item");

		}

		/**
		 * インスタンス
		 *
		 * @return	インスタンス
		 */
		static Item instance () {

			return new Item();

		}

	}

	/**
	 * 生成コードの XxxData と同じ形の呼び口
	 */
	static final class ItemData extends AbstractTableData {

		static void setInsertSqlData (InsertBuilder builder, Data req, Column...excludeColumns) {
			setInsertData(builder, Item.instance(), req, excludeColumns);
		}

		static void setUpdateSqlData (UpdateBuilder builder, Data req, Column...excludeColumns) {
			setUpdateData(builder, Item.instance(), req, excludeColumns);
		}

	}

	/**
	 * ふつうの列と日時の列を全部入れた要求
	 *
	 * @return	要求
	 */
	private static Data forgedRequest () {

		Data req = new Data();
		req.put("id", 99L);
		req.put("name", "n");
		req.put("note", "memo");
		req.put("created_at", FORGED);
		req.put("updated_at", FORGED);
		req.put("deleted_at", FORGED);
		return req;

	}

	/**
	 * SET 句（WHERE の前まで）
	 *
	 * @param builder	UpdateBuilder
	 * @return	SET 句
	 */
	private static String setClause (UpdateBuilder builder) {

		String sql = builder.sql();
		int where = sql.indexOf("WHERE");
		return where < 0 ? sql : sql.substring(0, where);

	}

	@Test
	@DisplayName("更新：要求の作成・更新・削除の日時と主キーは SET に入らず、ふつうの列だけが入る")
	void updateSkipsTimestampColumns () {

		UpdateBuilder builder = SQL.update(Item.instance());
		ItemData.setUpdateSqlData(builder, forgedRequest());
		builder.where(Item.id.eq(1L));

		String set = setClause(builder);
		assertTrue(set.contains("name") && set.contains("note"), set);
		assertFalse(set.contains("created_at"), set);
		assertFalse(set.contains("updated_at"), set);
		assertFalse(set.contains("deleted_at"), set);
		assertFalse(set.contains("`id`") || set.contains("\"id\""), set);
		assertEquals(List.of("n", "memo", 1L), builder.params(), builder.sql());

	}

	@Test
	@DisplayName("更新：先に builder.set(updated_at, now()) した値は、要求の値で上書きされない")
	void updateKeepsExplicitTimestamp () {

		UpdateBuilder builder = SQL.update(Item.instance());
		builder.set(Item.updated_at, Dsl.now());
		ItemData.setUpdateSqlData(builder, forgedRequest());
		builder.where(Item.id.eq(1L));

		String set = setClause(builder);
		assertTrue(set.matches("(?s).*updated_at\\W*\\s*=\\s*(now|NOW|CURRENT_TIMESTAMP).*"), set);
		assertFalse(builder.params().contains(FORGED), builder.params().toString());
		assertEquals(List.of("n", "memo", 1L), builder.params(), builder.sql());

	}

	@Test
	@DisplayName("更新：excludeColumns で渡した列は、これまでどおり外れる")
	void updateHonorsExcludeColumns () {

		UpdateBuilder builder = SQL.update(Item.instance());
		ItemData.setUpdateSqlData(builder, forgedRequest(), Item.note);
		builder.where(Item.id.eq(1L));

		String set = setClause(builder);
		assertTrue(set.contains("name"), set);
		assertFalse(set.contains("note"), set);
		assertEquals(List.of("n", 1L), builder.params(), builder.sql());

	}

	@Test
	@DisplayName("登録：要求の日時と主キーは入らない（これまでどおり）")
	void insertSkipsTimestampColumns () {

		InsertBuilder builder = SQL.insert(Item.instance());
		ItemData.setInsertSqlData(builder, forgedRequest());

		String sql = builder.sql();
		assertTrue(sql.contains("name") && sql.contains("note"), sql);
		assertFalse(sql.contains("created_at"), sql);
		assertFalse(sql.contains("updated_at"), sql);
		assertFalse(sql.contains("deleted_at"), sql);
		assertEquals(List.of("n", "memo"), builder.params(), sql);

	}

}
