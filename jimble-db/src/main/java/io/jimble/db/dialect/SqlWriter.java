package io.jimble.db.dialect;

import io.jimble.db.internal.sql.select.SelectAccess;
import io.jimble.db.sql.SelectBuilder;
import io.jimble.util.data.definition.IColumn;
import io.jimble.util.data.definition.ITable;

import java.util.ArrayList;
import java.util.List;

/**
 * SQL の書き出し先（要件 F-D-30）
 *
 * <p>
 * <b>{@link StringBuilder} に方言を添えただけのもの。</b>
 * SQL を組み立てるメソッドは全部これを受け取る。
 * </p>
 *
 * <p>
 * 引数を2つ（{@code StringBuilder} と {@link Dialect}）にせず1つにまとめたのは、
 * <b>組み立てる側が方言を持ち回らずに済む</b>ためである。
 * {@code append} は {@link StringBuilder} と同じ形にしてあるので、
 * 既存の組み立てコードはそのまま動く。
 * </p>
 */
public final class SqlWriter {

	/* 書き出し先 */
	private final StringBuilder sb;

	/* 方言 */
	private final Dialect dialect;

	/* 書いた副問い合わせの中の表（副問い合わせを書くまで作らない。3.3.0） */
	private List<ITable> subqueryTables = null;

	/* 中の表が分からない FROM の副問い合わせを書いたか（入れ子の中も含む。3.3.0） */
	private boolean unknownSource = false;

	/* SELECT 句に値を含む FROM の副問い合わせを書いたか（3.3.0） */
	private boolean sourceValues = false;

	/**
	 * コンストラクタ
	 *
	 * @param sb		書き出し先
	 * @param dialect	方言
	 */
	public SqlWriter (StringBuilder sb, Dialect dialect) {

		this.sb = sb;
		this.dialect = dialect == null ? Dialects.defaultDialect() : dialect;

	}

	/**
	 * コンストラクタ
	 *
	 * @param dialect	方言
	 */
	public SqlWriter (Dialect dialect) {

		this(new StringBuilder(), dialect);

	}

	/**
	 * 方言
	 *
	 * @return	方言
	 */
	public Dialect dialect () {

		return dialect;

	}

	/**
	 * 書き出し先そのもの
	 *
	 * <p>方言を知らなくてよい細かい組み立てに使う。</p>
	 *
	 * @return	書き出し先
	 */
	public StringBuilder builder () {

		return sb;

	}

	// region append（StringBuilder と同じ形）

	/**
	 * 足す
	 *
	 * @param value	値
	 * @return	自分
	 */
	public SqlWriter append (String value) {

		sb.append(value);
		return this;

	}

	/**
	 * 足す
	 *
	 * @param value	値
	 * @return	自分
	 */
	public SqlWriter append (char value) {

		sb.append(value);
		return this;

	}

	/**
	 * 足す
	 *
	 * @param value	値
	 * @return	自分
	 */
	public SqlWriter append (int value) {

		sb.append(value);
		return this;

	}

	/**
	 * 足す
	 *
	 * @param value	値
	 * @return	自分
	 */
	public SqlWriter append (long value) {

		sb.append(value);
		return this;

	}

	/**
	 * 足す
	 *
	 * @param value	値
	 * @return	自分
	 */
	public SqlWriter append (Object value) {

		sb.append(value);
		return this;

	}

	/**
	 * 長さ
	 *
	 * @return	長さ
	 */
	public int length () {

		return sb.length();

	}

