package io.jimble.db.sql;

import io.jimble.db.internal.sql.query.order_by.IOrderBy;
import io.jimble.db.internal.sql.query.order_by.OrderByQuery;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.column.TemporaryColumn;
import io.jimble.db.sql.definition.table.Table;
import io.jimble.db.sql.query.dsl.Dsl;
import io.jimble.db.sql.query.where.IWhere;
import io.jimble.util.data.Data;
import io.jimble.util.paging.Paging;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * キーセット（カーソル）方式のページング（3.1.0）
 *
 * <pre>
 * // 並びは定数にしておく（カーソルはこの並びに結びつく）
 * static final Keyset NEWEST = Keyset.of(Product.created_at.desc(), Product.id.desc());
 *
 * KeysetPage page = db.selectKeyset(
 *     SQL.select().from(Product.instance()).where(Product.shop_id.eq(shopId)),
 *     NEWEST,
 *     context.request().bodyQuery().getString("cursor"),   // 1 ページ目は null
 *     20);
 *
 * page.list();            // 20 件
 * page.hasNext();         // 次があるか
 * page.nextCursor();      // 「次へ」に付けるカーソル
 * page.previousCursor();  // 「前へ」に付けるカーソル
 * </pre>
 *
 * <h2>LIMIT / OFFSET との違い</h2>
 * <p>
 * {@code OFFSET 100000} は<b>読み飛ばす 10 万行を毎回読む</b>ので、後ろのページほど遅くなる。
 * キーセットは「前のページの最後の行のキーより後ろ」を WHERE で引くので、
 * <b>並びのインデックスがあれば何ページ目でも同じ速さ</b>になる。
 * 代わりに、ページ番号で飛ぶことと、総件数を出すことはできない。
 * </p>
 *
 * <h2>キーの決まり（{@link #of} と {@link #fetch} が確かめる）</h2>
 * <ul>
 *   <li><b>NOT NULL の列だけ。</b>NULL は大小を比べられず、NULL の行が黙って抜け落ちる</li>
 *   <li><b>メインテーブルの主キーを必ず含める。</b>キーが一意でないと、ページの境目で行がこぼれるか二重に出る。
 *       日時などで並べるときは、最後に主キーを足す（{@code created_at DESC, id DESC}）</li>
 *   <li><b>子の表との 1 対多の結合をしない。</b>同じ主キーが何行にも出るので、ページの境目で子の行がこぼれる
 *       （多対 1 の結合、たとえば記事に書き手を付けるのはよい）</li>
 *   <li><b>NOT NULL でも浮動小数（FLOAT / DOUBLE）の列は使えない</b></li>
 *   <li><b>ビルダーに ORDER BY / LIMIT / OFFSET / paging を書かない。</b>並びと件数はここで決める</li>
 *   <li>速さのためには、キーと同じ並びのインデックスを張る（{@code (shop_id, created_at, id)} など）</li>
 * </ul>
 *
 * <h2>カーソル</h2>
 * <p>
 * カーソルは<b>キーの値に {@value #KEY_CURSOR_SECRET} で署名した文字列</b>で、URL にそのまま載せられる。
 * 中身は隠れない（キーの値は読める）。読めないカーソル（改ざん・別の一覧のもの・鍵の入れ替え）は
 * 例外にせず 1 ページ目を返し、{@link KeysetPage#invalidCursor()} で知らせる。
 * </p>
 */
public final class Keyset {

	/** 設定キー：カーソルに署名する鍵 */
	public static final String KEY_CURSOR_SECRET = "paging.cursor_secret";

	/** 設定キー：古い鍵（読むときだけ試す。鍵の入れ替え用） */
	public static final String KEY_CURSOR_PREVIOUS_SECRETS = "paging.cursor_previous_secrets";

	/** キーの数の上限（WHERE が キーの数の 2 乗で長くなるので） */
	static final int MAX_KEYS = 8;

	/**
	 * キー 1 つ
	 *
	 * @param column		列
	 * @param descending	降順か
	 */
	private record Key (Column column, boolean descending) {}

	/* キーの並び */
	private final List<Key> keys;

	/* カーソルの署名に結びつける名前（並びが違えば違う名前） */
	private final String scope;

	private Keyset (List<Key> keys) {

		this.keys = List.copyOf(keys);
		this.scope = "jimble.keyset:" + this.keys.stream()
			.map(key -> key.column().table().name() + "." + key.column().name() + (key.descending() ? " DESC" : " ASC"))
			.collect(Collectors.joining(","));

	}

	/**
	 * 並びを決める
	 *
	 * @param orderBy	並び（{@code 列.asc()} / {@code 列.desc()}。最後に主キー）
	 * @return	キーセット
	 * @throws SqlBuildException	並びが無い・列でない・NULL になれる列・同じ列が 2 回あるとき
	 */
	public static Keyset of (IOrderBy... orderBy) {

		if (orderBy == null || orderBy.length == 0) {
			throw new SqlBuildException("Keyset.of(...) に並びがありません（例: Keyset.of(Product.created_at.desc(), Product.id.desc())）");
		}

		if (orderBy.length > MAX_KEYS) {
			throw new SqlBuildException("Keyset.of(...) のキーは %d 個までです（%d 個来ました）".formatted(MAX_KEYS, orderBy.length));
		}

		List<Key> keys = new ArrayList<>(orderBy.length);
		for (IOrderBy order : orderBy) {
			Key key = toKey(order);
			if (keys.stream().anyMatch(k -> k.column().equals(key.column()))) {
				throw new SqlBuildException("Keyset.of(...) に同じ列が 2 回あります: " + key.column());
			}
			keys.add(key);
		}

		return new Keyset(keys);

	}

	/**
	 * 並びをキーにする
	 */
	private static Key toKey (IOrderBy order) {

		if (!(order instanceof OrderByQuery query)
			|| !(query.select() instanceof Column column)
			|| column instanceof TemporaryColumn) {
			throw new SqlBuildException(
				"Keyset.of(...) には表の列の並び（列.asc() / 列.desc()）を渡してください（%s が来ました）".formatted(order));
		}

		if (column.isNullable()) {
			throw new SqlBuildException(
				("キーセットのキーに NULL になれる列は使えません: %s（NULL の行が黙って抜け落ちます）。"
					+ "NOT NULL の列にするか、列の定義を isNullable = false にしてください").formatted(column));
		}

		Class<?> type = column.clazz();
		if (type == double.class || type == Double.class || type == float.class || type == Float.class) {
			throw new SqlBuildException(
				"キーセットのキーに浮動小数の列は使えません: %s（等しいかを正しく比べられません）".formatted(column));
		}

		return new Key(column, query.isDescending());

	}

	/**
	 * 1 ページ引く
	 *
	 * <p>
	 * 普段は {@code db.selectKeyset(...)} を使う。これはサブの DB やキャッシュつきの引き方など、
	 * <b>引く手段を差し替えたいとき</b>のためのもの。渡したビルダーは書き換えない。
	 * </p>
	 *
	 * @param builder	条件（ORDER BY / LIMIT / OFFSET / paging は書かない）
	 * @param cursor	カーソル（1 ページ目は null か空）
	 * @param per		1 ページの件数（0 以下なら既定、{@code paging.max_per} を超えたら上限まで）
	 * @param select	ビルダーを受け取って行を返すもの（{@code db::selectList}）
	 * @return	ページ
	 * @throws SqlBuildException		ビルダーに並びや件数が書いてある・キーに主キーが無いとき
	 * @throws IllegalStateException	カーソルの鍵が無い・結果にキーの列が無いとき
	 */
	public KeysetPage fetch (SelectBuilder builder, String cursor, long per, Function<SelectBuilder, List<Data>> select) {

		checkBuilder(builder);

		if (select == null) {
			throw new IllegalArgumentException("行を引くもの（db::selectList）を渡してください");
		}

		long size = resolvePer(per);
		boolean hasCursor = cursor != null && !cursor.isEmpty();
		Optional<KeysetCursor.Decoded> decoded = hasCursor
			? KeysetCursor.decode(scope, cursor, keys.size())
			: Optional.empty();
		boolean invalidCursor = hasCursor && decoded.isEmpty();

		if (decoded.isEmpty()) {
			return firstPage(builder, size, invalidCursor, select);
		}

		return decoded.get().direction() == KeysetCursor.Direction.NEXT
			? nextPage(builder, decoded.get().values(), size, select)
			: previousPage(builder, decoded.get().values(), size, select);

	}

	/**
	 * 1 ページ目
	 */
	private KeysetPage firstPage (SelectBuilder builder, long size, boolean invalidCursor,
		Function<SelectBuilder, List<Data>> select) {

		List<Data> rows = run(select, query(builder, null, KeysetCursor.Direction.NEXT, size));
		boolean hasNext = rows.size() > size;
		List<Data> page = head(rows, size);

		return new KeysetPage(page, hasNext, false,
			hasNext ? cursorOf(KeysetCursor.Direction.NEXT, page.getLast()) : null,
			null, invalidCursor);

	}

	/**
	 * 次へ
	 */
	private KeysetPage nextPage (SelectBuilder builder, List<Object> values, long size,
		Function<SelectBuilder, List<Data>> select) {

		List<Data> rows = run(select, query(builder, values, KeysetCursor.Direction.NEXT, size));
		boolean hasNext = rows.size() > size;
		List<Data> page = head(rows, size);

		/*
		 * カーソルの先が空（後ろの行が消された）。前へ戻るカーソルは作れない（基準にする行が無い）ので、
		 * hasPrevious だけ立てて、画面には「最初へ」を出してもらう。
		 */
		if (page.isEmpty()) {
			return new KeysetPage(page, false, true, null, null, false);
		}

		return new KeysetPage(page, hasNext, true,
			hasNext ? cursorOf(KeysetCursor.Direction.NEXT, page.getLast()) : null,
			cursorOf(KeysetCursor.Direction.PREVIOUS, page.getFirst()),
			false);

	}

	/**
	 * 前へ（並びを逆にして引き、画面の順に戻す）
	 */
	private KeysetPage previousPage (SelectBuilder builder, List<Object> values, long size,
		Function<SelectBuilder, List<Data>> select) {

		List<Data> rows = run(select, query(builder, values, KeysetCursor.Direction.PREVIOUS, size));
		boolean hasPrevious = rows.size() > size;

		/*
		 * 満たなかった＝先頭まで戻った。前の行が消されていると 1 ページ目より少ない件数になるので、
		 * 1 ページ目を引き直して、いつもと同じ件数を出す。
		 */
		if (!hasPrevious && rows.size() < size) {
			return firstPage(builder, size, false, select);
		}

		List<Data> page = new ArrayList<>(head(rows, size));
		Collections.reverse(page);

		return new KeysetPage(page, true, hasPrevious,
			cursorOf(KeysetCursor.Direction.NEXT, page.getLast()),
			hasPrevious ? cursorOf(KeysetCursor.Direction.PREVIOUS, page.getFirst()) : null,
			false);

	}

	/**
	 * 引く SQL を組む（渡されたビルダーは書き換えない）
	 *
	 * @param builder	条件
	 * @param values	基準のキーの値（1 ページ目は null）
	 * @param direction	向き
	 * @param size		1 ページの件数（1 件多く引く）
	 * @return	写し
	 */
	SelectBuilder query (SelectBuilder builder, List<Object> values, KeysetCursor.Direction direction, long size) {

		boolean reverse = direction == KeysetCursor.Direction.PREVIOUS;
		SelectBuilder query = builder.copy();

		if (values != null) {
			query.where(after(values, reverse));
		}

		IOrderBy[] orderBy = keys.stream()
			.map(key -> key.descending() != reverse ? key.column().desc() : key.column().asc())
			.toArray(IOrderBy[]::new);

		return query.orderBy(orderBy).limit(size + 1);

	}

	/**
	 * 「基準より後ろ」の条件
	 *
	 * <p>
	 * キーが (a, b, c) なら {@code a ≧ ? AND (a > ? OR (a = ? AND b > ?) OR (a = ? AND b = ? AND c > ?))}
	 * （降順の列は不等号が逆）。先頭の {@code a ≧ ?} は結果を変えない。
	 * MySQL 8.4 は OR の形だけでも (a, b) のインデックスを範囲で読む（3.1.0 で確かめた）が、
	 * <b>OR を範囲に直せない版や、ほかの条件と重なったときにも先頭の列で範囲を切れるように</b>付けておく。
	 * 行値の比較 {@code (a, b) > (?, ?)} は、昇順と降順が混ざると書けないので使わない。
	 * </p>
	 */
	private IWhere after (List<Object> values, boolean reverse) {

		List<IWhere> branches = new ArrayList<>(keys.size());

		for (int i = 0; i < keys.size(); i++) {
			List<IWhere> terms = new ArrayList<>(i + 1);
			for (int j = 0; j < i; j++) {
				terms.add(keys.get(j).column().eq(values.get(j)));
			}
			terms.add(compare(keys.get(i), values.get(i), reverse, false));
			branches.add(terms.size() == 1 ? terms.getFirst() : Dsl.allOf(terms.toArray(IWhere[]::new)));
		}

		IWhere any = branches.size() == 1 ? branches.getFirst() : Dsl.anyOf(branches.toArray(IWhere[]::new));

		if (keys.size() == 1) {
			return any;
		}

		return Dsl.allOf(compare(keys.getFirst(), values.getFirst(), reverse, true), any);

	}

	/**
	 * キー 1 つの比較（後ろへ進む向き）
	 */
	private static IWhere compare (Key key, Object value, boolean reverse, boolean inclusive) {

		boolean greater = key.descending() == reverse;

		if (greater) {
			return inclusive ? key.column().ge(value) : key.column().gt(value);
		}
		return inclusive ? key.column().le(value) : key.column().lt(value);

	}

	/**
	 * 行からカーソルを作る
	 */
	private String cursorOf (KeysetCursor.Direction direction, Data row) {

		List<Object> values = new ArrayList<>(keys.size());

		for (Key key : keys) {
			Object value = KeysetCursor.normalize(valueOf(row, key.column()));
			if (!KeysetCursor.supports(value)) {
				throw new IllegalStateException(
					"キーセットのキー %s を結果から読めません（値: %s）。SELECT に含めてください。型が %s のときはキーにできません"
						.formatted(key.column(), value, value == null ? "null" : value.getClass().getName()));
			}
			values.add(value);
		}

		return KeysetCursor.encode(scope, direction, values);

	}

	/**
	 * 行から列の値を読む（ビルダーの結果は表の名前で入れ子になっている）
	 */
	private static Object valueOf (Data row, Column column) {

		Object table = row.get(column.table().name());
		Data source = table instanceof Data data ? data : row;

		return source.get(column.name());

	}

	/**
	 * ビルダーを確かめる
	 */
	private void checkBuilder (SelectBuilder builder) {

		if (builder == null) {
			throw new SqlBuildException("キーセットで引くビルダーが null です");
		}

		if (builder.hasOrderBy() || builder.hasRowLimit() || builder.paging() != null) {
			throw new SqlBuildException(
				"キーセットで引くビルダーに orderBy / limit / offset / paging は書けません。並びは Keyset.of(...)、件数は per で決めます");
		}

		Table mainTable = builder.mainTable();
		if (mainTable == null) {
			throw new SqlBuildException("キーセットで引くビルダーに from(表) がありません（先頭に副問い合わせは置けません。表を先頭にして結合してください）");
		}

		for (Column pk : primaryKeys(mainTable)) {
			if (keys.stream().noneMatch(key -> key.column().equals(pk))) {
				throw new SqlBuildException(
					("キーセットのキーに主キー %s がありません。キーが一意でないと、ページの境目で行がこぼれるか二重に出ます。"
						+ "最後に主キーを足してください（例: Keyset.of(%s.created_at.desc(), %s.desc())）")
						.formatted(pk, mainTable.name(), pk));
			}
		}

	}

	/**
	 * 主キーの列（宣言が無ければ id という名前の列。{@link SelectBuilder#mainTablePkColumn()} と同じ考え方）
	 */
	private static List<Column> primaryKeys (Table table) {

		List<Column> declared = table.getColumnList().stream().filter(Column::isPrimaryKey).toList();
		if (!declared.isEmpty()) {
			return declared;
		}

		List<Column> byName = table.getColumnList().stream().filter(column -> "id".equals(column.name())).toList();
		if (!byName.isEmpty()) {
			return byName;
		}

		throw new SqlBuildException(
			"キーセットで引く表 %s の主キーが分かりません（列の定義で isPrimaryKey = true にしてください）".formatted(table.name()));

	}

	/**
	 * 1 ページの件数を決める
	 */
	static long resolvePer (long per) {

		long size = per > 0 ? per : Paging.DEFAULT_PER;
		long max = Paging.maxPer();

		if (max > 0 && size > max) {
			size = max;
		}

		// 1 件多く引くので、足してもあふれないところまで
		return Math.min(size, Integer.MAX_VALUE - 1L);

	}

	/**
	 * 先頭から size 件
	 */
	private static List<Data> head (List<Data> rows, long size) {

		return rows.size() > size ? rows.subList(0, (int) size) : rows;

	}

	/**
	 * 引く（null は空にする）
	 */
	private static List<Data> run (Function<SelectBuilder, List<Data>> select, SelectBuilder query) {

		List<Data> rows = select.apply(query);
		return rows == null ? List.of() : rows;

	}

	@Override
	public String toString () {

		return "Keyset(" + scope.substring("jimble.keyset:".length()) + ")";

	}

}
