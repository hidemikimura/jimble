package io.jimble.batch;

/**
 * どの結果を終了コード 0 にするか（D-326）
 *
 * <pre>
 * BatchResult result = BatchExecutor.start(args);
 * System.exit(result.exitCode(ExitCodePolicy.completed_only));
 * </pre>
 *
 * <table>
 * <caption>終了コード</caption>
 * <tr><th>結果</th><th>completed_only</th><th>allow_skipped</th></tr>
 * <tr><td>completed</td><td>0</td><td>0</td></tr>
 * <tr><td>error / canceled</td><td>1</td><td>1</td></tr>
 * <tr><td>skipped_disabled / skipped_concurrent / skipped_all_stopped</td><td>1</td><td>0</td></tr>
 * <tr><td>skipped_not_registered / skipped_no_master</td><td>1</td><td>1</td></tr>
 * <tr><td>invalid_args</td><td>1</td><td>1</td></tr>
 * </table>
 *
 * @since 3.6.0
 */
public enum ExitCodePolicy {

	/** 最後まで走ったときだけ 0。<b>迷ったらこちら</b>（走らなかったことに、cron や監視が気づける） */
	completed_only,

	/**
	 * 運用で止めているだけのスキップ（無効・同時実行数の上限・全バッチ停止）も 0
	 *
	 * <p>
	 * <b>登録されていない・マスタに無い・引数が足りないは 0 にしない。</b>
	 * どれも {@code isSkipped()} は true だが、{@code class=} の綴り違いや登録し忘れで、待っても走らない。
	 * </p>
	 */
	allow_skipped

	;

	/**
	 * 0 にする結果か
	 *
	 * @param result	結果
	 * @return	0 にする場合 = true
	 */
	boolean accepts (BatchResult result) {

		// default を書かない。結果が増えたら、ここで決めるまでコンパイルが通らない
		return switch (result) {
			case completed -> true;
			case skipped_disabled, skipped_concurrent, skipped_all_stopped -> this == allow_skipped;
			case error, canceled, skipped_not_registered, skipped_no_master, invalid_args -> false;
		};

	}

}
