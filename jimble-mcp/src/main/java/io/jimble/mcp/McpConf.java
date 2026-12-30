package io.jimble.mcp;

import io.jimble.util.conf.Conf;

import java.util.List;

/**
 * MCP の設定
 *
 * <pre>
 * mcp {
 *   path            = "/mcp"
 *   allowed_origins = ["https://example.com"]   # 空なら Origin つきの要求を全部断る
 *   name            = "my-mcp"
 *   version         = "1.0.0"
 *   validate_input  = true      # ツールの前に引数を inputSchema で確かめる
 *   validate_output = warn      # 結果を outputSchema と照らす（off / warn / error）
 *   strict_schema   = false     # 効かない条件のある宣言を、登録で断るか
 * }
 * </pre>
 */
public final class McpConf {

	/** 設定キー：エンドポイントのパス */
	public static final String KEY_PATH = "mcp.path";

	/** 設定キー：許すオリジン */
	public static final String KEY_ALLOWED_ORIGINS = "mcp.allowed_origins";

	/** 設定キー：サーバーの名前 */
	public static final String KEY_NAME = "mcp.name";

	/** 設定キー：サーバーの版 */
	public static final String KEY_VERSION = "mcp.version";

	/** 設定キー：モデルへの手引き（server/discover で返す） */
	public static final String KEY_INSTRUCTIONS = "mcp.instructions";

	/**
	 * 設定キー：ツールの前に引数を確かめるか
	 *
	 * @since 3.6.0
	 */
	public static final String KEY_VALIDATE_INPUT = "mcp.validate_input";

	/**
	 * 設定キー：結果を {@code outputSchema} と照らすか
	 *
	 * @since 3.6.0
	 */
	public static final String KEY_VALIDATE_OUTPUT = "mcp.validate_output";

	/**
	 * 設定キー：効かない条件のある宣言を断るか
	 *
	 * @since 3.6.0
	 */
	public static final String KEY_STRICT_SCHEMA = "mcp.strict_schema";

	/**
	 * 設定キー：小数を {@code Double} にせず、書かれた桁のまま扱うか
	 *
	 * @since 3.6.0
	 */
	public static final String KEY_EXACT_DECIMALS = "mcp.exact_decimals";

	/** 既定のパス */
	public static final String DEFAULT_PATH = "/mcp";

	private McpConf () {}

	/**
	 * エンドポイントのパス
	 *
	 * @return	パス
	 */
	public static String path () {

		return Conf.conf().getString(KEY_PATH, DEFAULT_PATH);

	}

	/**
	 * 許すオリジン
	 *
	 * <p>
	 * <b>空でも「全部許す」ではない。</b>
	 * 仕様は「{@code Origin} が付いていて、それが不正なら 403」と定めている
	 * （DNS リバインディング対策。MUST）。
	 * リストが空なら、<b>{@code Origin} が付いた要求はすべて断る。</b>
	 * ブラウザ以外（CLI・エージェント）は {@code Origin} を付けないので、そのまま通る。
	 * </p>
	 *
	 * @return	オリジン
	 */
	public static List<String> allowedOrigins () {

		return Conf.conf().getStringListOptional(KEY_ALLOWED_ORIGINS);

	}

	/**
	 * サーバーの名前
	 *
	 * @return	名前
	 */
	public static String name () {

		return Conf.conf().getString(KEY_NAME, "jimble");

	}

	/**
	 * サーバーの版
	 *
	 * @return	版
	 */
	public static String version () {

		return Conf.conf().getString(KEY_VERSION, "0.1.0");

	}

	/**
	 * モデルへの手引き
	 *
	 * <p>
	 * {@code server/discover} で返す。<b>このサーバーをどう使うと良いか</b>を
	 * 自然文で書く（「日付は YYYY-MM-DD で渡すこと」など）。空なら返さない。
	 * </p>
	 *
	 * @return 手引き。無ければ空文字
	 */
	public static String instructions () {

		return Conf.conf().getString(KEY_INSTRUCTIONS, "");

	}

	/**
	 * ツールの前に引数を確かめるか
	 *
	 * <p>
	 * {@code false} にすると<b>全部のツール</b>が 3.5 までと同じ（必須の有無だけを見る）になる。
	 * 1つだけ戻すなら {@link io.jimble.mcp.tool.McpTool#validatesInput()}。
	 * </p>
	 *
	 * @return	確かめる場合 = true（既定）
	 * @since 3.6.0
	 */
	public static boolean validateInput () {

		return Conf.conf().getBoolean(KEY_VALIDATE_INPUT, true);

	}

	/**
	 * 結果を {@code outputSchema} と照らすか
	 *
	 * <p>
	 * 書かなければ、<b>ローカル環境では {@code warn}、それ以外では {@code off}</b>。
	 * 照らすのはツールが動いたあとなので、本番で断っても副作用は戻らず、
	 * 結果を JSON にする手間も1回増える。開発とテストで見つけるためのものである。
	 * </p>
	 *
	 * @return	照らし方
	 * @throws IllegalStateException	知らない値のとき（起動時に分かる）
	 * @since 3.6.0
	 */
	public static OutputCheck validateOutput () {

		String value = Conf.conf().getString(KEY_VALIDATE_OUTPUT, "");

		return switch (value) {
			case "" -> Conf.conf().isLocal() ? OutputCheck.warn : OutputCheck.off;
			case "off", "false" -> OutputCheck.off;
			case "warn" -> OutputCheck.warn;
			case "error" -> OutputCheck.error;
			default -> throw new IllegalStateException(
				"%s は off / warn / error のどれかにしてください: %s".formatted(KEY_VALIDATE_OUTPUT, value));
		};

	}

	/**
	 * 小数を {@code Double} にせず、書かれた桁のまま扱うか（D-327）
	 *
	 * <p>
	 * {@code true} にすると、ツールの引数と、{@link io.jimble.mcp.tool.RouteTool} が返す
	 * {@code structuredContent} の小数が {@link java.math.BigDecimal} になる。
	 * 既定では {@code Double} なので、桁の多い金額は丸まる。<b>{@code (Double) arguments.get(...)} と
	 * 受けているツールは落ちる</b>ので、{@code getBigDecimal(...)} / {@code getDouble(...)} にしてから変える。
	 * 整数は変わらない。
	 * </p>
	 *
	 * @return	書かれた桁のまま扱う場合 = true。既定は false
	 * @since 3.6.0
	 */
	public static boolean exactDecimals () {

		return Conf.conf().getBoolean(KEY_EXACT_DECIMALS, false);

	}

	/**
	 * 効かない条件のある宣言を断るか
	 *
	 * @return	断る（登録で例外にする）場合 = true。既定は false（WARN だけ）
	 * @since 3.6.0
	 */
	public static boolean strictSchema () {

		return Conf.conf().getBoolean(KEY_STRICT_SCHEMA, false);

	}

	/**
	 * 結果を {@code outputSchema} と照らしたとき、合わなければどうするか
	 *
	 * @since 3.6.0
	 */
	public enum OutputCheck {

		/** 照らさない */
		off,

		/** ログに WARN を出し、結果はそのまま返す */
		warn,

		/** ログに ERROR を出し、結果の代わりに {@code isError} を返す */
		error

	}

}
