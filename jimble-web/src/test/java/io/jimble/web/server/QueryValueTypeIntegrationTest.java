package io.jimble.web.server;

import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.data.DataConversionException;
import io.jimble.web.http.HttpException;
import io.jimble.web.validation.ValidationRule;
import io.jimble.web.validation.ValidationRules;
import io.jimble.web.validation.ValidationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * クエリとフォームの値の型（実際の Helidon を通す）
 *
 * <ul>
 *   <li>{@code bodyQuery()} / {@code bodyForm()} の値は、1つでもいつも {@code List<String>}。キーは送られたまま（{@code a[]}・{@code b[0]}）</li>
 *   <li>{@code bodyAll()} は1つの値を取り出し、2つ以上・{@code []}・添字の形はリストのまま入れ子に組む</li>
 *   <li>getter は1つの値だけのリストをその値として読む（3.2.0）。2つ以上は {@code getString} が先頭、数は例外</li>
 *   <li>{@code single()} を積めば、2つ以上の値は 500 でなく 422</li>
 * </ul>
 */
class QueryValueTypeIntegrationTest {

	/** 確かめに使う値（括弧は URL の中で符号にする） */
	private static final String PARAMS = "s=published&n=5&n=6&a%5B%5D=1&b%5B0%5D=x&b%5B1%5D=y&e=";

	/* サーバー */
	private static JimbleServer server;

	/* クライアント */
	private static final HttpClient CLIENT = HttpClient.newHttpClient();

	@BeforeAll
	static void startServer () {

		Conf.reload();

		JimbleApp app = new JimbleApp() {
			{
				get("/query", context -> context.response().text(describe(context.request().bodyQuery())));
				get("/all", context -> context.response().text(describe(context.request().bodyAll())));
				post("/form", context -> context.response().text(describe(context.request().bodyForm())));
				post("/form-all", context -> context.response().text(describe(context.request().bodyAll())));
				get("/age", context -> {
					Data input = context.request().bodyAll();
					new ValidationRules()
						.put(ValidationTest.Item.age, new ValidationRule().single().integer(1, 120))
						.validate(null, input);
					context.response().text("age=" + input.getInt("age"));
				});
				get("/age-unchecked", context -> context.response().text(
					"age=" + context.request().bodyAll().getInt("age")));
			}
		};

		server = JimbleServer.start(app, 0);

	}

	@AfterAll
	static void stopServer () {

		if (server != null) {
			server.stop();
		}

	}

	// region 型を文字にする

	/* 1つのキーを「get の型:値 / getString / getInt」で表す */
	private static String describe (Data data) {

		StringBuilder text = new StringBuilder();
		for (String key : List.of("s", "n", "a", "a[]", "b", "b[0]", "e")) {
			if (!data.containsKey(key)) {
				continue;
			}
			text.append(key)
				.append(' ').append(typed(() -> data.get(key)))
				.append(' ').append(typed(() -> data.getString(key)))
				.append(' ').append(typed(() -> data.getIntObject(key)))
				.append('\n');
		}
		return text.toString();

	}

	private static String typed (Supplier<Object> read) {

		try {
			Object value = read.get();
			return value == null ? "null" : value.getClass().getSimpleName() + ":" + value;
		} catch (DataConversionException ex) {
			return "DataConversionException";
		}

	}

	// endregion

	private static HttpResponse<String> get (String path) throws Exception {

		return CLIENT.send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path)).build()
			, HttpResponse.BodyHandlers.ofString());

	}

	private static String post (String path) throws Exception {

		return CLIENT.send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path))
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString(PARAMS)).build(), HttpResponse.BodyHandlers.ofString()).body();

	}

	/** bodyQuery と bodyForm で同じになる形 */
	private static final String RAW = """
		s ArrayList:[published] String:published DataConversionException
		n ArrayList:[5, 6] String:5 DataConversionException
		a[] ArrayList:[1] String:1 Integer:1
		b[0] ArrayList:[x] String:x DataConversionException
		e ArrayList:[] String: null
		""";

	/** bodyAll で組んだ形（クエリでもフォームでも同じ） */
	private static final String ALL = """
		s String:published String:published DataConversionException
		n ArrayList:[5, 6] String:5 DataConversionException
		a ArrayList:[1] String:1 Integer:1
		b ArrayList:[x, y] String:x DataConversionException
		e String: String: null
		""";

	@Test
	@DisplayName("bodyQuery の値は1つでもリスト・キーは送られたまま")
	void queryIsAlwaysList () throws Exception {

		assertEquals(RAW, get("/query?" + PARAMS).body());

	}

	@Test
	@DisplayName("bodyForm もクエリと同じ型")
	void formIsSameAsQuery () throws Exception {

		assertEquals(RAW, post("/form"));

	}

	@Test
	@DisplayName("bodyAll は1つの値を取り出し、2つ以上・[]・添字はリストで組む（クエリもフォームも同じ）")
	void bodyAllUnwrapsSingle () throws Exception {

		assertEquals(ALL, get("/all?" + PARAMS).body());
		assertEquals(ALL, post("/form-all"));

	}

	@Test
	@DisplayName("bodyQuery の1つの値も getInt で読める（3.2.0。それまでは 500）")
	void queryGetIntReadsSingle () throws Exception {

		JimbleApp app = new JimbleApp() {
			{
				get("/page", context -> context.response().text("page=" + context.request().bodyQuery().getInt("page")));
			}
		};
		JimbleServer local = JimbleServer.start(app, 0);
		try {
			HttpResponse<String> response = CLIENT.send(HttpRequest.newBuilder(
				URI.create("http://localhost:" + local.port() + "/page?page=5")).build(), HttpResponse.BodyHandlers.ofString());
			assertEquals("page=5", response.body());
		} finally {
			local.stop();
		}

	}

	@Test
	@DisplayName("single() を積めば、2つ以上の値は 500 でなく 422")
	void singleRuleTurnsMultiInto422 () throws Exception {

		assertEquals("age=5", get("/age?age=5").body());
		assertEquals(422, get("/age?age=5&age=6").statusCode());
		assertEquals(500, get("/age-unchecked?age=5&age=6").statusCode(), "検査なしの getInt は 500");

	}

	/* skill（jimble-web-input）に載せている、検査を通さずに1つだけ読む関数（そのまま写す） */
	static String one (Data in, String key) {   // 1つの値のリストはその値、2つ以上・入れ子は 422
		Object v = in.get(key) instanceof List<?> l && l.size() == 1 ? l.getFirst() : in.get(key);
		if (v != null && !(v instanceof String)) throw new HttpException(422, key + " は1つだけ指定してください");
		return v == null || ((String) v).isEmpty() ? null : (String) v;
	}

	@Test
	@DisplayName("skill の one(...) は、1つの値を読み、2つ以上・入れ子を 422 にする")
	void skillHelper () {

		Data query = new Data();
		query.put("s", new java.util.ArrayList<>(List.of("published")));
		query.put("n", new java.util.ArrayList<>(List.of("5", "6")));
		query.put("e", new java.util.ArrayList<>(List.of("")));
		query.put("d", new Data().putData("a", "1"));

		assertEquals("published", one(query, "s"));
		assertNull(one(query, "e"));
		assertNull(one(query, "missing"));
		assertEquals(422, assertThrows(HttpException.class, () -> one(query, "n")).statusCode());
		assertEquals(422, assertThrows(HttpException.class, () -> one(query, "d")).statusCode());
		assertEquals("published", one(new Data().putData("s", "published"), "s"), "bodyAll の文字もそのまま");

	}

}
