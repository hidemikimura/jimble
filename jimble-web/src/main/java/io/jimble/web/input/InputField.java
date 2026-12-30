package io.jimble.web.input;

import io.jimble.util.data.Data;
import io.jimble.web.internal.Scalar;
import io.jimble.web.validation.ValidationRule;
import io.jimble.web.validation.error.ValidationErrorType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 入力の項目1つの契約（名前・型・範囲・必須か。要件 D-316）
 *
 * <p>
 * <b>検査と取り出しが、この1つを共有する。</b>{@link Input} が検査して読み、{@link InputValues#get(InputField)} が
 * 同じ項目で取り出すので、「検査は通ったのに、取り出しの型が違って 500」が起きない。
 * </p>
 *
 * <pre>
 * private static final InputField&lt;Long&gt; ID = InputField.int64("id").required().min(1L);
 * private static final InputField&lt;String&gt; TITLE = InputField.string("title").required()
 *     .rule(new ValidationRule().textLengthMax(100));
 * private static final InputField&lt;BigDecimal&gt; PRICE = InputField.decimal("price", 10, 2).min(BigDecimal.ZERO);
 * </pre>
 *
 * <p>
 * <b>変えられない値である。</b>{@code required()} などは写しを返すので、{@code static final} で持って使い回す。
 * </p>
 *
 * <h2>無い値の扱い</h2>
 * <ul>
 *   <li>何も付けなければ任意。送られない・null・空文字は通り、値は null（どれだったかは {@link InputValues#state}）</li>
 *   <li>{@link #required()} は、その3つと空の一覧を断る。<b>{@code 0} と {@code false} は値なので通る</b></li>
 *   <li>値は1つだけ。{@code ?id=1&id=2} は断る（一覧なら {@link #multiple()}）</li>
 * </ul>
 *
 * @param <T>	取り出す型
 * @since 3.6.0
 */
public final class InputField<T> {

	/**
	 * 値1つの読み方
	 */
	@FunctionalInterface
	private interface Reader<T> {

		/**
		 * 読む
		 *
		 * @param raw			値（null・空文字ではない）
		 * @param path			位置
		 * @param violations	違反の入れ先
		 * @return	読んだ値。違反なら null
		 */
		T read (Object raw, String path, Violations violations);

	}

	/**
	 * 読んだ結果
	 *
	 * @param state	送られ方
	 * @param value	値（VALUE のほかは null）
	 */
	record Slot (InputState state, Object value) {
	}

	private final String name;

	private final boolean required;

	private final Reader<T> reader;

	/* 数・文字・真偽の読み方（オブジェクトと一覧なら null） */
	private final Scalar<T> scalar;

	private final List<ValidationRule> rules;

	/* 一覧か */
	private final boolean list;

	private InputField (String name, boolean required, Reader<T> reader, Scalar<T> scalar, List<ValidationRule> rules, boolean list) {

		this.name = name;
		this.required = required;
		this.reader = reader;
		this.scalar = scalar;
		this.rules = rules;
		this.list = list;

	}

	// region 作る

	/**
	 * 文字
	 *
	 * <p>JSON の数と真偽は、文字にして受ける（クエリとフォームでは、もともと区別が付かない）。</p>
	 *
	 * @param name	名前
	 * @return	項目
	 */
	public static InputField<String> string (String name) {

		return scalar(name, Scalar.STRING);

	}

	/**
	 * 32 ビット整数
	 *
	 * @param name	名前
	 * @return	項目
	 */
	public static InputField<Integer> int32 (String name) {

		return scalar(name, Scalar.INT32);

	}

	/**
	 * 64 ビット整数
	 *
	 * @param name	名前
	 * @return	項目
	 */
	public static InputField<Long> int64 (String name) {

		return scalar(name, Scalar.INT64);

	}

	/**
	 * 正確な小数（JSON の小数も、double を通さずに書かれた桁のまま読む）
	 *
	 * @param name	名前
	 * @return	項目
	 */
	public static InputField<BigDecimal> decimal (String name) {

		return scalar(name, Scalar.DECIMAL);

	}

	/**
	 * 正確な小数（{@code DECIMAL(precision, scale)} の列に入る値だけ）
	 *
	 * @param name		名前
	 * @param precision	全体の桁
	 * @param scale		小数部の桁
	 * @return	項目
	 */
	public static InputField<BigDecimal> decimal (String name, int precision, int scale) {

		return scalar(name, Scalar.decimal(precision, scale));

	}

	/**
	 * 真偽（{@code true} / {@code false} / {@code 1} / {@code 0}）
	 *
	 * @param name	名前
	 * @return	項目
	 */
	public static InputField<Boolean> bool (String name) {

		return scalar(name, Scalar.BOOL);

	}

	/**
	 * 入れ子（オブジェクト）。明細なら {@link #multiple()} を続ける
	 *
	 * <pre>
	 * InputField&lt;List&lt;InputValues&gt;&gt; ITEMS = InputField.object("items", NAME, COUNT).multiple().count(1, 100);
	 * </pre>
	 *
	 * @param name		名前
	 * @param fields	中の項目
	 * @return	項目
	 */
	public static InputField<InputValues> object (String name, InputField<?>... fields) {

		List<InputField<?>> children = List.of(fields);

		return new InputField<>(checkName(name), false, (raw, path, violations) -> {

			if (!(raw instanceof Map<?, ?> map)) {
				violations.add(path, ValidationErrorType.Structure, new Data(), raw);
				return null;
			}

			InputValues values = new InputValues();
			for (InputField<?> child : children) {
				values.put(child, child.read(map, path + "." + child.name, violations));
			}
			return values;

		}, null, List.of(), false);

	}

	private static <T> InputField<T> scalar (String name, Scalar<T> scalar) {

		return new InputField<>(checkName(name), false, readerOf(scalar), scalar, List.of(), false);

	}

	private static <T> Reader<T> readerOf (Scalar<T> scalar) {

		return (raw, path, violations) -> {

			if (raw instanceof Map<?, ?> || raw instanceof List<?>) {
				violations.add(path, ValidationErrorType.Single, new Data(), raw);
				return null;
			}

			T value = scalar.read(raw);
			if (value == null) {
				violations.add(path, scalar.errorType(), scalar.settings(), raw);
			}
			return value;

		};

	}

	private static String checkName (String name) {

		if (name == null || name.isEmpty() || name.indexOf('.') >= 0 || name.indexOf('[') >= 0) {
			// "user.name" と書いても黙って「送られていない」になるだけなので、ここで断る
			throw new IllegalArgumentException("項目の名前に . と [ は使えません（入れ子は InputField.object）: " + name);
		}

		return name;

	}

	// endregion

	// region 条件

	/**
	 * 必須にする
	 *
	 * @return	写し
	 */
	public InputField<T> required () {

		return new InputField<>(name, true, reader, scalar, rules, list);

	}

	/**
	 * 範囲（両端を含む。整数と小数だけ）
	 *
	 * @param min	最小値
	 * @param max	最大値
	 * @return	写し
	 * @throws IllegalStateException	整数・小数でないとき（{@link #multiple()} の前に書く）
	 */
	public InputField<T> range (T min, T max) {

		if (scalar == null) {
			throw new IllegalStateException("範囲を決められるのは数だけです（multiple() の前に書いてください）: " + name);
		}

		Scalar<T> ranged = scalar.range(min, max);

		return new InputField<>(name, required, readerOf(ranged), ranged, rules, list);

	}

	/**
	 * 最小値（その値を含む）
	 *
	 * @param min	最小値
	 * @return	写し
	 */
	public InputField<T> min (T min) {

		return range(min, null);

	}

	/**
	 * 最大値（その値を含む）
	 *
	 * @param max	最大値
	 * @return	写し
	 */
	public InputField<T> max (T max) {

		return range(null, max);

	}

	/**
	 * 既存の規則も当てる（文字数・メールアドレス・enum・自作など）
	 *
	 * <p>
	 * 型を変えたあとの値に、積んだ検証器を順に当てる。値が無いときは走らない。
	 * <b>DB もほかの項目も渡らない</b>（{@code custom(...)} の db は null、req はこの値だけ）。DB や相関の検査は、読んだあとに {@code ValidationRules} で行う。
	 * 検証器そのものの失敗は 422 にせず、そのまま上へ伝わる（500）。
	 * </p>
	 *
	 * @param rule	規則
	 * @return	写し
	 */
	public InputField<T> rule (ValidationRule rule) {

		if (list || scalar == null) {
			throw new IllegalStateException("規則を当てられるのは1つの値だけです（multiple() の前に書いてください）: " + name);
		}

		List<ValidationRule> added = new ArrayList<>(rules);
		added.add(Objects.requireNonNull(rule, "rule"));

		return new InputField<>(name, required, reader, scalar, List.copyOf(added), false);

	}

	/**
	 * 一覧にする（{@code ?tag=1&tag=2}・{@code tag[]=1}・JSON の配列）
	 *
	 * <p>
	 * 1つだけの値も、1件の一覧として読む。<b>要素の null と空文字は断る</b>（位置は {@code tag[1]}）。
	 * 範囲と規則は要素に効くので、これより前に書く。必須かどうかは引き継ぐ。
	 * </p>
	 *
	 * @return	写し
	 */
	public InputField<List<T>> multiple () {

		if (list) {
			throw new IllegalStateException("もう一覧です: " + name);
		}

		return new InputField<>(name, required, (raw, path, violations) -> {

			List<T> values = new ArrayList<>();
			int index = 0;

			for (Object element : raw instanceof List<?> elements ? elements : List.of(raw)) {

				if (violations.isFull()) {
					break;
				}

				String position = path + "[" + index++ + "]";

				if (stateOf(element) != InputState.VALUE) {
					violations.add(position, ValidationErrorType.Empty, new Data(), element);
				} else {
					values.add(convert(element, position, violations));
				}

			}

			// 違反した要素は null で入っている。違反があれば値は渡らないので、写しは作らない
			return java.util.Collections.unmodifiableList(values);

		}, null, List.of(), true);

	}

	/**
	 * 一覧の件数（両端を含む）
	 *
	 * @param min	最小の件数
	 * @param max	最大の件数
	 * @return	写し
	 * @throws IllegalStateException	一覧でないとき（{@link #multiple()} のあとに書く）
	 */
	public InputField<T> count (int min, int max) {

		if (!list) {
			throw new IllegalStateException("件数を決められるのは一覧だけです（multiple() のあとに書いてください）: " + name);
		}
		if (min < 0 || min > max) {
			throw new IllegalArgumentException("件数の指定が正しくありません: %d..%d".formatted(min, max));
		}

		return new InputField<>(name, required, (raw, path, violations) -> {

			int size = raw instanceof List<?> elements ? elements.size() : 1;

			// 多すぎる一覧は、要素を見る前に断る
			if (size < min || size > max) {
				violations.add(path, ValidationErrorType.Count, new Data().putData("min", min).putData("max", max), size);
				return null;
			}

			return reader.read(raw, path, violations);

		}, null, List.of(), true);

	}

	// endregion

	/**
	 * 名前
	 *
	 * @return	名前
	 */
	public String name () {

		return name;

	}

	/**
	 * 読む
	 *
	 * @param source		入れ物
	 * @param path			位置（{@code items[2].count}）
	 * @param violations	違反の入れ先
	 * @return	結果
	 */
	Slot read (Map<?, ?> source, String path, Violations violations) {

		boolean sent = source.containsKey(name);
		Object raw = source.get(name);

		/*
		 * 1つだけの一覧は、その値として見る（bodyQuery の ?a=5 と a[]=5 は ["5"] で届く。Data の getter と同じ）。
		 * a[]=（空欄）も [""] なので、一覧の項目でも空欄として見る。
		 * [null] はほどかない（Data の getter でも読めない。1つの値の項目なら違反にする）
		 */
		if (raw instanceof List<?> only && only.size() == 1 && only.getFirst() != null && !(only.getFirst() instanceof List<?>)
			&& (!list || "".equals(only.getFirst()))) {
			raw = only.getFirst();
		}

		InputState state = sent ? stateOf(raw) : InputState.MISSING;

		if (state != InputState.VALUE || raw instanceof List<?> elements && elements.isEmpty() && required) {
			if (required) {
				violations.add(path, ValidationErrorType.Empty, new Data(), raw);
			}
			return new Slot(state, null);
		}

		return new Slot(state, convert(raw, path, violations));

	}

	/**
	 * 型を変えて、規則を当てる
	 */
	private T convert (Object raw, String path, Violations violations) {

		T value = reader.read(raw, path, violations);

		if (value == null) {
			return null;
		}

		for (ValidationRule rule : rules) {
			if (!violations.check(rule, path, value)) {
				return null;
			}
		}

		return value;

	}

	private static InputState stateOf (Object raw) {

		if (raw == null) {
			return InputState.NULL;
		}

		return "".equals(raw) ? InputState.BLANK : InputState.VALUE;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public String toString () {

		return "InputField[" + name + (list ? "[]" : "") + (required ? ", 必須" : "") + "]";

	}

}
