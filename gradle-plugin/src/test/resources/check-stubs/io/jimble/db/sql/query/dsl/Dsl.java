package io.jimble.db.sql.query.dsl;

import io.jimble.db.sql.SelectBuilder;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.query.select.ISelect;
import io.jimble.db.sql.query.where.IWhere;

public class Dsl {
	public static IWhere exists (SelectBuilder select) { return null; }
	public static IWhere notExists (SelectBuilder select) { return null; }
	public static IWhere anyOf (IWhere... wheres) { return null; }
	public static IWhere allOf (IWhere... wheres) { return null; }
	public static Column count () { return null; }
	public static Column lower (Object value) { return null; }
	public static ISelect coalesce (Object... values) { return null; }
}
