package io.jimble.test;

import io.jimble.util.conf.Conf;

/**
 * テストの部品を動かしてよい環境か
 */
final class TestEnv {

	/** 詳しい説明のページ */
	static final String SEE = "（詳しく: https://jimble.io/ja/testing.md ）";

	private TestEnv () {
	}

	/**
	 * 本番なら断る
	 *
	 * @param what	やろうとしたこと
	 */
	static void refuseProduction (String what) {

		if (Conf.conf().isProduction()) {
			throw refused(what);
		}

	}

	/**
	 * 本番とステージングなら断る（データを消すもの）
	 *
	 * @param what	やろうとしたこと
	 */
	static void refuseSharedData (String what) {

		if (Conf.conf().isProduction() || Conf.conf().isStaging()) {
			throw refused(what);
		}

	}

	private static IllegalStateException refused (String what) {

		return new IllegalStateException("環境が %s なので、%sを断りました。テスト用の環境（-Djimble.env=dbtest など）で動かしてください%s"
			.formatted(Conf.env(), what, SEE));

	}

}
