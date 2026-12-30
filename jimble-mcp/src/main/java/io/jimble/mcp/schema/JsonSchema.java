package io.jimble.mcp.schema;

import io.jimble.util.data.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ツールの入力の形（JSON Schema 2020-12 の必要なぶんだけ）
 *
 * <pre>
 * JsonSchema.object()
 *     .string("city", "都市名").required()
 *     .integer("days", "何日ぶん").min(1).max(7)
 *     .bool("detail", "詳しく返すか");
 * </pre>
 *
 * <p>
 * <b>外部の JSON Schema ライブラリを足さない。</b>
 * ここで要るのは「ツールの引数を宣言して JSON にする」ことと、
 * <b>宣言したものだけを確かめる</b>ことである。
 * </p>
 *
 * <p>
 * <b>ここで書ける条件は全部、ツールの前に確かめる</b>（{@link #validate}。D-319）——
 * {@code type} / {@code properties} / {@code required} / {@code additionalProperties} /
 * {@code items} / {@code enum} / {@code minimum} / {@code maximum}。
 * {@code pattern}・{@code format}・{@code maxLength}・{@code oneOf}・{@code $ref} などは<b>書けない</b>
 * （確かめないものを宣言させない）。要るならツールの中で見て {@code ToolResult.error} を返す。
 * </p>
 *
 * <p>
 * 引数の無いツールは {@link #empty()} を使う。
 * <b>{@code null} は仕様違反</b>である（{@code inputSchema} は必ず妥当な JSON Schema）。
 * </p>
 */
public final class JsonSchema {

	/* オブジェクトの型名 */
	static final String TYPE_OBJECT = "object";

	/* 型 */
	private final String type;

	/* 説明 */
	private String description;

	/* プロパティ（宣言した順を保つ） */
	private final Map<String, JsonSchema> properties = new LinkedHashMap<>();

	/* 必須のもの */
	private final List<String> requiredNames = new ArrayList<>();

	/* 直前に足したプロパティ（required() などが効く先） */
	private String last;

	/* 追加のプロパティを許すか */
	private Boolean additionalProperties;

	/* 数値の下限・上限 */
	private Number minimum;
	private Number maximum;

	/* 文字列の候補 */
	private List<String> enumValues;

	/* 配列の中身 */
	private JsonSchema items;

	/* null を許すか */
	private boolean nullable;

	/**
	 * コンストラクタ
	 *
	 * @param type	型
	 */
	private JsonSchema (String type) {

		this.type = type;

	}

	// region 作る

	/**
	 * オブジェクト
	 *
	 * @return	形
	 */
	public static JsonSchema object () {

		return new JsonSchema(TYPE_OBJECT);

	}

	/**
	 * 引数の無いツール向け
	 *
	 * <p>{@code {"type":"object","additionalProperties":false}}</p>
	 *
	 * @return	形
	 */
	public static JsonSchema empty () {

		JsonSchema schema = new JsonSchema(TYPE_OBJECT);
		schema.additionalProperties = false;

		return schema;

	}

	/**
	 * 文字列そのもの（配列の中身に使う）
	 *
	 * <pre>
	 * .array("tags", "タグ", JsonSchema.ofString())
	 * .array("sizes", "大きさ", JsonSchema.ofString().options("S", "M", "L"))
	 * </pre>
	 *
	 * @return	形
	 * @since 3.6.0
	 */
	public static JsonSchema ofString () {

		return new JsonSchema("string");

	}

	/**
	 * 整数そのもの（配列の中身に使う）
	 *
	 * @return	形
	 * @since 3.6.0
	 */
	public static JsonSchema ofInteger () {

		return new JsonSchema("integer");

	}

	/**
	 * 数値そのもの（配列の中身に使う）
	 *
	 * @return	形
	 * @since 3.6.0
	 */
	public static JsonSchema ofNumber () {

		return new JsonSchema("number");

	}

	/**
	 * 真偽そのもの（配列の中身に使う）
	 *
	 * @return	形
	 * @since 3.6.0
	 */
	public static JsonSchema ofBool () {

		return new JsonSchema("boolean");

	}

	// endregion

	// region プロパティを足す

	/**
	 * 文字列
	 *
	 * @param name			名前
	 * @param description	説明
	 * @return	自分
	 */
	public JsonSchema string (String name, String description) {

		return add(name, "string", description);

	}

	/**
	 * 整数
	 *
	 * @param name			名前
	 * @param description	説明
	 * @return	自分
	 */
	public JsonSchema integer (String name, String description) {

		return add(name, "integer", description);

	}

	/**
	 * 数値
	 *
	 * @param name			名前
	 * @param description	説明
	 * @return	自分
	 */
	public JsonSchema number (String name, String description) {

		return add(name, "number", description);

	}

	/**
	 * 真偽
	 *
	 * @param name			名前
	 * @param description	説明
	 * @return	自分
	 */
	public JsonSchema bool (String name, String description) {

		return add(name, "boolean", description);

	}

	/**
	 * 配列
	 *
	 * @param name			名前
	 * @param description	説明
	 * @param items			中身
	 * @return	自分
	 */
	public JsonSchema array (String name, String description, JsonSchema items) {

		add(name, "array", description);
		properties.get(name).items = items;

		return this;

	}

	/**
	 * 入れ子のオブジェクト
	 *
	 * @param name			名前
	 * @param description	説明
	 * @param nested		中身
	 * @return	自分
	 */
	public JsonSchema object (String name, String description, JsonSchema nested) {

		requireObject();

		nested.description = description;
		properties.put(name, nested);
		last = name;

		return this;

	}

	/**
	 * 足す
	 *
	 * @param name			名前
	 * @param type			型
	 * @param description	説明
	 * @return	自分
	 */
	private JsonSchema add (String name, String type, String description) {

		requireObject();

		JsonSchema property = new JsonSchema(type);
		property.description = description;

		properties.put(name, property);
		last = name;

		return this;

	}

	/* プロパティを足せるのはオブジェクトだけ（ofString() などには足せない） */
	private void requireObject () {

		if (!TYPE_OBJECT.equals(type)) {
			throw new IllegalStateException("%s にはプロパティを足せません。JsonSchema.object() に足してください".formatted(type));
		}

	}

	/**
	 * 宣言していないキーを許すか
	 *
	 * <p>
	 * 書かなければ許す（JSON Schema の既定）。{@code false} にすると、<b>綴り違いの引数が黙って捨てられず</b>、
	 * モデルに「その引数は無い」と返る。<b>このオブジェクトだけ</b>に効き、入れ子の中には効かない。
	 * </p>
	 *
	 * @param allowed	許す場合 = true
	 * @return	自分
	 * @since 3.6.0
	 */
	public JsonSchema additionalProperties (boolean allowed) {

		requireObject();
		additionalProperties = allowed;

		return this;

	}

	// endregion

	// region 直前のプロパティに付ける

	/**
	 * 直前のプロパティを必須にする
	 *
	 * @return	自分
	 */
	public JsonSchema required () {

		if (last != null && !requiredNames.contains(last)) {
			requiredNames.add(last);
		}

		return this;

	}

	/* 条件を付ける先。直前のプロパティか、ofString() などなら自分。無ければ null */
	private JsonSchema target () {

		if (last != null) {
			return properties.get(last);
		}

		return TYPE_OBJECT.equals(type) ? null : this;

	}

	/**
	 * 直前のプロパティに {@code null} を許す
	 *
	 * <p>
	 * <b>付けなければ、{@code null} は違反になる</b>（{@code null} は string でも integer でもない）。
	 * 「省いてよい」（{@link #required()} を付けない）とは別のことである。
	 * </p>
	 *
	 * @return	自分
	 * @since 3.6.0
	 */
	public JsonSchema nullable () {

		JsonSchema target = target();

		if (target != null) {
			target.nullable = true;
		}

		return this;

	}

	/**
	 * 直前のプロパティに下限を付ける（数値だけ。文字列の長さには効かない）
	 *
	 * @param value	下限
	 * @return	自分
	 */
	public JsonSchema min (Number value) {

		JsonSchema target = target();

		if (target != null) {
			target.minimum = value;
		}

		return this;

	}

	/**
	 * 直前のプロパティに上限を付ける（数値だけ。文字列の長さには効かない）
	 *
	 * @param value	上限
	 * @return	自分
	 */
	public JsonSchema max (Number value) {

		JsonSchema target = target();

		if (target != null) {
			target.maximum = value;
		}

		return this;

	}

	/**
	 * 直前のプロパティに候補を付ける（文字列だけ）
	 *
	 * @param values	候補
	 * @return	自分
	 */
	public JsonSchema options (String... values) {

		JsonSchema target = target();

		if (target != null) {
			target.enumValues = List.of(values);
		}

		return this;

	}

	// endregion

	/**
	 * 必須のもの
	 *
	 * @return	名前
	 */
	public List<String> requiredNames () {

		return List.copyOf(requiredNames);

	}

	// region 確かめる

	/**
	 * 値が宣言に合うか確かめる
	 *
	 * <p>JSON Schema 2020-12 に合わせてある。</p>
	 * <ul>
	 *     <li>{@code 1.0} は integer。{@code "1"} は integer でも number でもない（読み替えない）</li>
	 *     <li>{@code null} は {@link #nullable()} のときだけ通る</li>
	 *     <li>宣言に無いキーは、{@code additionalProperties: false} のときだけ違反</li>
	 *     <li>数は {@code BigDecimal} で比べる（{@code double} に丸めない）。ただし JSON の小数は、
	 *         {@code mcp.exact_decimals = true} でなければ読んだ時点で {@code double} になっている。
	 *         見るのは<b>ツールに渡るのと同じ値</b>である</li>
	 * </ul>
	 *
	 * <p><b>違反に値そのものは入れない</b>（型名と長さまで）。</p>
	 *
	 * @param value	値（JSON を読んだもの。{@code Map} / {@code List} / 文字列 / 数 / 真偽 / null）
	 * @param limit	集める違反の上限（1 以上。達したらそこで止める）
	 * @return	違反。無ければ空
	 * @since 3.6.0
	 */
	public List<SchemaViolation> validate (Object value, int limit) {

		if (limit < 1) {
			throw new IllegalArgumentException("limit は 1 以上にしてください: " + limit);
		}

		return new SchemaValidator(limit).validate(this, value);

	}

	/**
	 * 書いてあるのに効かない条件・どんな値も通らない条件
	 *
	 * <p>
	 * たとえば文字列に付けた {@link #max(Number)} は、JSON Schema では<b>何も確かめない</b>（長さの上限ではない）。
	 * 最初に一覧か呼び出しが来たときに WARN で出る（{@code mcp.strict_schema = true} なら登録で止まる）。
	 * </p>
	 *
	 * @return	位置と内容。無ければ空
	 * @since 3.6.0
	 */
	public List<String> problems () {

		List<String> problems = new ArrayList<>();
		collectProblems("", problems);

		return List.copyOf(problems);

	}

	private void collectProblems (String path, List<String> problems) {

		String at = path.isEmpty() ? "(全体)" : path;

		if (!isNumeric() && (minimum != null || maximum != null)) {
			problems.add("%s: min / max は数値にしか効きません（%s では何も確かめません。文字列の長さの上限でもありません）"
				.formatted(at, type));
		}

		if (enumValues != null && !"string".equals(type)) {
			problems.add("%s: options の候補は文字列なので、%s の値はどれも通りません".formatted(at, type));
		}

		BigDecimal min = minimum == null ? null : SchemaValidator.decimal(minimum);
		BigDecimal max = maximum == null ? null : SchemaValidator.decimal(maximum);

		if ((minimum != null && min == null) || (maximum != null && max == null)) {
			problems.add("%s: min / max に数でない値（NaN など）があります。確かめません".formatted(at));
		}

		if (min != null && max != null && min.compareTo(max) > 0) {
			problems.add("%s: min が max より大きいので、どの値も通りません".formatted(at));
		}

		if (items != null) {
			items.collectProblems(path + "[]", problems);
		}

		properties.forEach((name, property) ->
			property.collectProblems(SchemaValidator.child(path, name), problems));

	}

	boolean isNumeric () {

		return "integer".equals(type) || "number".equals(type);

	}

	String type () {

		return type;

	}

	boolean isNullable () {

		return nullable;

	}

	Map<String, JsonSchema> properties () {

		return properties;

	}

	JsonSchema items () {

		return items;

	}

	List<String> enumValues () {

		return enumValues;

	}

	Number minimum () {

		return minimum;

	}

	Number maximum () {

		return maximum;

	}

	boolean allowsAdditional () {

		return !Boolean.FALSE.equals(additionalProperties);

	}

	/**
	 * 宣言してあるプロパティの名前
	 *
	 * @return	名前（宣言した順）
	 * @since 3.6.0
	 */
	public List<String> propertyNames () {

		return List.copyOf(properties.keySet());

	}

	// endregion

	/**
	 * JSON にする
	 *
	 * @return	JSON
	 */
	public Data toData () {

		Data data = new Data();
		data.put("type", nullable ? List.of(type, "null") : type);

		if (description != null && !description.isEmpty()) {
			data.put("description", description);
		}

		if (enumValues != null) {

			List<Object> values = new ArrayList<>(enumValues);

			// enum は type と別に効くので、null を許すなら候補にも要る
			if (nullable) {
				values.add(null);
			}

			data.put("enum", values);

		}

		if (minimum != null) {
			data.put("minimum", minimum);
		}

		if (maximum != null) {
			data.put("maximum", maximum);
		}

		if (items != null) {
			data.put("items", items.toData());
		}

		if (!properties.isEmpty()) {

			Data props = new Data();
			for (Map.Entry<String, JsonSchema> entry : properties.entrySet()) {
				props.put(entry.getKey(), entry.getValue().toData());
			}

			data.put("properties", props);

		}

		if (!requiredNames.isEmpty()) {
			data.put("required", List.copyOf(requiredNames));
		}

		if (additionalProperties != null) {
			data.put("additionalProperties", additionalProperties);
		}

		return data;

	}

}
