package io.jimble.gradle.ai.check;

/**
 * 確かめた結果（要件 D-321）
 *
 * <p>JSON にはこの名前のまま出る。</p>
 */
public enum Outcome {

	/** 確かめて、直すものが無かった */
	passed,

	/** 直すものがある・タスクが落ちた */
	failed,

	/** 一部を確かめられなかった（合格ではない） */
	incomplete,

	/** この実行では確かめていない */
	not_run,

	/** 確かめるものを置いていない（{@code io.jimble.db} を当てていない、など） */
	not_configured

}
