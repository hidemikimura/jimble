package io.jimble.web.response;

import io.jimble.util.log.Log;
import io.jimble.web.call.CallRequest;
import io.jimble.web.call.CallResponse;
import io.jimble.web.context.WebContext;
import io.jimble.web.http.RedirectLoopException;
import io.jimble.web.server.Dispatcher;
import io.jimble.web.server.JimbleApp;
import io.jimble.web.server.JimbleServer;
import io.jimble.web.support.Fakes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * リダイレクトの状態コードを選ぶ（{@code redirect(url, code)}）
 *
 * <p><b>どの出力口（テスト用・内部呼び出し・本物のサーバー）でも同じ番号になる</b>ことを見る。</p>
 */
class RedirectStatusTest {

	/* アクセスログに出た状態コード */
	private final List<Integer> loggedStatuses = new CopyOnWriteArrayList<>();

	/* error() に渡った原因 */
	private final AtomicReference<Throwable> caught = new AtomicReference<>();

	@BeforeEach
	void captureLog () {

		Log.sink((loggerName, level, message, data, throwable) -> {
			// User-Agent の無いリクエストは、ボットのロガーへ出る
			if (Log.LOGGER_ACCESS.equals(loggerName) || Log.LOGGER_ACCESS_BOT.equals(loggerName)) {
				loggedStatuses.add(data.getInt("status"));
			}
		});

	}

	@AfterEach
	void restoreLog () {

		Log.resetSink();

	}

	/** 番号をパスで受けて転送するアプリ */
	final class TestApp extends JimbleApp {

		{
			error((context, cause, statusCode) -> {
				caught.set(cause);
				context.response().code(statusCode).text("error page");
			});

			get("/default", context -> context.response().redirect("/to"));
			get("/self/{code}", context -> context.response().redirect("/self/" + code(context), code(context)));
			post("/self/{code}", context -> context.response().redirect("/self/" + code(context), code(context)));

			get("/cached/{code}", context -> context.response()
				.setResponseHeader("Cache-Control", "no-cache")
				.setResponseHeader("X-Reason", "moved")
				.redirect("/to", code(context)));

			get("/later", context -> context.response().redirect("/to", 308).code(200));

			get("/inner/{code}", context -> {
				CallResponse inner = context.dispatcher()
					.call(context, CallRequest.of("GET", "/cached/" + code(context)));
				context.response().text("%d %s %s".formatted(inner.code(), inner.header("Location"), inner.header("Cache-Control")));
			});
		}

		private static int code (WebContext context) {

			return context.request().bodyPath().getInt("code");

		}

	}

	private Fakes.FakeResponseSink run (String method, String path) {

		Fakes.FakeResponseSink sink = new Fakes.FakeResponseSink();

		try (WebContext context = new WebContext(new Fakes.FakeRequestSource(method, path), sink)) {
			new Dispatcher(new TestApp()).dispatch(context);
		}

		return sink;

	}

	@Test
	@DisplayName("番号を渡さない redirect(url) は 302 のまま")
	void defaultIsFound () {

		Fakes.FakeResponseSink sink = run("GET", "/default");

		assertEquals(302, sink.status());
		assertEquals("/to", sink.headers().get("Location"));
		assertEquals(List.of(302), loggedStatuses);

	}

	@ParameterizedTest
	@ValueSource(ints = {301, 302, 303, 307, 308})
	@DisplayName("渡した番号で返り、先に決めたヘッダが残り、アクセスログにも同じ番号が出る")
	void chosenStatus (int code) {

		Fakes.FakeResponseSink sink = run("GET", "/cached/" + code);

		assertEquals(code, sink.status());
		assertEquals("/to", sink.headers().get("Location"));
		assertEquals("no-cache", sink.headers().get("Cache-Control"));
		assertEquals("moved", sink.headers().get("X-Reason"));
		assertNull(sink.body());
		assertEquals(List.of(code), loggedStatuses);

	}

	@ParameterizedTest
	@ValueSource(ints = {0, 200, 300, 304, 305, 306, 309, 400, 500})
	@DisplayName("転送でない番号は IllegalArgumentException。何も積まれない")
	void rejectsOtherStatus (int code) {

		try (WebContext context = Fakes.context("GET", "/x")) {

			Response response = context.response();

			assertThrows(IllegalArgumentException.class, () -> response.redirect("/to", code));

			assertEquals(200, response.code());
			assertFalse(response.hasBody());
			assertFalse(response.isResponseStarted());

		}

	}

	@ParameterizedTest
	@ValueSource(ints = {301, 302, 303, 307, 308})
	@DisplayName("自分自身への転送は、どの番号でも RedirectLoopException")
	void detectsLoop (int code) {

		Fakes.FakeResponseSink sink = run("GET", "/self/" + code);

		assertInstanceOf(RedirectLoopException.class, caught.get());
		assertEquals(500, sink.status());
		assertNull(sink.headers().get("Location"));

	}

	@ParameterizedTest
	@ValueSource(ints = {301, 302, 303})
	@DisplayName("POST から自分自身へ戻す（PRG）は、次が GET になる番号なら止めない")
	void postRedirectGet (int code) {

		assertEquals(code, run("POST", "/self/" + code).status());
		assertNull(caught.get());

	}

	@ParameterizedTest
	@ValueSource(ints = {307, 308})
	@DisplayName("307 / 308 は POST のまま戻ってくるので、POST でも自分自身への転送を止める")
	void postLoopWhenMethodIsKept (int code) {

		assertEquals(500, run("POST", "/self/" + code).status());
		assertInstanceOf(RedirectLoopException.class, caught.get());

	}

	@Test
	@DisplayName("あとから code(...) を変えても転送の番号は変わらず、ログも返した番号になる")
	void laterCodeDoesNotDiverge () {

		assertEquals(308, run("GET", "/later").status());
		assertEquals(List.of(308), loggedStatuses);

	}

	@ParameterizedTest
	@ValueSource(ints = {301, 302, 303, 307, 308})
	@DisplayName("内部呼び出しでも同じ番号とヘッダになる")
	void internalCall (int code) {

		assertEquals(code + " /to no-cache", run("GET", "/inner/" + code).body());

	}

	@Test
	@DisplayName("本物のサーバーでも同じ番号・ヘッダになり、本文は空")
	void realServer () throws Exception {

		JimbleServer server = JimbleServer.start(new TestApp(), 0);

		try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()) {

			for (int code : new int[] {301, 302, 303, 307, 308}) {

				HttpResponse<String> response = client.send(
					HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/cached/" + code)).build()
					, HttpResponse.BodyHandlers.ofString());

				assertEquals(code, response.statusCode());
				assertEquals("/to", response.headers().firstValue("Location").orElse(null));
				assertEquals(List.of("no-cache"), response.headers().allValues("Cache-Control"));
				assertEquals("", response.body());

			}

		} finally {
			server.stop();
		}

	}

}
