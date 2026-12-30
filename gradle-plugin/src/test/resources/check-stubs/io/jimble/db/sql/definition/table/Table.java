package io.jimble.db.sql.definition.table;

public class Table {
	public Table as (String alias) { return this; }
	public Table forceIndex (String... names) { return this; }
}
