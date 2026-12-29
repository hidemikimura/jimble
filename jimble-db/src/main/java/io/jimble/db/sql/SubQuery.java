package io.jimble.db.sql;

import io.jimble.db.dialect.SqlWriter;
import io.jimble.db.internal.sql.query.from.FromQuery;
import io.jimble.db.internal.sql.query.from.IFrom;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.column.TemporaryColumn;
import io.jimble.db.sql.query.where.IWhere;
import io.jimble.util.data.definition.ITable;

import java.util.List;
import java.util.regex.Pattern;

/**
 * FROM や結合に置く、別名つきの副問い合わせ（{@code FROM (SELECT ...) 別名}。3.3.0）
 *
 * <p>{@link SQL#sub(SelectBuilder, String)} で作る。使い方と決まりはそちらを見る。</p>
 */
public final class SubQuery implements IFrom {

	/* 別名に使える形（識別子として囲んで書くが、名前に見えないものは断る） */
	private static final Pattern ALIAS = Pattern.compile("[A-Za-z0-9_$]{1,64}");

	/* 副問い合わせ */
	private final SelectBuilder select;

	/* 別名 */
	private final String alias;

	SubQuery (SelectBuilder select, String alias) {

		if (select == null) {
			throw new SqlBuildException("SQL.sub(...) に null が渡されました。副問い合わせ（SQL.select(...)）を渡してください");
		}
		// 「表__列」は結果を表の名前で入れ子にする区切りなので、別名に入れると（末尾の _ も続けて __ になる）違うところで切れる
		if (alias == null || !ALIAS.matcher(alias).matches() || alias.contains(Column.SPLITTER) || alias.endsWith("_")) {
			throw new SqlBuildException(
				"SQL.sub(...) の別名の形が違います: %s（英数字と _ $ の 64 文字まで。__ と末尾の _ は使えません）".formatted(alias));
		}

		this.select = select;
		this.alias = alias;

	}

	/**
	 * 副問い合わせの列（{@code 別名.列}）
	 *
	 * <p>
	 * 名前は、副問い合わせの SELECT 句に出したもの。列はその名前（{@code Comment.post_id} なら {@code post_id}）、
	 * 式は {@code as(...)} で付けた名前になる。結果は {@code row.getData(別名)} の下に入る。
	 * </p>
	 *
	 * @param name	名前
	 * @return	列
	 */
	public Column column (String name) {

		if (name == null || name.isBlank()) {
			throw new SqlBuildException("副問い合わせ %s の列の名前がありません".formatted(alias));
		}

		return new TemporaryColumn(alias, name);

	}

	/**
	 * 別名
	 *
	 * @return	別名
	 */
	public String alias () {

		return alias;

	}

	@Override
	public IFrom inner (IFrom from) {

		return new FromQuery(this).inner(from);

	}

	@Override
	public IFrom left (IFrom from) {

		return new FromQuery(this).left(from);

	}

	@Override
	public IFrom on (IWhere... where) {

		return new FromQuery(this).on(where);

	}

	@Override
	public void fromSql (SqlWriter sb) {

		sb.append(" (");
		String sql = select.derivedSql(sb.dialect());
		sb.subquerySource(select, sql, FromQuery.sourcesKnown(select));
		sb.append(") ");
		sb.identifier(alias);

	}

	@Override
	public boolean hasParameter () {

		return true;

	}

	@Override
	public Object getParameter () {

		return select.params();

	}

	@Override
	public void collectParameters (List<Object> out) {

		out.addAll(select.params());

	}

	/**
	 * {@inheritDoc}
	 *
	 * <p>空。列を並べない SELECT や主キーの引き直しの対象にはならない（中の表は {@link SqlWriter#subqueryTables()} が持つ）。</p>
	 */
	@Override
	public List<ITable> getTableList () {

		return List.of();

	}

}
