package io.jimble.web.server;

import io.helidon.common.buffers.BufferData;
import io.helidon.common.concurrency.limits.Limit;
import io.helidon.common.task.InterruptableTask;
import io.helidon.webserver.CloseConnectionException;
import io.helidon.webserver.ConnectionContext;
import io.helidon.webserver.ProtocolConfigs;
import io.helidon.webserver.WebServer;
import io.helidon.webserver.WebServerConfig;
import io.helidon.webserver.http1.Http1Config;
import io.helidon.webserver.http1.Http1ConnectionProvider;
import io.helidon.webserver.spi.ProtocolConfig;
import io.helidon.webserver.spi.ServerConnection;
import io.helidon.webserver.spi.ServerConnectionSelector;

import java.time.Duration;
import java.util.List;
import java.util.Set;

/**
 * helidon の HTTP/1.1 の接続を包み、本文を読み残して閉じるときは、閉じる前に読み捨てる
 *
 * <p>
 * helidon 4.5.8 は、上限を超えた本文を 413 で断ると、残りを読まずに接続を閉じる
 * （{@code Http1Connection} の {@code handleRequestException} と {@code consumeEntity}）。
 * 相手が送り終えてから応答を読むクライアントだと、413 はまず届かない（{@link LingeringClose}）。
 * </p>
 *
 * <p>
 * HTTP/2 は1本の接続を使い回し、ストリームだけを閉じるので包まない。
 * </p>
 */
final class LingeringHttp1Selector implements ServerConnectionSelector {

	/* helidon の HTTP/1.1 */
	private final ServerConnectionSelector delegate;

	/**
	 * コンストラクタ
	 *
	 * @param delegate	helidon の HTTP/1.1
	 */
	private LingeringHttp1Selector (ServerConnectionSelector delegate) {

		this.delegate = delegate;

	}

	/**
	 * 作る
	 *
	 * @param protocols	jimble が渡すプロトコルの設定（{@link HttpProtocols#create}）
	 * @return	接続の選び手。helidon が自分で足す HTTP/1.1 より前に並ぶ
	 */
	static LingeringHttp1Selector create (List<ProtocolConfig> protocols) {

		/*
		 * WebSocket と h2c への切り替えも HTTP/1.1 の接続が受けるので、
		 * helidon が自分で見つける設定まで揃えたものを渡す。jimble の設定が先に並ぶ。
		 */
		ProtocolConfigs all = ProtocolConfigs.create(
			WebServerConfig.builder().addProtocols(protocols).buildPrototype().protocols());

		Http1ConnectionProvider provider = new Http1ConnectionProvider();
		Http1Config config = all.config(provider.protocolType(), Http1Config.class).getFirst();

		return new LingeringHttp1Selector(provider.create(WebServer.DEFAULT_SOCKET_NAME, config, all));

	}

	@Override
	public int bytesToIdentifyConnection () {

		return delegate.bytesToIdentifyConnection();

	}

	@Override
	public Support supports (BufferData data) {

		return delegate.supports(data);

	}

	@Override
	public Set<String> supportedApplicationProtocols () {

		return delegate.supportedApplicationProtocols();

	}

	@Override
	public ServerConnection connection (ConnectionContext context) {

		return new LingeringConnection(context, delegate.connection(context));

	}

	/**
	 * 閉じる前に読み捨てる接続
	 */
	private static final class LingeringConnection implements ServerConnection, InterruptableTask<Void> {

		/* 接続 */
		private final ConnectionContext context;

		/* helidon の接続 */
		private final ServerConnection delegate;

		/* 本文を読み残しているか */
		private final UnreadBody body = new UnreadBody();

		/* 閉じるように言われた（サーバーの停止・アイドル） */
		private volatile boolean closing = false;

		/* 読み捨てている最中 */
		private volatile boolean lingering = false;

		/**
		 * コンストラクタ
		 *
		 * @param context	接続
		 * @param delegate	helidon の接続
		 */
		private LingeringConnection (ConnectionContext context, ServerConnection delegate) {

			this.context = context;
			this.delegate = delegate;

		}

		@Override
		public void handle (Limit limit) throws InterruptedException {

			try {
				ScopedValue.where(UnreadBody.CURRENT, body).call(() -> {
					delegate.handle(limit);
					return null;
				});
			} catch (CloseConnectionException ex) {
				// 応答のあとで残りの本文を読めなかった（上限を超えた chunked）ときもここに来る
				lingerIfUnread();
				throw ex;
			}

			lingerIfUnread();

		}

		/**
		 * 本文を読み残していれば読み捨てる
		 */
		private void lingerIfUnread () {

			if (!body.unread()) {
				return;
			}

			// close と行き違っても、どちらかが必ず相手の印を見る（先に自分の印を付けてから読む）
			lingering = true;

			if (!closing) {
				LingeringClose.drain(context);
			}

			lingering = false;

		}

		@Override
		public Duration idleTime () {

			return delegate.idleTime();

		}

		@Override
		public void close (boolean interrupt) {

			closing = true;

			if (lingering) {
				// 応答は送り終えている。止めるのを待たせない
				context.abortSocket();
				return;
			}

			delegate.close(interrupt);

		}

		@Override
		public boolean canInterrupt () {

			return lingering || delegate instanceof InterruptableTask<?> task && task.canInterrupt();

		}

		@Override
		public Void call () {

			throw new UnsupportedOperationException("handle(Limit) で動かします");

		}

	}

}
