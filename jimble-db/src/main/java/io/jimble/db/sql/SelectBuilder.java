package io.jimble.db.sql;

import io.jimble.util.annotation.CheckReturnValue;

import io.jimble.util.internal.array.ArrayUtil;
import io.jimble.db.dialect.SqlWriter;
import io.jimble.util.data.Data;
import io.jimble.util.data.definition.IColumn;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.column.TemporaryColumn;
import io.jimble.util.data.definition.ITable;
import io.jimble.db.internal.sql.query.from.FromQuery;
import io.jimble.db.sql.definition.table.Table;
import io.jimble.db.sql.definition.table.TemporaryTable;
import io.jimble.db.internal.sql.query.from.IFrom;
import io.jimble.db.internal.sql.query.order_by.IOrderBy;
import io.jimble.db.internal.sql.query.order_by.OrderByQuery;
import io.jimble.db.internal.sql.query.parameter.Parameter;
import io.jimble.db.sql.query.dsl.IDsl;
import io.jimble.db.sql.query.select.ISelect;
import io.jimble.db.sql.query.select.SelectValue;
import io.jimble.db.sql.query.where.IWhere;
import io.jimble.util.paging.Paging;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * select builder
 */
public class SelectBuilder extends AbstractBuilder<SelectBuilder> {

	static {
		// 位置ごとの結果のキーと主キーだけの写しを、jimble の中（DB）にだけ渡す
		io.jimble.db.internal.sql.select.SelectAccess.install(new io.jimble.db.internal.sql.select.SelectAccess.Access(
			builder -> builder.resultLabels, builder -> builder.resultCacheable, SelectBuilder::simpleBuilder,
			builder -> builder.subqueryTables, builder -> builder.unknownSource));
	}

	/*
	 * 直前の sql() で書いた、位置ごとの結果のキー（3.0.0）。null の位置はドライバの列名を使う。
	 * SQL に AS `表__列` を付けないので、結果はこのキーで表名の入れ子にする
	 */
	List<String> resultLabels = null;

	/*
	 * 直前の sql() の SELECT 句が値（?）を含まないか（3.0.0）。
	 * 含むと結果の列の型が値で変わる（SELECT ? AS v は 5 なら BIGINT、"a" なら VARCHAR）ので、列の読み方を覚えない
	 */
	boolean resultCacheable = false;

	/* 直前の sql() で書いた副問い合わせの中の表（3.3.0）。SQL 結果キャッシュの依存に足す。sql() の前なら null */
	private List<ITable> subqueryTables = null;

	/* 直前の sql() で、中の表が分からない FROM の副問い合わせを書いたか（3.3.0） */
	private boolean unknownSource = false;

	/**
	 * コンストラクタ
	 *
	 * @param select	SELECT句
	 */
	public SelectBuilder(Object...select) {

		this.select(select);

	}

	// region SELECT

	/* SELECT句一覧 */
	private final List<ISelect> selectList = new ArrayList<>();

	/*
	 * 列を並べずに sql() を呼んだので、全列を書いたか（2.7.5）。
	 *
	 * 2.7.4 までは、ここで selectList に全列を<b>詰めて</b>から書いていた。
	 * いまは字面をテーブルから受け取るだけで詰めない（要求のたびの CPU の大半がここだった）。
	 * ただ、詰めていたので<b>そのあとの select(...) や copy() は全列を引き継いでいた</b>——
	 * その字面を変えないよう、そのときだけ詰める
	 */
	private boolean allColumnsWritten = false;

	/*
	 * 全列を最初に書いたときのテーブルの並び。
	 * 2.7.4 は最初の sql() で詰めたので、そのあと FROM の部品（FromQuery）を外から足しても列は増えなかった。同じにする
	 */
	private List<ITable> allColumnsTables = null;

	/*
	 * 詰めた全列（AS `表__列` 付き）の、もとの列（3.3.0）。
	 * FROM の副問い合わせは外側が列の名前で引くので、別名を付けずにもとの列を書く。
	 * 詰めるまでは作らない（ほとんどのビルダーは詰めない）
	 */
	private Map<ISelect, ISelect> materializedColumns = null;

	/**
	 * 全列を書いたあとなら、selectList に全列を詰める（2.7.4 までと同じ並びにする）
	 */
	private void materializeAllColumns () {

		if (!allColumnsWritten) {
			return;
		}

		// 先に下ろす（setSelectList は select(...) を呼ぶので、下ろさないと戻ってくる）
		allColumnsWritten = false;
		List<ITable> tables = allColumnsTables;
		allColumnsTables = null;

		if (selectList.isEmpty()) {
			setSelectList(tables);
		}

	}

	/**
	 * SELECT句
	 *
	 * @param select	SELECT句
	 * @return	SelectBuilder
	 */
	public SelectBuilder select (Object...select) {

		if (select == null || select.length == 0) {
			return this;
		}

		materializeAllColumns();
		this.selectList.addAll(expandSelectArray(select));

		return this;

	}

	/**
	 * 引数を展開する
	 *
	 * @param selects   引数
	 * @return  List
	 */
	private List<ISelect> expandSelectArray (Object...selects) {

		List<ISelect> selectList = new ArrayList<>();
		for (Object o : selects) {

			if (o instanceof ISelect select) {
				selectList.add(select);
			} else if (o instanceof List<?> list) {
				for (Object listObject : list) {
					selectList.addAll(expandSelectArray(listObject));
				}
			} else if (o.getClass().isArray()) {
				// 素の配列（long[] など）も通る（要件 D-162）
				for (Object arrayObject : ArrayUtil.toList(o)) {
					selectList.addAll(expandSelectArray(arrayObject));
				}
			} else if (isSqlPart(o)) {
				throw new SqlBuildException(
					"SELECT 句に置けない部品が来ました（%s）。式は ISelect にして渡してください（例: new SelectQuery().dsl(...)）"
						.formatted(o.getClass().getName()));
			} else {
				selectList.add(new SelectValue().value(o));
			}

		}
		return selectList;

	}

