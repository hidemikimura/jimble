package io.jimble.db.sql.query.where;

import io.jimble.db.dialect.SqlWriter;
import io.jimble.db.internal.sql.query.parameter.ColumnValueCheck;
import io.jimble.db.internal.sql.query.parameter.Parameter;
import io.jimble.db.sql.query.dsl.IDsl;
import io.jimble.db.sql.query.select.ISelect;
import io.jimble.util.data.definition.IColumn;
import io.jimble.db.internal.sql.query.where.condition.*;

import java.util.ArrayList;
import java.util.List;

/**
 * where
 */
public class WhereQuery implements IWhere {

	/* whereリスト */
	private final List<IWhere> whereList = new ArrayList<>();

	/**
	 * コンストラクタ
	 *
	 * @param where	IWhere
	 */
	public WhereQuery (IWhere where) {

		whereList.add(new WhereQueryInner().left(where));

	}

	/**
	 * コンストラクタ
	 *
	 * @param dsl	IDsl
	 */
	public WhereQuery (IDsl dsl) {

		/*
		 * <b>左辺に置く。</b>前は right に入れていたので、
		 * そのあとの比較（{@code ge} など）が right を上書きして<b>式が消えていた</b>
		 * （{@code HAVING ( >= ?)} が出ていた。D-135）。
		 */
		whereList.add(new WhereQueryInner().leftExpression(dsl));

	}

	/**
	 * 式を左辺に置いた条件を作る
	 *
	 * <p>
	 * <b>集計（{@code SUM(...)}）や関数を {@code HAVING} や {@code CASE WHEN} の
	 * 左辺にするためにある。</b>
	 * </p>
	 *
	 * <p>
	 * <b>コンストラクタにしていないのは、{@link io.jimble.db.sql.definition.column.Column} が
	 * {@link IWhere} と {@link ISelect} の両方である</b>ためである。
	 * 引数で選ぶ形にすると {@code new WhereQuery(column)} がどちらとも付かなくなる。
	 * </p>
	 *
	 * @param select	式
	 * @return	条件
	 */
	public static WhereQuery ofExpression (ISelect select) {

		WhereQuery query = new WhereQuery();
		query.whereList.add(new WhereQueryInner().leftExpression(select));

		return query;

	}

	/**
	 * 左辺の無い条件（{@code EXISTS (...)} / {@code NOT EXISTS (...)}）を作る（3.3.0）
	 *
	 * @param select	副問い合わせ
	 * @param negated	{@code NOT EXISTS} なら true
	 * @return	条件
	 * @see io.jimble.db.sql.query.dsl.Dsl#exists(io.jimble.db.sql.SelectBuilder)
	 */
	public static WhereQuery ofExists (io.jimble.db.sql.SelectBuilder select, boolean negated) {

		if (select == null) {
			throw new io.jimble.db.sql.SqlBuildException(
				"Dsl." + (negated ? "notExists" : "exists") + "(...) に null が渡されました。副問い合わせ（SQL.select(...)）を渡してください");
		}

		WhereQueryInner inner = new WhereQueryInner();
		inner.exists(select, negated);

		WhereQuery query = new WhereQuery();
		query.whereList.add(inner);

		return query;

	}

	/**
	 * コンストラクタ（{@link #ofExpression} 用）
	 */
	private WhereQuery () {
	}

	/* 結合演算子 */
	private String logicalOperator = null;

