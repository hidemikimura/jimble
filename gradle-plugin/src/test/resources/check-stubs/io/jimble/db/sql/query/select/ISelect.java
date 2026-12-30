package io.jimble.db.sql.query.select;

import io.jimble.db.sql.query.where.IWhere;

public interface ISelect {
	default IWhere eq (Object value) { return null; }
	default IWhere not (Object value) { return null; }
}
