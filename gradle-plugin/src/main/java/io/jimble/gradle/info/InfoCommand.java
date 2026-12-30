package io.jimble.gradle.info;

/**
 * 確かめ方の1つ（要件 D-324）
 *
 * @param task		タスクの名前
 * @param verifies	確かめること（{@code verification.json} の段階の名前）。確かめるものでなければ空
 * @param database	DB との関わり
 */
record InfoCommand (String task, String verifies, Database database) {

	/** DB との関わり */
	enum Database {

		/** 触らない */
		none,

		/** 読むだけ */
		reads,

		/** 書き換える */
		writes,

		/** {@code compileJava} の前に自動生成が流れるなら書き換える */
		via_compile;

		String describe (boolean generates) {

			return this == via_compile ? (generates ? writes : none).name() : name();

		}

	}

}
