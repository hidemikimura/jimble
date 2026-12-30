package io.jimble.gradle.ai.check;

import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 設定ファイル（HOCON）の規則（J2xx）
 */
public final class ConfRules {

	/* J201: 環境変数らしい名前を ? なしで参照している */
	private static final Pattern ENV_WITHOUT_Q = Pattern.compile("\\$\\{([A-Z][A-Z0-9_]*)\\}");

	/* HOCON の代入（key = value / key : value / key { ） */
	private static final Pattern CONF_ASSIGN = Pattern.compile("^\\s*([A-Za-z0-9_.\\-\"]+)\\s*(=|:|\\+=)\\s*(.*)$");

	/* HOCON のブロックの開始（key {） */
	private static final Pattern CONF_BLOCK = Pattern.compile("^\\s*([A-Za-z0-9_.\\-\"]+)\\s*\\{\\s*$");

	private ConfRules () {
	}

	/**
	 * 見る
	 *
	 * @param conf		設定
	 * @param report	報告の口
	 */
	public static void check (List<SourceText> conf, Report report) {

		checkTrustProxy(conf, report);
		conf.forEach(file -> checkFile(file, report));

	}

	/**
	 * J204：{@code server.trust_proxy = true} なのに、{@code server.trusted_proxies} も {@code server.client_ip_header} も無いかを見る
	 *
	 * <p>
	 * 書かなければ {@code X-Forwarded-For} の右端（直前の中継が見た相手）を送り元とする。中継が1段なら正しいが、
	 * CDN とロードバランサのように2段以上あると、<b>全員が手前の中継の IP に見え</b>、{@code RateLimit.perIp} が全員を1人として数える。
	 * Cloudflare の後ろなら {@code client_ip_header} を書く。
	 * </p>
	 */
	private static void checkTrustProxy (List<SourceText> conf, Report report) {

		String all = conf.stream().map(SourceText::raw).collect(Collectors.joining("\n"));

		if (all.contains("trusted_proxies") || all.contains("client_ip_header")) {
			return;
		}

		Pattern trust = Pattern.compile("^\\s*(?:server\\s*\\.\\s*)?trust_proxy\\s*[=:]\\s*true\\b");

		for (SourceText file : conf) {

			List<String> lines = file.lines();

			for (int i = 0; i < lines.size(); i++) {
				if (trust.matcher(stripConfComment(lines.get(i))).find()) {
					report.add("J204", Level.WARN, file, i + 1
						, "server.trust_proxy = true なのに、server.trusted_proxies も server.client_ip_header も無い。送り元は X-Forwarded-For の右端（直前の中継が見た相手）になるので、中継が2段以上（CDN とロードバランサなど）あると、全員が手前の中継の IP に見える（RateLimit.perIp が全員を1人として数える）"
						, "中継が2段以上なら server.trusted_proxies に中継の範囲（IP / CIDR）を書く。Cloudflare の後ろなら server.client_ip_header = \"CF-Connecting-IP\"。中継が1段だけなら、このままでよい（# jimble-check:ignore J204）"
						, JimbleChecker.DOCS + "server.md");
				}
			}

		}

	}

