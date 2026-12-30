package io.jimble.util.thread;

import io.jimble.core.context.Context;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 並べて走らせた処理の失敗・中断・時間切れが、呼び出し側に届くか（D-317）
 *
 * <p>
 * 3.5 までは、子の処理が例外を投げても {@code waitThread()} が正常に戻り、
 * <b>成功したと思って先へ進んでいた。</b>
 * </p>
 */
@Timeout(30)
class TaskThreadsTest {

	private static final Duration LONG = Duration.ofSeconds(20);

	/** どちらのスレッドでも同じ約束であること */
	enum Kind {

		platform { @Override TaskThreads create () { return new ThreadManager(4); } },
		virtual { @Override TaskThreads create () { return new VirtualThreadManager(); } },
		limited { @Override TaskThreads create () { return new VirtualThreadManager(4); } };

		abstract TaskThreads create ();

	}

	@AfterEach
	void tearDown () {

		Log.resetSink();
		// 割り込みの印を次のテストへ残さない
		Thread.interrupted();

	}

	private static void sleepForever () throws InterruptedException {

		Thread.sleep(Duration.ofHours(1));

	}

	// region 成功と失敗

	@Test
	@DisplayName("D-317 全部成功すれば、そのまま進める")
	void allSucceed () {

		// docs:begin thread-join
		try (VirtualThreadManager threads = new VirtualThreadManager(4)) {

			Future<Integer> stock = threads.submit(() -> countStock());
			Future<Integer> order = threads.submit(() -> countOrder());

			// 1つでも失敗・時間切れなら、ここで例外。先へ進まない
			threads.joinOrThrow(Duration.ofSeconds(10));

			int total = stock.resultNow() + order.resultNow();
			assertEquals(5, total);

		}
		// docs:end

	}

	private static int countStock () {

		return 2;

	}

	private static int countOrder () {

		return 3;

	}

	@ParameterizedTest
	@EnumSource(Kind.class)
	@DisplayName("D-317 1件失敗したら joinOrThrow が投げる。元の例外が cause、残りは最後まで走る")
	void oneFails (Kind kind) {

		IOException broken = new IOException("壊れた");
		AtomicInteger finished = new AtomicInteger();

		try (TaskThreads threads = kind.create()) {

			Future<Object> failed = threads.submit(() -> { throw broken; });
			for (int i = 0; i < 5; i++) {
				threads.submit(finished::incrementAndGet);
			}

			TaskFailedException ex = assertThrows(TaskFailedException.class, () -> threads.joinOrThrow(LONG));

			assertSame(broken, ex.getCause());
			assertEquals(List.of(broken), ex.failures());
			assertEquals(1, ex.failureCount());
			assertEquals(5, finished.get(), "失敗したあとの処理が走っていません");
			assertSame(broken, assertThrows(ExecutionException.class, failed::get).getCause());

			// もう一度待っても、成功したことにはならない
			assertThrows(TaskFailedException.class, () -> threads.joinOrThrow(LONG));

		}

	}

	@ParameterizedTest
	@EnumSource(Kind.class)
	@DisplayName("D-317 複数の失敗は、終わった順ではなく投入した順に並ぶ")
	void severalFailInSubmitOrder (Kind kind) {

		CountDownLatch lastFailed = new CountDownLatch(1);

		try (TaskThreads threads = kind.create()) {

			threads.submit(() -> {
				lastFailed.await();
				throw new IllegalStateException("先に入れた");
			});
			threads.submit(() -> "成功");
			threads.submit(() -> {
				lastFailed.countDown();
				throw new IOException("後に入れた");
			});

			TaskFailedException ex = assertThrows(TaskFailedException.class, () -> threads.joinOrThrow(LONG));

			assertEquals("先に入れた", ex.getCause().getMessage());
			assertEquals(1, ex.getSuppressed().length);
			assertEquals("後に入れた", ex.getSuppressed()[0].getMessage());
			assertEquals(List.of("先に入れた", "後に入れた"), ex.failures().stream().map(Throwable::getMessage).toList());

		}

	}

