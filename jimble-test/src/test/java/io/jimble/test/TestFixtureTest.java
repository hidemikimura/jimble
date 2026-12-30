package io.jimble.test;

import io.jimble.core.lifecycle.Startup;
import io.jimble.core.trace.Span;
import io.jimble.core.trace.SpanKind;
import io.jimble.core.trace.Tracer;
import io.jimble.core.trace.Tracing;
import io.jimble.util.conf.Conf;
import io.jimble.util.mail.MailMessage;
import io.jimble.util.mail.MailTransport;
import io.jimble.util.mail.Mailer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * まとめて片付ける部品（要件 D-325）
 */
class TestFixtureTest {

	private static final String KEY = "test_kit.fixture";

	private final List<String> log = new ArrayList<>();

	private static final Tracer SILENT = (String name, SpanKind kind, String traceparent, long elapsedNanos) -> Span.NOOP;

	@AfterEach
	void nothingLeaks () {

		assertEquals(0, value(), "設定が残っている");
		assertFalse(Tracing.enabled(), "トレースが残っている");
		assertNull(Mailer.replace(null), "メールの送り先が残っている");
		TestFixture.open().close();
		TestServer.start(new KitApp()).close();

	}

	private static int value () {

		return Conf.conf().getInt(KEY, 0);

	}

	private Startup startup () {

		return Startup.named("kit").step("a", () -> log.add("a:" + value()), () -> log.add("-a:" + value())).build();

	}

	@Test
	@DisplayName("用意した順の逆に片付け、差し替える前のものに戻す。2回閉じてもよい")
	void restores () {

		MailTransport own = _ -> log.add("own");
		Mailer.use(own);
		Startup startup = startup();

		TestFixture fixture = TestFixture.open(it -> {
			it.conf(KEY + " = 1");
			it.startup(startup);
			it.tracer(SILENT);
			it.own("自分の", () -> log.add("mine"));
		});

		List<MailMessage> sent = fixture.mail();
		TestServer server = fixture.server(new KitApp());
		assertEquals(200, server.client().get("/hello").status());
		Mailer.send(new MailMessage().from("a@example.com").to("b@example.com").subject("s").text("t"));
		assertEquals(1, sent.size());
		startup.require("a");

		fixture.close();
		fixture.close();

		assertEquals(List.of("a:1", "mine", "-a:1"), log, "設定は、手順の片付けのあとに戻る");
		assertSame(own, Mailer.replace(null), "前の送り先に戻る");
		assertThrows(IllegalStateException.class, () -> startup.require("a"));
		assertThrows(IllegalStateException.class, () -> fixture.conf(KEY + " = 2"));

	}

	@Test
	@DisplayName("用意の途中で失敗したら、そこまでを片付けて、片付けの失敗も添えて投げる")
	void failsInSetup () {

		RuntimeException broken = new IllegalStateException("broken");

		RuntimeException thrown = assertThrows(RuntimeException.class, () -> TestFixture.open(it -> {
			it.conf(KEY + " = 1");
			it.server(new KitApp());
			it.own("だめ", () -> { throw new IllegalStateException("dirty"); });
			throw broken;
		}));

		assertSame(broken, thrown);
		assertTrue(thrown.getSuppressed()[0].getMessage().contains("だめ"));

	}

	@Test
	@DisplayName("本体の失敗を、片付けの失敗で隠さない。片付けが1つ失敗しても残りを片付ける")
	void keepsFailures () {

		AssertionError body = new AssertionError("body");

		AssertionError thrown = assertThrows(AssertionError.class, () -> {
			try (TestFixture fixture = TestFixture.open()) {
				fixture.conf(KEY + " = 1");
				fixture.own("1", () -> { throw new IllegalStateException("1"); });
				fixture.own("2", () -> { throw new IllegalStateException("2"); });
				throw body;
			}
		});

		assertSame(body, thrown);
		Throwable close = thrown.getSuppressed()[0];
		assertTrue(close.getMessage().endsWith("2"));
		assertTrue(close.getSuppressed()[0].getMessage().endsWith("1"));

	}

	@Test
	@DisplayName("入れ子も、別のスレッドからの2つ目も断る。断られても、開いているほうは壊れない")
	void onlyOne () throws Exception {

		try (TestFixture fixture = TestFixture.open()) {

			fixture.conf(KEY + " = 1");
			assertTrue(assertThrows(IllegalStateException.class, TestFixture::open).getCause().getMessage().contains("開いたところ"));

			Throwable[] other = new Throwable[1];
			Thread.ofVirtual().start(() -> other[0] = assertThrows(IllegalStateException.class, TestFixture::open)).join();
			assertTrue(other[0] != null);
			assertEquals(1, value());

		}

	}

	@Test
	@DisplayName("閉じる前にほかが差し替えたものは、消さずに残して知らせる")
	void replacedByOthers () {

		MailTransport other = _ -> { };
		TestFixture fixture = TestFixture.open(TestFixture::mail);
		Mailer.use(other);

		assertThrows(IllegalStateException.class, fixture::close);
		assertSame(other, Mailer.replace(null));

	}

}