	/**
	 * SQL の部品か（値として {@code ?} にしてはいけないものか）
	 *
	 * <p>
	 * {@code ISelect} でない部品を値として扱うと、SQL には {@code ?} が出て、
	 * <b>部品のオブジェクトそのもの</b>（toString は {@code Match@1e67b872} のようなもの）がバインドされる。
	 * DB は文字列として受けるので落ちず、<b>黙って違う値が返る</b>。組み立てたところで落とす。
	 * </p>
	 *
	 * @param o	引数
	 * @return	部品なら true
	 */
	private static boolean isSqlPart (Object o) {

		return o instanceof IDsl
			|| o instanceof IWhere
			|| o instanceof IOrderBy
			|| o instanceof IBuilder
			|| o instanceof ITable;

	}

	// endregion

	/**
	 * 写しを作る
	 *
	 * <p>
	 * 句の並び（SELECT / WHERE / GROUP BY / HAVING / ORDER BY）は<b>別のリスト</b>になるので、
	 * 写しに {@code where(...)} や {@code clearWhere()} をしても元は変わらない。
	 * 中の条件や FROM の部品は共有する（どちらも組み立てたあとは触らない前提）。
	 * </p>
	 *
	 * @return	写し
	 * @since 1.5.0
	 */
	@CheckReturnValue
	public SelectBuilder copy () {

		SelectBuilder copy = new SelectBuilder();
		materializeAllColumns();
		copy.selectList.addAll(this.selectList);
		copy.materializedColumns = this.materializedColumns == null ? null : new IdentityHashMap<>(this.materializedColumns);
		copy.from = this.from;
		copy.whereList.addAll(this.whereList);
		copy.groupByList.addAll(this.groupByList);
		copy.havingList.addAll(this.havingList);
		copy.orderByList.addAll(this.orderByList);
		copy.limit = this.limit;
		copy.offset = this.offset;
		copy.limitParam = this.limitParam;
		copy.offsetParam = this.offsetParam;
		copy.paging = this.paging;
		copy.forUpdate = this.forUpdate;
		copy.forUpdateNoWait = this.forUpdateNoWait;
		copy.forUpdateSkipLocked = this.forUpdateSkipLocked;
		copy.shareLock = this.shareLock;
		copy.optimizerHints.addAll(this.optimizerHints);
		return copy;

	}

	// region FROM

	/* FROM句 */
	private IFrom from = null;

	/**
	 * FROM句
	 *
	 * <p>
	 * <b>{@code null} は受け取らない（D-174）。</b>
	 * 受け取っていたころは、<b>SELECT と FROM だけが消えた SQL</b> が出来上がっていた——
	 * </p>
	 *
	 * <pre>
	 * SELECT
	 * WHERE (`group`.`deleted_at` IS NULL)
	 * ORDER BY `group`.`sort_order` ASC
	 * </pre>
	 *
	 * <p>
	 * <b>組み立てでは例外も出ない。</b>落ちるのは DB に投げたときで、
	 * 出てくるのは「SQL 構文エラー」だけである——
	 * <b>どこで null になったのかは、そこからは分からない</b>。
	 * </p>
	 *
	 * @param from	FROM句
	 * @return	SelectBuilder
	 */
	public SelectBuilder from(IFrom from) {

		if (from == null) {
			throw new SqlBuildException(
				"from(null) は組み立てられません"
					+ "（テーブルの定数が null です。生成物のクラス初期化の順を疑ってください）");
		}

		// FROM を変える前に書いた全列は、2.7.4 までと同じく前の FROM のまま残す
		materializeAllColumns();
		this.from = from;
		return this;

	}

	// endregion

	// region JOIN

	/**
	 * INNER JOIN
	 *
	 * @param from	IFrom
	 * @return	SelectBuilder
	 */
	public SelectBuilder inner(IFrom from) {

		materializeAllColumns();
		if (this.from == null) {
			this.from = from;
		} else {
			this.from = this.from.inner(from);
		}
		return this;

	}

	/**
	 * LEFT JOIN
	 *
	 * @param from	IFrom
	 * @return	SelectBuilder
	 */
	public SelectBuilder left(IFrom from) {

		materializeAllColumns();
		if (this.from == null) {
			this.from = from;
		} else {
			this.from = this.from.left(from);
		}
		return this;

	}

	/**
	 * ON
	 *
	 * <p>
	 * <b>直前の {@code inner(...)} / {@code left(...)} に付く。</b>
	 * JOIN が無いところで呼ぶと {@link SqlBuildException}。2度呼ぶと AND でつながる。
	 * </p>
	 *
	 * @param where	IWhere
	 * @return	SelectBuilder
	 * @throws SqlBuildException	from も JOIN も無いとき
	 */
	public SelectBuilder on(IWhere where) {

		/*
		 * 1.4 までは、from がまだ素の Table だと Table.on() が返す新しい FromQuery を捨てていて、
		 * <b>ON が黙って消えていた</b>。from が無いときも黙って何もしなかった（要件 D-190）。
		 */
		if (this.from == null) {
			throw new SqlBuildException(
				"on(...) の前に from(...) と inner(...) / left(...) が要ります");
		}

		this.from = this.from.on(where);
		return this;

	}

	// endregion

	// region WHERE

	/* WHERE句 */
	private final List<IWhere> whereList = new ArrayList<>();

	/**
	 * WHERE句を削除する
	 *
	 * @return  WHERE句を削除する
	 */
	public SelectBuilder clearWhere() {

		whereList.clear();
		return this;

	}

	/**
	 * WHERE句
	 *
	 * @param where	WHERE句
	 * @return	SelectBuilder
	 */
	public SelectBuilder where(IWhere...where) {

		if (where == null || where.length == 0) {
			return this;
		}

		Collections.addAll(this.whereList, where);
		return this;

	}

	/**
	 * WHERE句
	 *
	 * <p>
 * 形は {@code {"where": {"テーブル名": {"列名|条件": 値}}}}。条件を省くと {@code eq}。
 * <b>1.4 までの Javadoc は {@code q} と書いていたが、読むのは {@code where} である</b>——
 * {@code q} で書くと条件が1つも付かない（要件 D-190）。
 * </p>
 *
 * @param where 条件（{@code where} キーの下）
	 * @return  SelectBuilder
	 */
	public SelectBuilder where (Data where) {

		// "where" キーの無い空でない Data は例外（1.x は条件が付かずに全件。要件 D-194）
		requireWrapped(where, "where", "where(Data)", null);

		for (IWhere w : whereList(where)) {
			where(w);
		}

		return this;

	}

	// endregion

	// region GROUP BY

