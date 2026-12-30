package io.jimble.web.internal;

import io.jimble.util.data.Data;
import io.jimble.web.validation.error.ValidationErrorType;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 1つの値の読み方と範囲（要件 D-316）
 *
 * <p>
 * <b>検証と取得が、同じここを通る。</b>{@code ValidationRule.int32()} と {@code InputField.int32(...)} が
 * 別々に文字を読むと、片方だけ直ったときに「検査は通ったのに取り出しで落ちる」に戻る。
 * </p>
 *
 * <p>
 * 前後の空白・全角の数字・{@code 1d}・{@code NaN} は読まない。
 * ここを通った値は、{@code Data.getInt} / {@code getLong} / {@code getBigDecimal} / {@code getBoolean} でも同じ値に読める。
 * </p>
 *
 * @param <T>	型
 */
public final class Scalar<T> {

	/** 数値の綴り（{@code 1} {@code -1.5} {@code +.5} {@code 1e3}） */
	public static final Pattern NUMBER = Pattern.compile(
		"[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");

	private static final Pattern INTEGER = Pattern.compile("[+-]?\\d+");

	/** 桁を決めない小数の、整数部・小数部それぞれの桁の上限（{@code 1e999999999} を展開させない） */
	public static final int MAX_DIGITS = 1000;

	/* double が整数を1つずつ表せる範囲（2^53）。超えた Double は、もとの整数が分からない */
	private static final double MAX_SAFE_DOUBLE = 9_007_199_254_740_992d;

	/** 32 ビット整数 */
	public static final Scalar<Integer> INT32 = new Scalar<>(ValidationErrorType.Integer, Scalar::toInt32
		, Integer.MIN_VALUE, Integer.MAX_VALUE, null);

	/** 64 ビット整数 */
	public static final Scalar<Long> INT64 = new Scalar<>(ValidationErrorType.Integer, Scalar::toInt64
		, Long.MIN_VALUE, Long.MAX_VALUE, null);

	/** 正確な小数 */
	public static final Scalar<BigDecimal> DECIMAL = new Scalar<>(ValidationErrorType.Decimal
		, raw -> toDecimal(raw, MAX_DIGITS, MAX_DIGITS), null, null, null);

	/** 真偽 */
	public static final Scalar<Boolean> BOOL = new Scalar<>(ValidationErrorType.Boolean, Scalar::toBool, null, null, null);

	/** 文字 */
	public static final Scalar<String> STRING = new Scalar<>(ValidationErrorType.Custom, Scalar::toText, null, null, null);

	/* 桁数 */
	private record Digits (int integer, int fraction) {
	}

	private final ValidationErrorType errorType;

	private final Function<Object, T> reader;

	private final T min;

	private final T max;

	private final Digits digits;

	private Scalar (ValidationErrorType errorType, Function<Object, T> reader, T min, T max, Digits digits) {

		this.errorType = errorType;
		this.reader = reader;
		this.min = min;
		this.max = max;
		this.digits = digits;

	}

	/**
	 * 桁を決めた小数（{@code DECIMAL(precision, scale)} に入る値）
	 *
	 * @param precision	全体の桁
	 * @param scale		小数部の桁
	 * @return	小数
	 */
	public static Scalar<BigDecimal> decimal (int precision, int scale) {

		if (scale < 0 || precision < 1 || scale > precision || precision > MAX_DIGITS) {
			throw new IllegalArgumentException(
				"桁の指定が正しくありません（1 <= precision <= %d、0 <= scale <= precision）: precision=%d scale=%d"
					.formatted(MAX_DIGITS, precision, scale));
		}

		int integer = precision - scale;

		return new Scalar<>(ValidationErrorType.Decimal, raw -> toDecimal(raw, integer, scale), null, null
			, new Digits(integer, scale));

	}

	/**
	 * 範囲を決めた写し
	 *
	 * @param newMin	最小値（null ならいまのまま）
	 * @param newMax	最大値（null ならいまのまま）
	 * @return	写し
	 */
	public Scalar<T> range (T newMin, T newMax) {

		if (errorType != ValidationErrorType.Integer && errorType != ValidationErrorType.Decimal) {
			throw new IllegalStateException("範囲を決められるのは数だけです");
		}

		T low = newMin == null ? min : newMin;
		T high = newMax == null ? max : newMax;

		if (low != null && high != null && compare(low, high) > 0) {
			throw new IllegalArgumentException("最小値が最大値より大きい: %s > %s".formatted(low, high));
		}

		return new Scalar<>(errorType, reader, low, high, digits);

	}