	@ParameterizedTest
	@EnumSource(Kind.class)
	@DisplayName("D-317 execute の失敗も joinOrThrow が集める（標準エラーへも、これまでどおり出る）")
	void executeFailureIsCollected (Kind kind) throws Exception {

		IllegalStateException broken = new IllegalStateException("壊れた");
		CountDownLatch handled = new CountDownLatch(1);
		AtomicReference<Throwable> uncaught = new AtomicReference<>();

		try (TaskThreads threads = kind.create()) {

			threads.execute(() -> {
				Thread.currentThread().setUncaughtExceptionHandler((thread, ex) -> {
					uncaught.set(ex);
					handled.countDown();
				});
				throw broken;
			});

			assertSame(broken, assertThrows(TaskFailedException.class, () -> threads.joinOrThrow(LONG)).getCause());

		}

		assertTrue(handled.await(5, TimeUnit.SECONDS), "UncaughtExceptionHandler に届いていません");
		assertSame(broken, uncaught.get());

	}

	@Test
	@DisplayName("D-317 回し続けても失敗を溜め込まない（数は全部数える）")
	void failuresAreCapped () {

		try (VirtualThreadManager threads = new VirtualThreadManager()) {

			for (int i = 0; i < 150; i++) {
				String name = "n" + i;
				threads.submit(() -> { throw new IllegalStateException(name); });
			}

			TaskFailedException ex = assertThrows(TaskFailedException.class, () -> threads.joinOrThrow(LONG));

			assertEquals(150, ex.failureCount());
			assertEquals(TaskThreads.MAX_FAILURES, ex.failures().size());
			assertEquals("n0", ex.getCause().getMessage());
			assertEquals("n99", ex.failures().getLast().getMessage());

		}

	}

	@Test
	@DisplayName("D-317 自分で取り消した処理は、失敗に数えない")
	void canceledByCallerIsNotFailure () {

		try (VirtualThreadManager threads = new VirtualThreadManager()) {

			Future<?> unwanted = threads.submit(() -> { sleepForever(); return null; });
			threads.submit(() -> "成功");

			assertTrue(unwanted.cancel(true));
			threads.joinOrThrow(LONG);

		}

	}

	// endregion

	// region 時間切れ・割り込み・取り消し

	@ParameterizedTest
	@EnumSource(Kind.class)
	@DisplayName("D-317 時間切れは TaskTimeoutException。残りには割り込みがかかり、先の失敗も見える")
	void timeout (Kind kind) throws Exception {

		CountDownLatch interrupted = new CountDownLatch(1);
		IllegalStateException broken = new IllegalStateException("先に失敗");

		try (TaskThreads threads = kind.create()) {

			Future<Object> failed = threads.submit(() -> { throw broken; });
			assertThrows(ExecutionException.class, failed::get);

			Future<?> slow = threads.submit(() -> {
				try {
					sleepForever();
				} catch (InterruptedException ex) {
					interrupted.countDown();
					throw ex;
				}
				return null;
			});

			TaskTimeoutException ex = assertThrows(TaskTimeoutException.class
				, () -> threads.joinOrThrow(Duration.ofMillis(200)));

			assertEquals(1, ex.unfinishedCount());
			assertEquals(List.of(broken), ex.failures());
			assertSame(broken, ex.getSuppressed()[0]);
			assertTrue(slow.isCancelled());
			assertTrue(interrupted.await(5, TimeUnit.SECONDS), "残りに割り込みがかかっていません");

			assertThrows(TaskTimeoutException.class, () -> threads.joinOrThrow(LONG), "2度目は成功に見えます");

		}

	}

	@Test
	@DisplayName("D-317 時間切れのとき、始まっていない処理は走らせず、Future も待たせない（プール）")
	void queuedTasksAreCanceledInPool () {

		assertQueuedTasksAreCanceled(new ThreadManager(1));

	}