	/* GROUP BY句一覧 */
	private final List<ISelect> groupByList = new ArrayList<>();

	/**
	 * GROUP BY句
	 *
	 * @param groupBy	GROUP BY句
	 * @return	SelectBuilder
	 */
	public SelectBuilder groupBy (ISelect...groupBy) {

		if (groupBy == null || groupBy.length == 0) {
			return this;
		}

		this.groupByList.addAll(Arrays.asList(groupBy));

		return this;

	}

	// endregion

	// region HAVING

	/* HAVING句 */
	private final List<IWhere> havingList = new ArrayList<>();

	/**
	 * HAVING句を削除する
	 *
	 * @return  SelectBuilder
	 */
	public SelectBuilder clearHaving () {

		this.havingList.clear();
		return this;

	}

	/**
	 * HAVING句
	 *
	 * @param having	HAVING句
	 * @return	SelectBuilder
	 */
	public SelectBuilder having(IWhere...having) {

		if (having == null || having.length == 0) {
			return this;
		}

		this.havingList.addAll(Arrays.asList(having));
		return this;

	}

	// endregion

	// region ORDER BY

	/* ORDER BY句一覧 */
	private final List<IOrderBy> orderByList = new ArrayList<>();

	/**
	 * ORDER BY句
	 *
	 * @param orderBy	ORDER BY句
	 * @return	SelectBuilder
	 */
	public SelectBuilder orderBy (IOrderBy...orderBy) {

		if (orderBy == null || orderBy.length == 0) {
			return this;
		}

		this.orderByList.addAll(Arrays.asList(orderBy));

		return this;

	}

	/**
	 * ORDER BY を書いているか（キーセットのページングが、並びの二重指定を断るのに使う。3.1.0）
	 *
	 * @return	書いていれば true
	 */
	boolean hasOrderBy () {

		return !orderByList.isEmpty();

	}

	/**
	 * ORDER BY句
	 *
	 * @param data data JSON { order: { table_name: { column_name: asc | desc } } }
	 * @return  SelectBuilder
	 */
	public SelectBuilder orderBy (Data data) {

		if (!data.containsKey("order")) {
			return this;
		}
		Data orderData = data.getData("order");

		for (String tableName : orderData.keySet()) {

			TemporaryTable table = new TemporaryTable(tableName);

			Data tableData = orderData.findData(tableName).orElseGet(Data::new);
			for (String columnName : tableData.keySet()) {

				TemporaryColumn column = new TemporaryColumn(table, columnName);
				String orderBy = tableData.getString(columnName);

				/*
				 * asc / desc 以外は例外（要件 D-190）。
				 * 1.4 までは desc 以外を全部 ASC にしていたので、"DESC " や "descending" の綴り違いが
				 * <b>黙って逆順</b>になっていた。空は ASC（省略とみなす）。
				 */
				if (orderBy == null || orderBy.isEmpty() || "asc".equalsIgnoreCase(orderBy)) {
					orderBy(column.asc());
				} else if ("desc".equalsIgnoreCase(orderBy)) {
					orderBy(column.desc());
				} else {
					throw new SqlBuildException(
						"order の向きは asc か desc です: " + tableName + "." + columnName + " = " + orderBy);
				}

			}

		}

		return this;

	}

	/**
	 * SELECT句
	 *
	 * @param select	SELECT句
	 * @return	SelectBuilder
	 */
	public SelectBuilder orderByAsc (ISelect...select) {

		if (select == null) {
			return this;
		}

		for (ISelect s : select) {
			this.orderByList.add(new OrderByQuery(s).asc());
		}

		return this;

	}

	/**
	 * SELECT句
	 *
	 * @param select	SELECT句
	 * @return	SelectBuilder
	 */
	public SelectBuilder orderByDesc (ISelect...select) {

		if (select == null) {
			return this;
		}

		for (ISelect s : select) {
			this.orderByList.add(new OrderByQuery(s).desc());
		}

		return this;

	}

	// endregion

	// region LIMIT,OFFSET

	/* LIMIT */
	private long limit = -1;

	/* LIMIT の値の印（template で値を差し替えるとき。3.0.2） */
	TemplateParam limitParam = null;

	/**
	 * LIMIT
	 *
	 * @param limit	LIMIT
	 * @return	SelectBuilder
	 */
	public SelectBuilder limit (long limit) {

		this.limit = limit;
		this.limitParam = null;
		return this;

	}

	/**
	 * LIMIT の値を、template で差し替える印にする（3.0.2）
	 *
	 * <pre>
	 * static final SelectTemplate PRODUCTS = SQL.template(SQL.select()
	 *     .from(Product.instance())
	 *     .where(Product.shop_id.eq(Dsl.param("shop")))
	 *     .orderBy(Product.id.asc())
	 *     .limit(Dsl.param("per"))
	 *     .offset(Dsl.param("skip")));
	 *
	 * db.selectList(PRODUCTS.bind("shop", shopId, "per", 20, "skip", 40));
	 * </pre>
	 *
	 * <p>
	 * SQL は数を入れたときと同じ {@code LIMIT ?} で、{@code bind} で 0 以上の整数を入れる。
	 * {@link SQL#template(SelectBuilder)} の中でだけ使える。あとから {@link #limit(long)} を呼ぶと印は外れる。
	 * </p>
	 *
	 * @param param	1 つの値の印（{@code Dsl.param}）
	 * @return	このビルダー
	 * @throws SqlBuildException	null か、値の並びの印（{@code Dsl.params}）のとき
	 */
	public SelectBuilder limit (TemplateParam param) {

		this.limitParam = countParam(param, "limit");
		this.limit = 0;
		return this;

	}

	/* OFFSET */
	private long offset = -1;

	/* OFFSET の値の印（template で値を差し替えるとき。3.0.2） */
	TemplateParam offsetParam = null;

	/**
	 * OFFSET
	 *
	 * @param offset	OFFSET
	 * @return	SelectBuilder
	 */
	public SelectBuilder offset (long offset) {

		this.offset = offset;
		if (this.offset < 0) {
			this.offset = 0;
		}
		this.offsetParam = null;
		return this;

	}

