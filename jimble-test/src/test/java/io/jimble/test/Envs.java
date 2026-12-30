package io.jimble.test;

import io.jimble.util.conf.Conf;

/**
 * 環境を切り替えて走らせる（テスト用）
 */
final class Envs {

	private Envs () {
	}

	static void during (String env, Runnable body) {

		String previous = System.getProperty(Conf.PROPERTY_ENV);
		System.setProperty(Conf.PROPERTY_ENV, env);
		Conf.reload();

		try {
			body.run();
		} finally {

			if (previous == null) {
				System.clearProperty(Conf.PROPERTY_ENV);
			} else {
				System.setProperty(Conf.PROPERTY_ENV, previous);
			}

			Conf.reload();

		}

	}

}
