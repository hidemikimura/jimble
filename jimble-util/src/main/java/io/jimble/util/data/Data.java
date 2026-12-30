package io.jimble.util.data;

import io.jimble.util.annotation.CheckReturnValue;

import io.jimble.util.convertor.Configration;
import io.jimble.util.convertor.PropertyUtil;
import io.jimble.util.internal.convertor.Conversions;
import io.jimble.util.json.Dson;
import io.jimble.util.data.async.Async;
import io.jimble.util.data.definition.IColumn;
import io.jimble.util.data.definition.ITable;

import java.io.OutputStream;
import java.io.Writer;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * データ
 */
public class Data extends LinkedHashMap<String, Object> {

	/**
	 * 空の Data
	 */
	public Data () {

		super();

	}

	/**
	 * 入る数が分かっているときの空の Data（3.0.0）
	 *
	 * <p>
	 * 入る数だけ入れても伸び直さない大きさで作る。中身と使い方は {@link #Data()} と同じ。
	 * 既定の大きさでは 13 個目を入れたところで作り直すので、列の多い行を詰めるときに使う。
	 * </p>
	 *
	 * @param expectedSize	入る数（0 以下なら最小の大きさ）
	 */
	public Data (int expectedSize) {

		super((int) Math.ceil(Math.max(expectedSize, 1) / 0.75d));

	}

	/*
	 * 直列化の版。
	 * SQL 結果キャッシュ（要件 F-D-28）が置き場に書き出すので、
	 * <b>クラスを直すたびに読めなくなる</b>ことがないよう固定する。
	 */
	private static final long serialVersionUID = 1L;

	// region キー存在判定

	/**
	 * キー存在判定
	 *
	 * @param column    IColumn
	 * @return  存在する場合 = true
	 */
	public boolean containsKey (IColumn column) {

		Data table = findTable(column);
		return table != null && table.containsKey(column.name());

	}

	/**
	 * キー存在判定
	 *
	 * @param table    ITable
	 * @return  存在する場合 = true
	 */
	public boolean containsKey (ITable table) {

		return containsKey(table.name());

	}

	// endregion

	// region 値がnullか判定する

	/**
	 * 値がnullか判定する
	 *
	 * @param key	キー
	 * @return 存在しない or 値がnullの場合 = true
	 */
	public boolean isNull (String key) {

		if (!containsKey(key)) {
			return true;
		}

		return get(key) == null;

	}

	/**
	 * 値がnullか判定する
	 *
	 * @param column	IColumn
	 * @return 存在しない or 値がnullの場合 = true
	 */
	public boolean isNull (IColumn column) {

		if (!containsKey(column)) {
			return true;
		}

		return getObject(column) == null;

	}

	// endregion

	// region 文字列値が空か判定する

	/**
	 * 文字列値が空か判定する
	 *
	 * @param key	キー
	 * @return 存在しない or 値がnullの場合 or 値が空文字の場合 = true
	 */
	public boolean isStringEmpty (String key) {

		if (!containsKey(key)) {
			return true;
		}

		return getString(key) == null || getString(key).isEmpty();

	}

	/**
	 * 文字列値が空か判定する
	 *
	 * @param column	IColumn
	 * @return 存在しない or 値がnullの場合 or 値が空文字の場合 = true
	 */
	public boolean isStringEmpty (IColumn column) {

		if (!containsKey(column)) {
			return true;
		}

		return getString(column) == null || getString(column).isEmpty();

	}

	// endregion

	// region テーブルデータを取得する

	/**
	 * テーブルデータを取得する
	 *
	 * @param column    IColumn
	 * @return  Data
	 */
	private Data getTableData (IColumn column) {

		String table = column.table().name();

		// 表の Data が入っていれば 1 回の get で返す（3.0.1。2.x は containsKey・isNull・get と同じキーを 3 回引いていた）
		Object value = get(table);
		if (value instanceof Data data) {
			return data;
		}

		if (containsKey(table)) {
			return getData(table);
		}

		return this;

	}

	/**
	 * テーブルデータを取得する
	 *
	 * @param column    IColumn
	 * @return  Data
	 */
	private Data getTableDataOptional (IColumn column) {

		if (!containsKey(column.table().name())) {
			putData(column.table().name(), new Data());
		}

		return getData(column.table().name());

	}

	// endregion


	// region データを追加する

	/**
	 * データを追加する
	 *
	 * @param column    IColumn
	 * @param value     値
	 * @return  Data
	 */
	public Data putData (IColumn column, Object value) {

		getTableDataOptional(column).putData(column.name(), value);
		return this;

	}

	/**
	 * データを追加する
	 * テーブルネストされていればそこに、されてなければ直接追加する
	 *
	 * @param column	IColumn
	 * @param value		値
	 * @return	Data
	 */
	public Data putDataTakeCare (IColumn column, Object value) {

		if (!containsKey(column.table().name())) {
			putData(column.name(), value);
		} else {
			getTableDataOptional(column).putData(column.name(), value);
		}

		return this;

	}

	// endregion

	// region データを削除する

	/**
	 * データを削除する
	 *
	 * @param column	IColumn
	 * @return	Data
	 */
	public Data removeData (IColumn column) {

		getTableDataOptional(column).remove(column.name());
		return this;

	}

	// endregion

	// region 値を設定する

	/**
	 * 値を設定する
	 *
	 * @param key	キー
	 * @param value	値
	 * @return	自身
	 */
	public Data putData (String key, Object value) {

		put(key, value);
		return this;

	}

	/**
	 * 値を設定する
	 *
	 * @param map	マップ
	 * @return	自身
	 */
	public Data putAllData (Map<String, Object> map) {

		if (map != null) {
			putAll(map);
		}

		return this;

	}

	// endregion

	// endregion


	// region Data型で値を取得する

	/**
	 * Data型で値を取得する
	 *
	 * @param key キー
	 * @return 値（無ければ null）
	 * @throws DataConversionException	あるのに Data として読めない（2.0。1.x は null）
	 */
	public Data getData (String key) {

		// 1 回の get で見る（3.0.1。無いキーも null の値も get は null を返すので、isNull と同じ）
		Object object = get(key);

		if (object == null) {
			return null;
		}

		if (object instanceof Data data) {
			return data;
		}

		/*
		 * Map は Data に置き換える（中身は同じ。返したものへの書き込みが元に届くように）。
		 * それ以外（JSON の文字など）は変換した写しを返し、<b>書き戻さない</b>（要件 D-195）——
		 * 1.x は書き戻していたので、読んだだけで JSON の出力が「文字」から「オブジェクト」に変わっていた。
		 */
		if (object instanceof Map<?, ?> map) {
			return keepConverted(key, copyOf(map));
		}

		return convertToData(key, object);

	}

	/* Map の写し（キーは文字にする） */
	private static Data copyOf (Map<?, ?> map) {

		Data res = new Data();
		for (Map.Entry<?, ?> entry : map.entrySet()) {
			res.put(String.valueOf(entry.getKey()), entry.getValue());
		}
		return res;

	}

	/* Data でも Map でもない値を Data として読む（写しを返す。元には書かない） */
	private static Data convertToData (String key, Object object) {

		// 文字は JSON のオブジェクトとしてだけ読む（Convertor は読めない文字も空の Data にしてしまう）
		if (object instanceof CharSequence text) {
			try {
				Data res = fromJsonString(text.toString());
				if (res == null) {
					throw new DataConversionException(key, object, Data.class);
				}
				return res;
			} catch (io.jimble.util.json.JsonParseException ex) {
				throw conversionFailed(key, object, Data.class, ex);
			}
		}

		try {
			Data res = Conversions.convert(object, Data.class);
			if (res == null) {
				throw new DataConversionException(key, object, Data.class);
			}
			return res;
		} catch (DataConversionException ex) {
			throw ex;
		} catch (Exception ex) {
			// 読めない値を null（1.x）にすると、getDataOptional が空の Data で上書きしていた
			throw conversionFailed(key, object, Data.class, ex);
		}

	}

	/**
	 * Data型で値を取得する（無ければ空の Data を作って入れる）
	 *
	 * <p>
	 * <b>名前のとおり「無ければ作って入れる」</b>——{@code data.getDataOptional("x").put(...)} と書いた値が残る。
	 * 読めない値（文字の {@code "abc"} など）は例外（2.0。1.x は空の Data で<b>元の値を上書き</b>していた）。
	 * </p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateData(String)}、読むだけなら {@link #findData(String)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 * @throws DataConversionException	あるのに Data として読めない
	 */
	public Data getDataOptional (String key) {

		Data res = getData(key);
		if (res == null) {
			res = new Data();
			put(key, res);
		}

		return res;

	}

	/**
	 * Data型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Data getData (IColumn column) {

		return getTableData(column).getData(column.name());

	}

	/**
	 * Data型で値を取得する
	 * 値がない場合は生成して返す
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateData(IColumn)}、読むだけなら {@link #findData(IColumn)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	public Data getDataOptional (IColumn column) {

		return getTableData(column).getDataOptional(column.name());

	}

	/**
	 * 対象テーブルのみのデータを抽出する
	 *
	 * @param table	テーブル
	 * @return	データ
	 */
	public Data extractTableData (ITable table) {

		Data res = new Data();
		Data tableData = getData(table);
		if (tableData == null) {
			return null;
		}

		res.put(table.name(), tableData);

		return res;

	}

	/**
	 * テーブルデータをフラットにする
	 *
	 * @return	データ
	 */
	public Data flattenTable (ITable table) {

		Data res = new Data();
		Data tableData = getData(table);
		if (tableData == null) {
			return null;
		}
		res.putAll(tableData);

		return res;

	}

	/**
	 * テーブルデータをフラットにする
	 *
	 * @return	データ
	 */
	public Data flattenTable (String tableName) {

		Data res = new Data();
		Data tableData = getData(tableName);
		if (tableData == null) {
			return null;
		}
		res.putAll(tableData);

		return res;

	}

	/**
	 * 値をフラットにする
	 *
	 * @return	Data
	 */
	public Data flattenValue () {

		Data res = new Data();
		for (String key : keySet()) {

			Object value = get(key);
			if (value instanceof List<?> list) {
				if (list.isEmpty()) {
					res.put(key, "");
				} else if (list.size() == 1) {
					res.put(key, list.getFirst());
				} else {
					res.put(key, list);
				}
			} else {
				res.put(key, value);
			}

		}

		return res;

	}

	/**
	 * テーブルデータをフラットにする
	 *
	 * @return	データ
	 */
	public Data flattenTable () {

		Data res = new Data();
		for (String key : keySet()) {
			Data tableData = getData(key);
			if (tableData != null) {
				res.putAll(tableData);
			}
		}

		return res;

	}

	/**
	 * Data型で値を取得する
	 *
	 * @param table    テーブル
	 * @return 値
	 */
	public Data getData (ITable table) {

		return getData(table.name());

	}

