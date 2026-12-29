package io.jimble.db.internal.sql.select;

import io.jimble.db.sql.SelectBuilder;
import io.jimble.util.data.definition.ITable;

import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * {@link SelectBuilder} の中身を jimble の中（DB）にだけ渡す（3.0.0）
 *
 * <p>
 * 位置ごとの結果のキーと、主キーだけを引く写しは、公開メソッドにするとアプリが頼れる形になるので、ここを通して渡す。
 * 渡し方は {@link SelectBuilder} が読み込まれたときに 1 回だけ決まる。
 * </p>
 */
public final class SelectAccess {

	/**
	 * 渡し方
	 *
	 * @param labels		直前の sql() で書いた、位置ごとの結果のキー（null の位置はドライバの列名。sql() の前なら null）
	 * @param cacheable		直前の sql() の SELECT 句が値を含まず、結果の列の読み方を覚えてよいか
	 * @param simple		主キーだけを SELECT する写し
	 * @param subqueryTables	直前の sql() で書いた副問い合わせの中の表（sql() の前なら null。3.3.0）
	 * @param unknownSource	直前の sql() で、中の表が分からない FROM の副問い合わせを書いたか（3.3.0）
	 */
	public record Access (Function<SelectBuilder, List<String>> labels, Predicate<SelectBuilder> cacheable, Function<SelectBuilder, SelectBuilder> simple,
		Function<SelectBuilder, List<ITable>> subqueryTables, Predicate<SelectBuilder> unknownSource) {}

	/* 渡し方 */
	private static volatile Access access;

	private SelectAccess () {}

	/**
	 * 渡し方を決める（{@link SelectBuilder} だけが呼ぶ。2 回目からは何もしない）
	 *
	 * @param value	渡し方
	 */
	public static synchronized void install (Access value) {

		Class<?> caller = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).getCallerClass();
		if (caller != SelectBuilder.class) {
			throw new IllegalStateException("SelectAccess.install は SelectBuilder だけが呼べます: " + caller.getName());
		}

		if (access == null) {
			access = value;
		}

	}

	/**
	 * 直前の sql() で書いた、位置ごとの結果のキー
	 *
	 * @param builder	ビルダー
	 * @return	キー（sql() の前なら null）
	 */
	public static List<String> labels (SelectBuilder builder) {

		return access(builder).labels().apply(builder);

	}

	/**
	 * 直前の sql() の SELECT 句が値を含まず、結果の列の読み方を覚えてよいか
	 *
	 * @param builder	ビルダー
	 * @return	覚えてよければ true
	 */
	public static boolean cacheable (SelectBuilder builder) {

		return access(builder).cacheable().test(builder);

	}

	/**
	 * 主キーだけを SELECT する写し
	 *
	 * @param builder	ビルダー
	 * @return	写し
	 */
	public static SelectBuilder simple (SelectBuilder builder) {

		return access(builder).simple().apply(builder);

	}

	/**
	 * 直前の sql() で書いた副問い合わせの中の表（入れ子の中も含む。3.3.0）
	 *
	 * @param builder	ビルダー
	 * @return	表（sql() の前なら null）
	 */
	public static List<ITable> subqueryTables (SelectBuilder builder) {

		return access(builder).subqueryTables().apply(builder);

	}

	/**
	 * 直前の sql() で、中の表が分からない FROM の副問い合わせを書いたか（入れ子の中も含む。3.3.0）
	 *
	 * @param builder	ビルダー
	 * @return	書いていれば true
	 */
	public static boolean unknownSource (SelectBuilder builder) {

		return access(builder).unknownSource().test(builder);

	}

	private static Access access (SelectBuilder builder) {

		Access current = access;
		if (current == null) {
			// SelectBuilder を作れば読み込まれているはず
			throw new IllegalStateException("SelectAccess が決まっていません: " + builder);
		}
		return current;

	}

}
