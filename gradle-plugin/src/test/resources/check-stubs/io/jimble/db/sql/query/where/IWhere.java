package io.jimble.db.sql.query.where;

public interface IWhere {
	default IWhere and (IWhere where) { return this; }
}
