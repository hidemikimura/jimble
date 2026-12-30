package io.jimble.db.internal.sql.query.parameter;

import io.jimble.db.internal.sql.template.TemplateScope;
import io.jimble.db.sql.SqlBuildException;
import io.jimble.db.sql.TemplateParam;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.internal.Docs;
import io.jimble.util.internal.array.ArrayUtil;
import io.jimble.util.log.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalAmount;
import java.util.Collection;
import java.util.Date;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 比べる値を列の型と照らす（D-308）
 *
 * <p>
 * MySQL / MariaDB は数の列と文字を比べるとき、{@code 'abc'} を 0、{@code '12abc'} を 12 として読む。
 * 例外にならないので、誤った値が<b>黙って違う行に当たる</b>
 * （MariaDB では {@code DELETE ... WHERE id = '12abc'} が 12 の行を消す）。
 * </p>
 *
 * <p>
 * <b>断るのは、違う行に当たると分かっている値だけ。</b>ここに書いていない型はそのまま通し、ドライバと DB に任せる。
 * 値は変えない（通したものは、検査の無いときと同じにバインドされる）。
 * </p>
 */
public final class ColumnValueCheck {

	/** 設定のキー（{@code error}（既定）か {@code warn}。4.0 で消す） */
	public static final String KEY = "sql.value_check";

	/* 設定の値 */
	private static final String MODE_ERROR = "error";
	private static final String MODE_WARN = "warn";

	/* 日付だけ・日時を続けて書いた形の桁数（YYMMDD / YYYYMMDD / YYMMDDhhmmss / YYYYMMDDhhmmss） */
	private static final int SHORT_DATE_DIGITS = 6;
	private static final int DATE_DIGITS = 8;
	private static final int SHORT_DATETIME_DIGITS = 12;
	private static final int DATETIME_DIGITS = 14;

	private static final int MAX_YEAR_DIGITS = 6;
	private static final int MAX_MONTH = 12;
	private static final int MAX_DAY = 31;

	/* WARN を出した組（列と型だけなので、数は限られる。同じ誤りを要求のたびに書かない） */
	private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

	/**
	 * 照らし方
	 */
	private enum Kind { NUMBER, BOOLEAN, DATE, ANY }

	private ColumnValueCheck () {}

	/**
	 * 1 つの値を照らす
	 *
	 * @param left	左辺（列でなければ見ない）
	 * @param value	値
	 * @return	条件に置く値（値の印なら、どの列と比べるかを覚えた印。ほかはそのまま）
	 * @throws SqlBuildException	列の型と比べられない値のとき
	 */
	public static Object single (Object left, Object value) {

		if (value == null || !(left instanceof Column column)) {
			return value;
		}

		Kind kind = kindOf(column);
		if (kind == Kind.ANY) {
			return value;
		}

		if (value instanceof TemplateParam param) {
			return TemplateScope.onColumn(param, column);
		}

		check(column, kind, value);

		return value;

	}

	/**
	 * IN / NOT IN の値を、要素ごとに照らす
	 *
	 * @param left	左辺（列でなければ見ない）
	 * @param value	値の並び（副問い合わせ・印・1 つの値も来る）
	 * @return	条件に置く値
	 * @throws SqlBuildException	列の型と比べられない値があるとき
	 */
	public static Object list (Object left, Object value) {

		boolean isArray = value != null && value.getClass().isArray() && !(value instanceof byte[]);

		if (!isArray && !(value instanceof Collection<?>)) {
			return single(left, value);
		}

		if (!(left instanceof Column column) || kindOf(column) == Kind.ANY) {
			return value;
		}

		Collection<?> values = isArray ? ArrayUtil.toList(value) : (Collection<?>) value;
		Kind kind = kindOf(column);
		boolean hasParam = false;

		for (Object element : values) {
			if (element instanceof TemplateParam) {
				hasParam = true;
			} else if (element != null) {
				check(column, kind, element);
			}
		}

		// 並びの中に 1 つの値の印（Dsl.param）があれば、列を覚えた印に入れ替えた写しにする
		return hasParam ? values.stream().map(element -> single(column, element)).toList() : value;

	}

	/**
	 * 列の照らし方
	 *
	 * <p>
	 * 継承した列（復号する列など）は、比べる値の形を自分で決めているかもしれないので見ない。
	 * 仮の列（{@code TemporaryColumn}）は型を知らない。
	 * </p>
	 */
	private static Kind kindOf (Column column) {

		if (column.getClass() != Column.class) {
			return Kind.ANY;
		}

		Class<?> type = column.clazz();

		if (type == long.class || type == int.class || type == double.class) {
			return Kind.NUMBER;
		}
		if (type == String.class || type == null) {
			return Kind.ANY;
		}
		if (type == Date.class) {
			return Kind.DATE;
		}
		if (type == boolean.class || type == Boolean.class) {
			return Kind.BOOLEAN;
		}
		if (type == short.class || type == byte.class || type == float.class || Number.class.isAssignableFrom(type)) {
			return Kind.NUMBER;
		}
		if (type == java.sql.Timestamp.class || type == java.sql.Date.class || type == LocalDate.class || type == LocalDateTime.class
			|| type == Instant.class || type == OffsetDateTime.class || type == ZonedDateTime.class) {
			return Kind.DATE;
		}

		return Kind.ANY;

	}

