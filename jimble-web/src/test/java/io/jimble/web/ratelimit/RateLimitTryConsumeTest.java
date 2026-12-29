package io.jimble.web.ratelimit;

import com.typesafe.config.ConfigFactory;
import io.jimble.util.conf.Conf;
import io.jimble.util.log.Log;
import io.jimble.web.context.WebContext;
import io.jimble.web.server.Dispatcher;
import io.jimble.web.server.JimbleApp;
import io.jimble.web.support.Fakes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 数えるだけで、応答には触らない流量制限（{@link RateLimits#tryConsume}）
 */
class RateLimitTryConsumeTest {

	/* 戻るまでの時間（テストの間に1回ぶんも戻らない長さ） */
	private static final Duration LONG = Duration.ofHours(1);

	/* エラーログ */
	private final List<String> errorLog = new ArrayList<>();

	@BeforeEach
	void setUp () {

		Conf.reload();
		RateLimits.replace(new MemoryRateLimitStore());
		Log.sink((loggerName, level, message, data, throwable) -> {
			if (level == org.slf4j.event.Level.ERROR) {
				errorLog.add(message + " " + data);
			}
		});

	}

	@AfterEach
	void tearDown () {

		Log.resetSink();
		RateLimits.replace(null);
		Conf.reload();

	}

	private static void configure (String hocon) {

		Conf.replace(ConfigFactory.parseString(hocon).withFallback(Conf.conf().config()));

	}

	private static Fakes.FakeResponseSink request (JimbleApp app, String path) {

		Fakes.FakeResponseSink sink = new Fakes.FakeResponseSink();

		try (WebContext context = new WebContext(new Fakes.FakeRequestSource("GET", path), sink)) {
			new Dispatcher(app).dispatch(context);
		}

		return sink;

	}

	private static void assertNotCounted (RateLimitResult result, long limit) {

		assertTrue(result.allowed(), "数えなかったのに止めた");
		assertFalse(result.counted(), "数えていないのに、数えたことになっている");
		assertEquals(limit, result.remaining());
		assertEquals(0, result.retryAfterSeconds());

	}

	// region 応答に触らない

	@Test
	@DisplayName("超えても応答は確定せず、ヘッダも状態コードも付かない")
	void leavesResponseAlone () {

		RateLimit limit = RateLimit.perIp(1, LONG);
		Fakes.FakeResponseSink sink = new Fakes.FakeResponseSink();

		try (WebContext context = new WebContext(new Fakes.FakeRequestSource("GET", "/"), sink)) {

			RateLimitResult first = RateLimits.tryConsume(context, limit);
			RateLimitResult second = RateLimits.tryConsume(context, limit);

			assertTrue(first.allowed());
			assertTrue(first.counted());
			assertEquals(0, first.remaining());
			assertEquals(0, first.retryAfterSeconds());

			assertFalse(second.allowed());
			assertTrue(second.counted());
			assertEquals(LONG.toSeconds(), second.retryAfterSeconds(), 5);

			assertFalse(context.response().isSent(), "応答を確定させた");
			assertEquals(200, context.response().code());
			assertEquals(Map.of(), sink.headers());

		}

	}

	@Test
	@DisplayName("超えたあと、呼ぶ側が 200 も、本文つきの 429 も返せる")
	void callerDecidesResponse () {

		RateLimit limit = RateLimit.perIp(1, LONG);

		JimbleApp app = new JimbleApp() {
			{
				get("/partial", context -> {
					RateLimitResult result = RateLimits.tryConsume(context, limit);
					context.response().json("heavy", result.allowed());
				});
				get("/page", context -> {
					RateLimitResult result = RateLimits.tryConsume(context, limit);
					if (!result.allowed()) {
						context.response()
							.setResponseHeader(RateLimits.HEADER_RETRY_AFTER, String.valueOf(result.retryAfterSeconds()))
							.code(RateLimits.STATUS_CODE)
							.text("busy");
					}
				});
			}
		};

		assertEquals("{\"heavy\":true}", request(app, "/partial").body());

		Fakes.FakeResponseSink partial = request(app, "/partial");
		assertEquals(200, partial.status());
		assertEquals("{\"heavy\":false}", partial.body());
		assertNull(partial.headers().get(RateLimits.HEADER_LIMIT));
		assertNull(partial.headers().get(RateLimits.HEADER_REMAINING));
		assertNull(partial.headers().get(RateLimits.HEADER_RETRY_AFTER));

		Fakes.FakeResponseSink page = request(app, "/page");
		assertEquals(RateLimits.STATUS_CODE, page.status());
		assertEquals("busy", page.body());

	}

	// endregion

	// region apply と同じ数え方

	@Test
	@DisplayName("同じ宣言なら、apply と tryConsume は同じ枠で数える")
	void sharesBucketWithApply () {

		RateLimit limit = RateLimit.perIp(2, LONG);
		Fakes.FakeResponseSink sink = new Fakes.FakeResponseSink();

		try (WebContext context = new WebContext(new Fakes.FakeRequestSource("GET", "/"), sink)) {

			RateLimits.apply(context, limit);
			assertEquals("1", sink.headers().get(RateLimits.HEADER_REMAINING));

			assertEquals(0, RateLimits.tryConsume(context, limit).remaining());
			assertFalse(context.response().isSent());

			RateLimits.apply(context, limit);

			assertTrue(context.response().isSent());
			assertEquals(RateLimits.STATUS_CODE, sink.status());
			assertNull(sink.body(), "apply の 429 に本文が付いた");
			assertEquals("2", sink.headers().get(RateLimits.HEADER_LIMIT));
			assertEquals("0", sink.headers().get(RateLimits.HEADER_REMAINING));
			assertEquals(LONG.toSeconds() / 2, Long.parseLong(sink.headers().get(RateLimits.HEADER_RETRY_AFTER)), 5);

		}

	}

	@Test
	@DisplayName("回数か時間が違う宣言とは、枠を分け合わない")
	void separatesDeclarations () {

		try (WebContext context = Fakes.context("GET", "/")) {

			assertTrue(RateLimits.tryConsume(context, RateLimit.perIp(1, LONG)).allowed());
			assertFalse(RateLimits.tryConsume(context, RateLimit.perIp(1, LONG)).allowed());

			assertTrue(RateLimits.tryConsume(context, RateLimit.perIp(2, LONG)).allowed());
			assertTrue(RateLimits.tryConsume(context, RateLimit.perIp(1, LONG.plusMinutes(1))).allowed());

		}

	}

	// endregion

	// region 数えないとき

	@Test
	@DisplayName("設定でオフなら数えず、許可を返す")
	void disabled () {

		configure(RateLimitConf.KEY_ENABLED + " = false");

		try (WebContext context = Fakes.context("GET", "/")) {
			for (int i = 0; i < 3; i++) {
				assertNotCounted(RateLimits.tryConsume(context, RateLimit.perIp(1, LONG)), 1);
				assertNotCounted(RateLimits.tryConsume("job", 1, LONG), 1);
			}
		}

	}

	@Test
	@DisplayName("exclude に当たるもの・鍵が空のものは数えず、許可を返す")
	void excludedOrNoKey () {

		try (WebContext context = Fakes.context("GET", "/")) {
			for (int i = 0; i < 3; i++) {
				assertNotCounted(RateLimits.tryConsume(context, RateLimit.perIp(1, LONG).exclude(c -> true)), 1);
				assertNotCounted(RateLimits.tryConsume(context, RateLimit.of(c -> "", 1, LONG)), 1);
				assertNotCounted(RateLimits.tryConsume(context, RateLimit.of(c -> null, 1, LONG)), 1);
				assertNotCounted(RateLimits.tryConsume("", 1, LONG), 1);
				assertNotCounted(RateLimits.tryConsume(null, 1, LONG), 1);
			}
		}

		assertEquals(List.of(), errorLog);

	}

	@Test
	@DisplayName("置き場が例外を投げたら、ログに出して許可を返す。apply はヘッダを付けず通す")
	void storeFails () {

		RateLimits.replace((key, limit, duration) -> {
			throw new IllegalStateException("置き場が落ちた");
		});

		RateLimit limit = RateLimit.perIp(1, LONG);
		Fakes.FakeResponseSink sink = new Fakes.FakeResponseSink();

		try (WebContext context = new WebContext(new Fakes.FakeRequestSource("GET", "/"), sink)) {

			assertNotCounted(RateLimits.tryConsume(context, limit), 1);
			assertEquals(1, errorLog.size(), errorLog.toString());

			assertNotCounted(RateLimits.tryConsume("job", 1, LONG), 1);
			assertEquals(2, errorLog.size(), errorLog.toString());

			RateLimits.apply(context, limit);
			assertEquals(3, errorLog.size(), errorLog.toString());
			assertFalse(context.response().isSent());
			assertEquals(Map.of(), sink.headers());

		}

		assertTrue(errorLog.stream().allMatch(line -> line.contains("流量制限を数えられませんでした（通します）"))
			, errorLog.toString());

	}

	@Test
	@DisplayName("Redis が設定されていないのに置き場が redis でも、ログに出して許可を返す")
	void redisNotConfigured () {

		RateLimits.replace(null);
		configure(RateLimitConf.KEY_STORE + " = redis\nredis.host = \"\"");

		assertNotCounted(RateLimits.tryConsume("job", 1, LONG), 1);
		assertEquals(1, errorLog.size(), errorLog.toString());

	}

	// endregion

	// region 鍵を直に渡す

	@Test
	@DisplayName("鍵を直に渡しても数えられ、同じ鍵・回数・時間の宣言とは同じ枠になる")
	void byKey () {

		assertTrue(RateLimits.tryConsume("mail:1", 1, LONG).allowed());
		assertFalse(RateLimits.tryConsume("mail:1", 1, LONG).allowed());
		assertTrue(RateLimits.tryConsume("mail:2", 1, LONG).allowed());

		try (WebContext context = Fakes.context("GET", "/")) {
			assertFalse(RateLimits.tryConsume(context, RateLimit.of(c -> "mail:1", 1, LONG)).allowed());
		}

	}

	@Test
	@DisplayName("回数・時間がおかしいときと、宣言が null のときは例外（オフでも）")
	void rejectsBadArguments () {

		configure(RateLimitConf.KEY_ENABLED + " = false");

		assertThrows(IllegalArgumentException.class, () -> RateLimits.tryConsume("k", 0, LONG));
		assertThrows(IllegalArgumentException.class, () -> RateLimits.tryConsume("k", 1, Duration.ZERO));
		assertThrows(NullPointerException.class, () -> RateLimits.tryConsume("k", 1, null));

		try (WebContext context = Fakes.context("GET", "/")) {
			assertThrows(NullPointerException.class, () -> RateLimits.tryConsume(context, null));
			// ルートに宣言が無いとき、Dispatcher は null を渡す
			RateLimits.apply(context, null);
		}

	}

	// endregion

	@Test
	@DisplayName("待つ秒数は切り上げ。止めたなら最低 1、通したなら 0")
	void retryAfterSeconds () {

		assertEquals(1, RateLimitResult.deny(0).retryAfterSeconds());
		assertEquals(1, RateLimitResult.deny(1).retryAfterSeconds());
		assertEquals(1, RateLimitResult.deny(1000).retryAfterSeconds());
		assertEquals(2, RateLimitResult.deny(1001).retryAfterSeconds());
		assertEquals(0, RateLimitResult.allow(3).retryAfterSeconds());

		// 自前の置き場が 3 つの引数で作っていても、これまでどおり「数えた」になる
		assertTrue(new RateLimitResult(true, 3, 0).counted());

	}

}
