package io.jimble.web.input;

import io.jimble.util.data.Data;
import io.jimble.web.context.WebContext;
import io.jimble.web.http.HttpException;
import io.jimble.web.server.Dispatcher;
import io.jimble.web.server.JimbleApp;
import io.jimble.web.support.Fakes.FakeRequestSource;
import io.jimble.web.support.Fakes.FakeResponseSink;
import io.jimble.web.validation.ValidationException;
import io.jimble.web.validation.ValidationMessages;
import io.jimble.web.validation.ValidationRule;
import io.jimble.web.validation.ValidationRules;
import io.jimble.web.validation.ValidationTest.Item;
import io.jimble.web.validation.ValidatorFailedException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 型付きの入力：検査と取り出しが同じ契約（要件 D-316）
 */
class InputTest {

	private static final InputField<Integer> COUNT = InputField.int32("count");

	private static Input json (String body) {

		return Input.of(context(new FakeRequestSource("POST", "/").body("application/json", body)).request());

	}

	private static Input query (String name, String... values) {

		return Input.of(context(new FakeRequestSource("GET", "/").query(name, values)).request());

	}

	private static WebContext context (FakeRequestSource source) {

		return new WebContext(source, new FakeResponseSink());

	}

	private static Data messages (Input input) {

		return ValidationMessages.toMessages(assertThrows(ValidationException.class, input::validate).errors());

	}

	// region 検査と取り出しの一致

	@Test
	@DisplayName("int32：検査を通った値は getInt でも InputField でも同じ値。通らない値は両方で落ちる")
	void int32Contract () {

		List<Object> samples = Arrays.asList("0", "-0", "+5", "007", "2147483647", "-2147483648", 0, 5L, 5.0d
			, new BigDecimal("7.00"), new BigDecimal("1E+3")
			, "2147483648", "-2147483649", "1.5", 1.5d, "abc", " 1", "１", "1e3", "NaN", Double.NaN, 1e300d, true
			, 2147483648L, new BigDecimal("1E+999999999"), "99999999999999999999999"
			, List.of(), Arrays.asList((Object) null), List.of("5"), List.of("5", "6"), List.of(List.of()));

		int accepted = 0;
		for (Object raw : samples) {

			Data req = new Data().putData(Item.age, raw);
			boolean ruleOk = new ValidationRules().put(Item.age, new ValidationRule().int32()).errors(null, req).isEmpty();

			Violations violations = new Violations();
			Object read = COUNT.read(new Data().putData("count", raw), "count", violations).value();

			assertEquals(ruleOk, violations.errors().isEmpty(), "規則と取り出しで食い違う: " + raw);
			if (ruleOk) {
				accepted++;
				assertEquals(req.getInt(Item.age), read, "読んだ値が違う: " + raw);
			}

		}
		assertEquals(12, accepted);

	}

	@Test
	@DisplayName("int64・decimal も同じ")
	void int64AndDecimalContract () {

		InputField<Long> id = InputField.int64("v");
		InputField<BigDecimal> price = InputField.decimal("v", 5, 2);

		for (Object raw : Arrays.asList("0", "9223372036854775807", "-9223372036854775808", 2147483648L
			, "9223372036854775808", 9007199254740993.0d, "1.0", "x")) {
			Data req = new Data().putData(Item.age, raw);
			boolean ok = new ValidationRules().put(Item.age, new ValidationRule().int64()).errors(null, req).isEmpty();
			Violations violations = new Violations();
			Object read = id.read(new Data().putData("v", raw), "v", violations).value();
			assertEquals(ok, violations.errors().isEmpty(), String.valueOf(raw));
			if (ok) {
				assertEquals(req.getLong(Item.age), read);
			}
		}

		for (Object raw : Arrays.asList("0", "0.10", "999.99", "-999.99", "1.500", 1, 1.25d, ".5", "1e2"
			, "1000", "0.001", "1e999999999", "1e-999999999", "1e99999999999", "NaN", "1d", true)) {
			Data req = new Data().putData(Item.age, raw);
			boolean ok = new ValidationRules().put(Item.age, new ValidationRule().decimal(5, 2)).errors(null, req).isEmpty();
			Violations violations = new Violations();
			Object read = price.read(new Data().putData("v", raw), "v", violations).value();
			assertEquals(ok, violations.errors().isEmpty(), String.valueOf(raw));
			assertEquals(ok, read != null, String.valueOf(raw));
			if (ok) {
				assertEquals(req.getBigDecimal(Item.age), read);
			}
		}

	}

