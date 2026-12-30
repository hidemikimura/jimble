package io.jimble.db.internal.sql.query.from;

import io.jimble.db.sql.query.where.IWhere;

public interface IFrom {
	default IFrom inner (IFrom from) { return this; }
	default IFrom left (IFrom from) { return this; }
	default IFrom on (IWhere... where) { return this; }
}
