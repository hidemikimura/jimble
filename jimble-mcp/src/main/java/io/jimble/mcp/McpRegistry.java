package io.jimble.mcp;

import io.jimble.mcp.prompt.McpPrompt;
import io.jimble.mcp.resource.McpResource;
import io.jimble.mcp.schema.JsonSchema;
import io.jimble.mcp.tool.McpTool;
import io.jimble.mcp.tool.RouteTool;
import io.jimble.util.log.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * このサーバーが公開しているもの
 *
 * <p>
 * <b>明示登録だけ。</b>アノテーションもクラスパスの走査も使わない
 * （原則2 / NF-P-03。バッチの F-B-09、MQ の F-M-07 と同じ）。
 * <b>{@link McpController} を上から読めば、何を公開しているかが全部分かる。</b>
 * </p>
 *
 * <p>
 * 順序は<b>登録した順</b>を保つ（{@link LinkedHashMap}）。
 * 仕様は「同じ並びで返すこと」を勧めている。
 * 並びが揺れるとクライアントのキャッシュが効かず、
 * モデルに渡すプロンプトのキャッシュも当たらなくなる。
 * </p>
 */
public final class McpRegistry {

	/* ツール */
	private final Map<String, Supplier<McpTool>> tools = new LinkedHashMap<>();

	/* ツールごとの、宣言のおかしいところ */
	private final Map<String, List<String>> schemaProblems = new LinkedHashMap<>();

	/* まだ宣言を見ていないもの */
	private final Map<String, Supplier<McpTool>> unchecked = new ConcurrentSkipListMap<>();

	private final ReentrantLock lock = new ReentrantLock();

	/* リソース */
	private final Map<String, Supplier<McpResource>> resources = new LinkedHashMap<>();

	/* プロンプト */
	private final Map<String, Supplier<McpPrompt>> prompts = new LinkedHashMap<>();

	/**
	 * ツールを足す
	 *
	 * <p>
	 * 書いてあるのに効かない条件があれば、<b>最初に一覧か呼び出しが来たとき</b>に WARN を出す（D-319）。
	 * 登録ではツールを作らない（3.5 までと同じ。DB などの用意より先に登録できる）。
	 * {@code mcp.strict_schema = true} なら、ここで1つ作って確かめ、間違いがあれば例外にする。
	 * </p>
	 *
	 * @param name		名前
	 * @param supplier	作るもの
	 */
	public void tool (String name, Supplier<McpTool> supplier) {

		check(name);

		if (tools.putIfAbsent(name, supplier) != null) {
			throw new IllegalStateException("同じ名前のツールが登録されています: " + name);
		}

		// RouteTool はアプリのコードを動かさずに作れるので、起動時に知らせる
		if (McpConf.strictSchema() || supplier instanceof RouteTool) {
			checkSchema(name, supplier);
		} else {
			unchecked.put(name, supplier);
		}

	}

	/** まだ見ていないツールの宣言を見る（最初に使うときに1度だけ） */
	void checkSchemas () {

		if (unchecked.isEmpty()) {
			return;
		}

		lock.lock();
		try {
			for (Map.Entry<String, Supplier<McpTool>> entry : unchecked.entrySet()) {
				checkSchema(entry.getKey(), entry.getValue());
				unchecked.remove(entry.getKey());
			}
		} finally {
			lock.unlock();
		}

	}

	/* 宣言のおかしいところを、呼ばれる前に知らせる */
	private void checkSchema (String name, Supplier<McpTool> supplier) {

		List<String> problems;

		try {
			problems = problemsOf(supplier);
		} catch (RuntimeException | LinkageError ex) {
			/*
			 * 作れないツールがあっても、ほかのツールは使えるようにする。
			 * 厳しくするなら「確かめられなかった」も通さない
			 */
			if (McpConf.strictSchema()) {
				throw new IllegalStateException("ツール %s の宣言を確かめられませんでした".formatted(name), ex);
			}
			Log.warn("ツール %s の宣言を確かめられませんでした: %s".formatted(name, ex));
			return;
		}

		if (problems.isEmpty()) {
			return;
		}

		schemaProblems.put(name, problems);

		String message = "ツール %s の宣言に、書いたとおりに効かないところがあります:\n  %s"
			.formatted(name, String.join("\n  ", problems));

		if (McpConf.strictSchema()) {
			throw new IllegalStateException(message);
		}

		Log.warn(message);

	}