	@Test
	@DisplayName("D-317 時間切れのとき、始まっていない処理は走らせず、Future も待たせない（本数を絞った仮想スレッド）")
	void queuedTasksAreCanceledInSemaphore () {

		assertQueuedTasksAreCanceled(new VirtualThreadManager(1));

	}

	private static void assertQueuedTasksAreCanceled (TaskThreads threads) {

		AtomicBoolean ran = new AtomicBoolean();
		CountDownLatch started = new CountDownLatch(1);

		try (threads) {

			threads.submit(() -> { started.countDown(); sleepForever(); return null; });
			started.await();
			Future<?> queued = threads.submit(() -> { ran.set(true); return null; });

			TaskTimeoutException ex = assertThrows(TaskTimeoutException.class
				, () -> threads.joinOrThrow(Duration.ofMillis(100)));

			assertEquals(2, ex.unfinishedCount());
			assertThrows(CancellationException.class, () -> queued.get(5, TimeUnit.SECONDS));

		} catch (InterruptedException ex) {
			throw new AssertionError(ex);
		}

		assertFalse(ran.get(), "取り消したはずの処理が走っています");

	}

	@Test
	@DisplayName("D-317 awaitTermination が時間切れになったら、許可を待っていた処理も走らせない")
	void awaitTerminationDropsWaiting () throws Exception {

		AtomicBoolean ran = new AtomicBoolean();
		CountDownLatch started = new CountDownLatch(1);
		VirtualThreadManager threads = new VirtualThreadManager(1);

		threads.execute(() -> {
			started.countDown();
			try {
				sleepForever();
			} catch (InterruptedException ignore) {
				// 畳まれた
			}
		});
		started.await();
		threads.execute(() -> ran.set(true));

		assertFalse(threads.awaitTermination(100, TimeUnit.MILLISECONDS));
		assertThrows(TaskTimeoutException.class, () -> threads.joinOrThrow(LONG), "そのあと成功に見えます");
		assertFalse(ran.get(), "畳んだあとに走り出しています");

	}

	@Test
	@DisplayName("D-317 許可を待っている処理は、cancel ですぐ外れる")
	void cancelWakesWaiting () throws Exception {

		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicBoolean ran = new AtomicBoolean();

		try (VirtualThreadManager threads = new VirtualThreadManager(1)) {

			threads.submit(() -> { started.countDown(); release.await(); return null; });
			started.await();

			Future<?> waiting = threads.submit(() -> { ran.set(true); return null; });
			assertTrue(waiting.cancel(false));

			Future<String> next = threads.submit(() -> "次");
			release.countDown();
			threads.joinOrThrow(LONG);

			assertEquals("次", next.resultNow());
			assertFalse(ran.get());

		}

	}

	@ParameterizedTest
	@EnumSource(Kind.class)
	@DisplayName("D-317 待っている側が割り込まれたら TaskInterruptedException。印は残り、残りは取り消す")
	void interrupted (Kind kind) {

		try (TaskThreads threads = kind.create()) {

			Future<?> slow = threads.submit(() -> { sleepForever(); return null; });

			Thread.currentThread().interrupt();

			TaskInterruptedException ex = assertThrows(TaskInterruptedException.class, () -> threads.joinOrThrow(LONG));

			assertInstanceOf(InterruptedException.class, ex.getCause());
			assertTrue(Thread.interrupted(), "割り込みの印が消えています");
			assertTrue(slow.isCancelled());

		}

	}

	@Test
	@DisplayName("D-317 全部終わっていれば、割り込みの印があっても成功は成功")
	void finishedBeforeInterrupt () {

		VirtualThreadManager threads = new VirtualThreadManager();
		threads.submit(() -> "成功");
		threads.waitThread();

		Thread.currentThread().interrupt();
		threads.joinOrThrow(Duration.ZERO);

		assertTrue(Thread.interrupted());

	}

