package io.jimble.test;

import io.jimble.core.context.Context;
import io.jimble.core.trace.RecordingTracer;
import io.jimble.core.trace.Tracing;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("D-310 SQL の本数")
class SqlCountTest {

	@AfterEach
	void off () {
		Tracing.off();
	}

	private static void sql (String sql, int times) {

		for (int i = 0; i < times; i++) {
			Context.recordSqlExecution(1000, sql);
		}

	}

	@Test
	@DisplayName("上限までなら通り、処理の結果を返す")
	void withinLimit () {

		String result = SqlCount.atMost(2, () -> {
			sql("SELECT 1", 2);
			return "ok";
		});

		assertEquals("ok", result);
		assertFalse(Tracing.enabled());

	}

	@Test
	@DisplayName("上限を超えると落ち、流れた SQL を多い順に見せる")
	void overLimit () {

		AssertionError error = assertThrows(AssertionError.class, () -> SqlCount.atMost(2, () -> {
			sql("SELECT *\n\t FROM request", 1);
			sql("SELECT * FROM staff WHERE id = ?", 3);
		}));

		assertEquals("""
			SQL が 4 本流れました（上限 2 本）
			  3 回: SELECT * FROM staff WHERE id = ?
			  1 回: SELECT * FROM request""", error.getMessage());
		assertFalse(Tracing.enabled(), "落ちたあとに計測が残っている");

	}

	@Test
	@DisplayName("ほかのスレッドで流れたものも数える")
	void otherThreads () {

		List<String> statements = SqlCount.capture(() -> {
			Thread thread = Thread.ofVirtual().start(() -> sql("SELECT 1", 1));
			try {
				thread.join();
			} catch (InterruptedException ex) {
				throw new IllegalStateException(ex);
			}
		});

		assertEquals(List.of("SELECT 1"), statements);

	}

	@Test
	@DisplayName("処理が落ちたら、その例外のまま出て、計測を残さない")
	void bodyFails () {

		assertThrows(UnsupportedOperationException.class, () -> SqlCount.atMost(0, (Runnable) () -> {
			sql("SELECT 1", 5);
			throw new UnsupportedOperationException();
		}));

		assertFalse(Tracing.enabled());

	}

	@Test
	@DisplayName("トレースの出す先があるときと入れ子は、黙って外さずに例外にする")
	void refusesWhenTracing () {

		RecordingTracer tracer = new RecordingTracer();
		Tracing.use(tracer);

		assertThrows(IllegalStateException.class, () -> SqlCount.capture(() -> { }));
		assertTrue(Tracing.enabled(), "アプリの出す先を外した");

		Tracing.off();
		assertThrows(IllegalStateException.class, () -> SqlCount.capture(() -> SqlCount.capture(() -> { })));

	}

}