	private static void check (Column column, Kind kind, Object value) {

		if (!(kind == Kind.DATE ? fitsDate(value) : fitsNumber(value))) {
			reject(column, kind, value);
		}

	}

	/**
	 * 数（と boolean）の列と比べてよいか
	 */
	private static boolean fitsNumber (Object value) {

		if (value instanceof Number || value instanceof Boolean) {
			return true;
		}
		if (value instanceof String text) {
			return isNumber(text);
		}

		return !(isNeverComparable(value) || value instanceof Date || value instanceof TemporalAccessor);

	}

	/**
	 * 日時の列と比べてよいか
	 */
	private static boolean fitsDate (Object value) {

		if (value instanceof Date) {
			return !(value instanceof java.sql.Time);
		}
		if (value instanceof String text) {
			return isDate(text);
		}
		if (value instanceof Number number) {
			return isDate(number);
		}

		return !(isNeverComparable(value) || value instanceof Boolean || value instanceof LocalTime || value instanceof OffsetTime);

	}

	/**
	 * 数にも日時にもならない型か（文字やバイト列として送られ、MySQL が 0 と読む）
	 */
	private static boolean isNeverComparable (Object value) {

		return value instanceof Enum<?> || value instanceof UUID || value instanceof Data || value instanceof byte[]
			|| value instanceof InputStream || value instanceof ByteArrayOutputStream || value instanceof File
			|| value instanceof Reader || value instanceof TemporalAmount;

	}

	/**
	 * 全体が数として読める文字か（{@code 12} / {@code +1.5} / {@code .5} / {@code 1e3}。前後の空白は許す）
	 *
	 * <p>
	 * {@code Double.parseDouble} は使わない。{@code NaN}・{@code 12d}・{@code 0x1p3} を数と読み、読めなければ例外を作る。
	 * 全角の数字は MySQL が 0 と読むので、ASCII だけを数字とする。
	 * </p>
	 */
	private static boolean isNumber (String text) {

		int end = trimmedEnd(text);
		int i = trimmedStart(text, end);

		if (i < end && isSign(text.charAt(i))) {
			i++;
		}

		int integer = digitsEnd(text, i, end);
		int digits = integer - i;
		i = integer;

		if (i < end && text.charAt(i) == '.') {
			int fraction = digitsEnd(text, i + 1, end);
			digits += fraction - i - 1;
			i = fraction;
		}

		if (digits == 0) {
			return false;
		}

		if (i < end && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
			i++;
			if (i < end && isSign(text.charAt(i))) {
				i++;
			}
			int exponent = digitsEnd(text, i, end);
			if (exponent == i) {
				return false;
			}
			i = exponent;
		}

		return i == end;

	}

	/**
	 * 日時の形の文字か
	 *
	 * <p>
	 * 日付のところだけを読む（{@code 2026-12-01} / {@code 2026/12/1} / {@code 20261201} / {@code 20261201100000}）。
	 * 時刻と時差の書き方は製品ごとに違うので、数字で始まることだけを見て DB に任せる。2 月 30 日のような日も DB に任せる。
	 * </p>
	 */
	private static boolean isDate (String text) {

		int end = trimmedEnd(text);
		int start = trimmedStart(text, end);
		int yearEnd = digitsEnd(text, start, end);
		int yearDigits = yearEnd - start;

		if (yearEnd == end || isTimeSeparator(text.charAt(yearEnd))) {
			return isPackedDate(text, start, yearDigits) && isTime(text, yearEnd, end);
		}

		// 秒まで続けて書いた形の小数（20261201100000.123）
		if (yearDigits == DATETIME_DIGITS && text.charAt(yearEnd) == '.') {
			return isPackedDate(text, start, yearDigits) && digitsEnd(text, yearEnd + 1, end) == end;
		}

		char separator = text.charAt(yearEnd);
		if (yearDigits < 2 || yearDigits > MAX_YEAR_DIGITS || !isDateSeparator(separator)) {
			return false;
		}

		int monthEnd = digitsEnd(text, yearEnd + 1, end);
		if (!isInRange(text, yearEnd + 1, monthEnd, MAX_MONTH) || monthEnd == end || text.charAt(monthEnd) != separator) {
			return false;
		}

		int dayEnd = digitsEnd(text, monthEnd + 1, end);

		return isInRange(text, monthEnd + 1, dayEnd, MAX_DAY) && isTime(text, dayEnd, end);

	}

