package io.jimble.web.server;

import io.helidon.webserver.ConnectionContext;

import java.io.UncheckedIOException;
import java.time.Duration;

/**
 * 閉じる前に、相手がまだ送っている本文を読み捨てる（lingering close）
 *
 * <p>
 * <b>受け取ったのに読んでいないデータを残してソケットを閉じると、OS は FIN ではなく RST を送る。</b>
 * RST を受けた相手は、まだ読んでいない応答を捨てることがある（RFC 9112 9.6）。
 * 本文が大きすぎて 413 で断るときがこれで、サーバーは 413 を送っているのに、
 * 相手には「接続が切れた」としか見えない。
 * </p>
 *
 * <p>
 * 相手が閉じるか、{@link #IDLE_TIMEOUT} のあいだ何も届かないか、{@link #MAX_DURATION} が過ぎるまで読み捨てる。
 * <b>いつまでも付き合わない。</b>送り続ける相手に接続を握らせないためである。
 * </p>
 */
final class LingeringClose {

	/** 何も届かないまま待つ上限 */
	static final Duration IDLE_TIMEOUT = Duration.ofSeconds(2);

	/** 読み捨てに付き合う上限（送り続ける相手もここで切る） */
	static final Duration MAX_DURATION = Duration.ofSeconds(30);

	/* 接続 */
	private final ConnectionContext context;

	/* 最後に届いた時刻（System.nanoTime） */
	private volatile long lastReadNanos;

	/**
	 * コンストラクタ
	 *
	 * @param context	接続
	 */
	private LingeringClose (ConnectionContext context) {

		this.context = context;
		this.lastReadNanos = System.nanoTime();

	}

	/**
	 * 読み捨てる。戻ったら閉じてよい
	 *
	 * @param context	接続
	 */
	static void drain (ConnectionContext context) {

		new LingeringClose(context).drain();

	}

	/**
	 * 読み捨てる
	 */
	private void drain () {

		/*
		 * helidon のソケットの読み込みには時間切れが無い。
		 * 別の仮想スレッドで時間を見て、切れたらソケットを閉じて読み込みを起こす。
		 */
		Thread watchdog = Thread.ofVirtual().name("jimble-lingering-close").start(this::abortOnTimeout);

		try {
			while (context.serverSocket().get() != null) {
				lastReadNanos = System.nanoTime();
			}
		} catch (UncheckedIOException ignore) {
			// 時間切れで閉じたか、相手が切った。どちらもこのあと閉じるだけ
		} finally {
			watchdog.interrupt();
		}

	}

	/**
	 * 時間が切れたらソケットを閉じる
	 */
	private void abortOnTimeout () {

		long deadline = System.nanoTime() + MAX_DURATION.toNanos();

		try {
			while (true) {
				long now = System.nanoTime();
				long remaining = Math.min(deadline - now, lastReadNanos + IDLE_TIMEOUT.toNanos() - now);
				if (remaining <= 0) {
					context.abortSocket();
					return;
				}
				Thread.sleep(Duration.ofNanos(remaining));
			}
		} catch (InterruptedException ignore) {
			// 読み捨てが先に終わった
		}

	}

}
