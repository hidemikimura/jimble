package io.jimble.db.sql;

import io.jimble.util.data.Data;

public class UpdateBuilder extends AbstractBuilder<UpdateBuilder> {
	public UpdateBuilder setRow (Data row) { return this; }
	public UpdateBuilder setRow (Data row, Object... allowed) { return this; }
	@Override
	public UpdateBuilder apply (Data data) { return this; }
}
