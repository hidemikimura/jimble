package io.jimble.mcp.schema;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@link JsonSchema} で宣言したものを確かめる（D-319）
 *
 * <p>
 * <b>{@link JsonSchema} で書けるものだけ</b>を見る。書けるものを増やしたら、ここも増やす。
 * 使い捨て（1回の検査に1つ作る）。
 * </p>
 */
final class SchemaValidator {

	/* 相手が付けたキーを文に入れるときの長さの上限 */
	private static final int MAX_NAME = 64;

	/* 文に並べる候補の数の上限 */
	private static final int MAX_CHOICES = 20;

	private final int limit;

	private final List<SchemaViolation> violations = new ArrayList<>();

	SchemaValidator (int limit) {

		this.limit = limit;

	}

	List<SchemaViolation> validate (JsonSchema schema, Object value) {

		check(schema, value, "");

		return List.copyOf(violations);

	}

	private void check (JsonSchema schema, Object value, String path) {

		if (value == null) {
			if (!schema.isNullable()) {
				add(path, "%s が要りますが null です。値を入れるか、任意の項目ならキーごと省いてください".formatted(schema.type()));
			}
			return;
		}

		if (!matchesType(schema.type(), value)) {
			add(path, "%s が要りますが %s です%s".formatted(schema.type(), describe(value), hint(schema, value)));
			// 型が違えば、ほかの条件を並べても直す役に立たない
			return;
		}

		if (schema.enumValues() != null && !(value instanceof String text && schema.enumValues().contains(text))) {
			add(path, "決まった値のどれかにしてください: " + join(schema.enumValues()));
		}

		if (schema.isNumeric()) {
			checkRange(schema, decimal((Number) value), path);
		}

		if (value instanceof Map<?, ?> map) {
			checkObject(schema, map, path);
		}

		if (value instanceof List<?> list && schema.items() != null) {
			for (int i = 0; i < list.size() && !isFull(); i++) {
				check(schema.items(), list.get(i), "%s[%d]".formatted(path, i));
			}
		}

	}

	private void checkRange (JsonSchema schema, BigDecimal value, String path) {

		BigDecimal min = schema.minimum() == null ? null : decimal(schema.minimum());
		BigDecimal max = schema.maximum() == null ? null : decimal(schema.maximum());

		if (min != null && value.compareTo(min) < 0) {
			add(path, "%s 以上にしてください".formatted(schema.minimum()));
		}

		if (max != null && value.compareTo(max) > 0) {
			add(path, "%s 以下にしてください".formatted(schema.maximum()));
		}

	}

	private void checkObject (JsonSchema schema, Map<?, ?> map, String path) {

		for (String name : schema.requiredNames()) {
			if (!map.containsKey(name)) {
				add(child(path, name), "必須です。%s を入れてください".formatted(schema.properties().get(name).type()));
			}
		}

		for (Map.Entry<String, JsonSchema> entry : schema.properties().entrySet()) {
			if (map.containsKey(entry.getKey())) {
				check(entry.getValue(), map.get(entry.getKey()), child(path, entry.getKey()));
			}
		}

		if (schema.allowsAdditional()) {
			return;
		}

		for (Object key : map.keySet()) {

			if (isFull()) {
				return;
			}

			String name = String.valueOf(key);

			if (!schema.properties().containsKey(name)) {
				add(child(path, printable(name)), schema.properties().isEmpty()
					? "宣言に無い項目です（ここには何も渡せません）。外してください"
					: "宣言に無い項目です。外してください。使えるのは: " + join(schema.propertyNames()));
			}

		}

	}

	private static boolean matchesType (String type, Object value) {

		return switch (type) {
			case "string" -> value instanceof String;
			case "boolean" -> value instanceof Boolean;
			case "number" -> value instanceof Number number && decimal(number) != null;
			case "integer" -> value instanceof Number number && isInteger(decimal(number));
			case "array" -> value instanceof List<?>;
			case JsonSchema.TYPE_OBJECT -> value instanceof Map<?, ?>;
			default -> throw new IllegalStateException("確かめ方を知らない型です: " + type);
		};

	}

	/* 1.0 も 1E+3 も整数（仕様：小数部が 0 の数）。桁を展開しないので、指数が大きくても重くならない */
	private static boolean isInteger (BigDecimal value) {

		return value != null && (value.signum() == 0 || value.stripTrailingZeros().scale() <= 0);

	}

	/**
	 * 丸めずに比べられる形にする
	 *
	 * @param number	数
	 * @return	NaN と無限大は null（JSON の数ではない）
	 */
	static BigDecimal decimal (Number number) {

		return switch (number) {
			case BigDecimal value -> value;
			case BigInteger value -> new BigDecimal(value);
			case Double value -> Double.isFinite(value) ? BigDecimal.valueOf(value) : null;
			case Float value -> Float.isFinite(value) ? new BigDecimal(value.toString()) : null;
			default -> BigDecimal.valueOf(number.longValue());
		};

	}

	/* 受け取ったものの型と長さ（値は出さない） */
	private static String describe (Object value) {

		return switch (value) {
			case String text -> "string（%d 文字）".formatted(text.length());
			case Boolean _ -> "boolean";
			case Number number -> {
				BigDecimal decimal = decimal(number);
				yield decimal == null ? "NaN か無限大" : isInteger(decimal) ? "integer" : "小数のある number";
			}
			case List<?> list -> "array（%d 件）".formatted(list.size());
			case Map<?, ?> _ -> "object";
			default -> "JSON の型でないもの";
		};

	}

	private static String hint (JsonSchema schema, Object value) {

		if (!(value instanceof String)) {
			return "";
		}

		return switch (schema.type()) {
			case "integer", "number" -> "。引用符を付けずに数で渡してください";
			case "boolean" -> "。引用符を付けずに true か false で渡してください";
			case "array", JsonSchema.TYPE_OBJECT -> "。文字列にせず、JSON の %s のまま渡してください".formatted(schema.type());
			default -> "";
		};

	}

	static String child (String path, String name) {

		return path.isEmpty() ? name : path + "." + name;

	}

	/* 相手が付けたキー。長いものと制御文字は、そのまま返さない */
	private static String printable (String name) {

		String cut = name.length() <= MAX_NAME ? name : name.substring(0, MAX_NAME) + "…";

		return cut.replaceAll("\\p{Cntrl}", "?");

	}

	private static String join (List<String> names) {

		if (names.size() <= MAX_CHOICES) {
			return String.join(", ", names);
		}

		return "%s（ほか %d 個）".formatted(String.join(", ", names.subList(0, MAX_CHOICES)), names.size() - MAX_CHOICES);

	}

	private boolean isFull () {

		return violations.size() >= limit;

	}

	private void add (String path, String message) {

		if (!isFull()) {
			violations.add(new SchemaViolation(path, message));
		}

	}

}
