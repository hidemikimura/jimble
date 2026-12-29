package io.jimble.web.ratelimit;

import com.typesafe.config.ConfigFactory;
import io.jimble.db.DBUtil;
import io.jimble.db.redis.RedisClient;
import io.jimble.util.conf.Conf;
import io.jimble.web.context.WebContext;
import io.jimble.web.support.Fakes;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 3つの置き場（メモリ・Redis・DB）で、同じ結果になるか
 *
 * <p><b>開発用 DB と Redis が必要</b>（要件 D-16）。</p>
 */
@Tag("db")
class RateLimitStoresIntegrationTest {

	/* 戻るまでの時間（テストの間に1回ぶんも戻らない長さ） */
	private static final Duration LONG = Duration.ofHours(1);

	@BeforeAll
	static void load () {

		Conf.reload();
		DBUtil.load(Conf.conf().config(), RateLimitStoresIntegrationTest.class);

	}

	@AfterEach
	void reset () {

		RateLimits.replace(null);
		Conf.reload();

	}

	@AfterAll
	static void stop () {

		RedisClient.close();
		DBUtil.stop();

	}

	@ParameterizedTest
	@ValueSource(strings = {RateLimitConf.STORE_MEMORY, RateLimitConf.STORE_REDIS, RateLimitConf.STORE_DB})
	@DisplayName("apply と tryConsume を混ぜて数えても、どの置き場でも同じ結果になる")
	void sameResult (String kind) {

		Conf.replace(ConfigFactory.parseString("%s = %s".formatted(RateLimitConf.KEY_STORE, kind))
			.withFallback(Conf.conf().config()));

		Class<? extends RateLimitStore> expected = switch (kind) {
			case RateLimitConf.STORE_REDIS -> RedisRateLimitStore.class;
			case RateLimitConf.STORE_DB -> DbRateLimitStore.class;
			default -> MemoryRateLimitStore.class;
		};
		assertInstanceOf(expected, RateLimits.store());

		String key = UUID.randomUUID().toString();
		RateLimit limit = RateLimit.of(context -> key, 3, LONG);
		Fakes.FakeResponseSink sink = new Fakes.FakeResponseSink();

		try (WebContext context = new WebContext(new Fakes.FakeRequestSource("GET", "/"), sink)) {

			assertEquals(new RateLimitResult(true, 2, 0, true), RateLimits.tryConsume(context, limit));

			RateLimits.apply(context, limit);
			assertEquals("1", sink.headers().get(RateLimits.HEADER_REMAINING));

			assertEquals(new RateLimitResult(true, 0, 0, true), RateLimits.tryConsume(key, 3, LONG));

			RateLimitResult denied = RateLimits.tryConsume(context, limit);

			assertFalse(denied.allowed());
			assertTrue(denied.counted());
			assertEquals(0, denied.remaining());
			// 1 回ぶん戻るまで 20 分
			assertEquals(LONG.toSeconds() / 3, denied.retryAfterSeconds(), 30);
			assertFalse(context.response().isSent(), "応答を確定させた");

			RateLimits.apply(context, limit);
			assertTrue(context.response().isSent());
			assertEquals(RateLimits.STATUS_CODE, sink.status());

		}

	}

}
