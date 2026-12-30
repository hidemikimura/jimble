package io.jimble.batch.manager;

import io.jimble.util.conf.ConfKey;
import io.jimble.util.conf.ConfSchema;

import java.util.List;

/**
 * バッチ管理画面の設定キー（D-320）
 *
 * @since 3.6.0
 */
public final class BatchManagerConfSchema {

	private static final ConfSchema SCHEMA = ConfSchema.of("jimble-batch-manager", List.of(

		ConfKey.bool(BatchManagerConf.KEY_ENABLED, "false")
		, ConfKey.string(BatchManagerConf.KEY_PATH, "/jimble/batch/manager")
		, ConfKey.string(BatchManagerConf.KEY_REALM, "jimble batch manager")
		, ConfKey.string(BatchManagerConf.KEY_USERNAME, "")
		, ConfKey.string(BatchManagerConf.KEY_PASSWORD, "").asSecret()
	));

	private BatchManagerConfSchema () {
	}

	/**
	 * 定義
	 *
	 * @return	定義
	 */
	public static ConfSchema schema () {

		return SCHEMA;

	}

}
