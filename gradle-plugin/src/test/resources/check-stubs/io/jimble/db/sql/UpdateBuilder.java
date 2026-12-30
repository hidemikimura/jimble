package io.jimble.db.sql;

import io.jimble.util.data.Data;

public class UpdateBuilder extends AbstractBuilder<UpdateBuilder> {
	public UpdateBuilder setRow (Data row) { return this; }
	public UpdateBuilder setRow (Data row, Object... allowed) { return this; }
	public UpdateBuilder set (Object column, Object value) { return this; }
	public UpdateBuilder where (io.jimble.db.sql.query.where.IWhere... where) { return this; }
	@Override
	public UpdateBuilder apply (Data data) { return this; }
}
