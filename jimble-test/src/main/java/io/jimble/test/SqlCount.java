package io.jimble.test;

import io.jimble.core.trace.Span;
import io.jimble.core.trace.SpanKind;
import io.jimble.core.trace.Tracer;
import io.jimble.core.trace.Tracing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 流れた SQL の本数を確かめる（N+1 を見つける）
 *
 * <pre>{@code
 * TestResponse res = SqlCount.atMost(3, () -> client.get("/requests"));
 * }</pre>
 *
 * <p>
 * <b>数えるのはプロセス全体である。</b>サーバーの側のスレッドで流れたものも入る。
 * そのぶん、並べて走らせたテストやスケジューラの SQL も混ざる。
 * </p>
 *
 * <ul>
 *   <li>成功した SQL だけを数える。{@code COMMIT} などは数えない。一括実行は、まとめて送る1回を1本と数える</li>
 *   <li>jimble が使う表を作る SQL が、初めて使うときに混ざる。先に1回叩いてから数えると安定する</li>
 *   <li><b>バインドした値は持たないし、出さない。</b>SQL の文字列に直に書いた値は、そのまま見える</li>
 *   <li>トレース（{@code Tracing}）の口を借りる。すでに出す先が登録されているときは例外にする</li>
 * </ul>
 */
public final class SqlCount {

	/** SQL の文が入る付帯情報の名前（{@code Context.recordSqlExecution}） */
	private static final String STATEMENT = "db.statement";

	private SqlCount () {
	}

	/**
	 * 流れた SQL が上限以下であることを確かめる
	 *
	 * @param max	上限
	 * @param body	処理
	 * @param <T>	処理の結果の型
	 * @return	処理の結果
	 * @throws AssertionError  上限を超えたとき（流れた SQL を付ける）
	 */
	public static <T> T atMost (int max, Supplier<T> body) {

		if (max < 0) {
			throw new IllegalArgumentException("上限は 0 以上にしてください: " + max);
		}

		Recorder recorder = new Recorder();
		T result = recorder.during(body);
		List<String> statements = recorder.statements();

		if (statements.size() > max) {
			throw new AssertionError(describe(max, statements));
		}

		return result;

	}

	/**
	 * 流れた SQL が上限以下であることを確かめる
	 *
	 * @param max	上限
	 * @param body	処理
	 * @throws AssertionError  上限を超えたとき（流れた SQL を付ける）
	 */
	public static void atMost (int max, Runnable body) {

		atMost(max, asSupplier(body));

	}

	/**
	 * 流れた SQL を取り出す（本数を比べる・決まった表だけ数えるとき）
	 *
	 * @param body	処理
	 * @return	流れた SQL（流れた順。値は {@code ?} のまま）
	 */
	public static List<String> capture (Runnable body) {

		Recorder recorder = new Recorder();
		recorder.during(asSupplier(body));

		return recorder.statements();

	}

	private static Supplier<Void> asSupplier (Runnable body) {

		return () -> {
			body.run();
			return null;
		};

	}

	/* 同じ文をまとめ、多い順に並べる（N+1 がいちばん上に来る） */
	private static String describe (int max, List<String> statements) {

		Map<String, Integer> counts = new LinkedHashMap<>();
		statements.forEach(sql -> counts.merge(sql.strip().replaceAll("\\s+", " "), 1, Integer::sum));

		StringBuilder message = new StringBuilder("SQL が %d 本流れました（上限 %d 本）".formatted(statements.size(), max));

		counts.entrySet().stream()
			.sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
			.forEach(entry -> message.append("\n  %d 回: ".formatted(entry.getValue())).append(entry.getKey()));

		return message.toString();

	}

	/**
	 * SQL の文だけを控える出す先
	 */
	private static final class Recorder implements Tracer {

		private final List<String> statements = Collections.synchronizedList(new ArrayList<>());

		<T> T during (Supplier<T> body) {

			synchronized (SqlCount.class) {

				if (Tracing.enabled()) {
					throw new IllegalStateException("トレースの出す先が登録されているので、SQL を数えられません（SqlCount を入れ子にしたか、Tracing.use が残っています）。テストでは Tracing.off() にしてください"
						+ TestEnv.SEE);
				}

				Tracing.use(this);

			}

			try {
				return body.get();
			} finally {
				Tracing.off();
			}

		}

		List<String> statements () {

			synchronized (statements) {
				return List.copyOf(statements);
			}

		}

		@Override
		public Span start (String name, SpanKind kind, String traceparent, long elapsedNanos) {

			return kind == SpanKind.client ? new StatementSpan(statements) : Span.NOOP;

		}

	}

	/**
	 * SQL の文を受け取るだけのスパン
	 */
	private record StatementSpan(List<String> statements) implements Span {

		@Override
		public Span attribute (String key, String value) {

			if (STATEMENT.equals(key) && value != null) {
				statements.add(value);
			}

			return this;

		}

		@Override public Span attribute (String key, long value) { return this; }
		@Override public Span name (String name) { return this; }
		@Override public Span error (Throwable cause) { return this; }
		@Override public String traceparent () { return null; }
		@Override public String traceId () { return null; }
		@Override public String spanId () { return null; }
		@Override public void close () { }

	}

}
