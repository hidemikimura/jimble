package io.jimble.web.server;

import io.helidon.http.HeaderNames;
import io.helidon.http.Headers;
import io.helidon.webserver.ConnectionContext;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http1.Http1ConnectionListener;

/**
 * この接続の、いまのリクエストの本文を読み残しているか
 *
 * <p>
 * 読み残していない接続まで閉じる前に待つと、{@code Connection: close} のたびに相手が閉じるのを待つことになる。
 * 待つのを読み残したときだけにするために見る。
 * </p>
 *
 * <p>
 * HTTP/1.1 の接続は1本の仮想スレッドで読んでルートまで呼ぶので、接続ごとの印は {@link ScopedValue} で渡せる。
 * </p>
 */
final class UnreadBody {

	/** いまの接続の印（HTTP/2 と、サーバーを通らない呼び出しには無い） */
	static final ScopedValue<UnreadBody> CURRENT = ScopedValue.newInstance();

	/** ヘッダを読んだところで印を付ける（上限を超えた Content-Length は、このあとルートに届く前に断られる） */
	static final Http1ConnectionListener LISTENER = new Http1ConnectionListener() {
		@Override
		public void headers (ConnectionContext context, Headers headers) {
			if (CURRENT.isBound()) {
				CURRENT.get().unread = hasBody(headers);
			}
		}
	};

	/* 読み残している場合 = true */
	private boolean unread = false;

	/**
	 * 読み残しているか
	 *
	 * @return	読み残している場合 = true
	 */
	boolean unread () {

		return unread;

	}

	/**
	 * ルートの処理が終わったことを知らせる。本文を読み終えていれば印を外す
	 *
	 * @param request	リクエスト
	 */
	static void routed (ServerRequest request) {

		if (CURRENT.isBound() && CURRENT.get().unread && request.content().consumed()) {
			CURRENT.get().unread = false;
		}

	}

	/**
	 * 本文があるか
	 *
	 * @param headers	リクエストのヘッダ
	 * @return	ある場合 = true
	 */
	private static boolean hasBody (Headers headers) {

		return headers.contains(HeaderNames.TRANSFER_ENCODING)
			|| headers.contains(HeaderNames.CONTENT_LENGTH) && !"0".equals(headers.get(HeaderNames.CONTENT_LENGTH).get());

	}

}
