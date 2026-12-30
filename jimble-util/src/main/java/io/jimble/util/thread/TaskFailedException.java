package io.jimble.util.thread;

import java.util.List;

/**
 * 並べて走らせた処理のうち、例外を投げたものがあった（D-317）
 *
 * <p>
 * {@link #getCause()} は<b>投入した順でいちばん先の失敗</b>、残りは {@link #getSuppressed()} に入る。
 * 全部まとめて見るなら {@link #failures()}。
 * </p>
 *
 * @since 3.6.0
 */
public final class TaskFailedException extends TaskException {

	private static final long serialVersionUID = 1L;

	/**
	 * コンストラクタ
	 *
	 * @param failures		処理が投げた例外（投入した順。1件以上）
	 * @param failureCount	失敗した数
	 */
	TaskFailedException (List<Throwable> failures, long failureCount) {

		super("並べて走らせた処理が %d 件失敗しました。最初の失敗: %s".formatted(failureCount, failures.getFirst())
			, failures.getFirst(), failures, failureCount);

	}

}
