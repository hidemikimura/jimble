package io.jimble.db.internal.sql.query.where.condition;

import io.jimble.db.internal.sql.query.parameter.Parameter;

import io.jimble.db.dialect.SqlWriter;
import io.jimble.db.sql.SelectBuilder;
import io.jimble.db.sql.query.dsl.IDsl;
import io.jimble.db.sql.query.select.ISelect;

/**
 * exists / not exists
 */
public class Exists implements ICondition {

	/* 値 */
	private final Object value;

	/* NOT EXISTS か */
	private final boolean negated;

	/**
	 * コンストラクタ
	 *
	 * @param value		値
	 * @param negated	NOT EXISTS なら true
	 */
	public Exists(Object value, boolean negated) {

		this.value = value;
		this.negated = negated;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void conditionSql (SqlWriter sb) {

		sb.append(negated ? " NOT EXISTS (" : " EXISTS (");
		if (value instanceof SelectBuilder selectBuilder) {
			sb.subquery(selectBuilder);
		} else if (value instanceof IDsl dsl) {
			dsl.dslSql(sb);
		} else if (value instanceof ISelect select) {
			select.selectSql(sb);
		} else {
			sb.append("?");
		}
		sb.append(")");

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public boolean hasParameter() {

		if (value instanceof SelectBuilder) {
			/*
			 * <b>ここでサブクエリのパラメータを組み立てない</b>（D-296）。呼ぶ側は true なら getParameter() を足すだけで、
			 * 空のリストは平らにするときに消える。組み立てて空か確かめていたので、サブクエリのパラメータを2回作り、
			 * 入れ子になるたびに倍になっていた
			 */
			return true;
		} else if (value instanceof IDsl dsl) {
			return dsl.hasParameter();
		} else if (value instanceof ISelect select) {
			return select.hasParameter();
		} else {
			return true;
		}

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public Object getParameter() {

		if (value instanceof SelectBuilder selectBuilder) {
			return selectBuilder.params();
		} else if (value instanceof IDsl dsl) {
			return dsl.getParameter();
		} else if (value instanceof ISelect select) {
			return select.getParameter();
		} else {
			return Parameter.single(value);
		}

	}

}
