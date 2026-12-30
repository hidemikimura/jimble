package io.jimble.mcp;

import io.jimble.json.Json;
import io.jimble.json.JsonReadOptions;
import io.jimble.util.data.Data;

/**
 * MCP の本文を、書かれた型のまま読む（D-319）
 *
 * <p>
 * <b>jimble の既定の読み手は、文字列の {@code "true"} / {@code "false"} を真偽に変える</b>
 * （文字列で真偽を返す古い API のため）。そのまま宣言と照らすと、題名が {@code "true"} の正しい引数を
 * 「string でない」と断り、boolean に {@code "true"} を渡した間違いを通してしまう。
 * （引用符の付いた数は、既定でも文字列のまま読む）
 * </p>
 *
 * <p>小数は {@code Double}。{@code mcp.exact_decimals = true} なら BigDecimal（D-327）。</p>
 */
final class McpJson {

	private static final JsonReadOptions OPTIONS = JsonReadOptions.builder()
		.mapFactory(Data::new)
		.stringBooleans(false)
		.build();

	private static final JsonReadOptions EXACT = OPTIONS.toBuilder().exactDecimals(true).build();

	private McpJson () {}

	/**
	 * 読む
	 *
	 * @param text	JSON
	 * @return	オブジェクト。オブジェクトでなければ null
	 * @throws io.jimble.json.JsonException	JSON として読めないとき
	 */
	static Data read (String text) {

		return Json.read(text, McpConf.exactDecimals() ? EXACT : OPTIONS) instanceof Data data ? data : null;

	}

}
