package io.jimble.batch;

import io.jimble.batch.scheduler.SchedulerConf;
import io.jimble.util.conf.ConfKey;
import io.jimble.util.conf.ConfSchema;

import java.util.List;

/**
 * jimble-batch の設定キー（{@code batch.*} と {@code scheduler.*}）（D-320）
 *
 * @since 3.6.0
 */
public final class BatchConfSchema {

	private static final ConfSchema SCHEMA = ConfSchema.of("jimble-batch", List.of(

		// 空ならホスト名
		ConfKey.string(BatchConf.KEY_SCHEDULER_ID, "")
		, ConfKey.duration(BatchConf.KEY_HEARTBEAT, "3s")
		, ConfKey.duration(BatchConf.KEY_ALIVE, "10s")
		, ConfKey.duration(BatchConf.KEY_CANCEL_CHECK, "3s")
		, ConfKey.duration(BatchConf.KEY_PROGRESS, "5s")
		, ConfKey.duration(BatchConf.KEY_ALL_STOP, "1h")

		, ConfKey.duration(SchedulerConf.KEY_RELOAD_INTERVAL, "10s")
		, ConfKey.duration(SchedulerConf.KEY_TICK_INTERVAL, "1s")
		, ConfKey.duration(SchedulerConf.KEY_EXIT_CHECK, "3s")
		, ConfKey.integer(SchedulerConf.KEY_EXECUTE_THREADS, "10")
		, ConfKey.duration(SchedulerConf.KEY_CLAIM_STAGGER, "1s")
		, ConfKey.string(SchedulerConf.KEY_QUEUE_NAME, "mq_scheduler")
	));

	private BatchConfSchema () {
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