	@Test
	@DisplayName("D-317 cancelAll のあとの joinOrThrow は CancellationException。閉じるのは静か")
	void cancelAll () {

		try (VirtualThreadManager threads = new VirtualThreadManager()) {

			Future<?> slow = threads.submit(() -> { sleepForever(); return null; });

			threads.cancelAll();

			assertTrue(slow.isCancelled());
			assertThrows(CancellationException.class, () -> threads.joinOrThrow(LONG));

		}

	}

	// endregion

	// region 閉じる

	@ParameterizedTest
	@EnumSource(Kind.class)
	@DisplayName("D-317 待ったあと・閉じたあとの投入は断る")
	void rejectsAfterClose (Kind kind) {

		TaskThreads joined = kind.create();
		joined.joinOrThrow(LONG);
		assertThrows(RejectedExecutionException.class, () -> joined.submit(() -> 1));

		TaskThreads closed = kind.create();
		closed.close();
		closed.close();
		assertThrows(RejectedExecutionException.class, () -> closed.submit(() -> 1));
		assertThrows(RejectedExecutionException.class, () -> closed.execute(() -> {}));

		// 断った分は、終わっていない処理として残らない
		closed.joinOrThrow(Duration.ZERO);

	}

	@Test
	@DisplayName("D-317 joinOrThrow を書き忘れて閉じたら、残りを取り消して例外")
	void closeWithoutJoin () {

		AtomicReference<Future<?>> slow = new AtomicReference<>();

		assertThrows(IllegalStateException.class, () -> {
			try (VirtualThreadManager threads = new VirtualThreadManager()) {
				slow.set(threads.submit(() -> { sleepForever(); return null; }));
			}
		});

		assertTrue(slow.get().isCancelled());

	}

	@Test
	@DisplayName("D-317 誰も見ていない失敗があれば、閉じるときに投げる。get で受け取っていれば静か")
	void closeReportsUnobservedFailure () throws Exception {

		IllegalStateException broken = new IllegalStateException("壊れた");

		VirtualThreadManager unseen = new VirtualThreadManager();
		Future<?> failed = unseen.submit(() -> { throw broken; });
		while (!failed.isDone()) {
			Thread.sleep(1);
		}
		assertSame(broken, assertThrows(TaskFailedException.class, unseen::close).getCause());

		try (VirtualThreadManager seen = new VirtualThreadManager()) {
			Future<?> future = seen.submit(() -> { throw broken; });
			assertThrows(ExecutionException.class, future::get);
		}

	}

	@Test
	@DisplayName("D-317 本体が投げた例外を、閉じるときの例外で隠さない")
	void closeDoesNotHideBodyFailure () {

		IOException body = new IOException("本体");

		IOException ex = assertThrows(IOException.class, () -> {
			try (VirtualThreadManager threads = new VirtualThreadManager()) {
				threads.submit(() -> { sleepForever(); return null; });
				throw body;
			}
		});

		assertSame(body, ex);
		assertInstanceOf(IllegalStateException.class, ex.getSuppressed()[0]);

	}

	// endregion

	// region 終了だけを待つ口（これまでの約束）

	@ParameterizedTest
	@EnumSource(Kind.class)
	@DisplayName("D-317 waitThread / awaitTermination は、失敗があっても正常に戻る（これまでどおり）")
	void oldWaitsKeepTheirMeaning (Kind kind) {

		Log.sink((loggerName, level, message, data, throwable) -> {});

		TaskThreads waited = kind.create();
		AtomicInteger done = new AtomicInteger();
		waited.submit(() -> { throw new IllegalStateException("壊れた"); });
		waited.execute(done::incrementAndGet);
		waited.waitThread();
		assertEquals(1, done.get());

		// そのあとで成否を確かめられる
		assertThrows(TaskFailedException.class, () -> waited.joinOrThrow(Duration.ZERO));

		TaskThreads awaited = kind.create();
		awaited.submit(() -> { throw new IllegalStateException("壊れた"); });
		assertTrue(awaited.awaitTermination(20, TimeUnit.SECONDS));

	}

