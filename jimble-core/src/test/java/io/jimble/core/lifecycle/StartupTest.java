package io.jimble.core.lifecycle;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 起動の手順（要件 D-325）
 */
class StartupTest {

	private final List<String> log = new ArrayList<>();

	private Runnable note (String text) {

		return () -> log.add(text);

	}

	private Runnable fail (RuntimeException ex) {

		return () -> { throw ex; };

	}

	@Test
	@DisplayName("書いた順に走り、閉じると逆の順に片付ける。閉じたあとは、もう一度走らせられる")
	void runsInOrder () {

		Startup startup = Startup.named("app").step("a", note("a"), note("-a")).step("b", note("b")).after("a").step("c", note("c"), note("-c")).build();

		assertThrows(IllegalStateException.class, () -> startup.require("b"));

		Startup.Running running = startup.run();
		startup.require("a", "b", "c");
		running.close();
		running.close();

		assertEquals(List.of("a", "b", "c", "-c", "-a"), log);
		assertEquals(Startup.State.pending, startup.states().get("a"));
		startup.run().close();
		assertEquals(10, log.size());

	}

	@Test
	@DisplayName("順番違い・書き忘れ・同じ名前は、1つも走らせずに全部言う")
	void preflight () {

		Startup startup = Startup.named("app").step("db", note("db")).after("migration", "conf").step("migration", note("m")).step("db", note("db2")).build();

		assertEquals(3, startup.preflight().size(), startup.preflight().toString());
		String message = assertThrows(IllegalStateException.class, startup::run).getMessage();

		assertTrue(message.contains("\"db\" は \"migration\" より後"), message);
		assertTrue(message.contains("\"conf\" が要りますが"), message);
		assertTrue(message.contains("\"db\" が2つ"), message);
		assertEquals(List.of(), log);

	}

	@Test
	@DisplayName("途中で失敗したら、済んだものを逆の順に片付け、片付けの失敗も添えて元の例外を投げる")
	void failsHalfway () {

		RuntimeException broken = new IllegalStateException("broken");
		RuntimeException dirty = new IllegalStateException("dirty");
		Startup startup = Startup.named("app").step("a", note("a"), note("-a")).step("b", note("b"), fail(dirty)).step("c", fail(broken), note("-c")).step("d", note("d")).build();

		RuntimeException thrown = assertThrows(RuntimeException.class, startup::run);

		assertSame(broken, thrown);
		assertSame(dirty, thrown.getSuppressed()[0]);
		assertEquals(List.of("a", "b", "-a"), log);
		assertEquals(List.of(Startup.State.done, Startup.State.done, Startup.State.failed, Startup.State.pending), List.copyOf(startup.states().values()));

		// 失敗したあとは、やり直せる
		assertSame(broken, assertThrows(RuntimeException.class, startup::run));

	}

	@Test
	@DisplayName("片付けが失敗しても残りを片付け、最初の失敗に残りを添える")
	void failsOnClose () {

		RuntimeException first = new IllegalStateException("1");
		RuntimeException second = new IllegalStateException("2");
		Startup startup = Startup.named("app").step("a", note("a"), note("-a")).step("b", note("b"), fail(second)).step("c", note("c"), fail(first)).build();

		RuntimeException thrown = assertThrows(RuntimeException.class, startup.run()::close);

		assertSame(first, thrown);
		assertSame(second, thrown.getSuppressed()[0]);
		assertEquals("-a", log.getLast());

	}

	@Test
	@DisplayName("2度目は断る（走っている途中に、別のスレッドや処理の中から走らせても）")
	void twice () throws Exception {

		Startup startup = Startup.named("app").step("a", note("a")).build();

		try (Startup.Running _ = startup.run()) {
			assertEquals("この手順を走らせたところ", assertThrows(IllegalStateException.class, startup::run).getCause().getMessage());
		}

		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch leave = new CountDownLatch(1);
		Startup slow = Startup.named("slow").step("a", () -> {
			entered.countDown();
			try {
				leave.await();
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}).build();

		Thread thread = Thread.ofVirtual().start(slow::run);
		entered.await();
		assertEquals(Startup.State.running, slow.states().get("a"));
		assertThrows(IllegalStateException.class, slow::run);
		leave.countDown();
		thread.join();
		slow.require("a");

	}

}
