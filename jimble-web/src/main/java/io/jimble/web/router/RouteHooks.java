package io.jimble.web.router;

import java.util.List;

/**
 * 1つのルートで動くフィルタの宣言（要件 D-324）
 *
 * <p>
 * 分かるのは<b>どのクラスに書いてあるか</b>まで。ラムダとメソッド参照は、書いてあるクラスの名前に
 * {@code (lambda)} を付ける（{@code Auth::guard} も、それを {@code before} に渡したクラスの名前になる）。
 * <b>名前から、認証しているかどうかを読み取らない。</b>
 * </p>
 *
 * @param before	処理の前（外側 → 内側）
 * @param after		処理の後（内側 → 外側）
 * @param error		例外のとき（内側 → 外側）
 * @since 3.6.0
 */
public record RouteHooks (List<String> before, List<String> after, List<String> error) {

	private static final String LAMBDA = "$$Lambda";

	/**
	 * コンストラクタ
	 *
	 * @param before	処理の前
	 * @param after		処理の後
	 * @param error		例外のとき
	 */
	public RouteHooks {

		before = List.copyOf(before);
		after = List.copyOf(after);
		error = List.copyOf(error);

	}

	static RouteHooks of (List<?> before, List<?> after, List<?> error) {

		return new RouteHooks(names(before), names(after), names(error));

	}

	private static List<String> names (List<?> hooks) {

		return hooks.stream().map(RouteHooks::nameOf).toList();

	}

	/**
	 * 処理が書いてあるクラス
	 *
	 * @param handler	ハンドラやフィルタ
	 * @return	クラスの名前。ラムダは {@code (lambda)} を付ける
	 */
	public static String nameOf (Object handler) {

		String name = handler.getClass().getName();
		int lambda = name.indexOf(LAMBDA);

		return lambda < 0 ? name : name.substring(0, lambda) + " (lambda)";

	}

}
