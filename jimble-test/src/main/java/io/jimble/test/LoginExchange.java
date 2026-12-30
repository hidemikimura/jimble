package io.jimble.test;

import io.jimble.util.convertor.UploadFile;
import io.jimble.web.auth.Auth;
import io.jimble.web.auth.Principal;
import io.jimble.web.context.WebContext;
import io.jimble.web.cookie.Cookie;
import io.jimble.web.http.RequestSource;
import io.jimble.web.http.ResponseSink;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * HTTP を通さずに {@link Auth#login} を呼び、できた Cookie を取り出す
 *
 * <p>
 * <b>本体に口を足していない。</b>使っているのは公開 API だけで、セッションの保存と署名は本番と同じ部品が行う。
 * サーバーとは設定（署名の鍵・セッションの置き場）を共有しているので、できた Cookie はそのまま通る。
 * </p>
 */
final class LoginExchange {

	private LoginExchange () {
	}

	/**
	 * ログインして、書かれた Cookie を返す
	 *
	 * @param url		サーバーの URL
	 * @param cookies	いま持っている Cookie（ほかの種別のログインを残すため）
	 * @param principal	利用者
	 * @param realm		種別
	 * @return	{@code Set-Cookie} の値
	 */
	static List<String> login (String url, Map<String, String> cookies, Principal principal, String realm) {

		try (WebContext context = new WebContext(new Source(URI.create(url), cookies), new Sink())) {

			if (!context.session().isAvailable()) {
				throw new IllegalStateException("session.store = none なので、ログイン済みにできません。テストの設定で db / redis / cookie のどれかにしてください"
					+ TestEnv.SEE);
			}

			context.run(() -> Auth.login(context, principal, realm));

			return context.cookies().pending().values().stream().map(Cookie::toSetCookie).toList();

		}

	}

	/** 何も送られてこない GET */
	private record Source(URI uri, Map<String, String> cookies) implements RequestSource {

		@Override public String method () { return "GET"; }
		@Override public String rawPath () { return "/"; }
		@Override public String path () { return "/"; }
		@Override public String url () { return uri + "/"; }
		@Override public String protocol () { return "HTTP/1.1"; }
		@Override public String scheme () { return "http"; }
		@Override public String host () { return uri.getHost(); }
		@Override public int port () { return uri.getPort(); }
		@Override public String remoteAddress () { return "127.0.0.1"; }
		@Override public String query () { return ""; }
		@Override public Map<String, String> headers () { return Map.of(); }
		@Override public Map<String, List<String>> queryParams () { return Map.of(); }
		@Override public Map<String, List<String>> formParams () { return Map.of(); }
		@Override public List<UploadFile> files () { return List.of(); }
		@Override public String bodyText (Charset charset) { return ""; }

	}

	/** 捨てるだけの出力口 */
	private static final class Sink implements ResponseSink {

		@Override public boolean isSent () { return false; }
		@Override public void status (int statusCode) { }
		@Override public void header (String name, String value) { }
		@Override public void addHeader (String name, String value) { }
		@Override public void send () { }
		@Override public void send (String text) { }
		@Override public void send (byte[] body) { }
		@Override public void send (InputStream stream, long contentLength) { }
		@Override public void sendFile (Path path, String fileName) { }
		@Override public OutputStream outputStream () { return OutputStream.nullOutputStream(); }

	}

}