	/**
	 * 日時の形の数か（{@code 20261201} など。0 は「0000-00-00」）
	 *
	 * <p>今のエポックの秒（10 桁）とミリ秒（13 桁）は、どの桁数にも当たらないので断る。</p>
	 */
	private static boolean isDate (Number number) {

		long value = number instanceof BigDecimal decimal ? decimal.longValue() : number.longValue();

		if (value == 0) {
			return number.doubleValue() == 0;
		}

		String text = Long.toString(value);
		// 数にすると先頭の 0 が消える（091201 → 91201）
		if (text.length() == SHORT_DATE_DIGITS - 1 || text.length() == SHORT_DATETIME_DIGITS - 1) {
			text = "0" + text;
		}

		return value > 0 && isPackedDate(text, 0, text.length());

	}

	/**
	 * 区切りなしで続けた日付か
	 */
	private static boolean isPackedDate (String text, int start, int digits) {

		int yearDigits = switch (digits) {
			case SHORT_DATE_DIGITS, SHORT_DATETIME_DIGITS -> 2;
			case DATE_DIGITS, DATETIME_DIGITS -> 4;
			default -> -1;
		};

		int month = start + yearDigits;

		return yearDigits > 0 && isInRange(text, month, month + 2, MAX_MONTH) && isInRange(text, month + 2, month + 4, MAX_DAY);

	}

	/**
	 * 日付のあとが、無いか、時刻か時差の始まりか
	 */
	private static boolean isTime (String text, int start, int end) {

		if (start == end) {
			return true;
		}

		char c = text.charAt(start);
		if (start + 1 == end) {
			return c == 'Z' || c == 'z';
		}

		return isTimeSeparator(c) ? isDigit(text.charAt(trimmedStart(text, start + 1, end)))
			: isSign(c) && isDigit(text.charAt(start + 1));

	}

	private static boolean isInRange (String text, int start, int end, int max) {

		int length = end - start;
		if (length < 1 || length > 2) {
			return false;
		}

		int value = text.charAt(start) - '0';
		if (length == 2) {
			value = value * 10 + text.charAt(start + 1) - '0';
		}

		return value <= max;

	}

	private static int trimmedEnd (String text) {

		int end = text.length();
		while (end > 0 && isSpace(text.charAt(end - 1))) {
			end--;
		}
		return end;

	}

	private static int trimmedStart (String text, int end) {

		return trimmedStart(text, 0, end);

	}

	private static int trimmedStart (String text, int from, int end) {

		int start = from;
		while (start < end && isSpace(text.charAt(start))) {
			start++;
		}
		return start;

	}

	private static int digitsEnd (String text, int start, int end) {

		int i = start;
		while (i < end && isDigit(text.charAt(i))) {
			i++;
		}
		return i;

	}

	/**
	 * DB が読み飛ばす空白か（ほかの制御文字は MySQL が数の終わりと見て 0 と読む）
	 */
	private static boolean isSpace (char c) {

		return c == ' ' || (c >= '\t' && c <= '\r');

	}

	private static boolean isDigit (char c) {

		return c >= '0' && c <= '9';

	}

	private static boolean isSign (char c) {

		return c == '+' || c == '-';

	}

	private static boolean isDateSeparator (char c) {

		return c == '-' || c == '/' || c == '.';

	}

	private static boolean isTimeSeparator (char c) {

		return c == ' ' || c == 'T' || c == 't';

	}

	/**
	 * 断る（設定が warn ならログに出して通す）
	 *
	 * <p><b>値は出さない。</b>利用者の入力や秘密かもしれない。設定は断るときにだけ読む（通る値の手間を増やさない）。</p>
	 */
	private static void reject (Column column, Kind kind, Object value) {

		String type = value.getClass().getSimpleName();
		String message = "%s の列 %s と比べられない値が渡されました（渡した型: %s）。%s%s".formatted(
			column.clazz().getSimpleName(), column, type, advice(kind), Docs.see("sql"));

		if (!isWarn()) {
			throw new SqlBuildException(message);
		}

		if (WARNED.add(column + " " + value.getClass().getName())) {
			Log.warn(message + "（" + KEY + " = " + MODE_WARN + " なので続けます。同じ列と型の組は 1 度だけ出します）");
		}

	}

	private static boolean isWarn () {

		String mode = Conf.conf().getString(KEY, MODE_ERROR);

		return switch (mode) {
			case MODE_ERROR -> false;
			case MODE_WARN -> true;
			default -> throw new IllegalStateException(
				"設定 %s は %s か %s です".formatted(KEY, MODE_ERROR, MODE_WARN));
		};

	}

	/**
	 * 直し方
	 */
	private static String advice (Kind kind) {

		return switch (kind) {
			case BOOLEAN -> "MySQL は \"true\" も \"false\" も 0 と読み、違う行に当たります。"
				+ "getBoolean などで boolean にしてから渡してください";
			case DATE -> "Date・LocalDateTime か、\"2026-12-01 10:00:00\" の形の文字を渡してください（エポックの秒・ミリ秒は new Date(ミリ秒) に）";
			default -> "MySQL は数として読めない値を 0 や先頭の数字と読み、違う行に当たります。"
				+ "入力を検査し、getLong などで数にしてから渡してください（空なら条件ごと外す）";
		};

	}

}
