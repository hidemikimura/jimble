package io.jimble.web.server;

import io.jimble.util.log.Log;
import io.jimble.web.context.WebContext;
import io.jimble.web.support.Fakes.FakeRequestSource;
import io.jimble.web.support.Fakes.FakeResponseSink;
import io.jimble.web.validation.ValidationExecutor;
import io.jimble.web.validation.ValidationRule;
import io.jimble.web.validation.ValidationRules;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 検証器の失敗が、応答では 500（中身なし）、ログでは原因と実行 ID 付きになる（要件 D-315）
 */
class ValidationFailureDispatchTest {

	private static final String SECRET = "BROKEN_VALIDATOR select * from users";

	private static ValidationRules broken () {

		return new ValidationRules().put(new ValidationRule().custom((db, req, insert, value) -> {
			throw new IllegalStateException(SECRET);
		}));

	}

	static final class App extends JimbleApp {

		{
			post("/direct", context -> broken().validate(null, context.request().bodyAll()));
			post("/executor", () -> new ValidationExecutor() {
				@Override
				protected void validate (WebContext context) {
					addErrors(broken().errors(null, context.request().bodyAll()));
				}
			});
		}

	}

	@AfterEach
	void restore () {

		Log.resetSink();

	}

	@ParameterizedTest
	@ValueSource(strings = {"/direct", "/executor"})
	@DisplayName("500。本文に内部の情報は無く、ログに原因と実行 ID がある")
	void internalFailure (String path) {

		record Entry (Throwable throwable, String id) {}
		List<Entry> logged = new ArrayList<>();
		Log.sink((logger, level, message, data, throwable) -> {
			if (throwable != null) {
				logged.add(new Entry(throwable, io.jimble.core.context.Context.current().executionId()));
			}
		});

		FakeResponseSink sink = new FakeResponseSink();
		WebContext context = new WebContext(
			new FakeRequestSource("POST", path).header("Accept", "application/json").form("a", "INPUT-VALUE"), sink);

		new Dispatcher(new App()).dispatch(context);

		assertEquals(500, sink.status());
		assertEquals("{\"error\":{\"status\":500,\"message\":\"Internal Server Error\"}}", sink.body());

		assertEquals(1, logged.size(), logged.toString());
		assertEquals(SECRET, logged.getFirst().throwable().getCause().getMessage());
		assertFalse(logged.getFirst().throwable().getMessage().contains("INPUT-VALUE"));
		assertEquals(context.executionId(), logged.getFirst().id());

	}

	@Test
	@DisplayName("ふつうの入力違反は、これまでどおり 422")
	void ordinaryViolation () {

		FakeResponseSink sink = new FakeResponseSink();
		JimbleApp app = new JimbleApp() {
			{
				post("/x", context -> new ValidationRules()
					.put(new ValidationRule().custom((db, req, insert, value) -> false))
					.validate(null, context.request().bodyAll()));
			}
		};

		new Dispatcher(app).dispatch(new WebContext(new FakeRequestSource("POST", "/x"), sink));

		assertEquals(422, sink.status());
		assertTrue(sink.body().contains("\"validation\""), sink.body());

	}

	@Test
	@DisplayName("複数行の検証の 422 には、行番号と項目ごとのメッセージが入る")
	void rowsAreReported () {

		FakeResponseSink sink = new FakeResponseSink();
		JimbleApp app = new JimbleApp() {
			{
				post("/x", context -> new ValidationRules()
					.put(io.jimble.web.validation.ValidationTest.Item.name, new ValidationRule().required())
					.validate(null, java.util.List.of(new io.jimble.util.data.Data())));
			}
		};

		new Dispatcher(app).dispatch(new WebContext(new FakeRequestSource("POST", "/x"), sink));

		assertEquals(422, sink.status());
		assertEquals("{\"validation\":{\"rows\":[{\"index\":1,\"name\":[\"入力してください\"]}]}}", sink.body());

	}

}
