package io.jimble.util.thread;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * スレッド管理（プラットフォームスレッドのプール）
 *
 * <p>
 * CPU を使う計算を並べるときに使う。DB や HTTP を待つ処理なら {@link VirtualThreadManager}。
 * 使い方は同じ（{@code submit} して {@code joinOrThrow} で待つ）。
 * </p>
 *
 * <p>
 * <b>{@code Context.current()} や {@code ScopedValue} は、投入した処理へ引き継がない。</b>
 * </p>
 */
public class ThreadManager extends TaskThreads {

	/* 仕事の無いスレッドを残す秒数 */
	private static final long KEEP_ALIVE_SECONDS = 5;

	/* スレッドプール数 */
	private final int threadPoolCount;

	/**
	 * コンストラクタ
	 */
	public ThreadManager() {

		this(getRuntimeCpuCount() * 2);

	}

	/**
	 * コンストラクタ
	 *
	 * @param threadPoolCount	スレッドプール数
	 */
	public ThreadManager(int threadPoolCount) {

		super(pool(threadPoolCount), null);

		this.threadPoolCount = threadPoolCount;

	}

	/*
	 * 仕事の無いスレッドは終わらせる（3.6.0）。
	 * それまでは閉じ忘れると、threadPoolCount 本の（デーモンでない）スレッドが残り、JVM が終わらなかった。
	 */
	private static ThreadPoolExecutor pool (int threadPoolCount) {

		ThreadPoolExecutor pool = new ThreadPoolExecutor(threadPoolCount, threadPoolCount
			, KEEP_ALIVE_SECONDS, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), new PriorityThreadFactory());
		pool.allowCoreThreadTimeOut(true);
		return pool;

	}

	/**
	 * スレッドプール数を取得する
	 *
	 * @return  スレッドプール数
	 */
	public int getThreadPoolCount () {

		return threadPoolCount;

	}

	/**
	 * 利用可能CPU数を取得する
	 *
	 * @return 利用可能CPU数
	 */
	public static int getRuntimeCpuCount () {

		return Runtime.getRuntime().availableProcessors();

	}

}
