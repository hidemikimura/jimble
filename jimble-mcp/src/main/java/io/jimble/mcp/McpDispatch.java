package io.jimble.mcp;

import io.jimble.mcp.prompt.McpPrompt;
import io.jimble.mcp.resource.McpResource;
import io.jimble.mcp.schema.JsonSchema;
import io.jimble.mcp.schema.SchemaViolation;
import io.jimble.mcp.tool.McpTool;
import io.jimble.mcp.tool.ToolResult;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import io.jimble.web.context.WebContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * JSON-RPC の振り分け（トランスポートを知らない）
 *
 * <p>
 * <b>ここには HTTP の話が1つも無い。</b>{@code Origin} の検証もヘッダの突き合わせも
 * {@link McpHandler}（HTTP）の仕事で、こちらは<b>本文を受け取って本文を返す</b>だけである。
 * stdio（要件 F-MCP-12）が同じものを通せるようにするためで、
 * <b>2つ目の経路を作らないこと</b>がここの目的である
 * （D-92 で「ハンドラを2度書かない」と決めたのと同じ理由）。
 * </p>
 *
 * <p>
 * 返り値の {@link McpResponse#httpStatus()} は HTTP のための助言で、
 * stdio は本文だけを1行として書き出す。
 * </p>
 */
public final class McpDispatch {

	/* 1度に知らせる違反の上限 */
	private static final int MAX_VIOLATIONS = 20;

	/** 登録簿 */
	private final McpRegistry registry;

	/**
	 * コンストラクタ
	 *
	 * @param registry 登録簿
	 */
	public McpDispatch (McpRegistry registry) {

		this(registry, false);

	}

	/**
	 * コンストラクタ
	 *
	 * @param registry	登録簿
	 * @param stdio		stdio で受けるか（購読の相手の見分け方が変わる。D-221）
	 */
	public McpDispatch (McpRegistry registry, boolean stdio) {

		this.registry = registry;
		this.stdio = stdio;

		// 設定の書き間違いは、ツールが動いたあとではなく起動時に知らせる
		McpConf.validateOutput();

	}

	/* stdio で受けるか */
	private final boolean stdio;

	/**
	 * 1つの要求を処理する
	 *
	 * @param context		コンテキスト（ツールはこれを通してアプリの中を触る）
	 * @param body			JSON-RPC の本文
	 * @param headerVersion	トランスポートが別に運んできた版。stdio では null
	 * @return 応答
	 * @throws Exception どうしようもない失敗
	 */
	public McpResponse handle (WebContext context, Data body, String headerVersion) throws Exception {

		if (body == null || body.isEmpty() || body.getStringOptional("method").isEmpty()) {
			return McpResponse.of(McpErrors.of(null, McpErrors.PARSE_ERROR
				, "JSON-RPC の要求として読めません"), 400);
		}

		Object id = body.get("id");
		String method = body.getString("method");
		Data params = body.findData("params").orElseGet(Data::new);

		/*
		 * 通知（id が無い）は受け取るだけ。本文は付けない（仕様 MUST）。
		 * HTTP では 202 になる。
		 */
		if (id == null) {
			return notification(context, method, params);
		}

		/*
		 * プロトコルの版。
		 *
		 * <b>本文の _meta が正で、ヘッダはその写しである</b>（仕様）。
		 * HTTP はヘッダを運んでくるので突き合わせる（要件 F-MCP-05）。
		 * stdio にはヘッダの層が無いので、_meta だけを見る。
		 */
		String metaVersion = params.findData("_meta").orElseGet(Data::new)
			.getStringOptional(McpProtocol.META_PROTOCOL_VERSION);

		if (headerVersion != null && !metaVersion.isEmpty() && !metaVersion.equals(headerVersion)) {
			return McpResponse.of(McpErrors.of(id, McpErrors.HEADER_MISMATCH
				, "%s ヘッダの値 '%s' が本文の _meta の '%s' と一致しません"
					.formatted(McpProtocol.HEADER_PROTOCOL_VERSION, headerVersion, metaVersion)), 400);
		}

		String version = headerVersion != null ? headerVersion : (metaVersion.isEmpty() ? null : metaVersion);

		/*
		 * <b>server/discover には版を求めない。</b>
		 * これは「どの版で話せるか」を訊くための呼び出しである。
		 * ここで版を要求すると、<b>版を知るために版が要る</b>ことになり、
		 * 初めて繋ぐクライアントは何もできない。
		 * 知らない版を名乗ってきた場合も、断らずに対応している版を並べて返す
		 * （それが訊かれていることそのものである）。
		 */
		if (McpProtocol.METHOD_SERVER_DISCOVER.equals(method)) {
			return dispatch(context, id, method, params);
		}

		if (version == null) {
			return McpResponse.of(McpErrors.of(id, McpErrors.HEADER_MISMATCH
				, "プロトコルの版がありません（本文の params._meta.%s に入れてください）"
					.formatted(McpProtocol.META_PROTOCOL_VERSION)), 400);
		}

		if (!McpProtocol.version().equals(version)) {
			return McpResponse.of(McpErrors.unsupportedVersion(id, version), 400);
		}

		return dispatch(context, id, method, params);

	}

	/**
	 * 通知を受け取る
	 *
	 * @param method	メソッド
	 * @param params	引数
	 * @return 応答（本文なし）
	 */
	private McpResponse notification (WebContext context, String method, Data params) {

		/*
		 * 取り消しは stdio でだけ意味を持つ。
		 * HTTP には応答のストリームがあり、閉じることで取り消しを伝える。
		 */
		if (McpProtocol.NOTIFICATION_CANCELLED.equals(method)) {
			// 取り消せるのは、その購読を開いた相手だけ（D-221）
			McpSubscriptions.cancel(stdio ? McpSubscriptions.STDIO : McpSubscriptions.owner(context)
				, params.get("requestId"));
		}

		return McpResponse.none(202);

	}

	/**
	 * メソッドごとに振り分ける
	 *
	 * @param context	コンテキスト
	 * @param id		要求の識別子
	 * @param method	メソッド
	 * @param params	引数
	 * @return 応答
	 * @throws Exception どうしようもない失敗
	 */
	private McpResponse dispatch (WebContext context, Object id, String method, Data params) throws Exception {

		try {

			return switch (method) {

				case McpProtocol.METHOD_SERVER_DISCOVER -> McpResponse.of(result(id, discover()), 200);

				case McpProtocol.METHOD_TOOLS_LIST -> McpResponse.of(result(id, toolsList(params)), 200);
				case McpProtocol.METHOD_TOOLS_CALL -> toolsCall(context, id, params);

				case McpProtocol.METHOD_RESOURCES_LIST -> McpResponse.of(result(id, resourcesList(params)), 200);
				case McpProtocol.METHOD_RESOURCES_READ -> resourcesRead(context, id, params);

				case McpProtocol.METHOD_PROMPTS_LIST -> McpResponse.of(result(id, promptsList(params)), 200);
				case McpProtocol.METHOD_PROMPTS_GET -> promptsGet(context, id, params);

				// 長く流し続けるものなので、トランスポートに任せる（要件 F-MCP-13）
				case McpProtocol.METHOD_SUBSCRIPTIONS_LISTEN -> McpResponse.streaming();

				/*
				 * 知らないメソッドは 404。
				 * 仕様がこう決めているのは、古い HTTP+SSE のサーバーが返す 404 と
				 * 区別できるようにするためである（本文に JSON-RPC のエラーが入っているかで見る）。
				 */
				default -> McpResponse.of(McpErrors.of(id, McpErrors.METHOD_NOT_FOUND
					, "知らないメソッドです: " + method), 404);

			};

		} catch (McpPaging.McpPagingException ex) {

			// 読めないカーソルは -32602（仕様 SHOULD）
			return McpResponse.of(McpErrors.of(id, McpErrors.INVALID_PARAMS, ex.getMessage()), 200);

		}

	}

	// region server/discover

	/**
	 * サーバーの素性と対応している版
	 *
	 * <p>
	 * <b>仕様はこれを「サーバーは実装しなければならない」と定めている。</b>
	 * とくに stdio では、クライアントが<b>世代を見分けるのにこれを使う</b>——
	 * HTTP と違ってステータスコードが無いので、これに応えないサーバーは
	 * 「古い世代（{@code initialize} が要る）」と判断され、
	 * <b>jimble はそちらにも応えないので繋がらない</b>。
	 * </p>
	 *
	 * @return 結果
	 */
	private Data discover () {

		Data capabilities = new Data();

		// <b>空のものは出さない。</b>ツールを1つも持たないサーバーが「tools 対応」と名乗らない
		if (!registry.tools().isEmpty()) {
			capabilities.put("tools", new Data());
		}

		if (!registry.resources().isEmpty()) {
			capabilities.put("resources", new Data());
		}

		if (!registry.prompts().isEmpty()) {
			capabilities.put("prompts", new Data());
		}

		Data serverInfo = new Data();
		serverInfo.put("name", McpConf.name());
		serverInfo.put("version", McpConf.version());

		Data meta = new Data();
		meta.put(McpProtocol.META_SERVER_INFO, serverInfo);

		Data result = new Data();
		result.put("resultType", McpProtocol.RESULT_TYPE_COMPLETE);
		result.put("supportedVersions", List.of(McpProtocol.version()));
		result.put("capabilities", capabilities);
		result.put("_meta", meta);

		String instructions = McpConf.instructions();

		if (!instructions.isEmpty()) {
			result.put("instructions", instructions);
		}

		return result;

	}

	// endregion

	// region ツール

	/**
	 * ツールの一覧
	 *
	 * @param params 引数（cursor）
	 * @return 一覧
	 * @throws McpPaging.McpPagingException 読めないカーソル
	 */
	private Data toolsList (Data params) throws McpPaging.McpPagingException {

		List<Data> list = new ArrayList<>();

		registry.checkSchemas();

		for (Map.Entry<String, Supplier<McpTool>> entry : registry.tools().entrySet()) {

			McpTool tool = entry.getValue().get();

			Data data = new Data();
			data.put("name", entry.getKey());

			if (tool.title() != null) {
				data.put("title", tool.title());
			}

			data.put("description", tool.description());
			data.put("inputSchema", tool.inputSchema().toData());

			if (tool.outputSchema() != null) {
				data.put("outputSchema", tool.outputSchema().toData());
			}

			list.add(data);

		}

		return page("tools", list, params);

	}

	/**
	 * ツールを実行する
	 *
	 * @param context	コンテキスト
	 * @param id		要求の識別子
	 * @param params	引数
	 * @return 応答
	 * @throws Exception どうしようもない失敗
	 */
	private McpResponse toolsCall (WebContext context, Object id, Data params) throws Exception {

		String name = params.getStringOptional("name");

		registry.checkSchemas();

		Supplier<McpTool> supplier = registry.tools().get(name);

		if (supplier == null) {
			/*
			 * 知らないツールは「プロトコルのエラー」。
			 * isError で返すと、モデルは存在しないツールを呼び直す。
			 */
			return McpResponse.of(McpErrors.of(id, McpErrors.INVALID_PARAMS, "知らないツールです: " + name), 200);
		}

		// 呼ばれるたびに1つ作る（原則3）
		McpTool tool = supplier.get();

		boolean validates = McpConf.validateInput() && tool.validatesInput();

		Object given = params.get("arguments");

		if (validates && given != null && !(given instanceof Map<?, ?>)) {
			// 要求の形そのものが仕様に合わない（引数の中身の間違いではない）
			return McpResponse.of(McpErrors.of(id, McpErrors.INVALID_PARAMS
				, "arguments は JSON のオブジェクトにしてください"), 200);
		}

		Data arguments = params.findData("arguments").orElseGet(Data::new);

		String invalid = validates
			? inputViolations(tool.inputSchema(), arguments)
			: missingRequired(tool, arguments);

		if (invalid != null) {
			/*
			 * 引数の間違いは「モデルが直せる」種類なので、
			 * プロトコルのエラーではなく isError で返す。ツールは呼ばない。
			 */
			return McpResponse.of(result(id, ToolResult.error(invalid).toData()), 200);
		}

		try {

			Data called = tool.call(context, arguments).toData();

			return McpResponse.of(result(id, checkOutput(name, tool.outputSchema(), called)), 200);

		} catch (Exception ex) {

			/*
			 * ツールが例外を投げた。
			 * 中身は外に出さない（何が動いているか教えることになる）。
			 * ログには残す。
			 */
			Log.error(ex, "ツールの実行に失敗しました: " + name);

			return McpResponse.of(result(id, ToolResult.error(
				"ツールの実行に失敗しました: " + name).toData()), 200);

		}

	}

	/**
	 * 引数の、宣言に合わないところ
	 *
	 * @param schema	宣言
	 * @param arguments	引数
	 * @return	モデルに返す文。合っていれば null
	 */
	private static String inputViolations (JsonSchema schema, Data arguments) {

		// 1つ多く集めて、上限を超えたかどうかを知る
		List<SchemaViolation> violations = schema.validate(arguments, MAX_VIOLATIONS + 1);

		return violations.isEmpty() ? null
			: "引数が正しくないので、ツールは実行していません。次を直して呼び直してください:\n" + lines(violations);

	}

	private static String lines (List<SchemaViolation> violations) {

		StringBuilder text = new StringBuilder();

		for (SchemaViolation violation : violations.subList(0, Math.min(violations.size(), MAX_VIOLATIONS))) {
			text.append("- ").append(violation).append('\n');
		}

		if (violations.size() > MAX_VIOLATIONS) {
			text.append("- ほかにもあります（先頭の %d 件だけ出しています）\n".formatted(MAX_VIOLATIONS));
		}

		return text.toString().stripTrailing();

	}

	/**
	 * 成功した結果を {@code outputSchema} と照らす
	 *
	 * @param name		ツールの名前
	 * @param schema	宣言。無ければ null
	 * @param called	ツールの結果
	 * @return	返す結果
	 */
	private static Data checkOutput (String name, JsonSchema schema, Data called) {

		McpConf.OutputCheck check = McpConf.validateOutput();

		// 失敗（isError）は宣言の対象ではない
		if (schema == null || check == McpConf.OutputCheck.off || called.getBoolean("isError")) {
			return called;
		}

		String mismatch = outputViolations(schema, called.get("structuredContent"));

		if (mismatch == null) {
			return called;
		}

		String message = "ツール %s の結果が outputSchema と違います:\n%s".formatted(name, mismatch);

		if (check == McpConf.OutputCheck.warn) {
			Log.warn(message);
			return called;
		}

		Log.error(message);

		// もう動いたあとなので、「直して呼び直す」と読ませない（副作用が2度起きる）
		return ToolResult.error("ツール %s は実行されましたが、結果の形がサーバーの宣言と違うため返せません。サーバー側の間違いなので、呼び直しても直りません"
			.formatted(name)).toData();

	}

	private static String outputViolations (JsonSchema schema, Object structured) {

		if (structured == null) {
			return "- structuredContent がありません。ToolResult の structured(...) で付けてください";
		}

		List<SchemaViolation> violations;

		try {
			// 日付や列挙も入りうるので、相手に届く JSON にしてから見る
			Data sent = McpJson.read(new Data().putData("value", structured).getJsonString());
			violations = schema.validate(sent.get("value"), MAX_VIOLATIONS + 1);
		} catch (RuntimeException ex) {
			return "- 結果を JSON にして確かめられませんでした: " + ex;
		}

		return violations.isEmpty() ? null : lines(violations);

	}

	/**
	 * 足りない必須の引数（引数を確かめないときの、3.5 までと同じ見方）
	 *
	 * @param tool		ツール
	 * @param arguments	引数
	 * @return	足りなければ内容。足りていれば null
	 */
	private static String missingRequired (McpTool tool, Data arguments) {

		List<String> missing = new ArrayList<>();

		for (String name : tool.inputSchema().requiredNames()) {
			if (!arguments.containsKey(name) || arguments.get(name) == null) {
				missing.add(name);
			}
		}

		if (missing.isEmpty()) {
			return null;
		}

		// まとめて言う（要件 F-U-03 / F-X-05 と同じ考え方）
		return "必須の引数がありません: " + String.join(", ", missing);

	}

	// endregion

	// region リソース

	/**
	 * リソースの一覧
	 *
	 * @param params 引数（cursor）
	 * @return 一覧
	 * @throws McpPaging.McpPagingException 読めないカーソル
	 */
	private Data resourcesList (Data params) throws McpPaging.McpPagingException {

		List<Data> list = new ArrayList<>();

		for (Map.Entry<String, Supplier<McpResource>> entry : registry.resources().entrySet()) {

			McpResource resource = entry.getValue().get();

			Data data = new Data();
			data.put("uri", entry.getKey());
			data.put("name", resource.title() == null ? entry.getKey() : resource.title());
			data.put("description", resource.description());
			data.put("mimeType", resource.mimeType());

			list.add(data);

		}

		return page("resources", list, params);

	}

	/**
	 * リソースを読む
	 *
	 * @param context	コンテキスト
	 * @param id		要求の識別子
	 * @param params	引数
	 * @return 応答
	 * @throws Exception どうしようもない失敗
	 */
	private McpResponse resourcesRead (WebContext context, Object id, Data params) throws Exception {

		String uri = params.getStringOptional("uri");

		Supplier<McpResource> supplier = registry.resources().get(uri);

		if (supplier == null) {
			return McpResponse.of(McpErrors.of(id, McpErrors.INVALID_PARAMS, "知らないリソースです: " + uri), 200);
		}

		McpResource resource = supplier.get();

		Data contents = resource.toContents(uri, resource.read(context, uri));
		cacheable(contents);

		return McpResponse.of(result(id, contents), 200);

	}

	// endregion

	// region プロンプト

	/**
	 * プロンプトの一覧
	 *
	 * @param params 引数（cursor）
	 * @return 一覧
	 * @throws McpPaging.McpPagingException 読めないカーソル
	 */
	private Data promptsList (Data params) throws McpPaging.McpPagingException {

		List<Data> list = new ArrayList<>();

		for (Map.Entry<String, Supplier<McpPrompt>> entry : registry.prompts().entrySet()) {

			McpPrompt prompt = entry.getValue().get();

			List<Data> arguments = new ArrayList<>();
			for (McpPrompt.Argument argument : prompt.arguments()) {
				arguments.add(argument.toData());
			}

			Data data = new Data();
			data.put("name", entry.getKey());
			data.put("description", prompt.description());
			data.put("arguments", arguments);

			list.add(data);

		}

		return page("prompts", list, params);

	}

	/**
	 * プロンプトを取る
	 *
	 * @param context	コンテキスト
	 * @param id		要求の識別子
	 * @param params	引数
	 * @return 応答
	 * @throws Exception どうしようもない失敗
	 */
	private McpResponse promptsGet (WebContext context, Object id, Data params) throws Exception {

		String name = params.getStringOptional("name");

		Supplier<McpPrompt> supplier = registry.prompts().get(name);

		if (supplier == null) {
			return McpResponse.of(McpErrors.of(id, McpErrors.INVALID_PARAMS, "知らないプロンプトです: " + name), 200);
		}

		McpPrompt prompt = supplier.get();
		Data arguments = params.findData("arguments").orElseGet(Data::new);

		return McpResponse.of(result(id
			, McpPrompt.toResult(prompt.description(), prompt.get(context, arguments))), 200);

	}

	// endregion

	// region 組み立て

	/**
	 * 一覧を1ページぶんにして結果にする（要件 F-MCP-14）
	 *
	 * @param key		一覧のキー（{@code tools} など）
	 * @param all		全部
	 * @param params	引数（cursor）
	 * @return 結果
	 * @throws McpPaging.McpPagingException 読めないカーソル
	 */
	private static Data page (String key, List<Data> all, Data params) throws McpPaging.McpPagingException {

		McpPaging.Page page = McpPaging.of(all, params.getStringOptional("cursor"));

		Data result = new Data();
		result.put("resultType", McpProtocol.RESULT_TYPE_COMPLETE);
		result.put(key, page.items());

		if (page.nextCursor() != null) {
			result.put("nextCursor", page.nextCursor());
		}

		cacheable(result);

		return result;

	}

	/**
	 * キャッシュの目安を付ける（要件 D-184 / 仕様 CacheableResult）
	 *
	 * <p>
	 * <b>2026-07-28 では、{@code tools/list} / {@code prompts/list} / {@code resources/list} /
	 * {@code resources/read} の結果に {@code ttlMs} と {@code cacheScope} が必須である。</b>
	 * 欠けていると、クライアントによっては<b>一覧そのものを捨てる</b>
	 * （Claude Code は「tools fetch failed」でツールが1つも使えなくなる）。
	 * </p>
	 *
	 * <h4>値の決め方</h4>
	 * <ul>
	 *   <li>{@code ttlMs} は <b>0</b>（すぐ古くなる = 要るたびに取り直してよい）。
	 *       付けなかったときにクライアントが仮定する値と同じなので、<b>今までの動きが変わらない</b>。
	 *       ツールとプロンプトの一覧は動いているあいだ変わらないが、
	 *       <b>配備し直せば変わるのに {@code list_changed} を出さない</b>（{@link McpNotify}）ので、
	 *       正の値を出すとクライアントは古い一覧を持ち続ける</li>
	 *   <li>{@code cacheScope} は <b>{@code private}</b>。{@code resources/read} の中身は
	 *       {@link WebContext}（ログイン中の人）次第で変わりうるし、一覧も
	 *       <b>アプリが認証の奥に置いているかを jimble は知らない</b>。
	 *       {@code public} にすると、共有の中継が<b>別の人にそのまま返してよい</b>ことになる。
	 *       {@code ttlMs} が 0 なので、{@code private} にして失うものは無い</li>
	 * </ul>
	 *
	 * <p>
	 * <b>既に入っていれば触らない。</b>{@link McpResource#toContents} を差し替えて
	 * 自分で入れたもの（中身が変わらないリソースに正の {@code ttlMs} など）を尊重する。
	 * </p>
	 *
	 * @param result	結果
	 */
	static void cacheable (Data result) {

		if (result == null) {
			return;
		}

		result.putIfAbsent(McpProtocol.RESULT_TTL_MS, 0L);
		result.putIfAbsent(McpProtocol.RESULT_CACHE_SCOPE, McpProtocol.CACHE_SCOPE_PRIVATE);

	}

	/**
	 * 成功の応答を組み立てる
	 *
	 * @param id		要求の識別子
	 * @param result	結果
	 * @return	応答
	 */
	static Data result (Object id, Data result) {

		Data response = new Data();
		response.put("jsonrpc", McpProtocol.JSONRPC_VERSION);
		response.put("id", id);
		response.put("result", result);

		return response;

	}

	// endregion

}
