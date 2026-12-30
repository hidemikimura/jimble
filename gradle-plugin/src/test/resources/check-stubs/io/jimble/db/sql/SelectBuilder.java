package io.jimble.db.sql;

import io.jimble.db.sql.definition.table.Table;
import io.jimble.db.sql.query.where.IWhere;
import io.jimble.util.data.Data;

public class SelectBuilder extends AbstractBuilder<SelectBuilder> {
	public SelectBuilder from (Object table) { return this; }
	public SelectBuilder left (Object table) { return this; }
	public SelectBuilder inner (Object table) { return this; }
	public SelectBuilder copy () { return this; }
	public SelectBuilder clearWhere () { return this; }
	public SelectBuilder where (Data where) { return this; }
	public SelectBuilder on (IWhere where) { return this; }
	public SelectBuilder where (IWhere... where) { return this; }
	public SelectBuilder limit (long limit) { return this; }
	public SelectBuilder offset (long offset) { return this; }
	public SelectBuilder forUpdate () { return this; }
	@Override
	public SelectBuilder apply (Data data) { return this; }
}
