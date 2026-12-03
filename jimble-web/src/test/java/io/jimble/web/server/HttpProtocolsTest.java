package io.jimble.web.server;

import io.helidon.common.Size;
import io.helidon.webserver.http1.Http1Config;
import io.helidon.webserver.spi.ProtocolConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * helidon に渡す HTTP のプロトコルの設定（{@link HttpProtocols}）
 */
class HttpProtocolsTest {

	@Test
	@DisplayName("HTTP/1 の設定に、ヘッダの上限と、メモリに読み込む本文の上限（max_request_size と同じ）が入る")
	void http1 () {

		List<ProtocolConfig> protocols = HttpProtocols.create(100L * 1024 * 1024, 32 * 1024);

		Http1Config http1 = assertInstanceOf(Http1Config.class, protocols.getFirst());
		assertEquals(32 * 1024, http1.maxHeadersSize());
		assertEquals(Size.create(100L * 1024 * 1024), http1.maxBufferedEntitySize());

	}

	@Test
	@DisplayName("helidon-webserver-http2 が無ければ（jimble の既定）HTTP/2 の設定は作らない")
	void noHttp2 () {

		assertEquals(1, HttpProtocols.create(1024, 1024).size());
		assertTrue(HttpProtocols.http2(Size.create(1024)).isEmpty());

	}

}