	private static List<String> problemsOf (Supplier<McpTool> supplier) {

		McpTool tool = supplier.get();
		List<String> problems = new ArrayList<>();

		for (String problem : tool.inputSchema().problems()) {
			problems.add("inputSchema " + problem);
		}

		JsonSchema output = tool.outputSchema();

		if (output != null) {
			for (String problem : output.problems()) {
				problems.add("outputSchema " + problem);
			}
		}

		if (supplier instanceof RouteTool route) {
			for (String variable : route.undeclaredPathVariables()) {
				problems.add("inputSchema %s: パスの {%s} が input(...) にありません".formatted(variable, variable));
			}
		}

		return List.copyOf(problems);

	}

	/**
	 * ツールの宣言のうち、書いたとおりに効かないところ
	 *
	 * <p>
	 * テストで空であることを確かめておくと、文字列の長さのつもりで書いた {@code max(100)} のような思い違いに気づける。
	 * </p>
	 *
	 * <pre>
	 * assertEquals(Map.of(), new BlogMcp().registry().schemaProblems());
	 * </pre>
	 *
	 * @return	ツールの名前と内容。無ければ空
	 * @since 3.6.0
	 */
	public Map<String, List<String>> schemaProblems () {

		checkSchemas();

		lock.lock();
		try {
			// 登録した順に並べる（見た順ではなく）
			Map<String, List<String>> ordered = new LinkedHashMap<>();
			for (String name : tools.keySet()) {
				if (schemaProblems.containsKey(name)) {
					ordered.put(name, schemaProblems.get(name));
				}
			}
			return Collections.unmodifiableMap(ordered);
		} finally {
			lock.unlock();
		}

	}

	/**
	 * リソースを足す
	 *
	 * @param uri		URI
	 * @param supplier	作るもの
	 */
	public void resource (String uri, Supplier<McpResource> supplier) {

		if (resources.putIfAbsent(uri, supplier) != null) {
			throw new IllegalStateException("同じ URI のリソースが登録されています: " + uri);
		}

	}

	/**
	 * プロンプトを足す
	 *
	 * @param name		名前
	 * @param supplier	作るもの
	 */
	public void prompt (String name, Supplier<McpPrompt> supplier) {

		if (prompts.putIfAbsent(name, supplier) != null) {
			throw new IllegalStateException("同じ名前のプロンプトが登録されています: " + name);
		}

	}

	/**
	 * ツール
	 *
	 * @return	ツール
	 */
	public Map<String, Supplier<McpTool>> tools () {

		return Collections.unmodifiableMap(tools);

	}

	/**
	 * リソース
	 *
	 * @return	リソース
	 */
	public Map<String, Supplier<McpResource>> resources () {

		return Collections.unmodifiableMap(resources);

	}

	/**
	 * プロンプト
	 *
	 * @return	プロンプト
	 */
	public Map<String, Supplier<McpPrompt>> prompts () {

		return Collections.unmodifiableMap(prompts);

	}

	/**
	 * 名前を確かめる
	 *
	 * <p>
	 * 仕様が勧める形（英数字と {@code _ - .}、1〜128 文字）から外れていたら止める。
	 * <b>登録した時点で止める</b>のが要点である。
	 * 実行時に弾くと、クライアントによって使えたり使えなかったりする。
	 * </p>
	 *
	 * @param name	名前
	 */
	private static void check (String name) {

		if (name == null || name.isEmpty() || name.length() > 128) {
			throw new IllegalArgumentException("ツール名は1〜128文字にしてください: " + name);
		}

		if (!name.matches("[A-Za-z0-9_.-]+")) {
			throw new IllegalArgumentException(
				"ツール名に使えるのは英数字と _ - . だけです: " + name);
		}

	}

}
