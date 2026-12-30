package io.jimble.util.data;

public class Data extends java.util.LinkedHashMap<String, Object> {
	public String getString (String key) { return null; }
	public Boolean getBooleanObject (String key) { return null; }
	public java.time.LocalDate getDate (String key) { return null; }
	public Object getObject (String key) { return null; }
	public Data getData (String key) { return null; }
	public Data getData (io.jimble.db.sql.definition.table.Table table) { return null; }
	public String getString (io.jimble.db.sql.definition.column.Column column) { return null; }
	public long getLong (String key) { return 0; }
	public long getLong (io.jimble.db.sql.definition.column.Column column) { return 0; }
	public <T> T getObject (io.jimble.db.sql.definition.column.Column column) { return null; }
	public Data putData (String key, Object value) { return this; }
}