	/**
	 * OFFSET の値を、template で差し替える印にする（3.0.2）
	 *
	 * <p>
	 * SQL は数を入れたときと同じ {@code OFFSET ?} で、{@code bind} で 0 以上の整数を入れる。
	 * 今と同じく、LIMIT が無ければ OFFSET は SQL に出ない（template を作るときに断る）。
	 * あとから {@link #offset(long)} を呼ぶと印は外れる。
	 * </p>
	 *
	 * @param param	1 つの値の印（{@code Dsl.param}）
	 * @return	このビルダー
	 * @throws SqlBuildException	null か、値の並びの印（{@code Dsl.params}）のとき
	 * @see #limit(TemplateParam)
	 */
	public SelectBuilder offset (TemplateParam param) {

		this.offsetParam = countParam(param, "offset");
		this.offset = 0;
		return this;

	}

	/**
	 * LIMIT / OFFSET に置ける印か確かめる
	 */
	private static TemplateParam countParam (TemplateParam param, String clause) {

		if (param == null || param.isList()) {
			throw new SqlBuildException(
				"%s(...) には 1 つの値の印（Dsl.param）を渡してください（%s が来ました）".formatted(clause, param));
		}
		return param;

	}

	/* ページング */
	private Paging paging = null;

	/**
	 * ページング
	 *
	 * @param paging    Paging
	 * @return  SelectBuilder
	 */
	public SelectBuilder paging (Paging paging) {

		this.paging = paging;

		if (!paging.perAll()) {
			limit(paging.per());
			offset(paging.start() - 1);
		}

		return this;

	}

	/**
	 * ページング情報を取得する
	 *
	 * @return  ページング情報
	 */
	public Paging paging () {

		return paging;

	}

	// endregion

	// region FOR UPDATE

	/* FOR UPDATE */
	private boolean forUpdate = false;

	/**
	 * FOR UPDATE
	 *
	 * @return	SelectBuilder
	 */
	public SelectBuilder forUpdate () {

		requireNoShare();
		this.forUpdate = true;
		return this;

	}

	// endregion

	// region FOR UPDATE NOWAIT

	/* FOR UPDATE NOWAIT */
	private boolean forUpdateNoWait = false;

	/**
	 * FOR UPDATE NOWAIT
	 *
	 * @return	SelectBuilder
	 */
	public SelectBuilder forUpdateNoWait () {

		requireNoShare();
		this.forUpdateNoWait = true;
		return this;

	}

	// endregion

	// region FOR UPDATE SKIP LOCKED

	/* FOR UPDATE SKIP LOCKED */
	private boolean forUpdateSkipLocked = false;

	/**
	 * FOR UPDATE SKIP LOCKED
	 *
	 * @return	SelectBuilder
	 */
	public SelectBuilder forUpdateSkipLocked () {

		requireNoShare();
		this.forUpdateSkipLocked = true;
		return this;

	}

	// endregion

	// region FOR SHARE（3.3.0）

	/* 共有ロックの待ち方（"" / " NOWAIT" / " SKIP LOCKED"。指定していなければ null） */
	private String shareLock = null;

	/**
	 * 共有ロック（{@code FOR SHARE}）。取れるまで待つ（3.3.0）
	 *
	 * <p>
	 * <b>読んだ行が、トランザクションの終わりまで変わらない・消えないことを確かめる。</b>
	 * 同じ行を {@code forShare} するほかのトランザクションとは待ち合わず、{@code UPDATE} / {@code DELETE} / {@code forUpdate} は待たせる。
	 * {@code forUpdate} と同じく、トランザクションの中で使う（外では文の終わりで外れ、何も守らない）。
	 * </p>
	 * <p>
	 * <b>読んだ行を自分で更新するなら {@link #forUpdate()} を使う。</b>共有ロックを持つ 2 つのトランザクションが
	 * 同じ行を更新すると、互いに相手のロックを待ってデッドロックになる。
	 * </p>
	 *
	 * <p>MySQL / MariaDB には、両方が読める {@code LOCK IN SHARE MODE}（意味は同じ）で書く。</p>
	 *
	 * @return	SelectBuilder
	 * @throws SqlBuildException	{@code forUpdate} 系か、待ち方の違う {@code forShare} 系と両方指定したとき
	 */
	public SelectBuilder forShare () {

		return share("");

	}

	/**
	 * 共有ロック（{@code FOR SHARE NOWAIT}）。待たずに、取れなければ失敗する（{@code SqlExecuteException}）（3.3.0）
	 *
	 * <p>決まりは {@link #forShare()} を見る。</p>
	 *
	 * @return	SelectBuilder
	 * @throws SqlBuildException	{@code forUpdate} 系か、待ち方の違う {@code forShare} 系と両方指定したとき
	 */
	public SelectBuilder forShareNoWait () {

		return share(" NOWAIT");

	}

	/**
	 * 共有ロック（{@code FOR SHARE SKIP LOCKED}）。取れない行を飛ばす（3.3.0）
	 *
	 * <p>決まりは {@link #forShare()} を見る。</p>
	 *
	 * @return	SelectBuilder
	 * @throws SqlBuildException	{@code forUpdate} 系か、待ち方の違う {@code forShare} 系と両方指定したとき
	 */
	public SelectBuilder forShareSkipLocked () {

		return share(" SKIP LOCKED");

	}

	private SelectBuilder share (String wait) {

		if (forUpdate || forUpdateNoWait || forUpdateSkipLocked) {
			throw bothLocks();
		}
		if (shareLock != null && !shareLock.equals(wait)) {
			throw new SqlBuildException("待ち方の違う共有ロックを 2 つ指定しています（FOR SHARE%s と FOR SHARE%s）。どちらか 1 つにしてください"
				.formatted(shareLock, wait));
		}

		this.shareLock = wait;
		return this;

	}

	private void requireNoShare () {

		if (shareLock != null) {
			throw bothLocks();
		}

	}

	private static SqlBuildException bothLocks () {

		return new SqlBuildException(
			"forUpdate 系と forShare 系は同時に指定できません。読んだ行を更新するなら forUpdate、変わらないことだけを確かめるなら forShare にしてください");

	}

	// endregion

	// region オプティマイザヒント（3.3.0）

	/* ヒントに書けない文字（コメントの開け閉め・プレースホルダー・制御文字） */
	private static final java.util.regex.Pattern INVALID_HINT = java.util.regex.Pattern.compile("\\*/|/\\*|\\?|\\p{Cntrl}");

	/* オプティマイザヒント */
	private final List<String> optimizerHints = new ArrayList<>();

