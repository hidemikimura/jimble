package io.jimble.test;

import io.jimble.util.data.Data;
import io.jimble.util.json.Dson;

import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 応答
 *
 * <p>
 * {@link #toString()} が状態コードと本文を返すので、{@code assertEquals(200, res.status(), res::toString)} と書くと、
 * 落ちたときに何が返ったかが見える。
 * </p>
 */
public final class TestResponse {

	/** {@link #toString()} に出す本文の長さの上限 */
	private static final int BODY_EXCERPT = 2000;

	private static final Pattern CHARSET = Pattern.compile("charset=\"?([^\\s;\"]+)", Pattern.CASE_INSENSITIVE);

	private final HttpResponse<byte[]> response;

	TestResponse (HttpResponse<byte[]> response) {

		this.response = response;

	}

	/**
	 * 状態コード
	 *
	 * @return	状態コード
	 */
	public int status () {

		return response.statusCode();

	}

	/**
	 * 本文（文字コードは {@code Content-Type} の charset。無ければ UTF-8）
	 *
	 * @return	本文
	 */
	public String body () {

		Matcher matcher = CHARSET.matcher(header("Content-Type"));

		return new String(response.body(), matcher.find() ? Charset.forName(matcher.group(1)) : StandardCharsets.UTF_8);

	}

	/**
	 * 本文のバイト列
	 *
	 * @return	本文（写し）
	 */
	public byte[] bytes () {

		return response.body().clone();

	}

	/**
	 * ヘッダ
	 *
	 * @param name	名前（大文字と小文字を区別しない）
	 * @return	値。無ければ空文字。同じ名前がいくつもあれば最初のもの
	 */
	public String header (String name) {

		return response.headers().firstValue(name).orElse("");

	}

	/**
	 * 同じ名前のヘッダを全部
	 *
	 * @param name	名前（大文字と小文字を区別しない）
	 * @return	値。無ければ空
	 */
	public List<String> headers (String name) {

		return response.headers().allValues(name);

	}

	/**
	 * リダイレクトの行き先（{@code Location}）
	 *
	 * @return	行き先。無ければ空文字
	 */
	public String location () {

		return header("Location");

	}

	/**
	 * 本文を JSON のオブジェクトとして読む
	 *
	 * @return	中身
	 * @throws AssertionError  JSON のオブジェクトではないとき（状態コードと本文を付ける）
	 */
	public Data json () {

		if (!body().stripLeading().startsWith("{")) {
			throw notJson(null);
		}

		try {
			return Dson.decodes(body(), Data.class);
		} catch (RuntimeException ex) {
			throw notJson(ex);
		}

	}

	private AssertionError notJson (Throwable cause) {

		return new AssertionError("本文が JSON のオブジェクトではありません: " + this, cause);

	}

	@Override
	public String toString () {

		String body = body();

		return "HTTP " + status() + " "
			+ (body.length() <= BODY_EXCERPT ? body : body.substring(0, BODY_EXCERPT) + "…（全 " + body.length() + " 文字）");

	}

}
