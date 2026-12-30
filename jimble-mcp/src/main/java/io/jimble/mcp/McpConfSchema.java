package io.jimble.mcp;

import io.jimble.util.conf.ConfKey;
import io.jimble.util.conf.ConfSchema;

import java.util.List;

/**
 * jimble-mcp の設定キー（D-320）
 *
 * @since 3.6.0
 */
public final class McpConfSchema {

	private static final ConfSchema SCHEMA = ConfSchema.of("jimble-mcp", List.of(

		ConfKey.string(McpConf.KEY_PATH, "/mcp")
		, ConfKey.string(McpConf.KEY_NAME, "jimble")
		, ConfKey.string(McpConf.KEY_VERSION, "0.1.0")
		, ConfKey.string(McpConf.KEY_INSTRUCTIONS, "")
		, ConfKey.integer(McpPaging.KEY_PAGE_SIZE, "100")
		, ConfKey.list(McpConf.KEY_ALLOWED_ORIGINS)
		, ConfKey.bool(McpConf.KEY_VALIDATE_INPUT, "true")
		// 書かなければ、ローカルは warn、それ以外は off
		, ConfKey.string(McpConf.KEY_VALIDATE_OUTPUT, null).oneOf("off", "warn", "error", "false")
		, ConfKey.bool(McpConf.KEY_STRICT_SCHEMA, "false")
		, ConfKey.bool(McpConf.KEY_EXACT_DECIMALS, "false")
	));

	private McpConfSchema () {
	}

	/**
	 * 定義
	 *
	 * @return	定義
	 */
	public static ConfSchema schema () {

		return SCHEMA;

	}

}