	/**
	 * 長さを詰める
	 *
	 * @param length	長さ
	 */
	public void setLength (int length) {

		sb.setLength(length);

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public String toString () {

		return sb.toString();

	}

	// endregion

	// region 副問い合わせ（3.3.0）

	/**
	 * 副問い合わせを書く（括弧は付けない）
	 *
	 * <p>
	 * <b>中の表を覚えておく。</b>SQL 結果キャッシュは、副問い合わせの中の表が書き換わったときにも消さなければならない。
	 * 副問い合わせは WHERE・HAVING・ON・SELECT 句のどこにでも置けるので、部品をたどり直さず、書くところで拾う。
	 * </p>
	 *
	 * @param select	副問い合わせ
	 * @return	自分
	 */
	public SqlWriter subquery (SelectBuilder select) {

		return subquery(select, select.sql(dialect));

	}

	/**
	 * FROM の副問い合わせを書く（括弧は付けない）
	 *
	 * @param select	副問い合わせ（組み立てたもの）
	 * @param sql		字面
	 * @param known		中の FROM の表が分かるか
	 * @return	自分
	 */
	public SqlWriter subquerySource (SelectBuilder select, String sql, boolean known) {

		unknownSource |= !known;
		sourceValues |= !SelectAccess.cacheable(select);
		return subquery(select, sql);

	}

	private SqlWriter subquery (SelectBuilder select, String sql) {

		sb.append(sql);

		unknownSource |= SelectAccess.unknownSource(select);

		addSubqueryTables(select.tableList());
		addSubqueryTables(SelectAccess.subqueryTables(select));

		return this;

	}

	/**
	 * 別の書き出し先に書いた副問い合わせの表を引き継ぐ（いったん別に書いてから足すとき）
	 *
	 * @param other	別の書き出し先
	 */
	public void inheritSubqueries (SqlWriter other) {

		unknownSource |= other.unknownSource;
		addSubqueryTables(other.subqueryTables());

	}

	/**
	 * 中の表が分からない FROM の副問い合わせを書いたか（入れ子の中も含む）。書いていれば、結果をキャッシュできない
	 *
	 * @return	書いていれば true
	 */
	public boolean unknownSource () {

		return unknownSource;

	}

	/**
	 * SELECT 句に値を含む FROM の副問い合わせを書いたか。
	 * 書いていれば、同じ字面でも値で列の型が変わるので、結果の列の読み方を覚えられない
	 *
	 * @return	書いていれば true
	 */
	public boolean sourceValues () {

		return sourceValues;

	}

	/**
	 * 書いた副問い合わせの中の表（入れ子の中も含む）
	 *
	 * @return	表。副問い合わせを書いていなければ空
	 */
	public List<ITable> subqueryTables () {

		return subqueryTables == null ? List.of() : List.copyOf(subqueryTables);

	}

	private void addSubqueryTables (List<ITable> tables) {

		// null は、sql(...) を上書きしたビルダー（中の表は分からない）
		if (tables == null || tables.isEmpty()) {
			return;
		}
		if (subqueryTables == null) {
			subqueryTables = new ArrayList<>();
		}
		subqueryTables.addAll(tables);

	}

	// endregion

	// region 方言に聞くもの

	/**
	 * 識別子を囲んで足す
	 *
	 * @param name	名前
	 * @return	自分
	 */
	public SqlWriter identifier (String name) {

		dialect.identifier(sb, name);
		return this;

	}

	/**
	 * テーブル修飾つきの列を足す
	 *
	 * <p>テーブル名が空なら列だけ。</p>
	 *
	 * @param table		テーブル名
	 * @param column	列名
	 * @return	自分
	 */
	public SqlWriter qualified (String table, String column) {

		if (table != null && !table.isEmpty()) {
			dialect.identifier(sb, table);
			sb.append('.');
		}

		dialect.identifier(sb, column);

		return this;

	}

	/**
	 * テーブル修飾つきの列を足す
	 *
	 * @param column	列
	 * @return	自分
	 */
	public SqlWriter qualified (IColumn column) {

		ITable table = column.table();

		return qualified(table == null ? null : table.name(), column.name());

	}

	/**
	 * 関数名を足す
	 *
	 * @param function	関数
	 * @return	自分
	 */
	public SqlWriter function (SqlFunction function) {

		sb.append(dialect.function(function));
		return this;

	}

	/**
	 * その製品では書けないと伝える
	 *
	 * @param feature	書けないもの
	 * @return	例外
	 */
	public DialectException unsupported (String feature) {

		return dialect.unsupported(feature);

	}

	// endregion

}
