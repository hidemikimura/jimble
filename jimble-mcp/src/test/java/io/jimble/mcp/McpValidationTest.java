package io.jimble.mcp;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;

import io.jimble.mcp.schema.JsonSchema;
import io.jimble.mcp.tool.McpTool;
import io.jimble.mcp.tool.RouteTool;
import io.jimble.mcp.tool.ToolResult;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import io.jimble.web.context.WebContext;
import io.jimble.web.server.Dispatcher;
import io.jimble.web.server.JimbleApp;
import io.jimble.web.server.JimbleServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 宣言した形に合わない引数では、ツールを動かさない（R05 / D-319）
 *
 * <p>
 * <b>副作用の回数で確かめる。</b>MCP はツールの失敗も HTTP 200 で返すので、状態コードでは何も分からない。
 * </p>
 */
class McpValidationTest {

	/* ツール（か、その先の API）が動いた回数 */
	private static final AtomicInteger EFFECTS = new AtomicInteger();

	/* 出力の形を試すツールが返すもの */
	private static Object output;

	/** 注文するツール */
	private static class OrderTool implements McpTool {

		@Override public String description () { return "注文する"; }

		@Override
		public JsonSchema inputSchema () {

			return JsonSchema.object().additionalProperties(false)
				.integer("page", "").min(1).max(100).required()
				.string("kind", "").options("new", "used")
				.array("items", "", JsonSchema.object().integer("count", "").min(1).required());

		}

		@Override
		public ToolResult call (WebContext context, Data arguments) {

			EFFECTS.incrementAndGet();
			return ToolResult.text("page=" + arguments.getInt("page"));

		}

	}

	/** 引数の検査を自分で外したツール */
	private static final class LegacyTool extends OrderTool {

		@Override public boolean validatesInput () { return false; }

	}

	/** 出力の形を宣言したツール */
	private static final class OutputTool implements McpTool {

		@Override public String description () { return "数える"; }

		@Override public JsonSchema inputSchema () { return JsonSchema.empty(); }

		@Override public JsonSchema outputSchema () { return JsonSchema.object().integer("count", "").required(); }

		@Override
		public ToolResult call (WebContext context, Data arguments) {

			EFFECTS.incrementAndGet();

			return "失敗".equals(output) ? ToolResult.error("在庫がありません") : ToolResult.text("ok").structured(output);

		}

	}

	/** API と、それを出す MCP */
	private static final class TestApp extends JimbleApp {

		{
			get("/api/posts/{id}", context -> {
				EFFECTS.incrementAndGet();
				context.response().json("id", context.request().bodyPath().getInt("id"));
			});
			install(TestMcp::new);
		}

	}

	private static final class TestMcp extends McpController {

		{
			tool("echo", EchoTool::new);
			tool("order", OrderTool::new);
			tool("route", route());
		}

	}

	private static RouteTool route () {

		return RouteTool.of("GET", "/api/posts/{id}").input(JsonSchema.object().integer("id", "").min(1).required());

	}

	private Config before;

	private final List<String> logs = new CopyOnWriteArrayList<>();

	@BeforeEach
	void setUp () {

		before = Conf.conf().config();
		EFFECTS.set(0);
		Log.sink((_, _, message, _, _) -> logs.add(message));

	}

	@AfterEach
	void tearDown () {

		Log.resetSink();
		Conf.replace(before);

	}

	// region 入力

