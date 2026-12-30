package io.jimble.db.sql.query.where;

public interface IWhere {
	default IWhere and (IWhere where) { return this; }
	default IWhere or (IWhere where) { return this; }
}
