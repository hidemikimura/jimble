package io.jimble.db;

public final class Tx implements AutoCloseable {
	public void commit () {}
	@Override
	public void close () {}
}
