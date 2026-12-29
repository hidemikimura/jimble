package io.jimble.db.internal.sql.query.from;

import io.jimble.db.dialect.SqlWriter;
import io.jimble.db.sql.SelectBuilder;
import io.jimble.db.sql.SqlBuildException;
import io.jimble.db.sql.SubQuery;
import io.jimble.util.data.definition.ITable;
import io.jimble.db.sql.query.where.IWhere;
import io.jimble.db.sql.query.where.WhereTerms;

import java.util.ArrayList;
import java.util.List;

/**
 * from
 */
public class FromQuery implements IFrom {

	/* fromリスト */
	private final List<IFrom> fromList = new ArrayList<>();

	/**
	 * コンストラクタ
	 *
	 * @param from	IFrom
	 */
	public FromQuery(IFrom from) {

		this.fromList.add(new FromQueryInner().from(from));

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IFrom inner(IFrom from) {

		this.fromList.add(new FromQueryInner().inner(from));
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IFrom left(IFrom from) {

		this.fromList.add(new FromQueryInner().left(from));
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public IFrom on(IWhere...where) {

		/*
		 * JOIN の無いところに ON は付けられない（要件 D-190）。
		 * 付けていたころは「FROM a ON (...)」という壊れた SQL になるか、
		 * SelectBuilder が戻り値を捨てて ON が黙って消えていた。
		 */
		if (!(this.fromList.getLast() instanceof FromQueryInner inner) || !inner.isJoin()) {
			throw new SqlBuildException(
				"ON の前に inner(...) か left(...) が要ります（JOIN の無いところに ON は付けられません）");
		}
		this.fromList.getLast().on(where);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void fromSql (SqlWriter sb) {

		for (IFrom from : fromList) {
			from.fromSql(sb);
		}

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public boolean hasParameter() {

		for (IFrom from : fromList) {
			if (from.hasParameter()) {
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

		List<Object> parameters = new ArrayList<>();
		for (IFrom from : fromList) {
			if (from.hasParameter()) {
				parameters.add(from.getParameter());
			}
		}
		return parameters;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void collectParameters (List<Object> out) {

		// 継承したクラスは hasParameter / getParameter を上書きしているかもしれないので、既定の形で集める
		if (getClass() != FromQuery.class) {
			io.jimble.db.sql.query.ParameterSource.collectByGetParameter(this, out);
			return;
		}

		for (IFrom from : fromList) {
			from.collectParameters(out);
		}

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public List<ITable> getTableList() {

		List<ITable> tableList = new ArrayList<>();
		for (IFrom from : fromList) {
			tableList.addAll(from.getTableList());
		}
		return tableList;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void onTerms (WhereTerms terms) {

		for (IFrom from : fromList) {
			from.onTerms(terms);
		}

	}

	/**
	 * FROM の先頭（結合の前。無ければ null。3.3.0）
	 *
	 * @return	先頭
	 */
	public IFrom firstOrNull () {

		return !fromList.isEmpty() && fromList.getFirst() instanceof FromQueryInner inner ? inner.from : null;

	}

	/**
	 * ビルダーの FROM に置いた表が分かるか（結果キャッシュを、どの表の更新で消すか決められるか。3.3.0）
	 *
	 * <p>副問い合わせ（{@code SQL.sub}）だけの FROM は、中の表を別に拾うので「分かる」になる。</p>
	 *
	 * @param builder	ビルダー
	 * @return	表が並んでいるか、副問い合わせだけなら true。FROM が無い・自由 SQL などは false
	 */
	public static boolean sourcesKnown (SelectBuilder builder) {

		if (!builder.tableList().isEmpty()) {
			return true;
		}
		if (builder.from() instanceof FromQuery query) {
			return query.sources().stream().allMatch(SubQuery.class::isInstance);
		}
		return builder.from() instanceof SubQuery;

	}

	private List<IFrom> sources () {

		List<IFrom> sources = new ArrayList<>();
		for (IFrom from : fromList) {
			sources.add(from instanceof FromQueryInner inner ? (inner.from != null ? inner.from : inner.join) : from);
		}
		return sources;

	}

	/**
	 * 最初の FROM のテーブル（テーブルでなければ null）。並びを作らずに見る
	 *
	 * @return	テーブル
	 */
	public ITable firstTableOrNull () {

		if (fromList.isEmpty()) {
			return null;
		}

		return fromList.getFirst() instanceof FromQueryInner inner && inner.from instanceof ITable table ? table : null;

	}

	/**
	 * from
	 */
	static class FromQueryInner implements IFrom {

		/* from */
		private IFrom from = null;

		/* join種別(0=inner, 1=left) */
		private int joinType = 0;

		/* join */
		private IFrom join = null;

		/* where */
		private IWhere[] where = null;

		/**
		 * from
		 *
		 * @param from	IFrom
		 * @return	IFrom
		 */
		public IFrom from (IFrom from) {

			this.from = from;
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IFrom inner(IFrom from) {

			this.joinType = 0;
			this.join = from;
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IFrom left(IFrom from) {

			this.joinType = 1;
			this.join = from;
			return this;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public IFrom on(IWhere...where) {

			/* 2度呼んだら足す。上書きしていたころは、先の条件が黙って消えていた（要件 D-190） */
			if (where == null || where.length == 0) {
				return this;
			}
			if (this.where == null || this.where.length == 0) {
				this.where = where.clone();
			} else {
				IWhere[] merged = java.util.Arrays.copyOf(this.where, this.where.length + where.length);
				System.arraycopy(where, 0, merged, this.where.length, where.length);
				this.where = merged;
			}
			return this;

		}

		/**
		 * JOIN か（FROM の先頭ではないか）
		 *
		 * @return	JOIN なら true
		 */
		boolean isJoin () {

			return this.from == null && this.join != null;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public void fromSql (SqlWriter sb) {

			if (from != null) {

				from.fromSql(sb);

			} else if (join != null) {

				if (joinType == 0) {
					sb.append(" INNER JOIN");
				} else if (joinType == 1) {
					sb.append(" LEFT JOIN");
				}

				join.fromSql(sb);

			}

			if (where != null && where.length > 0) {
				sb.append(" ON (");
				for (int i = 0; i < where.length; i++) {
					if (i > 0) {
						sb.append(" AND ");
					}
					sb.append("(");
					where[i].whereSql(sb);
					sb.append(")");
				}
				sb.append(")");
			}

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public boolean hasParameter() {

			if (from != null) {

				return from.hasParameter();

			} else if (join != null) {

				if (join.hasParameter()) {
					return true;
				}

				if (where != null) {
					for (IWhere w : where) {
						if (w.hasParameter()) {
							return true;
						}
					}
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

			if (from != null) {

				if (from.hasParameter()) {
					params.add(from.getParameter());
				}

			} else if (join != null) {

				if (join.hasParameter()) {
					params.add(join.getParameter());
				}

				if (where != null) {
					for (IWhere w : where) {
						if (w.hasParameter()) {
							params.add(w.getParameter());
						}
					}
				}

			}

			return params;

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public void collectParameters (List<Object> out) {

			if (from != null) {
				from.collectParameters(out);
			} else if (join != null) {
				join.collectParameters(out);
				if (where != null) {
					for (IWhere w : where) {
						w.collectParameters(out);
					}
				}
			}

		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public List<ITable> getTableList() {

			List<ITable> tableList = new ArrayList<>();
			if (from != null) {
				tableList.addAll(from.getTableList());
			} else if (join != null) {
				tableList.addAll(join.getTableList());
			}
			return tableList;

		}


		/**
		 * {@inheritDoc}
		 */
		@Override
		public void onTerms (WhereTerms terms) {

			if (where == null) {
				return;
			}

			// ON (...) は AND で並べて出しているので、そのまま読む
			for (IWhere w : where) {
				w.terms(terms);
			}

		}

	}

}