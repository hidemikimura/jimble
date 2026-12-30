package io.jimble.util.thread;

import java.util.List;

/**
 * 並べて走らせた処理が、全部は成功しなかった（D-317）
 *
 * <p>
 * {@link VirtualThreadManager#joinOrThrow(java.time.Duration)} / {@link ThreadManager#joinOrThrow(java.time.Duration)} が投げる。
 * 何が起きたかは型で分かれる。
 * </p>
 *
 * <ul>
 *   <li>{@link TaskFailedException}：全部終わったが、例外を投げた処理があった</li>
 *   <li>{@link TaskTimeoutException}：時間内に終わらなかった（残りは取り消した）</li>
 *   <li>{@link TaskInterruptedException}：待っている側が割り込まれた（残りは取り消した）</li>
 * </ul>
 *
 * @since 3.6.0
 */
public abstract sealed class TaskException extends RuntimeException
	permits TaskFailedException, TaskTimeoutException, TaskInterruptedException {

	private static final long serialVersionUID = 1L;

	/* 処理が投げた例外（投入した順） */
	private final Throwable[] failures;

	/* 失敗した数（failures に入りきらなかった分も数える） */
	private final long failureCount;

	/**
	 * コンストラクタ
	 *
	 * @param message		メッセージ
	 * @param cause			原因
	 * @param failures		処理が投げた例外（投入した順）
	 * @param failureCount	失敗した数
	 */
	TaskException (String message, Throwable cause, List<Throwable> failures, long failureCount) {

		super(message, cause);

		this.failures = failures.toArray(Throwable[]::new);
		this.failureCount = failureCount;

		// 原因にしたもの以外は suppressed に入れ、ログのスタックトレースに全部出す
		boolean skipped = false;
		for (Throwable failure : failures) {
			if (!skipped && failure == cause) {
				skipped = true;
				continue;
			}
			addSuppressed(failure);
		}

	}

	/**
	 * 処理が投げた例外（<b>投入した順</b>。終わった順ではない）
	 *
	 * <p>持つのは 100 件まで。全部の数は {@link #failureCount()}。</p>
	 *
	 * @return	例外（無ければ空）
	 */
	public final List<Throwable> failures () {

		return List.of(failures);

	}

	/**
	 * 失敗した処理の数
	 *
	 * @return	数
	 */
	public final long failureCount () {

		return failureCount;

	}

}
