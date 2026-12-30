package io.jimble.web.input;

import io.jimble.json.Json;
import io.jimble.json.JsonReadOptions;
import io.jimble.util.annotation.CheckReturnValue;
import io.jimble.util.data.Data;
import io.jimble.web.request.NestedParameterParser;
import io.jimble.web.request.Request;
import io.jimble.web.validation.ValidationException;

import java.util.Map;
import java.util.Objects;

/**
 * リクエストから、読む場所と型を決めて読む（要件 D-316）
 *
 * <pre>
 * InputValues in = Input.of(context.request())
 *     .path(ID)
 *     .json(TITLE, PRICE)
 *     .validate();              // 通らなければ 422（違反は全部まとめて）
 *
 * long id = in.get(ID);         // 本文に {"id": 9} があっても、パスの値
 * BigDecimal price = in.get(PRICE);
 * </pre>
 *
 * <p>
 * <b>口を混ぜない。</b>{@code bodyAll()} は path → query → form → json の順に重ねるので、
 * {@code /items/1} に {@code {"id": 9}} を送ると id は 9 になる。ここでは、書いた口からしか読まない。
 * </p>
 *
 * <p>
 * 違反は {@link ValidationException}（422）で、本文は {@code {"validation": {"items[2].count": ["..."]}}}。
 * 集めるのは 100 件まで。パスと本文の同じ名前の両方が違反なら、先に書いた口のものを返す。
 * 壊れた JSON は 400、本文が大きすぎれば 413（{@code bodyJson()} と同じ）。
 * </p>
 *
 * @since 3.6.0
 */
public final class Input {

	/*
	 * bodyJson() と同じ寛容さで読む（あちらが通した本文を、こちらだけ断らない）。
	 * 違うのは、小数を書かれた桁のまま、文字の "true" を文字のまま受けること
	 */
	private static final JsonReadOptions JSON = JsonReadOptions.builder()
		.mapFactory(Data::new)
		.stringBooleans(false)
		.exactDecimals(true)
		.build();

	private final Request request;

	private final InputValues values = new InputValues();

	private final Violations violations = new Violations();

	private Input (Request request) {

		this.request = request;

	}

	/**
	 * 読み始める
	 *
	 * @param request	リクエスト
	 * @return	読み手
	 */
	public static Input of (Request request) {

		return new Input(Objects.requireNonNull(request, "request"));

	}

	/**
	 * パスパラメータから読む（{@code /items/{id}}）
	 *
	 * @param fields	項目
	 * @return	自身
	 */
	public Input path (InputField<?>... fields) {

		return read(request.bodyPath(), fields);

	}

	/**
	 * クエリから読む
	 *
	 * @param fields	項目
	 * @return	自身
	 */
	public Input query (InputField<?>... fields) {

		return read(NestedParameterParser.nest(request.bodyQuery()), fields);

	}

	/**
	 * フォームから読む（{@code items[0][name]=...} の入れ子も組む）
	 *
	 * @param fields	項目
	 * @return	自身
	 */
	public Input form (InputField<?>... fields) {

		return read(NestedParameterParser.nest(request.bodyForm()), fields);

	}

	/**
	 * JSON の本文から読む（{@code Content-Type: application/json}。違えば、どの項目も送られていない扱い）
	 *
	 * @param fields	項目
	 * @return	自身
	 */
	public Input json (InputField<?>... fields) {

		// 壊れた JSON の 400 と、大きすぎる本文の 413 は、ここで出る
		if (request.bodyJson().isEmpty()) {
			return read(Map.of(), fields);
		}

		return read(Json.read(request.bodyText(), JSON) instanceof Map<?, ?> map ? map : Map.of(), fields);

	}

	/**
	 * 違反があれば 422 の例外で止め、無ければ値を返す
	 *
	 * @return	値
	 * @throws ValidationException	違反があったとき（422）
	 */
	public InputValues validate () {

		if (!violations.errors().isEmpty()) {
			throw new ValidationException(violations.errors());
		}

		return values;

	}

	/**
	 * 違反の一覧（止めない。{@code ValidationRules.errors(...)} と同じ形）
	 *
	 * @return	位置 → 違反。無ければ空
	 */
	@CheckReturnValue
	public Data errors () {

		return violations.errors();

	}

	private Input read (Map<?, ?> source, InputField<?>... fields) {

		for (InputField<?> field : fields) {
			values.put(field, field.read(source, field.name(), violations));
		}

		return this;

	}

}
