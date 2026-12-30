package io.jimble.db;

public final class Tx implements AutoCloseable {
	public void commit () {}
	public void checkpoint () {}
	public void rollback () {}
	public boolean isJoined () { return false; }
	@Override
	public void close () {}
}
