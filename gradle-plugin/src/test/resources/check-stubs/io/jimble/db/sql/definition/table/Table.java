package io.jimble.db.sql.definition.table;

import io.jimble.db.internal.sql.query.from.IFrom;

public class Table implements IFrom {
	public Table as (String alias) { return this; }
	public Table forceIndex (String... names) { return this; }
}
