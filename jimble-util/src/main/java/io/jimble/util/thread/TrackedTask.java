package io.jimble.util.thread;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * 投入した処理1つ（{@link TaskThreads} の中だけで使う。D-317）
 *
 * @param <T>	結果の型
 */
final class TrackedTask<T> extends FutureTask<T> {

	/* 投入した順の番号 */
	private final long sequence;

	/* 結果を受け取れる形（submit）で投入したか */
	private final boolean submitted;

	/* 流量制御（無ければ null） */
	private final Semaphore semaphore;

	/* 終わったときに呼ぶもの */
	private final Consumer<TrackedTask<?>> onDone;

	/* 順番を待っているスレッド（待っていなければ null） */
	private volatile Thread waiter;

	/* 失敗を呼び出し側が受け取ったか */
	private volatile boolean observed = false;

	TrackedTask (long sequence, boolean submitted, Callable<T> body, Semaphore semaphore, Consumer<TrackedTask<?>> onDone) {

		super(body);

		this.sequence = sequence;
		this.submitted = submitted;
		this.semaphore = semaphore;
		this.onDone = onDone;

	}

	long sequence () {

		return sequence;

	}

	/** 失敗を、まだ誰も {@link #get()} などで受け取っていないか */
	boolean isUnobserved () {

		return !observed;

	}

	boolean isSubmitted () {

		return submitted;

	}

	/** 投げた例外（失敗していなければ null）。受け取ったことにはしない */
	Throwable failure () {

		return state() == State.FAILED ? super.exceptionNow() : null;

	}

	/**
	 * 順番を待ってから走らせる
	 *
	 * <p>
	 * <b>待っているあいだも取り消せる。</b>3.5 までは割り込みを見ずに待っていたので、
	 * 時間切れで畳んだあとに、待っていた処理が走り出していた。
	 * </p>
	 */
	@Override
	public void run () {

		if (semaphore == null) {
			super.run();
			return;
		}

		waiter = Thread.currentThread();
		try {
			if (isDone()) {
				return;
			}
			semaphore.acquire();
		} catch (InterruptedException ex) {
			// 始まる前に止められた。失敗ではなく、取り消しにする
			cancel(false);
			Thread.currentThread().interrupt();
			return;
		} finally {
			waiter = null;
		}

		try {
			super.run();
		} finally {
			semaphore.release();
		}

	}

	@Override
	public boolean cancel (boolean mayInterruptIfRunning) {

		boolean canceled = super.cancel(mayInterruptIfRunning);

		// まだ始まっていない（順番待ちの）スレッドは、許可を待たせずに起こす
		Thread waiting = waiter;
		if (canceled && waiting != null && waiting != Thread.currentThread()) {
			waiting.interrupt();
		}

		return canceled;

	}

	@Override
	protected void done () {

		onDone.accept(this);

	}

	@Override
	public T get () throws InterruptedException, ExecutionException {

		try {
			return super.get();
		} catch (ExecutionException ex) {
			observed = true;
			throw ex;
		}

	}

	@Override
	public T get (long timeout, TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {

		try {
			return super.get(timeout, unit);
		} catch (ExecutionException ex) {
			observed = true;
			throw ex;
		}

	}

	@Override
	public Throwable exceptionNow () {

		Throwable failure = super.exceptionNow();
		observed = true;
		return failure;

	}

}
