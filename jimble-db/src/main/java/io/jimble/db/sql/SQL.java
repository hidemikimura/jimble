package io.jimble.db.sql;

import io.jimble.util.data.definition.ITable;

/**
 * SQLビルダー
 */
public class SQL {

	/* バージョン */
	public static final long VERSION = 1;

	/**
	 * SELECT文SQLビルダーを作成する
	 *
	 * @param select    Select句
	 * @return	SQLビルダー
	 */
	public static SelectBuilder select (Object...select) {

		return new SelectBuilder(select);

	}

	/**
	 * 形を決めて、値だけを差し替える SELECT を作る（3.0.0）
	 *
	 * <pre>
	 * static final SelectTemplate PRODUCT_BY_ID = SQL.template(SQL.select()
	 *     .from(Product.instance())
	 *     .where(Product.id.eq(Dsl.param("id"))));
	 *
	 * Optional&lt;Data&gt; product = db.select(PRODUCT_BY_ID.bind("id", productId));
	 * </pre>
	 *
	 * <p>
	 * 値の場所に {@link io.jimble.db.sql.query.dsl.Dsl#param(String)}、{@code IN} / {@code NOT IN} の値の並びに
	 * {@link io.jimble.db.sql.query.dsl.Dsl#params(String)} を置く。SQL の字面は方言ごとに 1 回だけ作る。
	 * 渡したビルダーは、そのあと使わないこと（{@link SelectTemplate}）。
	 * </p>
	 *
	 * @param select	形
	 * @return	template
	 * @throws SqlBuildException	値の並びの印を IN / NOT IN 以外に置いた・同じ名前を 1 つの値と値の並びの両方に使ったとき
	 */
	public static SelectTemplate template (SelectBuilder select) {

		return new SelectTemplate(select);

	}

	/**
	 * FROM や結合に置く、別名つきの副問い合わせを作る（3.3.0）
	 *
	 * <pre>{@code
	 * SubQuery hits = SQL.sub(
	 *     SQL.select(Comment.post_id, Dsl.count().as("n")).from(Comment.instance()).groupBy(Comment.post_id), "hits");
	 *
	 * db.selectList(SQL.select(Post.id, hits.column("n"))
	 *     .from(Post.instance())
	 *     .inner(hits).on(hits.column("post_id").eq(Post.id))
	 *     .where(hits.column("n").ge(10)));
	 * }</pre>
	 *
	 * <ul>
	 *   <li>外側の列は {@link SubQuery#column(String)} で指し、SELECT 句に並べる
	 *       （{@code SQL.select()} と列を省いても、副問い合わせの列は出ない）</li>
	 *   <li>中の SELECT 句の名前は重ねない（結合した 2 つの表の {@code id} など）。{@code as(...)} で分ける</li>
	 *   <li>渡したビルダーは写さずに持つ。そのあと書き換えないこと</li>
	 * </ul>
	 *
	 * @param select	副問い合わせ
	 * @param alias		別名（英数字と _ $。{@code __} と末尾の _ は使えない）
	 * @return	FROM や結合に渡すもの
	 * @throws SqlBuildException	null か、別名の形が違うとき
	 */
	public static SubQuery sub (SelectBuilder select, String alias) {

		return new SubQuery(select, alias);

	}

	/**
	 * INSERT文SQLビルダーを作成する
	 *
	 * @return	SQLビルダー
	 */
	public static InsertBuilder insert (ITable table) {

		return new InsertBuilder(table);

	}

	/**
	 * UPDATE文SQLビルダーを作成する
	 *
	 * @return	SQLビルダー
	 */
	public static UpdateBuilder update (ITable table) {

		return new UpdateBuilder(table);

	}

	/**
	 * DELETE文SQLビルダーを作成する
	 *
	 * @return	SQLビルダー
	 */
	public static DeleteBuilder delete (ITable table) {

		return new DeleteBuilder(table);

	}

}