	/**
	 * オプティマイザヒントを {@code SELECT} の直後に書く（MySQL の {@code SELECT /*+ ... *}{@code /}。3.3.0）
	 *
	 * <pre>{@code
	 * SQL.select().from(Post.instance()).optimizerHint("MAX_EXECUTION_TIME(1000)")
	 * }</pre>
	 *
	 * <p>
	 * <b>利用者の入力を渡さない。</b>文字がそのまま SQL に入る（{@code ?} では渡せない）。
	 * コメントを閉じる文字などは断るが、ヒントの中身が正しいかは見ない。
	 * </p>
	 *
	 * <ul>
	 *   <li>複数回呼ぶと、呼んだ順に空白でつないで並べる</li>
	 *   <li>綴りの違うヒントや効かないヒントは、MySQL は<b>エラーにせず警告にして無視する</b>。{@code EXPLAIN} などで確かめること</li>
	 *   <li>件数の SQL（{@code rowCountSql}・{@code countUpTo}）では、外側と内側の {@code SELECT} の両方に書く
	 *       （{@code MAX_EXECUTION_TIME} は外側、索引や結合のヒントは内側でだけ効くため）</li>
	 *   <li><b>MariaDB 11.4 は、ヒントをただのコメントとして読み飛ばす</b>（{@code MAX_EXECUTION_TIME} も効かない）</li>
	 *   <li>PostgreSQL では、組み立てたところで {@code DialectException}（黙って外さない）</li>
	 * </ul>
	 *
	 * @param hint	ヒント
	 * @return	SelectBuilder
	 * @throws SqlBuildException	空か、コメントを閉じる・開く文字、{@code ?}、制御文字（改行など）を含むとき
	 */
	public SelectBuilder optimizerHint (String hint) {

		if (hint == null || hint.isBlank() || INVALID_HINT.matcher(hint).find()) {
			throw new SqlBuildException(
				"optimizerHint に書けない文字列です（空・*/・/*・?・制御文字は使えません）: " + hint);
		}

		this.optimizerHints.add(hint.strip());
		return this;

	}

	private void sqlOptimizerHint (SqlWriter sb) {

		if (!optimizerHints.isEmpty()) {
			sb.dialect().optimizerHint(sb.builder(), optimizerHints);
		}

	}

	// endregion

	/*
	 * 書き出し先の最初の大きさ（2.7.5）。
	 * 全列の SELECT はふつう数百文字なので、16 文字から伸ばすと 5 回ほど写し直していた
	 */
	private static final int SQL_CAPACITY = 512;

	/*
	 * 書き出し先の大きさの見込みの上限。IN に値を何千も並べた 1 回で、その表のどの文にも大きく取らないようにする
	 */
	private static final int SQL_CAPACITY_HINT_MAX = 16 * 1024;

	/*
	 * 主表のクラスごとの、書き出し先の大きさの見込み（書いた長さで上げ下げする。上限つき）。
	 * 列の多い表の全列の SELECT は数千文字になり、512 文字から倍々に伸ばすと文の 2〜3 倍を写し直していた。
	 * 見込みなので、同時に書き換えて小さい値が残っても字面は変わらない（伸び直すだけ。2.7.19）。
	 * ClassValue に置くので、数はテーブルのクラスの数で止まり、クラスローダーも引き留めない
	 */
	private static final ClassValue<AtomicInteger> SQL_LENGTH_HINT = new ClassValue<>() {

		@Override
		protected AtomicInteger computeValue (Class<?> type) {
			return new AtomicInteger(SQL_CAPACITY);
		}

	};

	/**
	 * 主表のクラスの見込み（主表が分からなければ null）
	 */
	private AtomicInteger sqlLengthHint () {

		ITable table = switch (from) {
			case Table t -> t;
			case FromQuery q -> q.firstTableOrNull();
			case null, default -> null;
		};

		return table == null ? null : SQL_LENGTH_HINT.get(table.getClass());

	}

