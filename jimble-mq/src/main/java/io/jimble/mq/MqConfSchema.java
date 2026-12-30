package io.jimble.mq;

import io.jimble.util.conf.ConfKey;
import io.jimble.util.conf.ConfSchema;

import java.util.List;

/**
 * jimble-mq の設定キー（D-320）
 *
 * @since 3.6.0
 */
public final class MqConfSchema {

	private static final ConfSchema SCHEMA = ConfSchema.of("jimble-mq", List.of(

		ConfKey.duration(MqConf.KEY_POLL_MIN, "10ms")
		, ConfKey.duration(MqConf.KEY_POLL_MAX, "1s")
		, ConfKey.duration(MqConf.KEY_RETRY_BACKOFF, "10s")
		, ConfKey.duration(MqConf.KEY_RETRY_BACKOFF_MAX, "10m")
		, ConfKey.duration(MqConf.KEY_STALE, "10m")
		, ConfKey.duration(MqConf.KEY_RECOVER_INTERVAL, "1m")
		, ConfKey.integer(MqConf.KEY_THREAD_COUNT + "short_time", "2")
		, ConfKey.integer(MqConf.KEY_THREAD_COUNT + "long_time", "8")
		, ConfKey.string(MqConf.KEY_HINT, "off").oneOf("off", "memory", "redis")
		, ConfKey.duration(MqConf.KEY_SWEEP_INTERVAL, "10s")
		// キューの名前は、書く人が決める
		, ConfKey.list(MqConf.KEY_QUEUES + ".*.data_sources")
	));

	private MqConfSchema () {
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