	@Test
	@DisplayName("既存の integer() は long の範囲のまま（互換）。int32() は2つの値も断る")
	void integerIsUnchanged () {

		Data big = new Data().putData(Item.age, "2147483648");
		assertTrue(new ValidationRules().put(Item.age, new ValidationRule().integer()).errors(null, big).isEmpty());
		assertFalse(new ValidationRules().put(Item.age, new ValidationRule().int32()).errors(null, big).isEmpty());

		Data two = new Data().putData(Item.age, new ArrayList<>(List.of("5", "6")));
		assertFalse(new ValidationRules().put(Item.age, new ValidationRule().int32()).errors(null, two).isEmpty());
		assertTrue(new ValidationRules().put(Item.age, new ValidationRule().int32().multiple()).errors(null, two).isEmpty());

	}

	// endregion

	// region 無い・null・空欄・0

	@Test
	@DisplayName("欠落・null・空欄・0 が区別できる")
	void states () {

		assertEquals(InputState.MISSING, json("{}").json(COUNT).validate().state(COUNT));
		assertEquals(InputState.NULL, json("{\"count\":null}").json(COUNT).validate().state(COUNT));
		assertEquals(InputState.BLANK, json("{\"count\":\"\"}").json(COUNT).validate().state(COUNT));

		InputValues missing = json("{}").json(COUNT).validate();
		assertNull(missing.get(COUNT));
		assertEquals(20, missing.get(COUNT, 20));
		assertFalse(missing.isSent(COUNT));

		InputValues zero = json("{\"count\":0}").json(COUNT).validate();
		assertEquals(InputState.VALUE, zero.state(COUNT));
		assertEquals(0, zero.get(COUNT, 20));

	}

	@Test
	@DisplayName("必須は、欠落・null・空欄・空の一覧を断り、0 と false は通す")
	void required () {

		InputField<Integer> count = COUNT.required();
		for (String body : List.of("{}", "{\"count\":null}", "{\"count\":\"\"}")) {
			assertEquals(List.of("入力してください"), messages(json(body).json(count)).getStringList("count"), body);
		}
		assertEquals(0, json("{\"count\":0}").json(count).validate().get(count));

		InputField<Boolean> done = InputField.bool("done").required();
		assertEquals(false, json("{\"done\":false}").json(done).validate().get(done));

		InputField<List<Integer>> list = count.multiple();
		assertTrue(messages(json("{\"count\":[]}").json(list)).containsKey("count"));
		InputField<List<Integer>> optional = COUNT.multiple();
		assertEquals(List.of(), json("{\"count\":[]}").json(optional).validate().get(optional));

	}

	// endregion

	// region 直せる理由

	@Test
	@DisplayName("範囲：境界は通り、外は範囲を言う")
	void range () {

		InputField<Integer> field = COUNT.range(1, 100);
		assertEquals(1, query("count", "1").query(field).validate().get(field));
		assertEquals(100, query("count", "100").query(field).validate().get(field));
		for (String value : List.of("0", "101", "abc", "1.5")) {
			assertEquals(List.of("1 以上 100 以下の整数で入力してください")
				, messages(query("count", value).query(field)).getStringList("count"), value);
		}

		// 範囲を書かなくても、入る範囲を言う
		assertEquals(List.of("-2147483648 以上 2147483647 以下の整数で入力してください")
			, messages(query("count", "2147483648").query(COUNT)).getStringList("count"));

		InputField<BigDecimal> price = InputField.decimal("count", 5, 2).min(BigDecimal.ZERO);
		assertEquals(List.of("0 以上の数値で入力してください（整数部 3 桁、小数部 2 桁まで）")
			, messages(query("count", "0.001").query(price)).getStringList("count"));

	}