	/**
	 * Data型で値を取得する
	 * 値がない場合は生成して返す
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateData(ITable)}、読むだけなら {@link #findData(ITable)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param table    テーブル
	 * @return	値
	 */
	public Data getDataOptional (ITable table) {

		return getDataOptional(table.name());

	}

	// endregion

	// region List<Data>型で値を取得する

	/**
	 * {@code List<Data>}型で値を取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Data> getDataList (String key) {

		if (isNull(key)) {
			return null;
		}

		Object object = get(key);

		/*
		 * 要素が Data か Map だけのリストは、Data に揃えて置き換える（中身は同じ）。
		 * それ以外の変換は写しを返し、書き戻さない（要件 D-195）。
		 */
		if (object instanceof List<?> list && list.stream().allMatch(o -> o instanceof Map<?, ?>)) {
			List<Data> res = new ArrayList<>(list.size());
			boolean same = true;
			for (Object o : list) {
				if (o instanceof Data d) {
					res.add(d);
				} else {
					same = false;
					res.add(copyOf((Map<?, ?>) o));
				}
			}
			if (same) {
				@SuppressWarnings("unchecked")
				List<Data> original = (List<Data>) list;
				return original;
			}
			return keepConverted(key, res);
		}

		return convertToDataList(key, object);

	}

	/* 要素が Data か Map だけの一覧ではない値を、Data の一覧として読む（写しを返す。元には書かない） */
	private static List<Data> convertToDataList (String key, Object object) {

		// 一覧でも配列でも文字（JSON の配列）でもないものは読めない（Convertor は 5 も [5] のように包んでしまう）
		if (!(object instanceof List<?>) && !object.getClass().isArray() && !(object instanceof CharSequence)) {
			throw new DataConversionException(key, object, List.class);
		}

		try {
			List<Data> res = object instanceof CharSequence text
				? Dson.decodes(text.toString(), ArrayList.class, Data.class)
				: Conversions.convert(object, ArrayList.class, Data.class);
			if (res == null) {
				throw new DataConversionException(key, object, List.class);
			}
			return res;
		} catch (DataConversionException ex) {
			throw ex;
		} catch (Exception ex) {
			throw conversionFailed(key, object, List.class, ex);
		}

	}

	/**
	 * {@code List<Data>}型で値を取得する
	 * 値がない場合は生成して返す
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateDataList(String)}、読むだけなら {@link #findDataList(String)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Data> getDataListOptional (String key) {

		List<Data> res = getDataList(key);
		if (res == null) {
			res = new ArrayList<>();
			put(key, res);
		}

		return res;

	}

	/**
	 * {@code List<Data>}型で値を取得する
	 *
	 * @param column	列
	 * @return	値
	 */
	public List<Data> getDataList (IColumn column) {

		return getTableData(column).getDataList(column.name());

	}

	/**
	 * {@code List<Data>}型で値を取得する
	 * 値がない場合は生成して返す
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateDataList(IColumn)}、読むだけなら {@link #findDataList(IColumn)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column	列
	 * @return	値
	 */
	public List<Data> getDataListOptional (IColumn column) {

		return getTableData(column).getDataListOptional(column.name());

	}

	// endregion

	// region 読むだけで探す（3.6.0。要件 D-323）

	/*
	 * getDataOptional などの「Optional」は、無ければ作って入れる（1.x からの動き）。
	 * java.util.Optional を返して<b>何も書かない</b>口を、別の名前で持つ。
	 *
	 * - 既にある Data / List<Data> は<b>そのもの</b>を返す（書けば元に届く。遅延読み込みも起こさない）
	 * - 変換が要ったもの（Map・JSON の文字など）は<b>書き換えられない写し</b>を返す。
	 *   書ける写しを返すと、書いた値が黙って消える
	 */

	/**
	 * Data を探す（<b>読むだけ。キーを増やさず、元の値も置き換えない</b>）
	 *
	 * <pre>
	 * String name = row.findData("profile").map(p -&gt; p.getString("name")).orElse("");
	 * </pre>
	 *
	 * <p>
	 * 入っているのが {@code Data} ならそのものを返す（書けば元に届く）。{@code Map} や JSON の文字だったときは
	 * <b>書き換えられない写し</b>を返す（書くと {@code UnsupportedOperationException}）。
	 * {@link #readOnlyCopy()} の中を探したときは、入っているのが {@code Data} でも書き換えられない写しになる。
	 * </p>
	 *
	 * <p>
	 * <b>キーが無いのと null は、どちらも空。</b>分けるなら {@code containsKey(key)} を併せて見る。
	 * 作って入れるなら {@link #getOrCreateData(String)}。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値（キーが無い・null なら空）
	 * @throws DataConversionException	あるのに Data として読めない
	 * @since 3.6.0
	 */
	@CheckReturnValue
	public Optional<Data> findData (String key) {

		Object object = get(key);

		if (object == null) {
			return Optional.empty();
		}
		if (object instanceof Data data) {
			return Optional.of(found(data));
		}
		if (object instanceof Map<?, ?> map) {
			return Optional.of(copyOf(map).readOnlyCopy());
		}

		return Optional.of(convertToData(key, object).readOnlyCopy());

	}

	/**
	 * Data を探す（読むだけ。{@link #findData(String)}）
	 *
	 * @param column	列
	 * @return	値（無い・null なら空）
	 * @throws DataConversionException	あるのに Data として読めない
	 * @since 3.6.0
	 */
	@CheckReturnValue
	public Optional<Data> findData (IColumn column) {

		Data table = findTable(column);
		return table == null ? Optional.empty() : table.findData(column.name()).map(this::found);

	}

	/**
	 * テーブル1つぶんの Data を探す（読むだけ。{@link #findData(String)}）
	 *
	 * @param table	テーブル
	 * @return	値（無い・null なら空）
	 * @throws DataConversionException	あるのに Data として読めない
	 * @since 3.6.0
	 */
	@CheckReturnValue
	public Optional<Data> findData (ITable table) {

		return findData(table.name());

	}

	/**
	 * {@code List<Data>} を探す（<b>読むだけ。キーを増やさず、元の値も置き換えない</b>）
	 *
	 * <p>
	 * 要素が全部 {@code Data} ならその一覧そのものを返す（足せば元に届く）。変換が要ったときは
	 * <b>書き換えられない写し</b>を返す。キーが無いのと null の分け方は {@link #findData(String)} と同じ。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値（キーが無い・null なら空。空の一覧はそのまま返る）
	 * @throws DataConversionException	あるのに一覧として読めない
	 * @since 3.6.0
	 */
	@CheckReturnValue
	public Optional<List<Data>> findDataList (String key) {

		Object object = get(key);

		if (object == null) {
			return Optional.empty();
		}

		if (object instanceof List<?> list && isAll(list, Map.class)) {
			if (isAll(list, Data.class)) {
				@SuppressWarnings("unchecked")
				List<Data> original = (List<Data>) list;
				return Optional.of(found(original));
			}
			List<Data> res = new ArrayList<>(list.size());
			for (Object o : list) {
				res.add(o instanceof Data data ? found(data) : copyOf((Map<?, ?>) o).readOnlyCopy());
			}
			return Optional.of(Collections.unmodifiableList(res));
		}

		return Optional.of(convertToDataList(key, object).stream().map(Data::readOnlyCopy).toList());

	}

	/**
	 * {@code List<Data>} を探す（読むだけ。{@link #findDataList(String)}）
	 *
	 * @param column	列
	 * @return	値（無い・null なら空）
	 * @throws DataConversionException	あるのに一覧として読めない
	 * @since 3.6.0
	 */
	@CheckReturnValue
	public Optional<List<Data>> findDataList (IColumn column) {

		Data table = findTable(column);
		return table == null ? Optional.empty() : table.findDataList(column.name()).map(this::found);

	}

	/**
	 * 要素の型を指定して一覧を探す（<b>読むだけ。キーを増やさず、元の値も置き換えない</b>）
	 *
	 * <pre>
	 * List&lt;String&gt; tags = row.findList("tags", String.class).orElse(List.of());
	 * </pre>
	 *
	 * <p>返すのはいつも<b>書き換えられない写し</b>。{@code Data} の一覧は {@link #findDataList(String)}。</p>
	 *
	 * @param key	キー
	 * @param type	要素の型
	 * @param <T>	要素の型
	 * @return	値（キーが無い・null なら空。空の一覧はそのまま返る）
	 * @throws DataConversionException	あるのに一覧として読めない
	 * @since 3.6.0
	 */
	@CheckReturnValue
	public <T> Optional<List<T>> findList (String key, Class<T> type) {

		List<T> res = listOf(key, type);
		return res == null ? Optional.empty() : Optional.of(Collections.unmodifiableList(new ArrayList<>(res)));

	}

	/**
	 * 要素の型を指定して一覧を探す（読むだけ。{@link #findList(String, Class)}）
	 *
	 * @param column	列
	 * @param type		要素の型
	 * @param <T>		要素の型
	 * @return	値（無い・null なら空）
	 * @throws DataConversionException	あるのに一覧として読めない
	 * @since 3.6.0
	 */
	@CheckReturnValue
	public <T> Optional<List<T>> findList (IColumn column, Class<T> type) {

		Data table = findTable(column);
		return table == null ? Optional.empty() : table.findList(column.name(), type);

	}

	/* 列の入っている Data（テーブルのキーが無ければ自分、テーブルのキーがあって null なら null）。書かない */
	private Data findTable (IColumn column) {

		String table = column.table().name();

		if (get(table) instanceof Data data) {
			return data;
		}

		return containsKey(table) ? findData(table).orElse(null) : this;

	}

	private static boolean isAll (List<?> list, Class<?> type) {

		for (Object o : list) {
			if (!type.isInstance(o)) {
				return false;
			}
		}
		return true;

	}

	/* 入っていた Data をどう見せるか（読み取り専用の写しは、中も書き換えられないものにする） */
	Data found (Data data) {

		return data;

	}

	/* 入っていた Data の一覧をどう見せるか */
	List<Data> found (List<Data> list) {

		return list;

	}

	/* getData が Map を Data に替えたとき、替えたものを元に入れる（読み取り専用の写しは入れない） */
	Data keepConverted (String key, Data converted) {

		put(key, converted);
		return converted;

	}

	/* getDataList が Data の一覧に替えたとき、替えたものを元に入れる（読み取り専用の写しは入れない） */
	List<Data> keepConverted (String key, List<Data> converted) {

		put(key, converted);
		return converted;

	}

	// endregion

	// region 無ければ作って入れる（3.6.0。要件 D-323）

	/*
	 * <b>返したものは、いつも元に入っているものである。</b>足した値は必ず残る。
	 * getXxxOptional は、あった値の変換が要ったとき写しを返す（足しても残らない）——そこが違う。
	 * 読み取り専用の写しでは、あってもなくても例外にする（書くための口なので）。
	 */

	/**
	 * Data を取り出す。<b>無ければ空の Data を作って入れる</b>
	 *
	 * <pre>
	 * data.getOrCreateData("settings").put("theme", "dark");   // data に残る
	 * </pre>
	 *
	 * <p>
	 * <b>返した Data は、いつも元に入っている</b>——書いた値は必ず残る。そのため、{@code Map} や JSON の文字が
	 * 入っていたら {@code Data} に<b>置き換える</b>。読むだけなら {@link #findData(String)}。
	 * </p>
	 *
	 * @param key	キー
	 * @return	入っている Data
	 * @throws DataConversionException			あるのに Data として読めない（元の値は残る）
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public Data getOrCreateData (String key) {

		beforeWrite();

		Data res = getData(key);
		if (res == null) {
			res = new Data();
		}
		if (get(key) != res) {
			put(key, res);
		}
		return res;

	}

	/**
	 * Data を取り出す。無ければ空の Data を作って入れる（{@link #getOrCreateData(String)}）
	 *
	 * <p>テーブルのキーがあればその中、無ければ自分に直接入れる（{@link #putDataTakeCare} と同じ）。</p>
	 *
	 * @param column	列
	 * @return	入っている Data
	 * @throws DataConversionException			あるのに Data として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public Data getOrCreateData (IColumn column) {

		return tableToWrite(column).getOrCreateData(column.name());

	}

	/**
	 * テーブル1つぶんの Data を取り出す。無ければ空の Data を作って入れる（{@link #getOrCreateData(String)}）
	 *
	 * @param table	テーブル
	 * @return	入っている Data
	 * @throws DataConversionException			あるのに Data として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public Data getOrCreateData (ITable table) {

		return getOrCreateData(table.name());

	}

	/**
	 * {@code List<Data>} を取り出す。<b>無ければ空の一覧を作って入れる</b>
	 *
	 * <p>
	 * <b>返した一覧は、いつも元に入っている</b>——足した要素は必ず残る。そのため、変換が要る値（{@code Map} の一覧・
	 * JSON の文字など）が入っていたら、変換した一覧に<b>置き換える</b>。読むだけなら {@link #findDataList(String)}。
	 * </p>
	 *
	 * @param key	キー
	 * @return	入っている一覧
	 * @throws DataConversionException			あるのに一覧として読めない（元の値は残る）
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Data> getOrCreateDataList (String key) {

		beforeWrite();

		List<Data> res = getDataList(key);
		if (res == null) {
			res = new ArrayList<>();
		}
		if (get(key) != res) {
			put(key, res);
		}
		return res;

	}

	/**
	 * {@code List<Data>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @return	入っている一覧
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Data> getOrCreateDataList (IColumn column) {

		return tableToWrite(column).getOrCreateDataList(column.name());

	}

	/**
	 * {@code List<T>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param key	キー
	 * @param types	要素の型（省くと、入っている一覧の要素は変換しない）
	 * @param <T>	要素の型
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	@SafeVarargs
	@SuppressWarnings("varargs")  // 受け取った配列をそのまま次（@SafeVarargs、読むだけ）へ渡す
	public final <T> List<T> getOrCreateObjectList (String key, Class<T>...types) {

		// 型を2つ以上渡したとき（入れ子の一覧）は、外側だけ見ても合っているか分からないので、いつも変換する
		Class<?> element = types == null || types.length == 0 ? Object.class : types.length == 1 ? types[0] : null;
		return listToWrite(key, element, () -> getObjectList(key, types));

	}

	/**
	 * {@code List<T>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @param types		要素の型（省くと、入っている一覧の要素は変換しない）
	 * @param <T>		要素の型
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	@SafeVarargs
	@SuppressWarnings("varargs")  // 受け取った配列をそのまま次（@SafeVarargs、読むだけ）へ渡す
	public final <T> List<T> getOrCreateObjectList (IColumn column, Class<T>...types) {

		return tableToWrite(column).getOrCreateObjectList(column.name(), types);

	}

	/**
	 * {@code List<String>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param key	キー
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<String> getOrCreateStringList (String key) {

		return listToWrite(key, String.class, () -> getStringList(key));

	}

	/**
	 * {@code List<String>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<String> getOrCreateStringList (IColumn column) {

		return tableToWrite(column).getOrCreateStringList(column.name());

	}

	/**
	 * {@code List<Byte>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param key	キー
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Byte> getOrCreateByteList (String key) {

		return listToWrite(key, Byte.class, () -> getByteList(key));

	}

	/**
	 * {@code List<Byte>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Byte> getOrCreateByteList (IColumn column) {

		return tableToWrite(column).getOrCreateByteList(column.name());

	}

	/**
	 * {@code List<Short>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param key	キー
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Short> getOrCreateShortList (String key) {

		return listToWrite(key, Short.class, () -> getShortList(key));

	}

	/**
	 * {@code List<Short>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Short> getOrCreateShortList (IColumn column) {

		return tableToWrite(column).getOrCreateShortList(column.name());

	}

	/**
	 * {@code List<Integer>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param key	キー
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Integer> getOrCreateIntList (String key) {

		return listToWrite(key, Integer.class, () -> getIntList(key));

	}

	/**
	 * {@code List<Integer>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Integer> getOrCreateIntList (IColumn column) {

		return tableToWrite(column).getOrCreateIntList(column.name());

	}

	/**
	 * {@code List<Long>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param key	キー
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Long> getOrCreateLongList (String key) {

		return listToWrite(key, Long.class, () -> getLongList(key));

	}

	/**
	 * {@code List<Long>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Long> getOrCreateLongList (IColumn column) {

		return tableToWrite(column).getOrCreateLongList(column.name());

	}

	/**
	 * {@code List<Float>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param key	キー
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Float> getOrCreateFloatList (String key) {

		return listToWrite(key, Float.class, () -> getFloatList(key));

	}

	/**
	 * {@code List<Float>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Float> getOrCreateFloatList (IColumn column) {

		return tableToWrite(column).getOrCreateFloatList(column.name());

	}

	/**
	 * {@code List<Double>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param key	キー
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Double> getOrCreateDoubleList (String key) {

		return listToWrite(key, Double.class, () -> getDoubleList(key));

	}

	/**
	 * {@code List<Double>} を取り出す。無ければ空の一覧を作って入れる（{@link #getOrCreateDataList(String)}）
	 *
	 * @param column	列
	 * @return	入っている一覧（要素の型が違えば、変換した一覧に置き換える）
	 * @throws DataConversionException			あるのに一覧として読めない
	 * @throws UnsupportedOperationException	{@link #readOnlyCopy()} の写し
	 * @since 3.6.0
	 */
	public List<Double> getOrCreateDoubleList (IColumn column) {

		return tableToWrite(column).getOrCreateDoubleList(column.name());

	}

	/* 列を書く先の Data（テーブルのキーが無ければ自分。あって null なら作る） */
	private Data tableToWrite (IColumn column) {

		String table = column.table().name();
		return containsKey(table) ? getOrCreateData(table) : this;

	}

	/* 型の合う一覧が入っていればそのもの。無ければ作り、型が違えば変換して、入れてから返す */
	private <T> List<T> listToWrite (String key, Class<?> element, Supplier<List<T>> converted) {

		beforeWrite();

		if (get(key) instanceof List<?> list && element != null
			&& (element == Object.class || list.stream().allMatch(o -> o == null || element.isInstance(o)))) {
			@SuppressWarnings("unchecked")
			List<T> original = (List<T>) list;
			return original;
		}

		List<T> read = converted.get();
		List<T> res = read == null ? new ArrayList<>() : new ArrayList<>(read);
		put(key, res);
		return res;

	}

	// endregion

	// region byte型で値を取得する

	/**
	 * byte型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら 0）
	 * @throws DataConversionException	あるのに byte として読めない（2.0。1.x は黙って 0。要件 D-195）
	 */
	public byte getByte (String key) {

		Byte res = getByteObject(key);
		return res == null ? 0 : res;

	}

	/**
	 * byte型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに Byte として読めない（2.0。1.x は黙って null。要件 D-195）
	 */
	public Byte getByteObject (String key) {

		Long value = readLong(key, Byte.class);
		if (value == null) {
			return null;
		}
		if (value < Byte.MIN_VALUE || value > Byte.MAX_VALUE) {
			throw new DataConversionException(key, get(key), Byte.class);
		}
		return value.byteValue();

	}

	/**
	 * byte型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public byte getByte (IColumn column) {

		return getTableData(column).getByte(column.name());

	}

	/**
	 * byte型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Byte getByteObject (IColumn column) {

		return getTableData(column).getByteObject(column.name());

	}

	// endregion

	// region byte配列型で値を取得する

	/**
	 * byte配列で値を取得する（文字は UTF-8 の byte 列）
	 *
	 * @param key キー
	 * @return 値
	 * @throws DataConversionException	あるのに byte 配列として読めない（2.7.0。それまでは null。300 などの桁あふれも黙って通していた）
	 */
	public byte[] getByteArray (String key) {

		Object res = get(key);
		if (res == null) {
			return null;
		} else if (res instanceof byte[] val) {
			return val;
		}

		try {
			return Conversions.convert(res, byte[].class);
		} catch (RuntimeException ex) {
			throw conversionFailed(key, res, byte[].class, ex);
		}

	}

	/**
	 * byte型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public byte[] getByteArray (IColumn column) {

		return getTableData(column).getByteArray(column.name());

	}

	// endregion

	// region short型で値を取得する

	/**
	 * short型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら 0）
	 * @throws DataConversionException	あるのに short として読めない（2.0。1.x は黙って 0。要件 D-195）
	 */
	public short getShort (String key) {

		Short res = getShortObject(key);
		return res == null ? 0 : res;

	}

	/**
	 * short型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに Short として読めない（2.0。1.x は黙って null。要件 D-195）
	 */
	public Short getShortObject (String key) {

		Long value = readLong(key, Short.class);
		if (value == null) {
			return null;
		}
		if (value < Short.MIN_VALUE || value > Short.MAX_VALUE) {
			throw new DataConversionException(key, get(key), Short.class);
		}
		return value.shortValue();

	}

	/**
	 * short型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public short getShort (IColumn column) {

		return getTableData(column).getShort(column.name());

	}

	/**
	 * short型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Short getShortObject (IColumn column) {

		return getTableData(column).getShortObject(column.name());

	}

	// endregion

	// region int型で値を取得する

	/**
	 * int型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら 0）
	 * @throws DataConversionException	あるのに int として読めない（2.0。1.x は黙って 0。要件 D-195）
	 */
	public int getInt (String key) {

		Integer res = getIntObject(key);
		return res == null ? 0 : res;

	}

	/**
	 * int型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに Integer として読めない（2.0。1.x は黙って null。要件 D-195）
	 */
	public Integer getIntObject (String key) {

		Long value = readLong(key, Integer.class);
		if (value == null) {
			return null;
		}
		if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
			throw new DataConversionException(key, get(key), Integer.class);
		}
		return value.intValue();

	}

	/**
	 * int型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public int getInt (IColumn column) {

		return getTableData(column).getInt(column.name());

	}

	/**
	 * int型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Integer getIntObject (IColumn column) {

		return getTableData(column).getIntObject(column.name());

	}

	// endregion

	// region 既定値つきで取得する（2.0 の形。要件 D-191）

	/*
	 * 既定値を返すのは「無い」ときだけにする。
	 *
	 * 1.x の getInt(key) は、無い・null・"abc"・本当に 0 が全部 0 だった——<b>0 が本当の 0 か毎回疑う</b>ことになる。
	 * <b>無い（キーが無い・null・空文字）ときだけ既定値</b>で、読めない値は DataConversionException にする。
	 * 小数を int で読む（"1.5"）のも、桁あふれも、黙って丸めずに止める。
	 * 2.0 で getInt(key) などの既定値なし版も同じ読み方になった（無ければ 0。要件 D-195）。
	 * 「無ければ例外」にはしなかった——既存アプリの「無ければ 0」を頼った行が全部止まるので（design-2.0.md 9.3）。
	 */

	/**
	 * int 型で取得する（無ければ既定値）
	 *
	 * @param key			キー
	 * @param defaultValue	無いとき（キーが無い・null・空文字）の値
	 * @return	値
	 * @throws DataConversionException	あるのに int として読めない
	 * @since 1.5.0
	 */
	public int getInt (String key, int defaultValue) {

		Long value = readLong(key, Integer.class);
		if (value == null) {
			return defaultValue;
		}
		if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
			throw new DataConversionException(key, get(key), Integer.class);
		}
		return value.intValue();

	}

	/**
	 * int 型で取得する（無ければ既定値）
	 *
	 * @param column		列
	 * @param defaultValue	無いときの値
	 * @return	値
	 * @throws DataConversionException	あるのに int として読めない
	 * @since 1.5.0
	 */
	public int getInt (IColumn column, int defaultValue) {

		return getTableData(column).getInt(column.name(), defaultValue);

	}

	/**
	 * long 型で取得する（無ければ既定値）
	 *
	 * @param key			キー
	 * @param defaultValue	無いとき（キーが無い・null・空文字）の値
	 * @return	値
	 * @throws DataConversionException	あるのに long として読めない
	 * @since 1.5.0
	 */
	public long getLong (String key, long defaultValue) {

		Long value = readLong(key, Long.class);
		return value == null ? defaultValue : value;

	}

	/**
	 * long 型で取得する（無ければ既定値）
	 *
	 * @param column		列
	 * @param defaultValue	無いときの値
	 * @return	値
	 * @throws DataConversionException	あるのに long として読めない
	 * @since 1.5.0
	 */
	public long getLong (IColumn column, long defaultValue) {

		return getTableData(column).getLong(column.name(), defaultValue);

	}

	/**
	 * double 型で取得する（無ければ既定値）
	 *
	 * @param key			キー
	 * @param defaultValue	無いとき（キーが無い・null・空文字）の値
	 * @return	値
	 * @throws DataConversionException	あるのに数として読めない
	 * @since 1.5.0
	 */
	public double getDouble (String key, double defaultValue) {

		Double value = readDouble(key, Double.class);
		return value == null ? defaultValue : value;

	}

	/**
	 * double 型で取得する（無ければ既定値）
	 *
	 * @param column		列
	 * @param defaultValue	無いときの値
	 * @return	値
	 * @throws DataConversionException	あるのに数として読めない
	 * @since 1.5.0
	 */
	public double getDouble (IColumn column, double defaultValue) {

		return getTableData(column).getDouble(column.name(), defaultValue);

	}

	/**
	 * boolean 型で取得する（無ければ既定値）
	 *
	 * <p>
	 * 読めるのは {@code true} / {@code false} / {@code 1} / {@code 0}（文字でも数でも。大文字小文字は問わない）。
	 * {@link #getBoolean(String)} は {@code "yes"} も {@code 2} も黙って false にするが、こちらは止まる。
	 * </p>
	 *
	 * @param key			キー
	 * @param defaultValue	無いとき（キーが無い・null・空文字）の値
	 * @return	値
	 * @throws DataConversionException	あるのに真偽として読めない
	 * @since 1.5.0
	 */
	public boolean getBoolean (String key, boolean defaultValue) {

		Boolean value = getBooleanObject(key);
		return value == null ? defaultValue : value;

	}

	/**
	 * boolean 型で取得する（無ければ既定値）
	 *
	 * @param column		列
	 * @param defaultValue	無いときの値
	 * @return	値
	 * @throws DataConversionException	あるのに真偽として読めない
	 * @since 1.5.0
	 */
	public boolean getBoolean (IColumn column, boolean defaultValue) {

		return getTableData(column).getBoolean(column.name(), defaultValue);

	}

	/**
	 * 文字列で取得する（無ければ既定値）
	 *
	 * <p>
	 * {@link #getStringOptional(String)} と違って<b>書き込まない</b>。
	 * 空文字は「無い」とみなして既定値を返す。
	 * </p>
	 *
	 * @param key			キー
	 * @param defaultValue	無いとき（キーが無い・null・空文字）の値
	 * @return	値
	 * @since 1.5.0
	 */
	public String getString (String key, String defaultValue) {

		Object value = presentValue(key);
		if (value == null) {
			return defaultValue;
		}
		return value instanceof String text ? text : getString(key);

	}

	/**
	 * 文字列で取得する（無ければ既定値）
	 *
	 * @param column		列
	 * @param defaultValue	無いときの値
	 * @return	値
	 * @since 1.5.0
	 */
	public String getString (IColumn column, String defaultValue) {

		return getTableData(column).getString(column.name(), defaultValue);

	}

	/*
	 * 「ある」値を返す。キーが無い・null・空文字（前後の空白だけも）なら null。
	 *
	 * 1つの値（文字・数・真偽）だけのリストは、その値として見る（3.2.0）。
	 * クエリとフォームの値は1つでもリストで届く（bodyQuery() の ?page=5 は ["5"]）。
	 * getString は前から先頭の値を返していたが、数・真偽・日付・enum は
	 * DataConversionException を投げ、bodyQuery().getInt("page") が 500 になっていた。
	 * 2つ以上・空・入れ物の入ったリストは、これまでどおりそのまま（読めなければ例外）。
	 */
	private Object presentValue (String key) {

		if (isNull(key)) {
			return null;
		}
		Object value = singleScalar(get(key));
		if (value == null) {
			return null;
		}
		if (value instanceof CharSequence text && text.toString().isBlank()) {
			return null;
		}
		return value;

	}

	/*
	 * 1つの値（文字・数・真偽）だけのリストなら、その値を返す。ほかはそのまま。
	 */
	private static Object singleScalar (Object value) {

		if (!(value instanceof List<?> list) || list.size() != 1) {
			return value;
		}
		Object only = list.getFirst();
		boolean scalar = only instanceof CharSequence || only instanceof Number || only instanceof Boolean;
		return scalar ? only : value;

	}

	/*
	 * 数として読む。無ければ null、読めなければ例外。文字の NaN / Infinity は読めない扱い。
	 */
	private Double readDouble (String key, Class<?> type) {

		Object value = presentValue(key);
		if (value == null) {
			return null;
		}
		if (value instanceof Number number) {
			return number.doubleValue();
		}
		try {
			double parsed = Double.parseDouble(value.toString().trim());
			if (Double.isNaN(parsed) || Double.isInfinite(parsed)) {
				throw new NumberFormatException();
			}
			return parsed;
		} catch (NumberFormatException ex) {
			throw new DataConversionException(key, value, type);
		}

	}

	/*
	 * 変換の失敗を DataConversionException にする（元の例外を cause に残す）
	 */
	private static DataConversionException conversionFailed (String key, Object value, Class<?> type, Exception cause) {

		DataConversionException ex = new DataConversionException(key, value, type);
		ex.initCause(cause);
		return ex;

	}

	/*
	 * 整数として読む。無ければ null、読めなければ例外。小数は丸めずに止める。
	 */
	private Long readLong (String key, Class<?> type) {

		Object value = presentValue(key);
		if (value == null) {
			return null;
		}
		if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
			return ((Number) value).longValue();
		}
		try {
			if (value instanceof Number number) {
				return new java.math.BigDecimal(number.toString()).longValueExact();
			}
			return new java.math.BigDecimal(value.toString().trim()).longValueExact();
		} catch (ArithmeticException | NumberFormatException ex) {
			throw new DataConversionException(key, value, type);
		}

	}

	// endregion

	// region long型で値を取得する

	/**
	 * long型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら 0）
	 * @throws DataConversionException	あるのに long として読めない（2.0。1.x は黙って 0。要件 D-195）
	 */
	public long getLong (String key) {

		Long res = getLongObject(key);
		return res == null ? 0 : res;

	}

	/**
	 * long型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに Long として読めない（2.0。1.x は黙って null。要件 D-195）
	 */
	public Long getLongObject (String key) {

		return readLong(key, Long.class);

	}

	/**
	 * long型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public long getLong (IColumn column) {

		return getTableData(column).getLong(column.name());

	}

	/**
	 * long型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Long getLongObject (IColumn column) {

		return getTableData(column).getLongObject(column.name());

	}

	// endregion

	// region float型で値を取得する

	/**
	 * float型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら 0）
	 * @throws DataConversionException	あるのに float として読めない（2.0。1.x は黙って 0。要件 D-195）
	 */
	public float getFloat (String key) {

		Float res = getFloatObject(key);
		return res == null ? 0 : res;

	}

	/**
	 * float型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに Float として読めない（2.0。1.x は黙って null。要件 D-195）
	 */
	public Float getFloatObject (String key) {

		Double value = readDouble(key, Float.class);
		if (value == null) {
			return null;
		}
		if (!Double.isNaN(value) && !Double.isInfinite(value) && Math.abs(value) > Float.MAX_VALUE) {
			throw new DataConversionException(key, get(key), Float.class);
		}
		return value.floatValue();

	}

	/**
	 * float型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public float getFloat (IColumn column) {

		return getTableData(column).getFloat(column.name());

	}

	/**
	 * float型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Float getFloatObject (IColumn column) {

		return getTableData(column).getFloatObject(column.name());

	}

	// endregion

	// region double型で値を取得する

	/**
	 * double型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら 0）
	 * @throws DataConversionException	あるのに double として読めない（2.0。1.x は黙って 0。要件 D-195）
	 */
	public double getDouble (String key) {

		Double res = getDoubleObject(key);
		return res == null ? 0 : res;

	}

	/**
	 * double型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに Double として読めない（2.0。1.x は黙って null。要件 D-195）
	 */
	public Double getDoubleObject (String key) {

		return readDouble(key, Double.class);

	}

	/**
	 * double型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public double getDouble (IColumn column) {

		return getTableData(column).getDouble(column.name());

	}

	/**
	 * double型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Double getDoubleObject (IColumn column) {

		return getTableData(column).getDoubleObject(column.name());

	}

	// endregion

	// region BigDecimal型で取得する

	/**
	 * BigDecimal型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら 0）
	 * @throws DataConversionException	あるのに BigDecimal として読めない（2.0。1.x は黙って 0。要件 D-195）
	 */
	public BigDecimal getBigDecimal (String key) {

		BigDecimal res = getBigDecimalObject(key);
		return res == null ? BigDecimal.ZERO : res;

	}

	/**
	 * BigDecimal型で値を取得する（無ければ null）
	 *
	 * <p>
	 * {@link #getBigDecimal(String)} は無いときに 0 を返すので、本当の 0 と見分けられない。
	 * キーが無いのか、値が null なのかは {@link #containsKey(Object)} で見分ける。
	 * </p>
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに BigDecimal として読めない
	 * @since 3.6.0
	 */
	public BigDecimal getBigDecimalObject (String key) {

		Object value = presentValue(key);
		if (value == null) {
			return null;
		}
		if (value instanceof BigDecimal decimal) {
			return decimal;
		}
		try {
			return new BigDecimal(value instanceof Number ? value.toString() : value.toString().trim());
		} catch (NumberFormatException ex) {
			throw new DataConversionException(key, value, BigDecimal.class);
		}

	}

	/**
	 * BigDecimal型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public BigDecimal getBigDecimal (IColumn column) {

		return getTableData(column).getBigDecimal(column.name());

	}

	/**
	 * BigDecimal型で値を取得する（無ければ null）
	 *
	 * @param column	列
	 * @return 値（列が無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに BigDecimal として読めない
	 * @since 3.6.0
	 */
	public BigDecimal getBigDecimalObject (IColumn column) {

		return getTableData(column).getBigDecimalObject(column.name());

	}

	// endregion

	// region boolean型で値を取得する

	/**
	 * boolean型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら false）
	 * @throws DataConversionException	あるのに boolean（true / false / 1 / 0） として読めない（2.0。1.x は黙って false。要件 D-195）
	 */
	public boolean getBoolean (String key) {

		Boolean res = getBooleanObject(key);
		return res != null && res;

	}

	/**
	 * boolean型で値を取得する
	 *
	 * @param key キー
	 * @return 値（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのに boolean（true / false / 1 / 0） として読めない（2.0。1.x は黙って null。要件 D-195）
	 */
	public Boolean getBooleanObject (String key) {

		Object value = presentValue(key);
		if (value == null) {
			return null;
		}
		if (value instanceof Boolean b) {
			return b;
		}
		String text = value.toString().trim();
		if ("true".equalsIgnoreCase(text) || "1".equals(text)) {
			return true;
		}
		if ("false".equalsIgnoreCase(text) || "0".equals(text)) {
			return false;
		}
		throw new DataConversionException(key, value, Boolean.class);

	}

	/**
	 * boolean型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public boolean getBoolean (IColumn column) {

		return getTableData(column).getBoolean(column.name());

	}

	/**
	 * double型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Boolean getBooleanObject (IColumn column) {

		return getTableData(column).getBooleanObject(column.name());

	}

	// endregion

	// region 戻り値型で取得する

	/**
	 * 戻り値型で取得する
	 *
	 * @param key キー
	 * @param <T> 戻り値型
	 * @return 値
	 */
	@SuppressWarnings("unchecked")
	public <T> T getObject (String key) {

		if (isNull(key)) {
			return null;
		}

		try {

			return (T) get(key);

		} catch (Exception ex) {

			return null;

		}

	}

	/**
	 * 戻り値型で取得する
	 *
	 * @param column    列
	 * @param <T> 戻り値型
	 * @return 値
	 */
	@SuppressWarnings("unchecked")
	public <T> T getObject (IColumn column) {

		return getTableData(column).getObject(column.name());

	}

	// endregion

	// region 指定した型で取得する

	/**
	 * 指定した型で取得する
	 *
	 * @param key	キー
	 * @return	オブジェクト
	 */
	/*
	 * 可変長引数に総称型を取る。
	 *
	 * <b>渡された配列は読むだけで、中に何かを入れることはしない</b>
	 * （型を知るために getComponentType() を見る、あるいはそのまま次へ渡すだけ）。
	 * だから @SafeVarargs で正しい。書き込むようになったらこの印を外すこと。
	 *
	 * 印を付けるには final でなければならない。
	 * このメソッドを上書きしている派生クラスは無い（生成される Data も含めて）。
	 */
	@SafeVarargs
	public final <T> T getValue (String key, T...types) {

		Object value = get(key);
		if (value == null) {
			return null;
		}
		Class<?> type = types.getClass().getComponentType();
		T res;
		try {
			res = Conversions.convert(value, type);
		} catch (Exception ex) {
			// 読めない値を null にしない（2.0。要件 D-195）
			throw conversionFailed(key, value, type, ex);
		}
		if (res == null) {
			throw new DataConversionException(key, value, type);
		}
		return res;

	}

	// endregion

	// region 指定した型で取得する

	/**
	 * 指定した型で取得する
	 *
	 * @param column	列
	 * @return	オブジェクト
	 */
	/*
	 * 可変長引数に総称型を取る。
	 *
	 * <b>渡された配列は読むだけで、中に何かを入れることはしない</b>
	 * （型を知るために getComponentType() を見る、あるいはそのまま次へ渡すだけ）。
	 * だから @SafeVarargs で正しい。書き込むようになったらこの印を外すこと。
	 *
	 * 印を付けるには final でなければならない。
	 * このメソッドを上書きしている派生クラスは無い（生成される Data も含めて）。
	 */
	@SafeVarargs
	@SuppressWarnings("varargs")  // 受け取った配列をそのまま次（@SafeVarargs、読むだけ）へ渡す
	public final <T> T getValue (IColumn column, T...types) {

		return getTableData(column).getValue(column.name(), types);

	}

	// endregion

	// region 一覧の読み方（要件 D-195）

	/*
	 * 一覧として読む。無ければ null、読めなければ DataConversionException。
	 * 変換した写しを返し、書き戻さない——1.x は Optional 版が、あった値も変換して書き戻していたので、
	 * 読んだだけで JSON の出力（[1, 2] が ["1", "2"] になるなど）が変わっていた。
	 */
	private <E> List<E> listOf (String key, Class<E> element) {

		if (isNull(key)) {
			return null;
		}

		Object object = get(key);
		try {
			List<E> res = Conversions.convert(object, List.class, element);
			if (res == null) {
				throw new DataConversionException(key, object, List.class);
			}
			return res;
		} catch (DataConversionException ex) {
			throw ex;
		} catch (Exception ex) {
			throw conversionFailed(key, object, List.class, ex);
		}

	}

	/*
	 * Optional 版：無ければ空の一覧を作って入れる（名前どおり。取り出して足す書き方のため）。
	 * あった値は書き換えない。
	 */
	private <E> List<E> optionalList (String key, List<E> read) {

		if (read != null) {
			return read;
		}

		List<E> created = new ArrayList<>();
		put(key, created);
		return created;

	}

	// endregion

	// region List<String>型で取得する

	/**
	 * {@code List<String>}型で取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<String> getStringList (String key) {

		return listOf(key, String.class);

	}

	/**
	 * {@code List<String>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateStringList(String)}、読むだけなら {@link #findList(String, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<String> getStringListOptional (String key) {

		return optionalList(key, getStringList(key));

	}

	/**
	 * {@code List<String>}型で取得する
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<String> getStringList (IColumn column) {

		return getTableData(column).getStringList(column.name());

	}

	/**
	 * {@code List<String>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateStringList(IColumn)}、読むだけなら {@link #findList(IColumn, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<String> getStringListOptional (IColumn column) {

		return getTableData(column).getStringListOptional(column.name());

	}

	// endregion

	// region List<T>型で取得する

	/**
	 * {@code List<T>}型で取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	/*
	 * 可変長引数に総称型を取る。
	 *
	 * <b>渡された配列は読むだけで、中に何かを入れることはしない</b>
	 * （型を知るために getComponentType() を見る、あるいはそのまま次へ渡すだけ）。
	 * だから @SafeVarargs で正しい。書き込むようになったらこの印を外すこと。
	 *
	 * 印を付けるには final でなければならない。
	 * このメソッドを上書きしている派生クラスは無い（生成される Data も含めて）。
	 *
	 * 受け取った配列を Arrays.asList で<b>読むだけ</b>のところで varargs 警告が出る。
	 */
	@SafeVarargs
	@SuppressWarnings("varargs")
	public final <T> List<T> getObjectList (String key, Class<T>...types) {

		if (isNull(key)) {
			return null;
		}

		Object object = get(key);
		List<Class<?>> classList = new ArrayList<>();
		classList.add(List.class);
		if (types != null && types.length > 0) {
			classList.addAll(Arrays.asList(types));
		}
		try {
			List<T> res = Conversions.convert(object, classList.toArray(new Class<?>[]{}));
			if (res == null) {
				throw new DataConversionException(key, object, List.class);
			}
			// 変換した写しを返す。書き戻さない（1.x は書き戻していた。要件 D-195）
			return res;
		} catch (DataConversionException ex) {
			throw ex;
		} catch (Exception ex) {
			throw conversionFailed(key, object, List.class, ex);
		}

	}

	/**
	 * {@code List<T>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateObjectList(String, Class...)}、読むだけなら {@link #findList(String, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	/*
	 * 可変長引数に総称型を取る。
	 *
	 * <b>渡された配列は読むだけで、中に何かを入れることはしない</b>
	 * （型を知るために getComponentType() を見る、あるいはそのまま次へ渡すだけ）。
	 * だから @SafeVarargs で正しい。書き込むようになったらこの印を外すこと。
	 *
	 * 印を付けるには final でなければならない。
	 * このメソッドを上書きしている派生クラスは無い（生成される Data も含めて）。
	 */
	@SafeVarargs
	@SuppressWarnings("varargs")
	public final <T> List<T> getObjectListOptional (String key, Class<T>...types) {

		// 1.4 までは types を渡し忘れていて、要素の型が変換されなかった（要件 D-190）
		return optionalList(key, getObjectList(key, types));

	}

	/**
	 * {@code List<T>}型で取得する
	 *
	 * @param column    列
	 * @return	値
	 */
	/*
	 * 可変長引数に総称型を取る。
	 *
	 * <b>渡された配列は読むだけで、中に何かを入れることはしない</b>
	 * （型を知るために getComponentType() を見る、あるいはそのまま次へ渡すだけ）。
	 * だから @SafeVarargs で正しい。書き込むようになったらこの印を外すこと。
	 *
	 * 印を付けるには final でなければならない。
	 * このメソッドを上書きしている派生クラスは無い（生成される Data も含めて）。
	 *
	 * 受け取った配列を<b>そのまま次へ渡す</b>ところで varargs 警告が出る。
	 * 渡す先も @SafeVarargs（読むだけ）なので、ここは安全である。
	 */
	@SafeVarargs
	@SuppressWarnings("varargs")
	public final <T> List<T> getObjectList (IColumn column, Class<T>...types) {

		return getTableData(column).getObjectList(column.name(), types);

	}

	/**
	 * {@code List<T>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateObjectList(IColumn, Class...)}、読むだけなら {@link #findList(IColumn, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	/*
	 * 可変長引数に総称型を取る。
	 *
	 * <b>渡された配列は読むだけで、中に何かを入れることはしない</b>
	 * （型を知るために getComponentType() を見る、あるいはそのまま次へ渡すだけ）。
	 * だから @SafeVarargs で正しい。書き込むようになったらこの印を外すこと。
	 *
	 * 印を付けるには final でなければならない。
	 * このメソッドを上書きしている派生クラスは無い（生成される Data も含めて）。
	 *
	 * 受け取った配列を<b>そのまま次へ渡す</b>ところで varargs 警告が出る。
	 * 渡す先も @SafeVarargs（読むだけ）なので、ここは安全である。
	 */
	@SafeVarargs
	@SuppressWarnings("varargs")
	public final <T> List<T> getObjectListOptional (IColumn column, Class<T>...types) {

		return getTableData(column).getObjectListOptional(column.name(), types);

	}

	// endregion

	// region List<Byte>型で取得する

	/**
	 * {@code List<Byte>}型で取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Byte> getByteList (String key) {

		return listOf(key, Byte.class);

	}

	/**
	 * {@code List<Byte>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateByteList(String)}、読むだけなら {@link #findList(String, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Byte> getByteListOptional (String key) {

		return optionalList(key, getByteList(key));

	}

	/**
	 * {@code List<Byte>}型で取得する
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Byte> getByteList (IColumn column) {

		return getTableData(column).getByteList(column.name());

	}

	/**
	 * {@code List<Byte>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateByteList(IColumn)}、読むだけなら {@link #findList(IColumn, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Byte> getByteListOptional (IColumn column) {

		return getTableData(column).getByteListOptional(column.name());

	}

	// endregion

	// region List<Short>型で取得する

	/**
	 * {@code List<Short>}型で取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Short> getShortList (String key) {

		return listOf(key, Short.class);

	}

	/**
	 * {@code List<Short>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateShortList(String)}、読むだけなら {@link #findList(String, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Short> getShortListOptional (String key) {

		return optionalList(key, getShortList(key));

	}

	/**
	 * {@code List<Short>}型で取得する
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Short> getShortList (IColumn column) {

		return getTableData(column).getShortList(column.name());

	}

	/**
	 * {@code List<Short>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateShortList(IColumn)}、読むだけなら {@link #findList(IColumn, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Short> getShortListOptional (IColumn column) {

		return getTableData(column).getShortListOptional(column.name());

	}

	// endregion

	// region List<Integer>型で取得する

	/**
	 * {@code List<Integer>}型で取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Integer> getIntList (String key) {

		return listOf(key, Integer.class);

	}

	/**
	 * {@code List<Integer>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateIntList(String)}、読むだけなら {@link #findList(String, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Integer> getIntListOptional (String key) {

		return optionalList(key, getIntList(key));

	}

	/**
	 * {@code List<Integer>}型で取得する
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Integer> getIntList (IColumn column) {

		return getTableData(column).getIntList(column.name());

	}

	/**
	 * {@code List<Integer>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateIntList(IColumn)}、読むだけなら {@link #findList(IColumn, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Integer> getIntListOptional (IColumn column) {

		return getTableData(column).getIntListOptional(column.name());

	}

	// endregion

	// region List<Long>型で取得する

	/**
	 * {@code List<Long>}型で取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Long> getLongList (String key) {

		return listOf(key, Long.class);

	}

	/**
	 * {@code List<Long>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateLongList(String)}、読むだけなら {@link #findList(String, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Long> getLongListOptional (String key) {

		return optionalList(key, getLongList(key));

	}

	/**
	 * {@code List<Long>}型で取得する
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Long> getLongList (IColumn column) {

		return getTableData(column).getLongList(column.name());

	}

	/**
	 * {@code List<Long>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateLongList(IColumn)}、読むだけなら {@link #findList(IColumn, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Long> getLongListOptional (IColumn column) {

		return getTableData(column).getLongListOptional(column.name());

	}

	// endregion

	// region List<Float>型で取得する

	/**
	 * {@code List<Float>}型で取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Float> getFloatList (String key) {

		return listOf(key, Float.class);

	}

	/**
	 * {@code List<Long>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateFloatList(String)}、読むだけなら {@link #findList(String, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Float> getFloatListOptional (String key) {

		return optionalList(key, getFloatList(key));

	}

	/**
	 * {@code List<Float>}型で取得する
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Float> getFloatList (IColumn column) {

		return getTableData(column).getFloatList(column.name());

	}

	/**
	 * {@code List<Long>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateFloatList(IColumn)}、読むだけなら {@link #findList(IColumn, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Float> getFloatListOptional (IColumn column) {

		return getTableData(column).getFloatListOptional(column.name());

	}

	// endregion

	// region List<Float>型で取得する

	/**
	 * {@code List<Double>}型で取得する
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Double> getDoubleList (String key) {

		return listOf(key, Double.class);

	}

	/**
	 * {@code List<Double>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateDoubleList(String)}、読むだけなら {@link #findList(String, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param key	キー
	 * @return	値
	 */
	public List<Double> getDoubleListOptional (String key) {

		return optionalList(key, getDoubleList(key));

	}

	/**
	 * {@code List<Double>}型で取得する
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Double> getDoubleList (IColumn column) {

		return getTableData(column).getDoubleList(column.name());

	}

	/**
	 * {@code List<Double>}型で取得する
	 *
	 * <p><b>無ければ空の一覧を作って入れる</b>（読むだけでもキーが増える）。</p>
	 *
	 * <p>
	 * 名前から分かる形で書くなら、作って入れるのは {@link #getOrCreateDoubleList(IColumn)}、読むだけなら {@link #findList(IColumn, Class)}（3.6.0）。
	 * こちらの動きは変えない。
	 * </p>
	 *
	 * @param column    列
	 * @return	値
	 */
	public List<Double> getDoubleListOptional (IColumn column) {

		return getTableData(column).getDoubleListOptional(column.name());

	}

	// endregion

	// region String型で値を取得する

	/**
	 * String型で値を取得する
	 *
	 * @param key キー
	 * @return 値
	 */
	public String getString (String key) {

		if (isNull(key)) {
			return null;
		}

		try {

			Object object = get(key);
			if (object instanceof String) {
				return (String) object;
			}

			if (object instanceof io.jimble.util.internal.JsonArrayList) {
				warnJsonArray(key);
			}

			return Conversions.convert(object, String.class);

		} catch (Exception ex) {

			return null;

		}

	}

	/**
	 * JSON の配列の列を getString したと言う（1度だけ。要件 D-189）
	 *
	 * @param key	キー
	 */
	private static void warnJsonArray (String key) {

		if (io.jimble.util.internal.JsonArrayList.firstGetString()) {
			io.jimble.util.log.Log.warn("""
				JSON の配列の列 %s を getString しています。配列の先頭の要素だけが返ります（JSON の文字ではありません）。
				  配列のまま取るなら getStringList / getDataList、JSON の文字のまま欲しいなら
				  SQL で CAST(列 AS CHAR)（MySQL）/ 列::text（PostgreSQL）として読んでください。
				  詳しく: %s""".formatted(key, io.jimble.util.internal.Docs.url("db")));
		}

	}

	/**
	 * String 型で値を取得する（無ければ空文字）
	 *
	 * <p>
	 * <b>読むだけである（D-173）。</b>かつては無かったときに {@code put(key, "")} していた——
	 * <b>1回読んだだけで、その {@code Data} の JSON に空のキーが増える</b>。
	 * リクエストのボディをログに出す、レスポンスをそのまま返す、
	 * ハッシュを取って比べる——<b>どれも「読んだかどうか」で結果が変わっていた</b>。
	 * </p>
	 *
	 * @param key キー
	 * @return 値（無ければ空文字）
	 */
	public String getStringOptional (String key) {

		String res = getString(key);

		return res == null ? "" : res;

	}

	/**
	 * String型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public String getString (IColumn column) {

		return getTableData(column).getString(column.name());

	}

	/**
	 * String型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public String getStringOptional (IColumn column) {

		return getTableData(column).getStringOptional(column.name());

	}

	// endregion

	// region enumで取得する

	/**
	 * enumで取得する
	 *
	 * @param key		キー
	 * @param enumType	enum型
	 * @return	enum（キーが無い・null・空文字なら null）
	 * @throws DataConversionException	あるのにどの定数とも一致しない（2.0。1.x は null。要件 D-195）
	 */
	/*
	 * 無検査キャスト：戻り値の型 {@code T} は呼び出し側が決める。<b>enum かどうかは実行時に確かめている</b>ので、ここで返すのは必ず enum である。{@code T} が違えば呼び出し側で ClassCastException になる（型を書いた側の間違い）。
	 */
	@SuppressWarnings("unchecked")
	public <T> T getEnum (String key, Class<? extends Enum<?>> enumType) {

		Object value = presentValue(key);
		if (value == null) {
			return null;
		}
		if (enumType.isInstance(value)) {
			return (T) value;
		}

		String textValue = value instanceof Enum<?> e ? e.name() : value.toString();

		for (Object e : enumType.getEnumConstants()) {
			if (e instanceof Enum<?> eo && textValue.equals(eo.name())) {
				return (T) eo;
			}
		}

		// 一致しなければ例外（2.0。1.x は null で、「無い」と「綴りが違う」が見分けられなかった。要件 D-195）
		throw new DataConversionException(key, value, enumType);

	}

	/**
	 * enumで取得する
	 *
	 * @param column	列
	 * @param enumType	enum型
	 * @return	enum（無ければ null）
	 * @throws DataConversionException	あるのにどの定数とも一致しない
	 */
	public <T> T getEnum (IColumn column, Class<? extends Enum<?>> enumType) {

		return getTableData(column).getEnum(column.name(), enumType);

	}

	/**
	 * enumで取得する（無ければ空）
	 *
	 * <pre>
	 * Status status = data.getEnumOptional("status", Status.class).orElse(Status.draft);
	 * </pre>
	 *
	 * @param key		キー
	 * @param enumType	enum型
	 * @param <E>		enum型
	 * @return	enum（キーが無い・null・空文字なら空）
	 * @throws DataConversionException	あるのにどの定数とも一致しない
	 * @since 2.0.0
	 */
	public <E extends Enum<E>> java.util.Optional<E> getEnumOptional (String key, Class<E> enumType) {

		E value = getEnum(key, enumType);
		return java.util.Optional.ofNullable(value);

	}

	/**
	 * enumで取得する（無ければ空）
	 *
	 * @param column	列
	 * @param enumType	enum型
	 * @param <E>		enum型
	 * @return	enum（無ければ空）
	 * @throws DataConversionException	あるのにどの定数とも一致しない
	 * @since 2.0.0
	 */
	public <E extends Enum<E>> java.util.Optional<E> getEnumOptional (IColumn column, Class<E> enumType) {

		return getTableData(column).getEnumOptional(column.name(), enumType);

	}

	// endregion

	// region Date型で値を取得する

	/**
	 * Date型で値を取得する
	 *
	 * @param key キー
	 * @return 値
	 */
	public Date getDate (String key) {

		Object object = presentValue(key);
		if (object == null) {
			return null;
		}
		if (object instanceof Date date) {
			return date;
		}

		Date res;
		try {
			res = Conversions.convert(object, Date.class);
		} catch (Exception ex) {
			throw conversionFailed(key, object, Date.class, ex);
		}
		// 読めない日付を null（1.x）にしない（要件 D-195）
		if (res == null) {
			throw new DataConversionException(key, object, Date.class);
		}
		return res;

	}

	/**
	 * Date型で値を取得する
	 *
	 * @param column    列
	 * @return 値
	 */
	public Date getDate (IColumn column) {

		return getTableData(column).getDate(column.name());

	}

	// endregion

	// region Date型のTimeを取得する

	/**
	 * Date型のTimeを取得する
	 *
	 * @param key キー
	 * @return Date型のTime
	 */
	public long getDateTime (String key) {

		Date date = getDate(key);
		if (date == null) {
			return 0;
		}

		return date.getTime();

	}

	/**
	 * Date型のTimeを取得する
	 *
	 * @param column    列
	 * @return Date型のTime
	 */
	public long getDateTime (IColumn column) {

		return getTableData(column).getDateTime(column.name());

	}

	// endregion

	// region 日付をフォーマットして取得する

	/**
	 * 日付をフォーマットして取得する
	 *
	 * @param key    キー
	 * @param format フォーマット
	 * @return 値
	 */
	public String getDateString (String key, String format) {

		Date value = getDate(key);

		if (value == null) {
			return "";
		}

		return new SimpleDateFormat(format).format(value);

	}

	/**
	 * 日付をフォーマットして取得する
	 *
	 * @param column    列
	 * @param format フォーマット
	 * @return 値
	 */
	public String getDateString (IColumn column, String format) {

		return getTableData(column).getDateString(column.name(), format);

	}

	// endregion

	// region 指定した型に変換する

	/**
	 * 指定した型に変換する
	 *
	 * @return オブジェクト
	 */
	@SuppressWarnings("unchecked")
	public <T> T convert (T...types) {

		try {

			return Conversions.convert(this, types.getClass().getComponentType());

		} catch (Exception ex) {

			return null;

		}

	}

	/**
	 * 指定した型に変換する
	 *
	 * @param to  変換先クラス
	 * @return オブジェクト
	 */
	public <T> T convertClass (Class<?>...to) {

		try {

			return Conversions.convert(this, to);

		} catch (Exception ex) {

			return null;

		}

	}

	// endregion

	// region JSON文字列で取得する

	/**
	 * JSON文字列を取得する
	 *
	 * @return	JSON文字列
	 */
	public String getJsonString () {

		return getJsonString(false);

	}

	/**
	 * JSON文字列を取得する
	 *
	 * @param isPrettyPrint	整形表示
	 * @return	JSON文字列
	 */
	public String getJsonString (boolean isPrettyPrint) {

		return getJsonString(isPrettyPrint, TableNest.AS_IS);

	}

	/**
	 * JSON文字列を取得する（要件 F-A-11）
	 *
	 * <p>
	 * {@code AsyncData} / {@code AsyncList} を<b>テーブル名でネストするかどうか</b>を選ぶ。
	 * </p>
	 *
	 * <pre>
	 * data.getJsonString(TableNest.ON);    // {"post": {"id": 1}, "comments": [...]}
	 * data.getJsonString(TableNest.OFF);   // {"id": 1, "comments": [...]}
	 * </pre>
	 *
	 * @param tableNest	テーブルネストの扱い
	 * @return	JSON文字列
	 */
	public String getJsonString (TableNest tableNest) {

		return getJsonString(false, tableNest);

	}

	/**
	 * JSON文字列を取得する（要件 F-A-11）
	 *
	 * @param isPrettyPrint	整形表示
	 * @param tableNest		テーブルネストの扱い
	 * @return	JSON文字列
	 */
	public String getJsonString (boolean isPrettyPrint, TableNest tableNest) {

		Configration configration = new Configration();
		configration.isOutputIndent(isPrettyPrint);
		configration.tableNest(tableNest == null ? TableNest.AS_IS : tableNest);

		String res = Dson.encodes(configration, this);
		if (res == null || res.isEmpty()) {
			return "{}";
		}

		return res;

	}

	/**
	 * JSON文字列を出力する
	 *
	 * <p><b>書き終わると、渡したストリームを閉じます。</b>閉じたくなければ {@code outputJsonString(stream, false)} を使ってください。</p>
	 *
	 * @param outputStream  出力ストリーム
	 */
	public void outputJsonString (OutputStream outputStream) {

		Dson.encodes(null, this, outputStream, "UTF-8");

	}

	/**
	 * JSON文字列を出力する
	 *
	 * @param outputStream  出力ストリーム
	 * @param isAutoClose   ストリーム自動クローズ
	 */
	public void outputJsonString (OutputStream outputStream, boolean isAutoClose) {

		Configration configration = new Configration();
		configration.isAutoClose(isAutoClose);
		Dson.encodes(configration, this, outputStream, "UTF-8");

	}

	/**
	 * JSON文字列を出力する
	 *
	 * @param outputStream  出力ストリーム
	 * @param configration  JSONフォーマット設定
	 */
	public void outputJsonString (OutputStream outputStream, Configration configration) {

		Dson.encodes(configration, this, outputStream, "UTF-8");

	}

	/**
	 * JSON文字列を出力する
	 *
	 * <p><b>書き終わると、渡したストリームを閉じます。</b>閉じたくなければ {@code outputJsonString(stream, false)} を使ってください。</p>
	 *
	 * @param outputStream  ライター
	 */
	public void outputJsonString (Writer outputStream) {

		Dson.encodes(null, this, outputStream);

	}

	/**
	 * JSON文字列を出力する
	 *
	 * @param outputStream  ライター
	 * @param isAutoClose   ライター自動クローズ
	 */
	public void outputJsonString (Writer outputStream, boolean isAutoClose) {

		Configration configration = new Configration();
		configration.isAutoClose(isAutoClose);
		Dson.encodes(configration, this, outputStream);

	}

	/**
	 * JSON文字列を出力する
	 *
	 * @param outputStream  ライター
	 * @param configration  JSONフォーマット設定
	 */
	public void outputJsonString (Writer outputStream, Configration configration) {

		Dson.encodes(configration, this, outputStream);

	}

	// endregion


	// region JSON文字列からオブジェクトを生成する

	/**
	 * JSON文字列からオブジェクトを生成する
	 *
	 * @param jsonString	JSON文字列
	 * @return	オブジェクト（{@code null} を渡したら null）
	 * @throws io.jimble.util.json.JsonParseException	読めなかったとき（2.0。1.x は黙って null か空の Data。要件 D-195）
	 */
	@CheckReturnValue
	public static Data fromJsonString (String jsonString) {

		if (jsonString == null) {
			return null;
		}

		Data data = Dson.decodes(jsonString, Data.class);

		/*
		 * 読み手は寛容で、途中で切れた JSON も例外なく「空の Data」を返すことがある。
		 * だから「空でない文字なのに、{} でも null でもないのに、何も読めなかった」を壊れたとみなす（要件 D-195）。
		 */
		String text = jsonString.strip();
		if (!text.isEmpty() && !"null".equals(text)
			&& (data == null || (data.isEmpty() && !isEmptyObject(text)))) {
			throw new io.jimble.util.json.JsonParseException(
				"JSON を読めませんでした（オブジェクトとして読めた中身がありません）: " + abbreviate(text), null);
		}

		return data;

	}

	/**
	 * 空のオブジェクト（{@code {}}。中に空白やコメントがあってもよい）か
	 */
	private static boolean isEmptyObject (String text) {

		if (text.isEmpty() || text.charAt(0) != '{') {
			return false;
		}

		Object value = io.jimble.json.Json.read(text);
		return value instanceof java.util.Map<?, ?> map && map.isEmpty();

	}

	// endregion


	private static String abbreviate (String text) {

		return text.length() > 80 ? text.substring(0, 80) + "…" : text;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public String toString() {

		return summary();

	}

	/** 要約表示に出すキーの上限 */
	public static final int SUMMARY_MAX_KEYS = 20;

	/**
	 * 要約表示（要件 F-D-26 / O-3）
	 *
	 * <p>
	 * <b>値そのものは出さない。</b>キーと型だけを出す。
	 * </p>
	 *
	 * <p>移送元は {@code toString()} が {@link #getJsonString()} だった。これで起きること：</p>
	 *
	 * <ul>
	 *   <li><b>ログに1行出しただけで中身が全部出る。</b>
	 *       パスワードのハッシュでもトークンでも、そこに入っていれば出る</li>
	 *   <li>デバッガで変数を眺めただけで、数 MB の JSON 化が走る</li>
	 *   <li><b>{@code AsyncData} を含んでいると、そこで SQL が飛ぶ</b>（要件 F-D-27）</li>
	 * </ul>
	 *
	 * <p>JSON が要るときは {@link #getJsonString()} を呼ぶ。<b>そう書いたときだけ出る。</b></p>
	 *
	 * @return	要約
	 */
	public String summary () {

		StringBuilder text = new StringBuilder();

		text.append(getClass().getSimpleName()).append('(').append(size()).append("件)");

		if (isEmpty()) {
			return text.toString();
		}

		text.append(' ').append('{');

		int count = 0;

		for (Map.Entry<String, Object> entry : entrySet()) {

			if (count > 0) {
				text.append(", ");
			}

			if (count >= SUMMARY_MAX_KEYS) {
				text.append("...");
				break;
			}

			text.append(entry.getKey()).append('=').append(typeOf(entry.getValue()));

			count++;

		}

		return text.append('}').toString();

	}

	/**
	 * 要約に出す値の表し方
	 *
	 * <p>
	 * 遅延読み込みのものは<b>読み込み状態を出す</b>（要件 F-D-27）。
	 * それ以外は型名だけにする。
	 * </p>
	 *
	 * @param value	値
	 * @return	表示
	 */
	private static String typeOf (Object value) {

		if (value == null) {
			return "null";
		}

		if (value instanceof Async) {
			// 未読み込みなら読み込まない toString になっている
			return value.toString();
		}

		if (value instanceof Collection<?> collection) {
			return "%s(%d件)".formatted(value.getClass().getSimpleName(), collection.size());
		}

		return value.getClass().getSimpleName();

	}


	// region 触る前の口（要件 D-157）

	/**
	 * 中身に触る前に呼ばれる
	 *
	 * <p>
	 * <b>ここは何もしない。</b>
	 * {@link io.jimble.util.data.async.AsyncData} が<b>ここだけを上書きして</b>、
	 * 遅延読み込みを起こす。
	 * </p>
	 *
	 * <h4>なぜ1本にまとめたのか</h4>
	 * <p>
	 * <b>以前は {@code AsyncData} が読み取り 17 個を1つずつ上書きしていた。</b>
	 * 上書きし忘れた分だけ穴が開くので、
	 * {@code asyncData.remove("id")} や {@code computeIfAbsent} は
	 * <b>未読み込みの空マップを触って、黙って null を返していた。</b>
	 * </p>
	 *
	 * <p>
	 * <b>穴は増える一方だった。</b>Java 21 で {@code LinkedHashMap} が
	 * {@code SequencedMap} になり、{@code putFirst} / {@code pollLastEntry} などが
	 * <b>誰も上書きしないまま生えた</b>。
	 * <b>JDK が足すたびに穴が開く形</b>をやめるために、口を1本にした。
	 * </p>
	 *
	 * <p>
	 * <b>漏れは {@code DataAccessFunnelTest} が見張る。</b>
	 * {@code LinkedHashMap} の公開メソッドを反射で数えて、
	 * <b>ここを通っていないものが1つでもあれば落ちる。</b>
	 * </p>
	 *
	 * <h4>通していないもの</h4>
	 * <p>
	 * <b>{@code equals} / {@code hashCode} / {@code toString} は通さない。</b>
	 * デバッガやログが触るところなので、<b>覗いただけでクエリが飛ぶ</b>のは困る
	 * （{@code AsyncData} はこの3つを「未読み込み」と答える形で自分で持っている）。
	 * </p>
	 */
	protected void beforeAccess () {
	}

	/**
	 * 書き込みの前に呼ぶ（要件 D-196）
	 *
	 * <p>
	 * {@link #readOnlyCopy()} の写しがここで断る。{@code keySet()} / {@code values()} / {@code entrySet()} の
	 * 見せ方は写しの側で書き換えられないものに差し替える。
	 * </p>
	 */
	protected void beforeWrite () {
	}

	/**
	 * 書き換えられない写し
	 *
	 * <p>
	 * 書き込むと {@code UnsupportedOperationException}。<b>写しを書き換えても元に届かない</b>ことを、
	 * 黙らずに知らせるために使う（{@code Session.data()} など。要件 D-196）。浅い写しである。
	 * </p>
	 *
	 * @return	写し
	 * @since 2.0.0
	 */
	public Data readOnlyCopy () {

		ReadOnlyData copy = new ReadOnlyData();
		copy.fill(this);
		return copy;

	}

	/*
	 * 書き換えられない Data（readOnlyCopy の写し）
	 */
	private static final class ReadOnlyData extends Data {

		private static final long serialVersionUID = 1L;

		private boolean sealed = false;

		private void fill (Data source) {

			for (Map.Entry<String, Object> entry : source.entrySet()) {
				super.put(entry.getKey(), entry.getValue());
			}
			sealed = true;

		}

		@Override
		protected void beforeWrite () {

			if (sealed) {
				throw new UnsupportedOperationException(
					"この Data は読み取り専用の写しです（書き換えても元に届きません）。"
						+ "セッションなら context.session().put(...) で変えてください");
			}

		}

		/* 中の Data も書き換えられないものを見せる（遅延読み込みは、写すと読み込んでしまうのでそのまま） */
		@Override
		Data found (Data data) {

			return data instanceof Async || data instanceof ReadOnlyData ? data : data.readOnlyCopy();

		}

		@Override
		List<Data> found (List<Data> list) {

			return list instanceof Async ? list
				: java.util.Collections.unmodifiableList(new ArrayList<>(list.stream().map(this::found).toList()));

		}

		/* Map の入ったキーを getData で読んだとき。3.5 までは書き戻そうとして、読むだけで例外だった */
		@Override
		Data keepConverted (String key, Data converted) {

			return converted.readOnlyCopy();

		}

		@Override
		List<Data> keepConverted (String key, List<Data> converted) {

			return java.util.Collections.unmodifiableList(converted);

		}

		@Override
		public Set<String> keySet () {

			return java.util.Collections.unmodifiableSet(super.keySet());

		}

		@Override
		public Collection<Object> values () {

			return java.util.Collections.unmodifiableCollection(super.values());

		}

		@Override
		public Set<Map.Entry<String, Object>> entrySet () {

			return java.util.Collections.unmodifiableSet(super.entrySet());

		}

	}

	/**
	 * すでに持っている値だけ（{@link #beforeAccess()} を通さない）
	 *
	 * <p>
	 * {@code AsyncData.loadedValues()} が「読み込みを起こさずに中を見る」ために使う。
	 * </p>
	 *
	 * @return	値
	 */
	protected final Collection<Object> rawValues () {

		/*
		 * <b>{@code super.values()} は使えない。</b>
		 * {@code LinkedHashMap.values()} は<b>中で {@code sequencedValues()} を呼ぶ</b>ので、
		 * こちらが上書きしたほうへ戻ってきて<b>口を通ってしまう</b>
		 * （読み込みを起こさないつもりの口が、読み込みを起こす）。
		 *
		 * {@code forEach} は連結リストを自分で辿るだけで、
		 * <b>ビューを1つも作らない</b>ので、ここから出ない。
		 */
		List<Object> values = new ArrayList<>(super.size());

		super.forEach((key, value) -> values.add(value));

		return values;

	}

	@Override
	public int size () {

		beforeAccess();
		return super.size();

	}

	@Override
	public boolean isEmpty () {

		beforeAccess();
		return super.isEmpty();

	}

	@Override
	public boolean containsKey (Object key) {

		beforeAccess();
		return super.containsKey(key);

	}

	@Override
	public boolean containsValue (Object value) {

		beforeAccess();
		return super.containsValue(value);

	}

	@Override
	public Object get (Object key) {

		beforeAccess();
		return super.get(key);

	}

	@Override
	public Object put (String key, Object value) {

		beforeAccess();
		beforeWrite();
		return super.put(key, value);

	}

	@Override
	public Object remove (Object key) {

		beforeAccess();
		beforeWrite();
		return super.remove(key);

	}

	@Override
	public void putAll (Map<? extends String, ? extends Object> map) {

		beforeAccess();
		beforeWrite();
		super.putAll(map);

	}

	@Override
	public void clear () {

		beforeAccess();
		beforeWrite();
		super.clear();

	}

	@Override
	public Set<String> keySet () {

		beforeAccess();
		return super.keySet();

	}

	@Override
	public Collection<Object> values () {

		beforeAccess();
		return super.values();

	}

	@Override
	public Set<Map.Entry<String, Object>> entrySet () {

		beforeAccess();
		return super.entrySet();

	}

	@Override
	public Object getOrDefault (Object key, Object defaultValue) {

		beforeAccess();
		return super.getOrDefault(key, defaultValue);

	}

	@Override
	public void forEach (BiConsumer<? super String, ? super Object> action) {

		beforeAccess();
		super.forEach(action);

	}

	@Override
	public void replaceAll (BiFunction<? super String, ? super Object, ? extends Object> function) {

		beforeAccess();
		beforeWrite();
		super.replaceAll(function);

	}

	@Override
	public Object putIfAbsent (String key, Object value) {

		beforeAccess();
		beforeWrite();
		return super.putIfAbsent(key, value);

	}

	@Override
	public boolean remove (Object key, Object value) {

		beforeAccess();
		beforeWrite();
		return super.remove(key, value);

	}

	@Override
	public boolean replace (String key, Object oldValue, Object newValue) {

		beforeAccess();
		beforeWrite();
		return super.replace(key, oldValue, newValue);

	}

	@Override
	public Object replace (String key, Object value) {

		beforeAccess();
		beforeWrite();
		return super.replace(key, value);

	}

	@Override
	public Object computeIfAbsent (String key, Function<? super String, ? extends Object> mappingFunction) {

		beforeAccess();
		beforeWrite();
		return super.computeIfAbsent(key, mappingFunction);

	}

	@Override
	public Object computeIfPresent (String key, BiFunction<? super String, ? super Object, ? extends Object> remappingFunction) {

		beforeAccess();
		beforeWrite();
		return super.computeIfPresent(key, remappingFunction);

	}

	@Override
	public Object compute (String key, BiFunction<? super String, ? super Object, ? extends Object> remappingFunction) {

		beforeAccess();
		beforeWrite();
		return super.compute(key, remappingFunction);

	}

	@Override
	public Object merge (String key, Object value, BiFunction<? super Object, ? super Object, ? extends Object> remappingFunction) {

		beforeAccess();
		beforeWrite();
		return super.merge(key, value, remappingFunction);

	}

	@Override
	public Object putFirst (String key, Object value) {

		beforeAccess();
		beforeWrite();
		return super.putFirst(key, value);

	}

	@Override
	public Object putLast (String key, Object value) {

		beforeAccess();
		beforeWrite();
		return super.putLast(key, value);

	}

	@Override
	public Map.Entry<String, Object> firstEntry () {

		beforeAccess();
		return super.firstEntry();

	}

	@Override
	public Map.Entry<String, Object> lastEntry () {

		beforeAccess();
		return super.lastEntry();

	}

	@Override
	public Map.Entry<String, Object> pollFirstEntry () {

		beforeAccess();
		beforeWrite();
		return super.pollFirstEntry();

	}

	@Override
	public Map.Entry<String, Object> pollLastEntry () {

		beforeAccess();
		beforeWrite();
		return super.pollLastEntry();

	}

	@Override
	public SequencedMap<String, Object> reversed () {

		beforeAccess();
		return super.reversed();

	}

	@Override
	public SequencedSet<String> sequencedKeySet () {

		beforeAccess();
		return super.sequencedKeySet();

	}

	@Override
	public SequencedCollection<Object> sequencedValues () {

		beforeAccess();
		return super.sequencedValues();

	}

	@Override
	public SequencedSet<Map.Entry<String, Object>> sequencedEntrySet () {

		beforeAccess();
		return super.sequencedEntrySet();

	}

	@Override
	public Object clone () {

		beforeAccess();
		return super.clone();

	}

	// endregion

}
