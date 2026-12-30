package io.jimble.web.server;

import io.helidon.common.Size;
import io.helidon.webserver.http1.Http1Config;
import io.helidon.webserver.spi.ProtocolConfig;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * helidon に渡す HTTP のプロトコルの設定
 *
 * <p>
 * <b>本文をメモリに読み込むときの上限（helidon 4.5.7 の {@code max-buffered-entity-size}）は、
 * {@code server.max_request_size} と同じにする。</b>
 * helidon 4.5.7 で増えた上限で、既定は 1 MiB。文字列・JSON・フォーム（{@code ReadableEntity.as(...)}）に効く。
 * 渡さないと、{@code max_request_size} をいくら上げても 1 MiB を超えた所で 413 になる（3.0.3）。
 * </p>
 *
 * <p>
 * <b>この上限は {@code ListenerConfig} ではなく、プロトコルごとの設定（{@code HttpConfig}）にある。</b>
 * helidon は HTTP/1 では {@code Http1Config}、HTTP/2 では {@code Http2Config} の値を見る
 * （{@code Http1ServerRequestWithEntity} / {@code Http2ServerStream}）。
 * {@code maxPayloadSize}（{@code ListenerConfig}）は通信の上の大きさで、こちらとは別に見ている。
 * </p>
 *
 * <p>
 * <b>HTTP/2 は jimble の依存に入っていない。</b>アプリが {@code helidon-webserver-http2} を足したときだけ
 * helidon が見つけて動かす。そのときも同じ上限になるよう、クラスがあれば {@code Http2Config} も渡す。
 * jimble から HTTP/2 のモジュールに依存しないため、名前で探して作る。
 * </p>
 *
 * <p>
 * 渡した設定は helidon が見つけた既定の設定より前に並ぶ。HTTP/1 は先に並んだ接続の選び手が受け、
 * h2c への切り替えも先に並んだ設定を使う（{@code Http1ConnectionProvider} の {@code putIfAbsent}）。
 * </p>
 */
final class HttpProtocols {

	/** HTTP/2 の設定のクラス（helidon-webserver-http2） */
	static final String HTTP2_CONFIG_CLASS = "io.helidon.webserver.http2.Http2Config";

	private HttpProtocols () {}

	/**
	 * プロトコルの設定
	 *
	 * @param maxRequestSize	本文の上限（バイト。メモリに読み込む本文の上限にも使う）
	 * @param maxHeaderSize		ヘッダ全体の上限（バイト。HTTP/1 だけ）
	 * @return	HTTP/1 と、クラスがあれば HTTP/2 の設定
	 */
	static List<ProtocolConfig> create (long maxRequestSize, int maxHeaderSize) {

		Size maxBuffered = Size.create(maxRequestSize);
		List<ProtocolConfig> protocols = new ArrayList<>();

		protocols.add(Http1Config.builder()
			.maxHeadersSize(maxHeaderSize)
			.maxBufferedEntitySize(maxBuffered)
			// 本文を読み残して閉じるかを見る（LingeringHttp1Selector）
			.addReceiveListener(UnreadBody.LISTENER)
			.build());

		http2(maxBuffered).ifPresent(protocols::add);

		return List.copyOf(protocols);

	}

	/**
	 * HTTP/2 の設定（helidon-webserver-http2 があるときだけ）
	 *
	 * @param maxBuffered	メモリに読み込む本文の上限
	 * @return	HTTP/2 の設定（クラスが無ければ空）
	 */
	static Optional<ProtocolConfig> http2 (Size maxBuffered) {

		Class<?> configClass;

		try {
			configClass = Class.forName(HTTP2_CONFIG_CLASS, true, HttpProtocols.class.getClassLoader());
		} catch (ClassNotFoundException ignore) {
			// HTTP/2 を使っていない（jimble の既定）
			return Optional.empty();
		}

		try {
			Object builder = configClass.getMethod("builder").invoke(null);
			builder.getClass().getMethod("maxBufferedEntitySize", Size.class).invoke(builder, maxBuffered);
			return Optional.of((ProtocolConfig) builder.getClass().getMethod("build").invoke(builder));
		} catch (ReflectiveOperationException | ClassCastException ex) {
			/*
			 * 黙って既定（1 MiB）で動かさない。
			 * helidon の版が合っていないので、起動で知らせる。
			 */
			Throwable cause = ex instanceof InvocationTargetException target ? target.getCause() : ex;
			throw new IllegalStateException(
				"HTTP/2 の設定（%s）を作れません。helidon-webserver-http2 の版が jimble の helidon と合っているか確かめてください"
					.formatted(HTTP2_CONFIG_CLASS), cause);
		}

	}

}