	@Test
	@DisplayName("D-317 終了だけを待つと submit の失敗はどこにも出ないので、ログに出す")
	void unobservedSubmitIsLogged () {

		List<Throwable> logged = new CopyOnWriteArrayList<>();
		Log.sink((loggerName, level, message, data, throwable) -> {
			if (throwable != null) {
				logged.add(throwable);
			}
		});

		IllegalStateException broken = new IllegalStateException("壊れた");
		VirtualThreadManager threads = new VirtualThreadManager();
		threads.submit(() -> { throw broken; });
		threads.waitThread();

		assertEquals(List.of(broken), logged);

	}

	@Test
	@DisplayName("D-317 waitThread は割り込まれても待ち切り、印を残す")
	void waitThreadKeepsInterrupt () {

		AtomicBoolean done = new AtomicBoolean();
		VirtualThreadManager threads = new VirtualThreadManager();
		threads.execute(() -> {
			ThreadUtil.sleep(200);
			done.set(true);
		});

		Thread.currentThread().interrupt();
		threads.waitThread();

		assertTrue(Thread.interrupted(), "割り込みの印が消えています");
		assertTrue(done.get(), "終わる前に戻っています");

	}

	@Test
	@DisplayName("D-317 awaitTermination は割り込まれたら false（終わったことにしない）")
	void awaitTerminationInterrupted () {

		VirtualThreadManager threads = new VirtualThreadManager();
		Future<?> slow = threads.submit(() -> { sleepForever(); return null; });

		Thread.currentThread().interrupt();

		assertFalse(threads.awaitTermination(20, TimeUnit.SECONDS));
		assertTrue(Thread.interrupted(), "割り込みの印が消えています");
		assertTrue(slow.isCancelled());

	}

	// endregion

	// region スレッドと引き継ぎ

	@Test
	@DisplayName("D-317 閉じ忘れても、プールのスレッドは残り続けない")
	void idlePoolThreadsEnd () throws Exception {

		ThreadManager threads = new ThreadManager(2);
		Thread worker = threads.submit(Thread::currentThread).get();

		worker.join(Duration.ofSeconds(15));

		assertFalse(worker.isAlive(), "仕事の無いスレッドが残っています（JVM が終わりません）");

		// 本数が 0 に戻っても、続けて使える
		assertEquals(1, threads.submit(() -> 1).get());
		threads.joinOrThrow(LONG);

	}

	private static final ScopedValue<String> SCOPED = ScopedValue.newInstance();

	/** Context を1つ作るだけのもの */
	private static final class PlainContext extends Context<PlainContext> {

		@Override
		protected PlainContext self () {

			return this;

		}

	}

	@ParameterizedTest
	@EnumSource(Kind.class)
	@DisplayName("D-317 Context も ScopedValue も引き継がない。要る値は投入する前に取り出して渡す")
	void contextIsNotInherited (Kind kind) {

		List<Object> seen = new ArrayList<>();

		try (PlainContext context = new PlainContext()) {
			context.run(() -> ScopedValue.where(SCOPED, "外").run(() -> {

				assertTrue(Context.isBound());

				String executionId = Context.current().executionId();

				try (TaskThreads threads = kind.create()) {

					Future<Boolean> bound = threads.submit(Context::isBound);
					Future<String> scoped = threads.submit(() -> SCOPED.isBound() ? SCOPED.get() : null);
					Future<String> passed = threads.submit(() -> executionId);

					threads.joinOrThrow(LONG);

					seen.add(bound.resultNow());
					assertNull(scoped.resultNow());
					assertEquals(executionId, passed.resultNow());

				}

			}));
		}

		assertEquals(List.of(false), seen);

	}

	// endregion

	/** Data を使う処理でも、結果はそのまま受け取れる */
	@Test
	@DisplayName("submit の結果は型のまま返る")
	void typedResult () throws Exception {

		try (ThreadManager threads = new ThreadManager()) {
			Future<Data> row = threads.submit(() -> new Data().putData("a", 1));
			assertEquals(1, row.get().getInt("a"));
		}

	}

}
