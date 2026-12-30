package io.jimble.db.generator.data;

import io.jimble.util.data.Data;
import io.jimble.db.sql.InsertBuilder;
import io.jimble.db.sql.UpdateBuilder;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.table.Table;

import java.math.BigDecimal;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;

/**
 * table data
 */
public abstract class AbstractTableData extends Data {

	/* 要求から入れない列名一覧（作成・更新・削除の日時。登録でも更新でも外す） */
	private static final Set<String> excludeColumnNameSet = Set.of("created_at", "updated_at", "deleted_at");

	/**
	 * insert用データを設定する
	 *
	 * @param builder			InsertBuilder
	 * @param table				テーブル
	 * @param req				リクエスト
	 * @param excludeColumns	除外列
	 */
	protected static void setInsertData (InsertBuilder builder, Table table, Data req, Column...excludeColumns) {

		Set<String> excludeColumnSet = toNameSet(excludeColumns);

		for (Column column : table.getColumnList()) {

			if (isSkipped(column, excludeColumnSet)) {
				continue;
			}

			if (req.containsKey(column)) {
				builder.value(column, getData(req, column));
			}

		}

	}

	/**
	 * update用データを設定する
	 *
	 * <p>
	 * 主キーと作成・更新・削除の日時の列（{@code created_at}・{@code updated_at}・{@code deleted_at}）は、
	 * 要求に入っていても入れない（3.0.3 から。3.0.2 までは日時の列を入れていた）。
	 * 日時を書くなら、呼ぶ前か後に {@code builder.set(列, 値)} で明示して入れる（その値はそのまま残る）。
	 * </p>
	 *
	 * @param builder			UpdateBuilder
	 * @param table				テーブル
	 * @param req				リクエスト
	 * @param excludeColumns	除外列
	 */
	protected static void setUpdateData (UpdateBuilder builder, Table table, Data req, Column...excludeColumns) {

		Set<String> excludeColumnSet = toNameSet(excludeColumns);

		for (Column column : table.getColumnList()) {

			if (isSkipped(column, excludeColumnSet)) {
				continue;
			}

			if (req.containsKey(column)) {
				builder.set(column, getData(req, column));
			}

		}

	}

	/**
	 * 要求から入れない列か
	 *
	 * @param column			列
	 * @param excludeColumnSet	呼び出し側が外す列名
	 * @return	入れないなら true
	 */
	private static boolean isSkipped (Column column, Set<String> excludeColumnSet) {

		return column.isPrimaryKey()
			|| excludeColumnNameSet.contains(column.name())
			|| excludeColumnSet.contains(column.name());

	}

	/**
	 * 列の名前の集合にする
	 *
	 * @param columns	列
	 * @return	列名の集合（無ければ空）
	 */
	private static Set<String> toNameSet (Column...columns) {

		if (columns == null || columns.length == 0) {
			return Set.of();
		}

		Set<String> names = new HashSet<>();
		for (Column column : columns) {
			names.add(column.name());
		}
		return names;

	}

	/**
	 * データを取得する
	 *
	 * @param req		リクエスト
	 * @param column	列
	 * @return	データ
	 */
	private static Object getData (Data req, Column column) {

		if (long.class.equals(column.clazz())) {
			return req.getLongObject(column);
		} else if (int.class.equals(column.clazz())) {
			return req.getIntObject(column);
		} else if (double.class.equals(column.clazz())) {
			return req.getDoubleObject(column);
		} else if (BigDecimal.class.equals(column.clazz())) {
			return req.getBigDecimalObject(column);
		} else if (boolean.class.equals(column.clazz())) {
			return req.getBooleanObject(column);
		} else if (Date.class.equals(column.clazz())) {
			return req.getDate(column);
		} else if (String.class.equals(column.clazz())) {
			return req.getString(column);
		} else if (Data.class.equals(column.clazz())) {
			return req.getData(column);
		}

		return req.getObject(column);

	}

}