	/**
	 * 結合演算子
	 *
	 * @param logicalOperator	結合演算子
	 */
	public WhereQuery logicalOperator (String logicalOperator) {

		this.logicalOperator = logicalOperator;
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere and(IWhere where) {

		whereList.add(new WhereQueryInner().left(where));
		whereList.getLast().and(null);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere or(IWhere where) {

		whereList.add(new WhereQueryInner().left(where));
		whereList.getLast().or(null);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere eq(Object value) {

		whereList.getLast().eq(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere not(Object value) {

		whereList.getLast().not(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere gt(Object value) {

		whereList.getLast().gt(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere lt(Object value) {

		whereList.getLast().lt(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere ge(Object value) {

		whereList.getLast().ge(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere le(Object value) {

		whereList.getLast().le(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere is_null() {

		whereList.getLast().is_null();
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere is_not_null() {

		whereList.getLast().is_not_null();
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere between(Object value1, Object value2) {

		whereList.getLast().between(value1, value2);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere like(Object value) {

		whereList.getLast().like(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere not_like(Object value) {

		whereList.getLast().not_like(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere contains(Object value) {

		whereList.getLast().contains(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere starts_with(Object value) {

		whereList.getLast().starts_with(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere ends_with(Object value) {

		whereList.getLast().ends_with(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere in(Object value) {

		whereList.getLast().in(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere not_in(Object value) {

		whereList.getLast().not_in(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IWhere exists(Object value) {

		whereList.getLast().exists(value);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public String logicalOperator() {

		return logicalOperator;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void whereSql (SqlWriter sb) {

		/*
		 * <b>AND と OR が入れ替わるところで、それまでを括弧で包む</b>（D-223）。
		 * かつては平らに並べるだけだったので、{@code a.or(b).and(c)} が {@code a OR b AND c}
		 * ＝ {@code a OR (b AND c)} になり、読んだとおりの {@code (a OR b) AND c} ではなかった。
		 * 「公開、または自分のもの」に「自分のテナント」を足したつもりが、<b>ほかのテナントの公開データまで返った</b>
		 */
		int changes = 0;
		String previous = null;

		for (int i = 1; i < whereList.size(); i++) {
			String operator = connector(whereList.get(i));
			if (operator != null) {
				if (previous != null && !previous.equalsIgnoreCase(operator)) {
					changes++;
				}
				previous = operator;
			}
		}

		for (int i = 0; i < changes; i++) {
			sb.append("(");
		}

		previous = null;

		for (int i = 0; i < whereList.size(); i++) {

			String operator = i == 0 ? null : connector(whereList.get(i));

			if (operator != null && previous != null && !previous.equalsIgnoreCase(operator)) {
				sb.append(")");
			}

			whereList.get(i).whereSql(sb);

			if (operator != null) {
				previous = operator;
			}

		}

	}

	/**
	 * 前とつなぐ演算子（AND / OR。無ければ null）
	 */
	private static String connector (IWhere where) {

		if (where instanceof WhereQueryInner inner) {
			String operator = inner.logicalOperator();
			return operator == null || operator.isEmpty() ? null : operator;
		}

		return null;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public boolean hasParameter() {

		for (IWhere where : whereList) {
			if (where.hasParameter()) {
				return true;
			}
		}

		return false;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public Object getParameter() {

		List<Object> params = new ArrayList<>();
		for (IWhere where : whereList) {
			if (where.hasParameter()) {
				params.add(where.getParameter());
			}
		}
		return params;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void collectParameters (List<Object> out) {

		// 継承したクラスは hasParameter / getParameter を上書きしているかもしれないので、既定の形で集める
		if (getClass() != WhereQuery.class) {
			io.jimble.db.sql.query.ParameterSource.collectByGetParameter(this, out);
			return;
		}

		for (IWhere where : whereList) {
			where.collectParameters(out);
		}

	}

	/**
	 * {@inheritDoc}
	 *
	 * <p>
	 * <b>この括弧の中に OR があれば、中身をまるごと捨てる。</b>
	 * {@code a = 1 OR b = 2} から {@code a = 1} だけを取り出すと、
	 * 「a = 1 の行に絞り込めている」と読み違える。
	 * </p>
	 */
	@Override
	public void terms (WhereTerms terms) {

		WhereTerms group = new WhereTerms();

		for (IWhere where : whereList) {
			where.terms(group);
		}

		if (group.hasOr()) {
			return;
		}

		terms.addAll(group.terms());

	}

	/**
	 * where
	 */
	static class WhereQueryInner implements IWhere {

		/* AND,OR */
		private String logicalOperator = null;

		/* left */
		private IWhere left = null;

		/*
		 * 左辺の式（集計・関数・CASE など）。
		 *
		 * <b>列ではないものを左辺に置くために要る。</b>
		 * 前はこれが無く、式は right に入れていたので、
		 * <b>そのあとの比較（{@code ge} など）が right を上書きして式が消えた</b>——
		 * {@code HAVING ( >= ?)} という<b>壊れた SQL が例外も無く組み上がっていた</b>（D-135）。
		 */
		private Object leftExpression = null;

		/* right */
		private Object right = null;

		/**
		 * left
		 *
		 * @param left	IWhere
		 * @return	IWhere
		 */
		public IWhere left (IWhere left) {

			this.left = left;
			return this;

		}

		/**
		 * right
		 *
		 * @param right IDsl
		 * @return  IWhere
		 */
		public IWhere right (IDsl right) {

			this.right = right;
			return this;

		}

		/**
		 * 左辺に式を置く
		 *
		 * @param expression	式（{@link IDsl} か {@link ISelect}）
		 * @return  IWhere
		 */
		public IWhere leftExpression (Object expression) {

			this.leftExpression = expression;
			return this;

		}

		/*
		 * null との比較は例外にする（要件 D-194）。
		 * 「= NULL」「<> NULL」はどの行にも当たらない（SQL の NULL は比べられない）。1.5 は警告だった。
		 */
		private static io.jimble.db.sql.SqlBuildException nullComparison (String op, String alternative) {

			return new io.jimble.db.sql.SqlBuildException(
				op + "(null) は「" + ("eq".equals(op) ? "= NULL" : "<> NULL") + "」になり、どの行にも当たりません。"
					+ alternative + " を使ってください" + io.jimble.util.internal.Docs.see("sql"));

		}

		/**
		 * 比較を置く
		 *
		 * <p>
		 * <b>2つ目の比較は例外にする（要件 D-190）。</b>
		 * 1.4 までは上書きしていたので、{@code col.ge(1).le(9)} は
		 * <b>黙って {@code col <= 9} だけになっていた</b>。
		 * 範囲は {@code between}、別の条件は {@code and(...)} で書く。
		 * </p>
		 *
		 * @param condition	比較
		 */
		private void setRight (Object condition) {

			if (this.right != null) {
				throw new io.jimble.db.sql.SqlBuildException(
					"1つの条件に比較は1つだけです（2つ目が前のを上書きしていました）。"
						+ "範囲は between(a, b)、別の条件は and(列.比較(...)) で書いてください");
			}
			this.right = condition;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere and(IWhere where) {

			this.logicalOperator = "AND";
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere or(IWhere where) {

			this.logicalOperator = "OR";
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere eq(Object value) {

			if (value == null) {
				throw nullComparison("eq", "is_null()");
			}
			setRight(new Eq(ColumnValueCheck.single(this.left, value)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere not(Object value) {

			if (value == null) {
				throw nullComparison("not", "is_not_null()");
			}
			setRight(new Not(ColumnValueCheck.single(this.left, value)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere gt(Object value) {

			setRight(new Gt(ColumnValueCheck.single(this.left, value)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere lt(Object value) {

			setRight(new Lt(ColumnValueCheck.single(this.left, value)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere ge(Object value) {

			setRight(new Ge(ColumnValueCheck.single(this.left, value)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere le(Object value) {

			setRight(new Le(ColumnValueCheck.single(this.left, value)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere is_null() {

			setRight(new IsNull());
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere is_not_null() {

			setRight(new IsNotNull());
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere between(Object value1, Object value2) {

			setRight(new BetWeen(ColumnValueCheck.single(this.left, value1), ColumnValueCheck.single(this.left, value2)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere like(Object value) {

			setRight(new Like(value));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere not_like(Object value) {

			setRight(new NotLike(value));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere contains(Object value) {

			setRight(new Contains(value));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere starts_with(Object value) {

			setRight(new StartsWith(value));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere ends_with(Object value) {

			setRight(new EndsWith(value));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere in(Object value) {

			setRight(new In(ColumnValueCheck.list(this.left, value)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere not_in(Object value) {

			setRight(new NotIn(ColumnValueCheck.list(this.left, value)));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IWhere exists(Object value) {

			// FreeSQL だけは通す（new FreeSQL("NOT") を左に置いた NOT EXISTS は 3.2.0 までも正しい SQL だった）
			if (this.left != null || (this.leftExpression != null && !(this.leftExpression instanceof io.jimble.db.sql.query.dsl.FreeSQL))) {
				throw new io.jimble.db.sql.SqlBuildException(
					"列や式に exists(...) は付けられません（EXISTS に左辺はありません）。"
						+ "Dsl.exists(副問い合わせ) を使い、外の表との結びつきは副問い合わせの where に書いてください"
						+ io.jimble.util.internal.Docs.see("sql"));
			}
			return exists(value, false);

		}

		/**
		 * 左辺の無い EXISTS / NOT EXISTS を置く
		 */
		private IWhere exists (Object value, boolean negated) {

			setRight(new Exists(value, negated));
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public String logicalOperator() {

			return logicalOperator;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public void whereSql (SqlWriter sb) {

			if (this.logicalOperator != null && !this.logicalOperator.isEmpty()) {
				sb.append(" ");
				sb.append(this.logicalOperator);
			}

			if (this.leftExpression != null) {

				/*
				 * <b>空白を足さない。</b>足すと {@code Dsl.regexp(...)} のように
				 * 「式そのものが条件」になっているものの字面が変わる
				 * （{@code (`name` REGEXP ?)} が {@code ( `name` REGEXP ?)} になる）。
				 * SQL としては同じだが、<b>結果キャッシュの鍵は字面で作る</b>ので、
				 * 変えると<b>版を上げた瞬間に全部が入れ替わる</b>。
				 */
				writeExpression(sb, this.leftExpression);

			}

			if (this.left != null) {
				sb.append(" ");
				if (this.left instanceof WhereQuery whereQuery
					&& whereQuery.whereList.size() > 1) {
					sb.append("(");
					this.left.whereSql(sb);
					sb.append(")");
				} else {
					this.left.whereSql(sb);
				}
			}

			if (this.right != null) {
				if (this.right instanceof ICondition condition) {
					condition.conditionSql(sb);
				} else if (this.right instanceof IDsl dsl) {
					dsl.dslSql(sb);
				} else if (this.right instanceof ISelect select) {
					select.selectSql(sb);
				} else if (this.right instanceof IWhere where) {
					where.whereSql(sb);
				}
			}

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public boolean hasParameter() {

			if (hasExpressionParameter(this.leftExpression)) {
				return true;
			}

			if (this.left != null && this.left.hasParameter()) {
				return true;
			}

			if (this.right != null) {
				if (this.right instanceof IWhere where) {
					return where.hasParameter();
				} else if (this.right instanceof ICondition condition) {
					return condition.hasParameter();
				} else if (this.right instanceof IDsl dsl) {
					return dsl.hasParameter();
				} else if (this.right instanceof ISelect select) {
					return select.hasParameter();
				}
			}

			return false;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public Object getParameter() {

			List<Object> params = new ArrayList<>();

			/*
			 * <b>左辺が先。</b>パラメータの並びは SQL に出てくる順でなければならない——
			 * 逆に入れると<b>比較する値と式の値が入れ替わって渡る</b>
			 */
			if (hasExpressionParameter(this.leftExpression)) {
				params.add(expressionParameter(this.leftExpression));
			}

			if (this.left != null && this.left.hasParameter()) {
				params.add(this.left.getParameter());
			}

			if (this.right != null) {
				if (this.right instanceof IWhere where) {
					if (where.hasParameter()) {
						params.add(where.getParameter());
					}
				} else if (this.right instanceof ICondition condition) {
					if (condition.hasParameter()) {
						params.add(condition.getParameter());
					}
				} else if (this.right instanceof IDsl dsl) {
					if (dsl.hasParameter()) {
						params.add(dsl.getParameter());
					}
				} else if (this.right instanceof ISelect select) {
					if (select.hasParameter()) {
						params.add(select.getParameter());
					}
				}
			}

			return params;

		}

		/**
		 * {@inheritDoc}
		 *
		 * <p>{@link #getParameter()} と同じ順（左辺の式・左・右）で、平らにして足す。</p>
		 */
		@Override
		public void collectParameters (List<Object> out) {

			if (this.leftExpression instanceof IDsl dsl) {
				collectDsl(dsl, out);
			} else if (this.leftExpression instanceof ISelect select) {
				select.collectParameters(out);
			}

			if (this.left != null) {
				this.left.collectParameters(out);
			}

			if (this.right instanceof IWhere where) {
				where.collectParameters(out);
			} else if (this.right instanceof ICondition condition) {
				if (condition.hasParameter()) {
					Parameter.flattenInto(condition.getParameter(), out);
				}
			} else if (this.right instanceof IDsl dsl) {
				collectDsl(dsl, out);
			} else if (this.right instanceof ISelect select) {
				select.collectParameters(out);
			}

		}

		/**
		 * 式のパラメータを足す
		 *
		 * @param dsl	式
		 * @param out	足す先
		 */
		private static void collectDsl (IDsl dsl, List<Object> out) {

			if (dsl.hasParameter()) {
				Parameter.flattenInto(dsl.getParameter(), out);
			}

		}


		/**
		 * 左辺の式を書き出す
		 *
		 * @param sb			書き出し先
		 * @param expression	式
		 */
		private static void writeExpression (SqlWriter sb, Object expression) {

			if (expression instanceof IDsl dsl) {
				dsl.dslSql(sb);
				return;
			}

			if (expression instanceof ISelect select) {
				select.selectSql(sb);
			}

		}

		/**
		 * 左辺の式がパラメータを持つか
		 *
		 * @param expression	式
		 * @return	持つ場合 = true
		 */
		private static boolean hasExpressionParameter (Object expression) {

			if (expression instanceof IDsl dsl) {
				return dsl.hasParameter();
			}

			return expression instanceof ISelect select && select.hasParameter();

		}

		/**
		 * 左辺の式のパラメータ
		 *
		 * @param expression	式
		 * @return	パラメータ
		 */
		private static Object expressionParameter (Object expression) {

			if (expression instanceof IDsl dsl) {
				return dsl.getParameter();
			}

			return ((ISelect) expression).getParameter();

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public void terms (WhereTerms terms) {

			if ("OR".equals(this.logicalOperator)) {
				terms.markOr();
				return;
			}

			// 列 = 値 / 列 IN (...)
			if (this.left instanceof IColumn column && this.right instanceof ICondition condition) {
				terms.add(column, condition.operator(), condition.conditionValue());
				return;
			}

			// 入れ子の括弧
			if (this.left != null && this.right == null) {
				this.left.terms(terms);
			}

			/*
			 * それ以外（DSL・サブクエリ・全文検索）は読まない。
			 * 読めないものは「絞り込めていない」扱いになるだけで、
			 * 安全側（テーブルごと消す）に倒れる。
			 */

		}

	}

}