	/**
	 * 設定ファイルを見る
	 *
	 * @param file		ファイル
	 * @param report	報告の口
	 */
	private static void checkFile (SourceText file, Report report) {

		Path path = file.path();
		List<String> lines = file.lines();

		Deque<String> blocks = new ArrayDeque<>();
		Map<String, Integer> envOnly = new HashMap<>();

		for (int i = 0; i < lines.size(); i++) {

			String line = stripConfComment(lines.get(i));
			int lineNo = i + 1;

			// J201
			Matcher env = ENV_WITHOUT_Q.matcher(line);
			while (env.find()) {
				report.add("J201", Level.WARN, file, lineNo
					, "${%s} に ? が無い。環境変数が無い環境（手元・テスト）では起動時に落ちる".formatted(env.group(1))
					, "既定の行を先に書き、あとに ${?%s} の行を置く（2行組）".formatted(env.group(1))
					, JimbleChecker.DOCS + "config.md");
			}

			Matcher block = CONF_BLOCK.matcher(line);
			if (block.matches()) {
				blocks.push(unquote(block.group(1)));
				continue;
			}

			if (line.trim().equals("}")) {
				if (!blocks.isEmpty()) {
					blocks.pop();
				}
				continue;
			}

			Matcher assign = CONF_ASSIGN.matcher(line);
			if (!assign.matches() || assign.group(3).trim().equals("{")) {
				if (assign.matches()) {
					blocks.push(unquote(assign.group(1)));
				}
				continue;
			}

			String key = fullKey(blocks, unquote(assign.group(1)));
			String value = assign.group(3).trim();

			// J203: 本番も読むファイルで cookie.secure = false
			if (key.equals("cookie.secure") && value.equals("false") && !localOnly(path)) {
				report.add("J203", Level.WARN, file, lineNo
					, "%s に cookie.secure = false がある。環境別のファイルは include \"application.conf\" で共通の設定を読むので、本番もそのまま引き継ぎ、セッションや CSRF の Cookie が http でも送られる".formatted(path.getFileName())
					, "cookie { secure = false } は conf/application.local.conf（1行目に include \"application.conf\"）にだけ書く"
					, JimbleChecker.DOCS + "config.md");
			}

			// J205: TCP_NODELAY を外している（分けて書く応答が、同じ接続の 2 回目から約 40ms ずつ遅れる）
			if (key.equals("server.tcp_no_delay") && value.equals("false")) {
				report.add("J205", Level.WARN, file, lineNo
					, "server.tcp_no_delay = false がある。outputStream() へ分けて書く応答（chunked。HTML・SSE など）が、同じ接続の 2 回目から 1 回ごとに約 40ms 遅れる（Nagle と遅延 ACK。nginx の後ろでも起きる）"
					, "この行を消す（既定は true）。Nagle に頼りたい特別な場合だけ残す（# jimble-check:ignore J205）"
					, JimbleChecker.DOCS + "server.md");
			}

			if (value.startsWith("${?")) {
				envOnly.put(key, lineNo);
			} else if (envOnly.containsKey(key)) {
				// J202: ${?X} のあとに値を書き直している
				report.add("J202", Level.ERROR, file, lineNo
					, "%s が ${?...} の行（%d 行目）のあとで書き直されている。あとの行が必ず勝つので、環境変数が効かない".formatted(key, envOnly.get(key))
					, "既定の行を先に、${?...} の行をあとに置く"
					, JimbleChecker.DOCS + "config.md");
				envOnly.remove(key);
			}

		}

	}

	/**
	 * 手元（とテスト）でしか読まない設定ファイルか
	 *
	 * @param path	ファイル
	 * @return	{@code application.local.conf} / {@code application.dbtest.conf} など
	 */
	public static boolean localOnly (Path path) {

		String name = path.getFileName().toString();

		Matcher env = Pattern.compile("^application\\.([A-Za-z0-9_-]+)\\.conf$").matcher(name);

		if (!env.matches()) {
			// application.conf（どの環境も読む）と、そのほかの名前は手元のものとみなさない
			return !name.equals("application.conf") && !name.startsWith("application");
		}

		return Set.of("local", "dev", "development", "test", "dbtest", "pgtest").contains(env.group(1).toLowerCase(Locale.ROOT));

	}

	/**
	 * ブロックを含めたキー
	 *
	 * @param blocks	開いているブロック（内側が先頭）
	 * @param key		キー
	 * @return	キー
	 */
	private static String fullKey (Deque<String> blocks, String key) {

		List<String> parts = new ArrayList<>(blocks);
		Collections.reverse(parts);
		parts.add(key);

		return String.join(".", parts);

	}

	/**
	 * 設定のコメントを落とす（# と //。文字列の中は見ない）
	 *
	 * @param line	行
	 * @return	行
	 */
	private static String stripConfComment (String line) {

		boolean quoted = false;

		for (int i = 0; i < line.length(); i++) {

			char c = line.charAt(i);

			if (c == '"') {
				quoted = !quoted;
			} else if (!quoted && (c == '#' || (c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '/'))) {
				return line.substring(0, i);
			}

		}

		return line;

	}

	/**
	 * 引用符を外す
	 *
	 * @param key	キー
	 * @return	キー
	 */
	private static String unquote (String key) {

		return key.replace("\"", "");

	}

}
