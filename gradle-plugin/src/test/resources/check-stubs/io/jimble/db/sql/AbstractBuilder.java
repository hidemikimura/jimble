package io.jimble.db.sql;

public abstract class AbstractBuilder<E> {
	public abstract E apply (io.jimble.util.data.Data data);
}