	/**
	 * 読む
	 *
	 * @param raw	値（null・空文字は渡さない）
	 * @return	読んだ値。綴り・桁・範囲のどれかが合わなければ null
	 */
	public T read (Object raw) {

		T value = reader.apply(Objects.requireNonNull(raw, "raw"));

		if (value == null
			|| (min != null && compare(value, min) < 0)
			|| (max != null && compare(value, max) > 0)) {
			return null;
		}

		return value;

	}

	/**
	 * 合わなかったときの種別
	 *
	 * @return	種別
	 */
	public ValidationErrorType errorType () {

		return errorType;

	}

	/**
	 * 文言に埋め込む設定（毎回新しい入れ物）
	 *
	 * @return	設定
	 */
	public Data settings () {

		Data settings = new Data();

		if (min != null) {
			settings.put("min", min);
		}
		if (max != null) {
			settings.put("max", max);
		}
		if (digits != null) {
			settings.put("integer_digits", digits.integer());
			settings.put("fraction_digits", digits.fraction());
		}

		return settings;

	}

	/* 範囲を持つのは Integer / Long / BigDecimal だけ（range で断っている） */
	@SuppressWarnings("unchecked")
	private static <T> int compare (T left, T right) {

		return ((Comparable<T>) left).compareTo(right);

	}

	// region 変換

	private static Integer toInt32 (Object raw) {

		Long value = toInt64(raw);

		return value == null || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE ? null : value.intValue();

	}

	private static Long toInt64 (Object raw) {

		if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
			return ((Number) raw).longValue();
		}

		try {

			if (raw instanceof Double || raw instanceof Float) {
				double value = ((Number) raw).doubleValue();
				// 2^53 からは、もとの整数を取り違えうる（9007199254740993.0 が …992 になっている）
				return Math.abs(value) < MAX_SAFE_DOUBLE ? Long.valueOf(new BigDecimal(value).longValueExact()) : null;
			}

			if (raw instanceof Number number) {
				return new BigDecimal(number.toString()).longValueExact();
			}

			if (raw instanceof CharSequence text && INTEGER.matcher(text).matches()) {
				return Long.valueOf(text.toString());
			}

		} catch (ArithmeticException | NumberFormatException ex) {
			// 小数・範囲の外・NaN。読めない値として返す
			return null;
		}

		return null;

	}

	private static BigDecimal toDecimal (Object raw, int integerDigits, int fractionDigits) {

		if (!(raw instanceof Number) && !(raw instanceof CharSequence)) {
			return null;
		}

		String text = raw.toString();

		if (text.length() > 2 * MAX_DIGITS || !NUMBER.matcher(text).matches()) {
			return null;
		}

		BigDecimal value;
		try {
			value = raw instanceof BigDecimal decimal ? decimal : new BigDecimal(text);
		} catch (NumberFormatException ex) {
			// 指数が BigDecimal に収まらない
			return null;
		}

		// 終わりの 0 は桁に数えない（1.500 は小数部 1 桁）
		BigDecimal stripped = value.stripTrailingZeros();

		return stripped.scale() > fractionDigits
			|| value.signum() != 0 && (long) stripped.precision() - stripped.scale() > integerDigits
			|| Math.abs((long) value.scale()) > 2L * MAX_DIGITS
			? null : value;

	}

	private static Boolean toBool (Object raw) {

		if (raw instanceof Boolean bool) {
			return bool;
		}

		// Data.getBoolean と同じ4つの綴りだけ（増やすときは両方を見る）
		return switch (String.valueOf(raw).toLowerCase(Locale.ROOT)) {
			case "true", "1" -> true;
			case "false", "0" -> false;
			default -> null;
		};

	}

	private static String toText (Object raw) {

		if (raw instanceof CharSequence || raw instanceof Boolean) {
			return raw.toString();
		}

		if (raw instanceof BigDecimal decimal) {
			// 1e999999999 を 10 億文字に展開しない
			return Math.abs((long) decimal.scale()) > MAX_DIGITS ? null : decimal.toPlainString();
		}

		return raw instanceof Number ? raw.toString() : null;

	}

	// endregion

}
