package io.jimble.util.thread;

import java.util.List;

/**
 * 並べて走らせた処理が、時間内に終わらなかった（D-317）
 *
 * <p>
 * 終わっていなかった処理は<b>取り消してある</b>（割り込みをかけた）。
 * 割り込みを見ない処理は、この例外のあともしばらく走っていることがある。
 * 時間内に失敗していた処理の例外は {@link #failures()} で見る。
 * </p>
 *
 * @since 3.6.0
 */
public final class TaskTimeoutException extends TaskException {

	private static final long serialVersionUID = 1L;

	/* 終わっていなかった数 */
	private final int unfinishedCount;

	/**
	 * コンストラクタ
	 *
	 * @param unfinishedCount	終わっていなかった数
	 * @param failures			処理が投げた例外（投入した順）
	 * @param failureCount		失敗した数
	 */
	TaskTimeoutException (int unfinishedCount, List<Throwable> failures, long failureCount) {

		super("並べて走らせた処理が時間内に終わりませんでした（取り消した数: %d / 失敗した数: %d）"
			.formatted(unfinishedCount, failureCount), null, failures, failureCount);

		this.unfinishedCount = unfinishedCount;

	}

	/**
	 * 時間内に終わらず、取り消した処理の数
	 *
	 * @return	数
	 */
	public int unfinishedCount () {

		return unfinishedCount;

	}

}