	@ParameterizedTest(name = "{0} → {1}")
	@DisplayName("合わない引数では、ツールは1回も動かず、位置の付いた isError が返る（stdio）")
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
		"{}|page:"
		, "{\"page\":null}|page:"
		, "{\"page\":\"1\"}|page:"
		, "{\"page\":1.5}|page:"
		, "{\"page\":0}|page:"
		, "{\"page\":101}|page:"
		, "{\"page\":1,\"kind\":\"old\"}|kind:"
		, "{\"page\":1,\"items\":{}}|items:"
		, "{\"page\":1,\"items\":[{\"count\":1},{\"count\":1},{\"count\":\"3\"}]}|items[2].count:"
		, "{\"page\":1,\"extra\":true}|extra:"
	})
	void invalidInputNeverRuns (String arguments, String expected) throws Exception {

		Data result = callStdio("order", OrderTool::new, arguments).getData("result");

		assertTrue(result.getBoolean("isError"), result.getJsonString());
		assertTrue(text(result).contains("- " + expected), text(result));
		assertEquals(0, EFFECTS.get());

	}

	@ParameterizedTest
	@DisplayName("合う引数では、ちょうど1回動く（1.0 は整数）")
	@ValueSource(strings = {"{\"page\":1}", "{\"page\":1.0}", "{\"page\":1,\"kind\":\"new\",\"items\":[{\"count\":2}]}"})
	void validInputRunsOnce (String arguments) throws Exception {

		Data result = callStdio("order", OrderTool::new, arguments).getData("result");

		assertFalse(result.getBoolean("isError"), result.getJsonString());
		assertEquals("page=1", text(result));
		assertEquals(1, EFFECTS.get());

	}

	@Test
	@DisplayName("HTTP でも同じ。引用符付きの数は、本文を読むときに数へ化けない。RouteTool の先の API も動かない")
	void overHttp () throws Exception {

		JimbleServer server = JimbleServer.start(new TestApp(), 0);

		try {

			for (String name : List.of("order", "route")) {

				String key = "order".equals(name) ? "page" : "id";

				Data invalid = callHttp(server, name, "{\"%s\":\"1\"}".formatted(key)).getData("result");
				assertTrue(invalid.getBoolean("isError"), invalid.getJsonString());
				assertTrue(text(invalid).contains(key + ": integer"), text(invalid));
				assertEquals(0, EFFECTS.get());

				Data valid = callHttp(server, name, "{\"%s\":1}".formatted(key)).getData("result");
				assertFalse(valid.getBoolean("isError"), valid.getJsonString());
				assertEquals(1, EFFECTS.getAndSet(0));

			}

			assertEquals("String", text(callHttp(server, "echo", "{\"title\":\"true\"}").getData("result")));
			assertTrue(callHttp(server, "echo", "{\"title\":\"a\",\"flag\":\"true\"}").getData("result").getBoolean("isError"));
			assertEquals(1, EFFECTS.get());

		} finally {
			server.stop();
		}

	}

	/** 書かれた型のまま届くかを見るツール */
	private static final class EchoTool implements McpTool {

		@Override public String description () { return "返す"; }

		@Override
		public JsonSchema inputSchema () {

			return JsonSchema.object().string("title", "").bool("flag", "");

		}

		@Override public JsonSchema outputSchema () { return inputSchema(); }

		@Override
		public ToolResult call (WebContext context, Data arguments) {

			EFFECTS.incrementAndGet();
			return ToolResult.text(arguments.get("title").getClass().getSimpleName()).structured(arguments);

		}

	}

	@Test
	@DisplayName("文字列の \"true\" は文字列のまま届き、boolean としては断る。出力も同じ見方をする")
	void stringTrueIsString () throws Exception {

		conf("mcp.validate_output = error");

		Data valid = callStdio("echo", EchoTool::new, "{\"title\":\"true\",\"flag\":true}").getData("result");
		assertFalse(valid.getBoolean("isError"), valid.getJsonString());
		assertEquals("String", text(valid));

		assertTrue(callStdio("echo", EchoTool::new, "{\"title\":\"a\",\"flag\":\"true\"}").getData("result").getBoolean("isError"));
		assertEquals(1, EFFECTS.get());

	}

	@ParameterizedTest
	@DisplayName("arguments がオブジェクトでなければ、引数の間違いではなくプロトコルのエラー")
	@ValueSource(strings = {"[1]", "1", "\"{\\\"page\\\":1}\""})
	void argumentsMustBeObject (String arguments) throws Exception {

		Data response = callStdio("order", OrderTool::new, arguments);

		assertNull(response.get("result"), response.getJsonString());
		assertEquals(McpErrors.INVALID_PARAMS, response.getData("error").getInt("code"));
		assertEquals(0, EFFECTS.get());

	}

	@Test
	@DisplayName("違反が多くても、返すのは上限まで")
	void capsViolations () throws Exception {

		String items = "{},".repeat(500) + "{}";
		Data result = callStdio("order", OrderTool::new, "{\"page\":1,\"items\":[%s]}".formatted(items)).getData("result");

		// 前置き1行 + 20件 + 「ほかにもあります」
		assertEquals(22, text(result).lines().count(), text(result));

	}

	@Test
	@DisplayName("ツールごと・設定で、3.5 までの見方（必須の有無だけ）に戻せる")
	void optOut () throws Exception {

		assertEquals("page=0", text(callStdio("order", LegacyTool::new, "{\"page\":\"0\"}").getData("result")));
		assertTrue(text(callStdio("order", LegacyTool::new, "{}").getData("result")).contains("必須の引数がありません: page"));

		conf("mcp.validate_input = false");
		assertEquals("page=0", text(callStdio("order", OrderTool::new, "{\"page\":\"0\"}").getData("result")));

		assertEquals(2, EFFECTS.get());
		assertFalse(route().validatesInput(false).get().validatesInput());
		assertTrue(route().get().validatesInput());

	}

	// endregion

	// region 出力

	@Test
	@DisplayName("outputSchema と違う結果：off は何もせず、warn はログだけ、error は isError に替える")
	void outputCheck () throws Exception {

		output = new Data().putData("count", "SECRET");

		conf("mcp.validate_output = off");
		assertFalse(callOutput().getBoolean("isError"));
		assertEquals(0, logged("outputSchema"));

		conf("mcp.validate_output = warn");
		Data warned = callOutput();
		assertFalse(warned.getBoolean("isError"));
		assertEquals("SECRET", warned.getData("structuredContent").getString("count"));
		assertEquals(1, logged("count: integer"));

		conf("mcp.validate_output = error");
		Data refused = callOutput();
		assertTrue(refused.getBoolean("isError"));
		assertNull(refused.get("structuredContent"));
		assertTrue(text(refused).contains("実行されました"), text(refused));
		assertEquals(2, logged("count: integer"));

		// 照らすのは動いたあと。照らしても2度は動かない
		assertEquals(3, EFFECTS.get());
		assertEquals(0, logged("SECRET"));

	}

	@Test
	@DisplayName("宣言どおりの結果と、ツールが返した失敗は、error でもそのまま返る。構造化した中身が無ければ違反")
	void outputCheckPasses () throws Exception {

		conf("mcp.validate_output = error");

		output = new Data().putData("count", 2);
		assertEquals(2, callOutput().getData("structuredContent").getInt("count"));

		output = "失敗";
		assertEquals("在庫がありません", text(callOutput()));

		output = null;
		assertTrue(callOutput().getBoolean("isError"));

	}

	@Test
	@DisplayName("書かなければ、ローカルは warn。知らない値は起動時に止まる")
	void outputCheckConf () {

		conf("");
		assertEquals(Conf.conf().isLocal() ? McpConf.OutputCheck.warn : McpConf.OutputCheck.off, McpConf.validateOutput());

		conf("mcp.validate_output = wran");
		assertThrows(IllegalStateException.class, () -> new McpDispatch(new McpRegistry()));

	}

	// endregion

	// region 宣言

	/** 長さのつもりで max を書いたツール */
	private static final class MistakenTool extends OrderTool {

		@Override public JsonSchema inputSchema () { return JsonSchema.object().string("title", "").max(100); }

	}

	@Test
	@DisplayName("効かない条件は、登録したときに WARN で分かり、一覧でも取れる")
	void reportsProblems () {

		McpRegistry registry = new McpRegistry();
		registry.tool("good", OrderTool::new);
		registry.tool("mistaken", MistakenTool::new);
		registry.tool("no_input", RouteTool.of("GET", "/api/posts/{id}"));

		assertEquals(List.of("mistaken", "no_input"), List.copyOf(registry.schemaProblems().keySet()));
		assertEquals(1, logged("title: min / max"));
		assertEquals(1, logged("パスの {id}"));

		// 宣言を見るだけで、動かさない
		assertEquals(0, EFFECTS.get());

	}

	@Test
	@DisplayName("登録ではツールを作らない（DB などの用意より先に登録できる）。宣言を見るのは1度だけで、作れなくても落とさない")
	void registrationDoesNotCreate () {

		int[] created = {0};
		McpRegistry registry = new McpRegistry();
		registry.tool("lazy", () -> { created[0]++; throw new ExceptionInInitializerError("x"); });

		assertEquals(0, created[0]);
		assertEquals(Map.of(), registry.schemaProblems());
		registry.checkSchemas();
		assertEquals(1, created[0]);

	}

	@Test
	@DisplayName("作れないツールは WARN だけで登録できる")
	void supplierFailsAtRegistration () {

		McpRegistry registry = new McpRegistry();
		registry.tool("later", () -> { throw new IllegalStateException("まだ作れません"); });

		assertEquals(1, registry.tools().size());
		assertEquals(Map.of(), registry.schemaProblems());
		assertEquals(1, logged("later の宣言"));

	}

	@Test
	@DisplayName("mcp.strict_schema なら、登録で止まる")
	void strict () {

		conf("mcp.strict_schema = true");
		McpRegistry registry = new McpRegistry();

		registry.tool("good", OrderTool::new);
		assertThrows(IllegalStateException.class, () -> registry.tool("mistaken", MistakenTool::new));
		assertThrows(IllegalStateException.class, () -> registry.tool("later", () -> { throw new IllegalStateException("x"); }));

	}

	// endregion

	// region 小物

	private void conf (String hocon) {

		Conf.replace(ConfigFactory.parseString(hocon).withFallback(before).resolve());

	}

	private long logged (String part) {

		return logs.stream().filter(it -> it.contains(part)).count();

	}

	private Data callOutput () throws Exception {

		return callStdio("count", OutputTool::new, "{}").getData("result");

	}

	private static String text (Data result) {

		return result.getDataList("content").getFirst().getString("text");

	}

	private static String request (String name, String arguments) {

		return """
			{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"%s","arguments":%s,"_meta":{"%s":"%s"}}}"""
			.formatted(name, arguments, McpProtocol.META_PROTOCOL_VERSION, McpProtocol.version());

	}

	private static Data callStdio (String name, java.util.function.Supplier<McpTool> tool, String arguments) throws Exception {

		McpRegistry registry = new McpRegistry();
		registry.tool(name, tool);

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		PrintStream stdout = System.out;

		try {
			McpStdio.run((Dispatcher) null, registry
				, new ByteArrayInputStream(request(name, arguments).getBytes(StandardCharsets.UTF_8))
				, new PrintStream(out, true, StandardCharsets.UTF_8));
		} finally {
			System.setOut(stdout);
		}

		return Data.fromJsonString(out.toString(StandardCharsets.UTF_8));

	}

	private static Data callHttp (JimbleServer server, String name, String arguments) throws Exception {

		try (HttpClient client = HttpClient.newHttpClient()) {

			HttpRequest request = HttpRequest
				.newBuilder(URI.create("http://127.0.0.1:" + server.port() + McpConf.DEFAULT_PATH))
				.header("Content-Type", "application/json")
				.header("Accept", "application/json, text/event-stream")
				.header(McpProtocol.HEADER_PROTOCOL_VERSION, McpProtocol.version())
				.header(McpProtocol.HEADER_METHOD, McpProtocol.METHOD_TOOLS_CALL)
				.header(McpProtocol.HEADER_NAME, name)
				.POST(HttpRequest.BodyPublishers.ofString(request(name, arguments), StandardCharsets.UTF_8)).build();

			return Data.fromJsonString(client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body());

		}

	}

	// endregion

}
