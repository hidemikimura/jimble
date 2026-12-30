package io.jimble.mcp;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;

import io.jimble.mcp.schema.JsonSchema;
import io.jimble.mcp.tool.McpTool;
import io.jimble.mcp.tool.RouteTool;
import io.jimble.mcp.tool.ToolResult;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.web.context.WebContext;
import io.jimble.web.input.Input;
import io.jimble.web.input.InputField;
import io.jimble.web.server.JimbleApp;
import io.jimble.web.server.JimbleServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code mcp.exact_decimals}：小数を、書かれた桁のまま渡して返す（D-327）
 *
 * <p>応答は<b>文字のまま</b>見る。{@code Data} に読むと、テストの側で丸めてしまう。</p>
 */
class McpExactDecimalsTest {

	/* Double では 12345678901234.568 になる */
	private static final String AMOUNT = "12345678901234.5678";

	/** 受け取った値と型を返すツール */
	private static final class AmountTool implements McpTool {

		@Override public String description () { return "金額を返す"; }

		@Override
		public JsonSchema inputSchema () {

			return JsonSchema.object().number("amount", "").max(new BigDecimal(AMOUNT)).integer("page", "");

		}

		@Override
		public ToolResult call (WebContext context, Data arguments) {

			Object amount = arguments.get("amount");
			return ToolResult.text("%s %s %d".formatted(amount == null ? "" : amount.getClass().getSimpleName()
				, arguments.getBigDecimal("amount"), arguments.getInt("page"))).structured(arguments);

		}

	}

	/** 金額を受けて、そのまま返す API */
	private static final class TestApp extends JimbleApp {

		private static final InputField<BigDecimal> AMOUNT_FIELD = InputField.decimal("amount", 18, 4).required();

		{
			post("/api/amounts", context -> context.response().json("amount"
				, Input.of(context.request()).json(AMOUNT_FIELD).validate().get(AMOUNT_FIELD)));
			get("/api/amounts/{amount}", context -> context.response().json("amount"
				, context.request().bodyPath().getBigDecimal("amount")));
			install(TestMcp::new);
		}

	}

	private static final class TestMcp extends McpController {

		{
			tool("post", RouteTool.of("POST", "/api/amounts").input(JsonSchema.object().number("amount", "").required()));
			tool("get", RouteTool.of("GET", "/api/amounts/{amount}").input(JsonSchema.object().number("amount", "").required()));
		}

	}

	private Config before;

	@BeforeEach
	void setUp () {

		before = Conf.conf().config();

	}

	@AfterEach
	void tearDown () {

		Conf.replace(before);

	}

	private void exact () {

		Conf.replace(ConfigFactory.parseString("mcp.exact_decimals = true").withFallback(before));

	}

	@Test
	@DisplayName("既定は 3.5 までと同じ Double")
	void defaultIsDouble () throws Exception {

		assertTrue(callStdio("{\"amount\":0.5}").contains("Double 0.5 0"));

	}

	@ParameterizedTest(name = "{0}")
	@DisplayName("true なら、書かれた桁とスケールのままツールに届き、返すときも変わらない")
	@CsvSource({AMOUNT, "0.10", "1.0", "-0.0000000000000000001"})
	void keepsDigits (String amount) throws Exception {

		exact();
		String response = callStdio("{\"amount\":" + amount + "}");

		assertTrue(response.contains("BigDecimal " + new BigDecimal(amount) + " 0"), response);
		assertTrue(response.contains("\"amount\":" + new BigDecimal(amount)), response);

	}

	@Test
	@DisplayName("範囲も、丸めずに見る（Double では上限と同じ値に見えていたものを断る）")
	void rangeIsExact () throws Exception {

		String over = "{\"amount\":" + AMOUNT + "1}";
		// Double にすると上限より大きい 12345678901234.568 なので、ちょうど上限の値まで断っていた
		assertTrue(callStdio("{\"amount\":" + AMOUNT + "}").contains("\"isError\":true"));

		exact();
		assertFalse(callStdio("{\"amount\":" + AMOUNT + "}").contains("\"isError\":true"));
		assertTrue(callStdio(over).contains("\"isError\":true"));

	}

	@ParameterizedTest(name = "{0}")
	@DisplayName("整数の宣言は変わらない（1.0 も 1e1 も整数として読める）")
	@CsvSource({"7, 7", "1.0, 1", "1e1, 10"})
	void integers (String page, int expected) throws Exception {

		exact();
		String response = callStdio("{\"page\":" + page + "}");
		assertTrue(response.contains(" 0 " + expected + "\""), response);

	}

	@Test
	@DisplayName("RouteTool：本文・パスで API に渡る値も、structuredContent に返る値も丸めない")
	void routeTool () throws Exception {

		exact();
		JimbleServer server = JimbleServer.start(new TestApp(), 0);

		try {
			for (String tool : new String[] {"post", "get"}) {
				String response = callHttp(server, tool, "{\"amount\":" + AMOUNT + "}");
				assertTrue(response.contains("\"structuredContent\":{\"amount\":" + AMOUNT + "}"), response);
			}
		} finally {
			server.stop();
		}

	}

	// region 呼ぶ

	private static String request (String name, String arguments) {

		return """
			{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"%s","arguments":%s,"_meta":{"%s":"%s"}}}"""
			.formatted(name, arguments, McpProtocol.META_PROTOCOL_VERSION, McpProtocol.version());

	}

	private static String callStdio (String arguments) throws Exception {

		McpRegistry registry = new McpRegistry();
		registry.tool("amount", AmountTool::new);

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		PrintStream stdout = System.out;

		try {
			McpStdio.run((io.jimble.web.server.Dispatcher) null, registry
				, new ByteArrayInputStream(request("amount", arguments).getBytes(StandardCharsets.UTF_8))
				, new PrintStream(out, true, StandardCharsets.UTF_8));
		} finally {
			System.setOut(stdout);
		}

		return out.toString(StandardCharsets.UTF_8);

	}

	private static String callHttp (JimbleServer server, String name, String arguments) throws Exception {

		try (HttpClient client = HttpClient.newHttpClient()) {

			HttpResponse<String> response = client.send(HttpRequest
				.newBuilder(URI.create("http://127.0.0.1:" + server.port() + McpConf.DEFAULT_PATH))
				.header("Content-Type", "application/json")
				.header("Accept", "application/json, text/event-stream")
				.header(McpProtocol.HEADER_PROTOCOL_VERSION, McpProtocol.version())
				.header(McpProtocol.HEADER_METHOD, McpProtocol.METHOD_TOOLS_CALL)
				.header(McpProtocol.HEADER_NAME, name)
				.POST(HttpRequest.BodyPublishers.ofString(request(name, arguments), StandardCharsets.UTF_8)).build()
				, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

			assertEquals(200, response.statusCode(), response.body());
			return response.body();

		}

	}

	// endregion

}
