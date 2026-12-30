package io.jimble.db;

public class DB {
	public Tx begin () { return null; }
	public void transaction (TxBody body) {}
	public int execute (Object sql) { return 0; }

	public interface TxBody {
		void run (Tx tx) throws Exception;
	}
}
