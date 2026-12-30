package io.jimble.db;

import io.jimble.db.sql.AbstractBuilder;
import io.jimble.db.sql.SelectTemplate;
import io.jimble.util.data.Data;

import java.util.List;
import java.util.Optional;

public class DB {
	public Tx begin () { return null; }
	public void transaction (TxBody body) {}
	public int execute (Object sql) { return 0; }
	public Optional<Data> select (AbstractBuilder<?> builder) { return null; }
	public Optional<Data> select (String sql, Object... params) { return null; }
	public Optional<Data> selectCached (AbstractBuilder<?> builder) { return null; }
	public List<Data> selectList (AbstractBuilder<?> builder) { return null; }
	public List<Data> selectList (String sql, Object... params) { return null; }
	public Optional<Data> select (SelectTemplate template) { return null; }
	public int delete (AbstractBuilder<?> builder) { return 0; }
	public void insert (AbstractBuilder<?> builder) {}
	public int update (AbstractBuilder<?> builder) { return 0; }

	public interface TxBody {
		void run (Tx tx) throws Exception;
	}
}
