package io.jimble.mcp.schema;

import io.jimble.json.Json;
import io.jimble.json.JsonReadOptions;
import io.jimble.util.data.Data;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 宣言した形に合うかを確かめる（D-319）
 */
class JsonSchemaValidateTest {

	private static final int LIMIT = 100;

	/* MCP の本文と同じく、書かれた型のまま読む */
	private static Object read (String json) {

		return Json.read(json, JsonReadOptions.builder().mapFactory(Data::new).stringBooleans(false).build());

	}

	/* 違反のある位置 */
	private static List<String> paths (JsonSchema schema, String json) {

		return schema.validate(read(json), LIMIT).stream().map(SchemaViolation::path).toList();

	}

	@ParameterizedTest(name = "{0} に {1} → 通る={2}")
	@DisplayName("型は読み替えずに見る。1.0 は integer、\"1\" は違う")
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
		"integer|1|true", "integer|1.0|true", "integer|1e3|true", "integer|0|true", "integer|0.0|true", "integer|-3|true"
		, "integer|1.5|false", "integer|\"1\"|false", "integer|true|false", "integer|null|false", "integer|[1]|false"
		, "integer|123456789012345678901234567890|true", "integer|1e400|true", "integer|NaN|false"
		, "number|1|true", "number|1.5|true", "number|\"1.5\"|false", "number|Infinity|false", "number|null|false"
		, "string|\"a\"|true", "string|\"\"|true", "string|1|false", "string|null|false", "string|{}|false"
		, "boolean|true|true", "boolean|false|true", "boolean|\"true\"|false", "boolean|0|false"
		, "array|[]|true", "array|\"[]\"|false", "array|{}|false", "array|null|false"
		, "object|{}|true", "object|\"{}\"|false", "object|[]|false"
	})
	void types (String type, String value, boolean valid) {

		JsonSchema schema = switch (type) {
			case "integer" -> JsonSchema.object().integer("v", "");
			case "number" -> JsonSchema.object().number("v", "");
			case "string" -> JsonSchema.object().string("v", "");
			case "boolean" -> JsonSchema.object().bool("v", "");
			case "array" -> JsonSchema.object().array("v", "", JsonSchema.ofString());
			default -> JsonSchema.object().object("v", "", JsonSchema.object());
		};

		assertEquals(valid ? List.of() : List.of("v"), paths(schema, "{\"v\":%s}".formatted(value)));

	}

	@Test
	@DisplayName("欠落と null は別のこと。null は nullable() のときだけ通る")
	void nulls () {

		JsonSchema schema = JsonSchema.object()
			.integer("a", "").required()
			.integer("b", "").nullable().required()
			.string("c", "").options("x", "y").nullable();

		assertEquals(List.of("a", "b"), paths(schema, "{}"));
		assertEquals(List.of("a"), paths(schema, "{\"a\":null,\"b\":null,\"c\":null}"));
		assertEquals(List.of(), paths(schema, "{\"a\":0,\"b\":0,\"c\":\"x\"}"));

		// 出す宣言も同じ意味になっている
		assertTrue(schema.toData().getJsonString().contains("\"type\":[\"integer\",\"null\"]"));
		assertTrue(schema.toData().getJsonString().contains("\"enum\":[\"x\",\"y\",null]"), schema.toData().getJsonString());

	}

	@Test
	@DisplayName("範囲は境目を含み、double に丸めずに比べる")
	void ranges () {

		JsonSchema schema = JsonSchema.object().integer("v", "").min(1).max(9007199254740992L);

		assertEquals(List.of("v"), paths(schema, "{\"v\":0}"));
		assertEquals(List.of(), paths(schema, "{\"v\":1}"));
		assertEquals(List.of(), paths(schema, "{\"v\":9007199254740992}"));
		// double にすると 9007199254740992 と同じになる
		assertEquals(List.of("v"), paths(schema, "{\"v\":9007199254740993}"));
		assertEquals(List.of("v"), paths(schema, "{\"v\":1e400}"));

		JsonSchema decimal = JsonSchema.object().number("v", "").min(0.1).max(0.3);

		assertEquals(List.of(), paths(decimal, "{\"v\":0.1}"));
		assertEquals(List.of(), paths(decimal, "{\"v\":0.3}"));
		assertEquals(List.of("v"), paths(decimal, "{\"v\":0.31}"));

	}

	@Test
	@DisplayName("enum は値の一致で見る（大文字小文字も空白も同じでなければ違反）")
	void enums () {

		JsonSchema schema = JsonSchema.object().string("v", "").options("open", "closed");

		assertEquals(List.of(), paths(schema, "{\"v\":\"open\"}"));
		assertEquals(List.of("v"), paths(schema, "{\"v\":\"Open\"}"));
		assertEquals(List.of("v"), paths(schema, "{\"v\":\"open \"}"));
		assertTrue(schema.validate(read("{\"v\":\"x\"}"), LIMIT).getFirst().message().contains("open, closed"));

	}

	@Test
	@DisplayName("入れ子と配列の中は、位置を付けて全部言う")
	void nested () {

		JsonSchema schema = JsonSchema.object()
			.array("items", "", JsonSchema.object()
				.integer("count", "").min(1).required()
				.object("address", "", JsonSchema.object().string("zip", "").required()))
			.array("tags", "", JsonSchema.ofString().options("a", "b"));

		assertEquals(List.of("items[1].count", "items[2].count", "items[2].address.zip", "tags[1]"), paths(schema, """
			{"items":[{"count":1},{},{"count":"2","address":{"zip":1}}],"tags":["a","c"]}"""));

	}

	@Test
	@DisplayName("宣言に無いキーは、additionalProperties: false のときだけ違反（入れ子には及ばない）")
	void additionalProperties () {

		JsonSchema nested = JsonSchema.object().string("a", "");

		assertEquals(List.of(), paths(JsonSchema.object().object("o", "", nested), "{\"x\":1,\"o\":{\"y\":1}}"));
		assertEquals(List.of("x"), paths(JsonSchema.object().additionalProperties(false).object("o", "", nested)
			, "{\"x\":1,\"o\":{\"y\":1}}"));
		assertEquals(List.of("x"), paths(JsonSchema.empty(), "{\"x\":1}"));
		assertEquals(List.of(), paths(JsonSchema.empty(), "{}"));

	}

	@Test
	@DisplayName("値は載せない。相手の付けた長いキーや制御文字もそのまま返さない")
	void hidesValues () {

		JsonSchema schema = JsonSchema.object().additionalProperties(false)
			.integer("pin", "").string("kind", "").options("a").integer("n", "").max(10);

		String text = schema.validate(read("""
			{"pin":"SECRET-1","kind":"SECRET-2","n":987654321,"k\\n%s":"SECRET-3"}""".formatted("z".repeat(500))), LIMIT).toString();

		assertFalse(text.contains("SECRET"), text);
		assertFalse(text.contains("987654321"), text);
		assertFalse(text.contains("\n"), text);
		assertFalse(text.contains("z".repeat(100)), text);
		assertTrue(text.contains("string（8 文字）"), text);

	}

	@Test
	@DisplayName("上限に達したら、そこで止める")
	void limit () {

		JsonSchema schema = JsonSchema.object().array("v", "", JsonSchema.ofInteger());
		Object value = read("{\"v\":[%s]}".formatted("\"x\",".repeat(999) + "\"x\""));

		assertEquals(3, schema.validate(value, 3).size());
		assertThrows(IllegalArgumentException.class, () -> schema.validate(value, 0));

	}

	@Test
	@DisplayName("書いてあるのに効かない条件・どの値も通らない条件が分かる")
	void problems () {

		assertEquals(List.of(), JsonSchema.object().integer("a", "").min(1).max(1).string("b", "").options("x").problems());

		List<String> problems = JsonSchema.object()
			.string("title", "").max(100)
			.integer("level", "").options("1", "2")
			.array("list", "", JsonSchema.object().number("n", "").min(5).max(1)).problems();

		assertEquals(List.of("title", "level", "list[].n"), problems.stream().map(it -> it.substring(0, it.indexOf(':'))).toList());

	}

	@Test
	@DisplayName("ofString() などにプロパティは足せない")
	void scalarHasNoProperties () {

		assertThrows(IllegalStateException.class, () -> JsonSchema.ofString().string("a", ""));
		assertThrows(IllegalStateException.class, () -> JsonSchema.ofInteger().additionalProperties(false));

	}

}
