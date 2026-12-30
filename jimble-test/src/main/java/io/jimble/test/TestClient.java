package io.jimble.test;

import io.jimble.util.json.Dson;
import io.jimble.web.auth.Principal;
import io.jimble.web.csrf.Csrf;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * テストのクライアント（ブラウザ1つぶん）
 *
 * <p>{@link TestServer#client()} で作る。Cookie を持ち回り、<b>リダイレクトは追わない</b>（302 をそのまま見られる）。</p>
 *
 * <pre>{@code
 * TestClient client = server.client();
 * client.csrfFrom("/requests/new");
 * TestResponse res = client.postForm("/requests", "kind", "travel", "amount", "3000");
 * }</pre>
 */
public final class TestClient {

	/** 応答を待つ時間 */
	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

	/** {@code <input>} と {@code <meta>} のタグ */
	private static final Pattern TAG = Pattern.compile("<(?:input|meta)\\b[^>]*>", Pattern.CASE_INSENSITIVE);

	/** タグの属性 */
	private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");

	private final HttpClient http;

	private final String url;

	private final CookieJar cookies = new CookieJar();

	private final Map<String, String> headers = new LinkedHashMap<>();

	/* 送る CSRF のトークン。無ければ空文字 */
	private String csrfToken = "";

	TestClient (HttpClient http, String url) {

		this.http = http;
		this.url = url;

	}

	// region 送る

	/**
	 * GET する
	 *
	 * @param path	パス（{@code /} から。クエリも付けられる）
	 * @return	応答
	 */
	public TestResponse get (String path) {

		return exchange("GET", path, null, "");

	}

	/**
	 * フォームを POST する
	 *
	 * @param path	パス
	 * @param pairs	名前と値を交互に（{@code "kind", "travel", "items[0][name]", "宿"}）
	 * @return	応答
	 */
	public TestResponse postForm (String path, String...pairs) {

		if (pairs.length % 2 != 0) {
			throw new IllegalArgumentException("名前と値を交互に並べてください（%d 個あります）".formatted(pairs.length));
		}

		StringJoiner form = new StringJoiner("&");

		for (int i = 0; i < pairs.length; i += 2) {
			form.add(encode(pairs[i]) + "=" + encode(pairs[i + 1]));
		}

		return exchange("POST", path, "application/x-www-form-urlencoded", form.toString());

	}

	/**
	 * JSON を POST する
	 *
	 * @param path	パス
	 * @param body	中身（{@code Map}・{@code Data}・{@code List}・record など）
	 * @return	応答
	 */
	public TestResponse postJson (String path, Object body) {

		return send("POST", path, "application/json", Dson.encodes(body));

	}

	/**
	 * 本文なしで送る（{@code DELETE} など）
	 *
	 * @param method	メソッド
	 * @param path		パス
	 * @return	応答
	 */
	public TestResponse send (String method, String path) {

		return exchange(method, path, null, "");

	}

	/**
	 * 本文を付けて送る（{@code PUT}・{@code PATCH}・ほかの形の本文）
	 *
	 * @param method		メソッド
	 * @param path			パス
	 * @param contentType	{@code Content-Type}
	 * @param body			本文（UTF-8 で送る）
	 * @return	応答
	 */
	public TestResponse send (String method, String path, String contentType, String body) {

		return exchange(method, path, Objects.requireNonNull(contentType, "contentType"), Objects.requireNonNull(body, "body"));

	}

	// endregion

	// region 状態

	/**
	 * これから送るリクエスト全部に付けるヘッダを決める（{@code Authorization} など）
	 *
	 * @param name	名前
	 * @param value	値。null なら付けるのをやめる
	 * @return	自身
	 */
	public TestClient header (String name, String value) {

		if (value == null) {
			headers.remove(name);
		} else {
			headers.put(name, value);
		}

		return this;

	}

	/**
	 * 画面を開き、中の CSRF のトークンを読む
	 *
	 * <p>
	 * {@code <input name="csrf_token" value="...">} か {@code <meta name="csrf-token" content="...">} を探す。
	 * 読んだトークンは、このあとの POST などに {@code X-CSRF-Token} で付ける。
	 * <b>自動では読まない。</b>自動にすると、フォームへの書き忘れをテストが隠すため。
	 * </p>
	 *
	 * @param path	画面のパス
	 * @return	自身
	 * @throws AssertionError  画面にトークンが無いとき
	 */
	public TestClient csrfFrom (String path) {

		TestResponse page = get(path);
		Matcher tags = TAG.matcher(page.body());

		while (tags.find()) {

			Map<String, String> attributes = attributes(tags.group());
			String name = attributes.getOrDefault("name", "");

			String token = name.equals(Csrf.FORM_NAME) ? attributes.getOrDefault("value", "")
				: name.equals("csrf-token") ? attributes.getOrDefault("content", "") : "";

			if (!token.isEmpty()) {
				return csrfToken(token);
			}

		}

		throw new AssertionError("%s に CSRF のトークン（name=\"%s\"）がありません: %s".formatted(path, Csrf.FORM_NAME, page));

	}

	/**
	 * 送る CSRF のトークンを決める（トークンを JSON などで返すアプリ）
	 *
	 * @param token	トークン。空文字なら付けるのをやめる
	 * @return	自身
	 */
	public TestClient csrfToken (String token) {

		csrfToken = Objects.requireNonNull(token, "token");

		return this;

	}

	/**
	 * ログイン済みにする（種別なし）
	 *
	 * @param principal	利用者（{@code Principal.of(id, 名前, 役割)}）
	 * @return	自身
	 * @see #loginAs(Principal, String)
	 */
	public TestClient loginAs (Principal principal) {

		return loginAs(principal, "");

	}

	/**
	 * ログイン済みにする
	 *
	 * <p>
	 * ログインの画面を通さず、テストの側で {@code Auth.login} を呼んでセッションを作る。
	 * <b>パスワードも、利用者が実在するかも見ない。</b>「いまパスワードを入れた人」（{@code Auth.FULL_AUTH}）として入る。
	 * ログインそのものを確かめるテストでは使わないこと。
	 * </p>
	 *
	 * <p>種別を変えて続けて呼ぶと、両方でログインした状態になる。CSRF のトークンは忘れるので、要るならこのあとで {@link #csrfFrom} を呼ぶ。</p>
	 *
	 * @param principal	利用者
	 * @param realm		ログインの種別（{@code Auth.REALM}）。種別なしなら空文字
	 * @return	自身
	 * @throws IllegalStateException  環境が本番のとき。{@code session.store = none} のとき
	 */
	public TestClient loginAs (Principal principal, String realm) {

		TestEnv.refuseProduction("パスワード無しでログイン済みにするの");

		LoginExchange.login(url, cookies.forPath("/"), principal, realm).forEach(cookies::accept);
		csrfToken = "";

		return this;

	}

	// endregion

	// region 中身

	private TestResponse exchange (String method, String path, String contentType, String body) {

		URI uri = uri(path);
		HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT);

		request.method(method, contentType == null
			? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));

		if (contentType != null) {
			request.setHeader("Content-Type", contentType);
		}

		String cookie = cookies.header(uri.getPath());

		if (!cookie.isEmpty()) {
			request.setHeader("Cookie", cookie);
		}

		if (!csrfToken.isEmpty() && !Csrf.SAFE_METHODS.contains(method)) {
			request.setHeader(Csrf.HEADER_NAME, csrfToken);
		}

		headers.forEach(request::setHeader);

		TestResponse response = new TestResponse(send(request.build()));

		response.headers("Set-Cookie").forEach(cookies::accept);
		followRotation(response.header(Csrf.HEADER_NAME));

		return response;

	}

	/* ログインでトークンが作り直されたら差し替える（SPA と同じ）。まだ読んでいないなら、勝手に使い始めない */
	private void followRotation (String rotated) {

		if (!rotated.isEmpty() && !csrfToken.isEmpty()) {
			csrfToken = rotated;
		}

	}

	private HttpResponse<byte[]> send (HttpRequest request) {

		try {
			return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
		} catch (IOException ex) {
			throw new UncheckedIOException("%s %s を送れませんでした".formatted(request.method(), request.uri()), ex);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("%s %s の途中で割り込まれました".formatted(request.method(), request.uri()), ex);
		}

	}

	private URI uri (String path) {

		if (!path.startsWith("/")) {
			throw new IllegalArgumentException("パスは / から書いてください: " + path);
		}

		// 日本語のまま書かれたクエリを %xx にする
		return URI.create(URI.create(url + path).toASCIIString());

	}

	private static Map<String, String> attributes (String tag) {

		Map<String, String> result = new LinkedHashMap<>();
		Matcher matcher = ATTRIBUTE.matcher(tag);

		while (matcher.find()) {
			result.put(matcher.group(1).toLowerCase(java.util.Locale.ROOT), matcher.group(2) != null ? matcher.group(2) : matcher.group(3));
		}

		return result;

	}

	private static String encode (String value) {

		return URLEncoder.encode(value, StandardCharsets.UTF_8);

	}

	// endregion

}
