package io.jimble.web.server;

import io.helidon.http.HeaderName;
import io.helidon.http.HeaderNames;
import io.helidon.http.HeaderValues;
import io.helidon.http.Status;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import io.jimble.web.http.ResponseSink;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * helidon のレスポンスを包む
 *
 * <p><b>helidon の型を知っているのはこのクラスだけ。</b></p>
 */
final class HelidonResponseSink implements ResponseSink {

	/* helidon リクエスト */
	private final ServerRequest request;

	/* helidon レスポンス */
	private final ServerResponse response;

	/*
	 * 出力ストリームを取ったかどうか。
	 *
	 * helidon の isSent() は send(...) 系を呼んだときしか true にならず、
	 * outputStream() で書き出した場合は false のままになる。
	 * これを見ずにいると「まだ何も返していない」と判断されて、
	 * 後段が 204 やエラーを重ねて返そうとし、
	 * 「Cannot set response header after requesting output stream」で落ちる。
	 */
	private boolean streamed = false;

	/**
	 * コンストラクタ
	 *
	 * @param request	helidon リクエスト
	 * @param response	helidon レスポンス
	 */
	HelidonResponseSink (ServerRequest request, ServerResponse response) {

		this.request = request;
		this.response = response;

	}

	@Override
	public boolean isSent () {

		return streamed || response.isSent();

	}

	@Override
	public void status (int statusCode) {

		response.status(Status.create(statusCode));

	}

	@Override
	public void header (String name, String value) {

		response.header(HeaderNames.create(name), value);

	}

	@Override
	public void addHeader (String name, String value) {

		HeaderName headerName = HeaderNames.create(name);

		List<String> values = new ArrayList<>();
		if (response.headers().contains(headerName)) {
			values.addAll(response.headers().get(headerName).allValues());
		}
		values.add(value);

		response.header(HeaderValues.create(headerName, values));

	}

	/**
	 * 大きさを名乗らない本文（chunked）を読み終えずに返すなら、{@code Connection: close} を付ける
	 *
	 * <p>
	 * 残りが上限を超えていると、helidon は応答のあとで接続を閉じる（{@link LingeringHttp1Selector} が残りを読み捨てる）。
	 * 閉じると言わないと、相手は接続を使い回し、<b>次のリクエストまで読み捨ててしまう</b>。
	 * 残りの大きさは分からないので、chunked なら言う。
	 * </p>
	 */
	private void closeIfUnread () {

		if (request.headers().contains(HeaderNames.TRANSFER_ENCODING) && !request.content().consumed()) {
			response.header(HeaderValues.CONNECTION_CLOSE);
		}

	}

	@Override
	public void send () {

		closeIfUnread();
		response.send();

	}

	@Override
	public void send (String text) {

		closeIfUnread();
		// 長さは文字数で見る（1KB の境目を決めるだけなので、バイト数でなくてよい）
		ScopedValue.where(SelectiveContentEncoding.ENCODE, compressible(text == null ? 0 : text.length()))
			.run(() -> response.send(text));

	}

	@Override
	public void send (byte[] body) {

		closeIfUnread();
		ScopedValue.where(SelectiveContentEncoding.ENCODE, compressible(body == null ? 0 : body.length))
			.run(() -> response.send(body));

	}

	/**
	 * この応答を圧縮するか（D-279）
	 *
	 * @param length	長さ（分からなければ負）
	 * @return	圧縮する場合 = true
	 */
	private boolean compressible (long length) {

		String contentType = response.headers().contentType().map(type -> type.text()).orElse(null);

		// 長さを渡さない道でも、先に Content-Length を書いていればそれを使う（ファイルを送るとき）
		if (length < 0 && response.headers().contains(HeaderNames.CONTENT_LENGTH)) {
			try {
				length = Long.parseLong(response.headers().get(HeaderNames.CONTENT_LENGTH).get());
			} catch (NumberFormatException ignore) {
				// 読めなければ分からないまま
			}
		}

		return SelectiveContentEncoding.compressible(contentType, length);

	}

