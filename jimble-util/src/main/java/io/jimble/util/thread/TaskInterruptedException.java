package io.jimble.util.thread;

import java.util.List;

/**
 * 並べて走らせた処理を待っているあいだに、待っている側が割り込まれた（D-317）
 *
 * <p>
 * 終わっていなかった処理は取り消してある。<b>割り込みの印は戻してある</b>
 * （{@code Thread.currentThread().isInterrupted()} が true）ので、呼び出し側で立て直さなくてよい。
 * </p>
 *
 * @since 3.6.0
 */
public final class TaskInterruptedException extends TaskException {

	private static final long serialVersionUID = 1L;

	/**
	 * コンストラクタ
	 *
	 * @param cause			割り込み
	 * @param failures		処理が投げた例外（投入した順）
	 * @param failureCount	失敗した数
	 */
	TaskInterruptedException (InterruptedException cause, List<Throwable> failures, long failureCount) {

		super("並べて走らせた処理を待っているあいだに割り込まれました（残りは取り消しました）", cause, failures, failureCount);

	}

}