	@Test
	@DisplayName("同じ名前が2つなら、1つの項目は断り、一覧は順に読む")
	void repeated () {

		assertEquals(List.of("値は1つだけ指定してください")
			, messages(query("count", "1", "2").query(COUNT)).getStringList("count"));

		InputField<List<Integer>> list = COUNT.range(1, 9).multiple();
		assertEquals(List.of(1, 2), query("count", "1", "2").query(list).validate().get(list));
		assertEquals(List.of(1), query("count", "1").query(list).validate().get(list));
		assertEquals(List.of(1), query("count[]", "1").query(list).validate().get(list));
		assertEquals(java.util.Set.of("count[1]", "count[2]")
			, messages(query("count", "1", "", "10").query(list)).keySet());

	}

	@Test
	@DisplayName("入れ子の位置は items[1].count。違反は全部まとめて返る")
	void nested () {

		InputField<String> name = InputField.string("name").required().rule(new ValidationRule().textLengthMax(3));
		InputField<Integer> count = COUNT.required().min(1);
		InputField<List<InputValues>> items = InputField.object("items", name, count).multiple().required().count(1, 3);

		InputValues ok = json("{\"items\":[{\"name\":\"a\",\"count\":1},{\"name\":\"b\",\"count\":\"2\"}]}").json(items).validate();
		assertEquals(2, ok.get(items).get(1).get(count));

		Data errors = messages(json("{\"items\":[{\"name\":\"a\",\"count\":1},{\"name\":\"long\",\"count\":0},5]}").json(items));
		assertEquals(java.util.Set.of("items[1].name", "items[1].count", "items[2]"), errors.keySet());

		assertEquals(List.of("1 件以上 3 件以下で指定してください")
			, messages(json("{\"items\":[1,2,3,4]}").json(items)).getStringList("items"));

		// フォームの入れ子も同じ
		WebContext form = context(new FakeRequestSource("POST", "/")
			.form("items[0][name]", "a").form("items[0][count]", "x"));
		assertEquals(java.util.Set.of("items[0].count"), messages(Input.of(form.request()).form(items)).keySet());

	}

	@Test
	@DisplayName("違反は 100 件まで（大きな一覧で応答を膨らませない）")
	void violationsAreCapped () {

		InputField<List<Integer>> list = COUNT.multiple();
		assertEquals(Violations.MAX, messages(query("count[9999]", "1").query(list)).size());

	}

	// endregion

	// region 小数

	@Test
	@DisplayName("JSON の小数は、double を通さず書かれた桁のまま")
	void exactDecimal () {

		InputField<BigDecimal> price = InputField.decimal("price");
		for (String literal : List.of("12345678901234567.89", "0.1234567890123456789", "1.50", "1e-3", "-0.10")) {
			assertEquals(new BigDecimal(literal)
				, json("{\"price\":" + literal + "}").json(price).validate().get(price), literal);
		}

		InputField<Long> id = InputField.int64("id");
		assertEquals(9007199254740993L, json("{\"id\":9007199254740993}").json(id).validate().get(id));
		assertEquals(9007199254740993L, json("{\"id\":9007199254740993.0}").json(id).validate().get(id));

		// 展開すると 10 億文字になる数を、文字として受けない
		InputField<String> text = InputField.string("t");
		assertTrue(messages(json("{\"t\":1e999999999}").json(text)).containsKey("t"));
		assertEquals("true", json("{\"t\":\"true\"}").json(text).validate().get(text));

	}

	// endregion

	// region 読む口

	/** 口の衝突を確かめるアプリ */
	static final class App extends JimbleApp {

		static final InputField<Long> ID = InputField.int64("id").required().min(1L);
		static final InputField<Integer> QTY = InputField.int32("qty").required().range(1, 9);