	/**
	 * 出力を開く（圧縮するかを決めてから。helidon は開くときに圧縮器を選ぶ）
	 *
	 * @param length	長さ（分からなければ負）
	 * @return	出力
	 */
	private OutputStream open (long length) {

		closeIfUnread();
		return ScopedValue.where(SelectiveContentEncoding.ENCODE, compressible(length))
			.call(response::outputStream);

	}

	@Override
	public void send (InputStream stream, long contentLength) {

		send(stream, contentLength, BUFFER_SIZE);

	}

	@Override
	public void send (InputStream stream, long contentLength, int bufferSize) {

		if (contentLength >= 0) {
			header("Content-Length", contentLength);
		}

		streamed = true;

		try (OutputStream out = open(contentLength)) {
			copy(stream, out, bufferSize);
		} catch (Exception ex) {
			throw new IllegalStateException("ストリームの送信に失敗しました", ex);
		}

	}

	/**
	 * 読んだものを書く。<b>続きがまだ届いていなければ、そこまでを送り出す</b>（D-181）
	 *
	 * <p>
	 * 1.2.0 までは {@code transferTo} で写すだけで、一度も flush しなかった。helidon の出力は
	 * バッファが一杯になるか閉じるまで出ていかないので、<b>別のサーバーのストリーミング応答を中継すると、
	 * 最後の1バイトが来るまで相手に何も届かなかった</b>。
	 * </p>
	 *
	 * <p>
	 * <b>毎回は flush しない。</b>ファイルのように手元にそろっているもの（{@code available() > 0}）は
	 * まとめて書いたほうが速い。flush するのは「読めるものが尽きた＝次は待つことになる」ときだけ。
	 * </p>
	 *
	 * <p>
	 * <b>配列の大きさは {@code io.buffer_size}</b>（D-200）。helidon の出力のバッファ（4KiB）より大きい書き込みは、
	 * そのバッファを通らずにそのまま送り出される。なので、この配列の大きさが1回に送り出す大きさになる。
	 * </p>
	 *
	 * @param in			入力
	 * @param out			出力
	 * @param bufferSize	写すときの配列の大きさ
	 * @throws IOException	読み書きの失敗
	 */
	static void copy (InputStream in, OutputStream out, int bufferSize) throws java.io.IOException {

		byte[] buffer = new byte[bufferSize > 0 ? bufferSize : BUFFER_SIZE];
		int read;

		while ((read = in.read(buffer)) >= 0) {

			if (read > 0) {
				out.write(buffer, 0, read);
			}

			if (nothingMoreYet(in)) {
				out.flush();
			}

		}

	}

	/** 写すときのバッファ（大きさの指定が無いとき。transferTo と同じ大きさ） */
	private static final int BUFFER_SIZE = 16 * 1024;

	/**
	 * いま読めるものが無いか（読めるかどうか分からない入力も「無い」とみなして送り出す）
	 *
	 * @param in	入力
	 * @return	無ければ true
	 */
	private static boolean nothingMoreYet (InputStream in) {

		try {
			return in.available() <= 0;
		} catch (java.io.IOException ex) {
			return true;
		}

	}

	@Override
	public void sendFile (Path path, String fileName) {

		String name = (fileName == null || fileName.isEmpty()) ? path.getFileName().toString() : fileName;

		header("Content-Disposition"
			, "attachment; filename*=UTF-8''" + java.net.URLEncoder.encode(name, StandardCharsets.UTF_8));

		try (InputStream in = Files.newInputStream(path)) {
			send(in, Files.size(path));
		} catch (Exception ex) {
			throw new IllegalStateException("ファイルの送信に失敗しました: " + path, ex);
		}

	}

	@Override
	public OutputStream outputStream () {

		streamed = true;

		return open(-1);

	}

}
