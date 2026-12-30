package io.jimble.util.thread;

import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * スレッド管理（仮想スレッド）
 *
 * <pre>
 * try (VirtualThreadManager threads = new VirtualThreadManager(4)) {
 *     Future&lt;Integer&gt; stock = threads.submit(() -&gt; countStock());
 *     Future&lt;Integer&gt; order = threads.submit(() -&gt; countOrder());
 *     threads.joinOrThrow(Duration.ofSeconds(10));   // 1つでも失敗・時間切れなら、ここで例外
 *     show(stock.resultNow(), order.resultNow());
 * }
 * </pre>
 *
 * <p>
 * <b>{@code Context.current()} や {@code ScopedValue} は、投入した処理へ引き継がない。</b>
 * </p>
 */
public class VirtualThreadManager extends TaskThreads {

	/**
	 * コンストラクタ.
	 */
	public VirtualThreadManager() {

		super(Executors.newVirtualThreadPerTaskExecutor(), null);

	}

	/**
	 * コンストラクタ
	 *
	 * @param pool  同時に走らせる数（待っているスレッドも作られる）
	 */
	public VirtualThreadManager(int pool) {

		super(Executors.newVirtualThreadPerTaskExecutor(), new Semaphore(pool));

	}

}
