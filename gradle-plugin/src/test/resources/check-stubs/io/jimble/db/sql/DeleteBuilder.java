package io.jimble.db.sql;

import io.jimble.util.data.Data;

public class DeleteBuilder extends AbstractBuilder<DeleteBuilder> {
	public DeleteBuilder allRows () { return this; }
	public DeleteBuilder where (io.jimble.db.sql.query.where.IWhere... where) { return this; }
	@Override
	public DeleteBuilder apply (Data data) { return this; }
}
