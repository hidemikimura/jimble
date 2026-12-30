package io.jimble.db.sql.definition.column;

import io.jimble.db.sql.SelectBuilder;
import io.jimble.db.sql.query.where.IWhere;

public class Column {
	public Column as (String alias) { return this; }
	public IWhere eq (Object value) { return null; }
	public IWhere not (Object value) { return null; }
	public IWhere is_null () { return null; }
	public IWhere is_not_null () { return null; }
	public IWhere gt (Object value) { return null; }
	public IWhere in (SelectBuilder select) { return null; }
	public IWhere in (java.util.Collection<?> values) { return null; }
}