		{
			// docs:begin typed-input
			post("/items/{id}", context -> {

				InputValues in = Input.of(context.request())
					.path(ID)       // InputField.int64("id").required().min(1L)
					.json(QTY)      // InputField.int32("qty").required().range(1, 9)
					.validate();    // 違反があれば、まとめて 422

				context.response().json("id", in.get(ID)).json("qty", in.get(QTY));

			});
			// docs:end
			post("/all/{id}", context -> context.response().json("id", context.request().bodyAll().getLong("id")));
		}

	}

	private static FakeResponseSink send (String path, String body, String... query) {

		FakeRequestSource source = new FakeRequestSource("POST", path).body("application/json", body)
			.header("Accept", "application/json");
		if (query.length > 0) {
			source.query(query[0], query[1]);
		}
		FakeResponseSink sink = new FakeResponseSink();
		new Dispatcher(new App()).dispatch(new WebContext(source, sink));
		return sink;

	}

	@Test
	@DisplayName("本文の id はパスの id を上書きしない（bodyAll の優先順位は従来のまま）")
	void sourcesDoNotMix () {

		assertEquals("{\"id\":1,\"qty\":2}", send("/items/1", "{\"id\":9,\"qty\":2}").body());
		assertEquals("{\"id\":9}", send("/all/1", "{\"id\":9}").body());

	}

	@Test
	@DisplayName("422 の本文は既存と同じ形。パスと本文の違反が一緒に出る")
	void responseShape () {

		FakeResponseSink sink = send("/items/abc", "{\"qty\":\"0\"}");

		assertEquals(422, sink.status());
		Data body = Data.fromJsonString(sink.body());
		assertEquals(java.util.Set.of("id", "qty"), body.getData("validation").keySet());
		assertEquals(List.of("1 以上 9 以下の整数で入力してください"), body.getData("validation").getStringList("qty"));

	}

	@Test
	@DisplayName("読んでいない口が壊れていても、422 を返せる")
	void brokenOtherSource () {

		assertEquals(422, send("/items/1", "{}", "a[999999]", "1").status());

	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"qty\":", "[1]", "{\"qty\":1e99999999999}"})
	@DisplayName("壊れた JSON は 400 のまま")
	void malformedJson (String body) {

		assertEquals(400, assertThrows(HttpException.class, () -> json(body).json(COUNT)).statusCode());

	}

	// endregion

	// region 書き間違い

	@Test
	@DisplayName("項目の定義の書き間違いは、作ったときに分かる")
	void misuse () {

		assertThrows(IllegalArgumentException.class, () -> InputField.string("user.name"));
		assertThrows(IllegalArgumentException.class, () -> InputField.string("items[0]"));
		assertThrows(IllegalArgumentException.class, () -> COUNT.range(5, 1));
		assertThrows(IllegalArgumentException.class, () -> InputField.decimal("a", 2, 3));
		assertThrows(IllegalStateException.class, () -> InputField.string("a").min("b"));
		assertThrows(IllegalStateException.class, () -> COUNT.multiple().min(List.of()));
		assertThrows(IllegalStateException.class, () -> COUNT.count(1, 2));
		assertThrows(IllegalStateException.class, () -> COUNT.multiple().multiple());
		assertThrows(IllegalStateException.class, () -> COUNT.multiple().rule(new ValidationRule()));

		InputValues values = json("{}").json(COUNT).validate();
		assertThrows(IllegalArgumentException.class, () -> values.get(InputField.int32("count")));
		assertThrows(IllegalArgumentException.class, () -> json("{}").json(COUNT, COUNT));

	}

	@Test
	@DisplayName("当てた規則が壊れていたら、422 ではなく内部の失敗")
	void brokenRule () {

		InputField<String> field = InputField.string("a").rule(new ValidationRule().custom((db, req, insert, value) -> {
			throw new IllegalStateException("BROKEN");
		}));

		ValidatorFailedException ex = assertThrows(ValidatorFailedException.class, () -> query("a", "x").query(field));
		assertEquals("BROKEN", ex.getCause().getMessage());
		assertEquals("a", ex.item());

	}

	// endregion

}
