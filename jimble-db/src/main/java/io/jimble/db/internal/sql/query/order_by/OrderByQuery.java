package io.jimble.db.internal.sql.query.order_by;

import io.jimble.db.dialect.SqlWriter;
import io.jimble.db.sql.definition.column.TemporaryColumn;
import io.jimble.db.sql.query.select.ISelect;

/**
 * order by
 */
public class OrderByQuery implements IOrderBy {

	/* ISelect */
	private ISelect select = null;

	/* order */
	private String order = "ASC";

	/**
	 * コンストラクタ
	 *
	 * @param select	ISelect
	 */
	public OrderByQuery(ISelect select) {

		this.select = select;

	}

	/**
	 * コンストラクタ
	 *
	 * @param order	order
	 */
	public OrderByQuery(String order) {

		this.select = new TemporaryColumn("", order);

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IOrderBy asc() {

		this.order = "ASC";
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IOrderBy desc() {

		this.order = "DESC";
		return this;

	}

	/**
	 * 並べる対象（キーセットのページングがキーの列を知るのに使う。3.1.0）
	 *
	 * @return	並べる対象
	 */
	public ISelect select () {

		return this.select;

	}

	/**
	 * 降順か（3.1.0）
	 *
	 * @return	DESC なら true
	 */
	public boolean isDescending () {

		return "DESC".equals(this.order);

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void orderBySql (SqlWriter sb) {

		this.select.selectSql(sb);
		sb.append(" ");
		sb.append(this.order);

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public boolean hasParameter() {

		return this.select.hasParameter();

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public Object getParameter() {

		return this.select.getParameter();

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void collectParameters (java.util.List<Object> out) {

		// 継承したクラスは hasParameter / getParameter を上書きしているかもしれないので、既定の形で集める
		if (getClass() != OrderByQuery.class) {
			io.jimble.db.sql.query.ParameterSource.collectByGetParameter(this, out);
			return;
		}

		this.select.collectParameters(out);

	}

}