	/**
	 * 書いた長さで見込みを直す
	 *
	 * <p>
	 * 長ければ（上限まで）そこまで上げる。見込みの 4 分の 1 にも届かなければ半分に下げる
	 * （IN に値を多く並べた 1 回のあと、その表の短い文がずっと大きく取り続けないように）。
	 * </p>
	 *
	 * @param hint		見込み
	 * @param capacity	今回取った大きさ
	 * @param length	書いた長さ
	 */
	private static void updateSqlLengthHint (AtomicInteger hint, int capacity, int length) {

		if (length > capacity) {
			if (length <= SQL_CAPACITY_HINT_MAX) {
				hint.set(length);
			}
		} else if (length < capacity / 4 && capacity > SQL_CAPACITY) {
			hint.set(Math.max(SQL_CAPACITY, capacity / 2));
		}

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public String sql (io.jimble.db.dialect.Dialect dialect) {

		// AS `表__列` を付けるか（3.0.0 から既定は付けない。結果は labels で位置ごとに入れ子にする）
		return build(dialect, io.jimble.db.internal.sql.select.SelectAlias.enabled(), false);

	}

	/**
	 * FROM の副問い合わせとしての SQL（3.3.0）。外側が列の名前で引くので、{@code sql.select_alias} でも別名を付けない
	 */
	String derivedSql (io.jimble.db.dialect.Dialect dialect) {

		return build(dialect, false, true);

	}

	private String build (io.jimble.db.dialect.Dialect dialect, boolean alias, boolean derived) {

		AtomicInteger hint = sqlLengthHint();
		int capacity = hint == null ? SQL_CAPACITY : hint.get();

		SqlWriter sb = new SqlWriter(new StringBuilder(capacity), dialect);

		// SELECT（位置ごとの結果のキーと、SELECT 句が値を含むかも、書くのと同じ 1 回のたどりで決める）
		sqlSelect(sb, alias, derived);

		// FROM
		sqlFrom(sb);

		// 副問い合わせの SELECT 句の値も、同じ字面のまま列の型を変える
		this.resultCacheable &= !sb.sourceValues();

		// WHERE
		sqlWhere(sb);

		// GROUP BY
		sqlGroupBy(sb);

		// HAVING
		sqlHaving(sb);

		// ORDER BY
		sqlOrderBy(sb);

		// LIMIT
		sqlLimitOffset(sb);

		// FOR UPDATE
		sqlForUpdate(sb);

		this.subqueryTables = sb.subqueryTables();
		this.unknownSource = sb.unknownSource();

		if (hint != null) {
			updateSqlLengthHint(hint, capacity, sb.length());
		}

		return sb.toString();

	}

	/**
	 * FROM の先頭
	 */
	private IFrom firstFrom () {

		return from instanceof FromQuery query ? query.firstOrNull() : from;

	}

	/**
	 * メインテーブルを取得する
	 *
	 * @return  メインテーブル。FROM が無いか、先頭が副問い合わせ（{@link SQL#sub}）なら null
	 */
	public Table mainTable () {

		// 副問い合わせが先頭なら、主表は無い（結合した表を主表と取り違えない。3.3.0）
		if (from == null || firstFrom() instanceof SubQuery) {
			return null;
		}

		return (Table) from.getTableList().getFirst();

	}

	/**
	 * メインテーブル PKカラムを取得する
	 *
	 * @return  メインテーブル PKカラム
	 */
	public Column mainTablePkColumn () {

		Table mainTable = mainTable();
		if (mainTable == null) {
			return null;
		}

		for (Column column : mainTable.getColumnList()) {
			if ("id".equals(column.name())
				|| column.isPrimaryKey()) {
				return column;
			}
		}

		return null;

	}

	/**
	 * IDのみSELECTするSQL
	 *
	 * @return  SQL
	 */
	public String simpleSql () {

		return simpleSql(io.jimble.db.dialect.Dialects.defaultDialect());

	}

	/**
	 * IDのみSELECTするSQL（要件 F-D-30）
	 *
	 * @param dialect	方言
	 * @return  SQL
	 */
	public String simpleSql (io.jimble.db.dialect.Dialect dialect) {

		return simpleBuilder().sql(dialect);

	}

	/**
	 * 主キーだけを SELECT する写し（{@link #simpleSql} と同じ SQL になる。DB が位置で入れ子にして読むのに使う）
	 *
	 * <p>
	 * 写しで組む（要件 D-190）。1.4 までは自分の SELECT 句に PK 列を足していたので、
	 * <b>呼ぶたびに PK 列が1本ずつ増え</b>、そのあとの sql() にも混ざっていた。
	 * </p>
	 *
	 * @return	写し
	 */
	private SelectBuilder simpleBuilder () {

		SelectBuilder target = copy();

		Column column = target.mainTablePkColumn();
		if (column != null) {
			target.select(column);
		}
		if (target.selectList.isEmpty()) {
			target.setSelectList();
		}

		return target;

	}

	/**
	 * 全件数取得SQL
	 *
	 * @return	全件数取得SQL
	 */
	public String rowCountSql () {

		return rowCountSql(io.jimble.db.dialect.Dialects.defaultDialect());

	}

	/**
	 * 全件数取得SQL（要件 F-D-30）
	 *
	 * @param dialect	方言
	 * @return	全件数取得SQL
	 */
	public String rowCountSql (io.jimble.db.dialect.Dialect dialect) {

		return countSql(dialect, false);

	}

	/**
	 * 上限つきの件数の SQL（{@code db.countUpTo} が使う。3.3.0）
	 *
	 * <p>{@link #rowCountSql(io.jimble.db.dialect.Dialect)} の内側に {@code LIMIT ?} を付けたもの。値は {@link #countUpToParams(long)}。</p>
	 *
	 * @param dialect	方言
	 * @return	SQL
	 */
	public String countUpToSql (io.jimble.db.dialect.Dialect dialect) {

		return countSql(dialect, true);

	}

	/**
	 * 上限つきの件数の SQL のパラメータ（3.3.0）
	 *
	 * @param max	数える上限（1 以上）
	 * @return	パラメータ
	 * @throws SqlBuildException	上限が 1 より小さいとき
	 */
	public List<Object> countUpToParams (long max) {

		if (max < 1) {
			throw new SqlBuildException("件数の上限は 1 以上にしてください: " + max);
		}

		List<Object> params = new ArrayList<>(rowCountParams());
		params.add(max);
		return params;

	}

	/**
	 * 件数の SQL（SELECT 句・ORDER BY・LIMIT / OFFSET・ロックは使わない）
	 */
	private String countSql (io.jimble.db.dialect.Dialect dialect, boolean limited) {

		SqlWriter sb = new SqlWriter(dialect);

		// SELECT（ヒントは外側と内側の両方に書く。どちらで効くかがヒントの種類で違う）
		sb.append("SELECT");
		sqlOptimizerHint(sb);
		sb.append(" COUNT(__count_table.cnt) AS cnt");

		// FROM
		sb.append(" FROM (");

		// SELECT
		sb.append("SELECT");
		sqlOptimizerHint(sb);
		sb.append(" 1 AS cnt");

		// FROM
		sqlFrom(sb);

		// WHERE
		sqlWhere(sb);

		// GROUP BY
		sqlGroupBy(sb);

		// HAVING
		sqlHaving(sb);

		if (limited) {
			sb.append(" LIMIT ?");
		}

		sb.append(") __count_table");

		return sb.toString();

	}

	/**
	 * SELECT句SQL
	 *
	 * @param sb	書き出し先
	 * @param alias	列に AS `表__列` を付けるか
	 * @param derived	FROM の副問い合わせとして書くか（詰めた全列の AS `表__列` を外す）
	 */
	private void sqlSelect(SqlWriter sb, boolean alias, boolean derived) {

		/*
		 * <b>何も出ない組み立てを通さない（D-174）。</b>
		 *
		 * 引数無しの {@code select()} は FROM のテーブルから列を並べるので、
		 * FROM が無いと<b>列も出ない</b>——{@code SELECT} だけの SQL になる。
		 * ここで落とさないと、気づくのは DB の構文エラーである。
		 *
		 * <b>「FROM が無い」だけでは落とさない。</b>
		 * 列を名指ししてあれば {@code SELECT NOW()} のような文は成り立つ——
		 * <b>落とすのは、列も FROM も無いときだけ</b>である。
		 */
		if (from == null && selectList.isEmpty()) {
			throw new SqlBuildException(
				"SELECT する列も FROM もありません（列は from(...) のテーブルから並べます）");
		}

		sb.append("SELECT");
		sqlOptimizerHint(sb);
		if (selectList.isEmpty()) {
			writeAllColumns(sb, alias);
			return;
		}

		List<String> labels = new ArrayList<>(selectList.size());
		boolean parameters = false;

		for (int i = 0; i < selectList.size(); i++) {
			ISelect listed = selectList.get(i);
			ISelect select = derived && materializedColumns != null ? materializedColumns.getOrDefault(listed, listed) : listed;
			if (i > 0) {
				sb.append(",");
			}
			sb.append(" ");
			select.selectSql(sb);
			if (alias && select instanceof Column column) {
				sb.append(" AS ");
				if (column.getClass() == Column.class) {
					// 列が覚えた別名の字面を使う（getJoinSelectName を上書きした列は毎回囲む）
					column.joinNameSql(sb);
				} else {
					sb.identifier(column.getJoinSelectName());
				}
			}
			labels.add(select.resultLabel());
			parameters |= select.hasParameter();
		}

		this.resultLabels = labels;
		this.resultCacheable = !parameters;

	}

	/**
	 * 全テーブルの全列を書く
	 *
	 * <p>
	 * {@link #setSelectList()} で詰めてから書いたときと同じ字面になる。
	 * 列の字面はテーブルが方言ごとに 1 回だけ作る（{@link Table#selectAllSql}）。
	 * </p>
	 *
	 * @param sb	書き出し先
	 */
	private void writeAllColumns (SqlWriter sb, boolean alias) {

		List<ITable> tableList = allColumnsTables != null ? allColumnsTables : from.getTableList();

		if (tableList != null && tableList.isEmpty() && firstFrom() instanceof SubQuery) {
			throw new SqlBuildException(
				"FROM の副問い合わせの列は、SELECT 句に自分で並べてください（例: SQL.select(hits.column(\"id\")).from(hits)）");
		}

		allColumnsWritten = true;
		allColumnsTables = tableList;

		this.resultLabels = List.of();
		this.resultCacheable = true;

		if (tableList == null) {
			return;
		}

		/*
		 * 結果のキーは、1 表なら表が覚えた変えられない一覧をそのまま使う（3.0.1。3.0.0 は毎回新しいリストに写していた）。
		 * 2 表から先は、そのときだけつなぐ
		 */
		List<String> first = null;
		List<String> merged = null;
		boolean parameters = false;

		boolean written = false;
		for (ITable iTable : tableList) {

			Table table = (Table) iTable;
			List<String> labels;

			if (written) {
				// 書き出し先へじかに書き、1 列も無ければ "," ごと戻す（別の書き出し先に作って写さない）
				int mark = sb.length();
				sb.append(",");
				labels = table.selectAllSql(sb, alias);
				if (labels.isEmpty()) {
					sb.setLength(mark);
				}
			} else {
				labels = table.selectAllSql(sb, alias);
				written = !labels.isEmpty();
			}

			if (!labels.isEmpty()) {
				if (first == null) {
					first = labels;
				} else {
					if (merged == null) {
						merged = new ArrayList<>(first.size() + labels.size() * (tableList.size() - 1));
						merged.addAll(first);
					}
					merged.addAll(labels);
				}
			}

			parameters |= table.selectAllHasParameters();

		}

		this.resultLabels = merged != null ? merged : first != null ? first : List.of();
		this.resultCacheable = !parameters;

	}

	/**
	 * 全テーブルのselect句を設定する
	 */
	private void setSelectList () {

		if (from != null) {
			setSelectList(from.getTableList());
		}

	}

	/**
	 * 指定したテーブルの全列を select 句に設定する
	 *
	 * @param tableList	テーブルの並び（null なら何もしない）
	 */
	private void setSelectList (List<ITable> tableList) {

		if (tableList == null) {
			return;
		}

		if (materializedColumns == null) {
			materializedColumns = new IdentityHashMap<>();
		}

		for (ITable iTable : tableList) {
			Table table = (Table) iTable;
			for (Column column : table.getColumnList()) {
				ISelect named = column.as(column.getJoinSelectName());
				materializedColumns.put(named, column);
				select(named);
			}
		}

	}

	/**
	 * FROM句SQL
	 *
	 * @param sb	書き出し先
	 */
	private void sqlFrom(SqlWriter sb) {

		if (from != null) {
			sb.append(" FROM");
			this.from.fromSql(sb);
		}

	}

	/**
	 * WHERE句SQL
	 *
	 * @param sb	書き出し先
	 */
	private void sqlWhere(SqlWriter sb) {

		if (!whereList.isEmpty()) {
			sb.append(" WHERE ");
			for (int i = 0; i < whereList.size(); i++) {
				IWhere where = whereList.get(i);
				if (i > 0) {
					String logicalOperator = where.logicalOperator();
					if (logicalOperator == null || logicalOperator.isEmpty()) {
						sb.append(" AND ");
					} else {
						sb.append(" ");
						sb.append(logicalOperator);
						sb.append(" ");
					}
				}
				sb.append("(");
				where.whereSql(sb);
				sb.append(")");
			}
		}

	}

	/**
	 * GROUP BY句SQL
	 *
	 * @param sb	書き出し先
	 */
	private void sqlGroupBy(SqlWriter sb) {

		if (!groupByList.isEmpty()) {
			sb.append(" GROUP BY");
			for (int i = 0; i < groupByList.size(); i++) {
				if (i > 0) {
					sb.append(",");
				}
				sb.append(" ");
				groupByList.get(i).selectSql(sb);
			}
		}

	}

	/**
	 * HAVING句SQL
	 *
	 * @param sb	書き出し先
	 */
	private void sqlHaving(SqlWriter sb) {

		if (!havingList.isEmpty()) {
			sb.append(" HAVING ");
			for (int i = 0; i < havingList.size(); i++) {
				IWhere where = havingList.get(i);
				if (i > 0) {
					String logicalOperator = where.logicalOperator();
					if (logicalOperator == null || logicalOperator.isEmpty()) {
						sb.append(" AND ");
					} else {
						sb.append(" ");
						sb.append(logicalOperator);
						sb.append(" ");
					}
				}
				sb.append("(");
				where.whereSql(sb);
				sb.append(")");
			}
		}

	}

	/**
	 * ORDER BY句SQL
	 *
	 * @param sb	書き出し先
	 */
	private void sqlOrderBy(SqlWriter sb) {

		if (!orderByList.isEmpty()) {
			sb.append(" ORDER BY ");
			for (int i = 0; i < orderByList.size(); i++) {
				if (i > 0) {
					sb.append(", ");
				}
				orderByList.get(i).orderBySql(sb);
			}
		}

	}

	/**
	 * LIMIT句SQL
	 *
	 * @param sb	書き出し先
	 */
	private void sqlLimitOffset(SqlWriter sb) {

		if (limit >= 0) {
			sb.append(" LIMIT ?");
			if (offset >= 0) {
				sb.append(" OFFSET ?");
			}
		}

	}

	/**
	 * FOR UPDATE句SQL
	 *
	 * @param sb	書き出し先
	 */
	private void sqlForUpdate(SqlWriter sb) {

		if (forUpdate) {
			sb.append(" FOR UPDATE");
		} else if (forUpdateNoWait) {
			sb.append(" FOR UPDATE NOWAIT");
		} else if (forUpdateSkipLocked) {
			sb.append(" FOR UPDATE SKIP LOCKED");
		} else if (shareLock != null) {
			sb.append(sb.dialect().shareLock(shareLock));
		}

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public List<Object> params() {

		/*
		 * 木を 1 回たどって、平らなリストに直接足す（2.7.5）。
		 * 2.7.4 までは句ごとに hasParameter() と getParameter() で 2 回たどり、
		 * 入れ子のリストを作ってから Parameter.flatten で平らにしていた。並びは同じ
		 */
		List<Object> params = new ArrayList<>();

		// SELECT
		for (ISelect select : selectList) {
			select.collectParameters(params);
		}

		// SELECT（全列を書いたあと。2.7.4 は sql() で全列を selectList に詰めていたので、その列の値もここに来た）
		if (allColumnsWritten && selectList.isEmpty() && allColumnsTables != null) {
			for (ITable iTable : allColumnsTables) {
				((Table) iTable).selectAllParameters(params);
			}
		}

		// FROM
		if (from != null) {
			from.collectParameters(params);
		}

		// WHERE
		for (IWhere where : whereList) {
			where.collectParameters(params);
		}

		// GROUP BY
		for (ISelect select : groupByList) {
			select.collectParameters(params);
		}

		// HAVING
		for (IWhere where : havingList) {
			where.collectParameters(params);
		}

		// ORDER BY
		for (IOrderBy orderBy : orderByList) {
			orderBy.collectParameters(params);
		}

		// LIMIT
		if (limit >= 0) {
			params.add(countParameter(limitParam, limit));
			if (offset >= 0) {
				params.add(countParameter(offsetParam, offset));
			}
		}

		return params;

	}

	/**
	 * LIMIT / OFFSET のパラメータ（印があれば印。template の外では断る）
	 */
	private static Object countParameter (TemplateParam param, long value) {

		if (param == null) {
			return value;
		}
		io.jimble.db.internal.sql.template.TemplateScope.requireBuilding(param);
		return param;

	}

	/**
	 * 全件数取得SQLパラメータを取得する
	 */
	public List<Object> rowCountParams() {

		List<Object> params = new ArrayList<>();

		// FROM
		if (from != null) {
			if (from.hasParameter()) {
				params.add(from.getParameter());
			}
		}

		// WHERE
		for (IWhere where : whereList) {
			if (where.hasParameter()) {
				params.add(where.getParameter());
			}
		}

		// GROUP BY
		for (ISelect select : groupByList) {
			if (select.hasParameter()) {
				params.add(select.getParameter());
			}
		}

		// HAVING
		for (IWhere where : havingList) {
			if (where.hasParameter()) {
				params.add(where.getParameter());
			}
		}

		return Parameter.flatten(params);

	}

	/**
	 * {@inheritDoc}
	 */
	/**
	 * 条件と並び順を Data からまとめて読む（<b>許した列だけ</b>。D-224）
	 *
	 * <p>リクエストを渡すときはこちらを使う。許していない列が来たら {@link SqlBuildException}。</p>
	 *
	 * @param data		{@code where} / {@code order} を持つもの
	 * @param allowed	条件や並び順に使ってよい列
	 * @return	SelectBuilder
	 */
	public SelectBuilder apply (Data data, IColumn... allowed) {

		AllowedColumns.checkQuery(data, allowed);

		return apply(data);

	}

	@Override
	public SelectBuilder apply(Data data) {

		// まとめて読むので、無い句は無いまま（where(Data) の「包むキーが無ければ例外」は通さない）
		for (IWhere w : whereList(data)) {
			where(w);
		}
		orderBy(data);
		return this;

	}


	// region 内省（要件 F-D-28）

	/**
	 * FROM（結合を含む）
	 *
	 * <p>
	 * <b>組み立てた SQL を、あとから読むための口。</b>
	 * SQL 結果のキャッシュが「どのテーブルに触るか」「結合先が1行に決まるか」を知るのに使う。
	 * </p>
	 *
	 * @return	FROM。指定していなければ null
	 */
	public IFrom from () {

		return from;

	}

	/**
	 * このクエリが触るテーブル（結合を含む）
	 *
	 * @return	テーブル。FROM が無ければ空
	 */
	public List<ITable> tableList () {

		return from == null ? List.of() : from.getTableList();

	}

	/**
	 * WHERE
	 *
	 * @return	WHERE
	 */
	public List<IWhere> whereList () {

		return List.copyOf(whereList);

	}

	/**
	 * SQL に LIMIT を書くか（params() の最後に LIMIT・OFFSET の順で値が並ぶ。3.0.2）
	 */
	boolean writesLimit () {

		return limit >= 0;

	}

	/**
	 * SQL に OFFSET を書くか（3.0.2）
	 */
	boolean writesOffset () {

		return limit >= 0 && offset >= 0;

	}

	/**
	 * 件数を絞っているか（{@code LIMIT} / {@code OFFSET}）
	 *
	 * <p>
	 * <b>絞っていると、行が変わっていなくても中身が変わる。</b>
	 * {@code ORDER BY name LIMIT 1} は、別の行の名前が変わるだけで
	 * 返る行が入れ替わる。SQL 結果のキャッシュはこれを見て安全側に倒す。
	 * </p>
	 *
	 * @return	絞っていれば true
	 */
	public boolean hasRowLimit () {

		return limit >= 0 || offset >= 0;

	}

	// endregion

}
