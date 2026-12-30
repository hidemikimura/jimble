package io.jimble.mq;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;

import io.jimble.core.lifecycle.CancelOrderNotify;
import io.jimble.db.DB;
import io.jimble.mq.status.MqExecuteType;
import io.jimble.mq.status.MqStatus;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import io.jimble.util.thread.TaskFailedException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * キューが回らなかったことが、呼び出し側に届くか（D-317）
 *
 * <p>
 * 3.5 までは、{@code startAll} で回したキューが起動に失敗しても、標準エラーに出るだけで
 * <b>{@code startAll} は正常に戻っていた</b>（プロセスは終了コード 0 で終わる）。DB は使わない。
 * </p>
 */
@Timeout(30)
class MqStartFailureTest {

	private final Config original = Conf.conf().config();

	/** 登録があるだけの Executor */
	private static final class NoticeExecutor extends MqExecutor {

		@Override public String queueName () { return "mq_test"; }
		@Override public String key () { return "notice"; }
		@Override public MqExecuteType executeType () { return MqExecuteType.short_time; }
		@Override public MqStatus execute (DB db, Data row) { return MqStatus.completed; }

	}

	/** はじめから止めてある */
	private static final class Canceled implements CancelOrderNotify {

		@Override public boolean isCancelOrder () { return true; }
		@Override public void doCancel () { }

	}

	@AfterEach
	void tearDown () {

		MqRegistry.clear();
		Conf.replace(original);
		Log.resetSink();

	}

	@Test
	@DisplayName("D-317 startAll は、回らなかったキューがあれば例外にする")
	void startAllReportsFailure () {

		Conf.replace(ConfigFactory.parseString("mq.queues.mq_test.data_sources = [ no_such_db ]").withFallback(original));
		MqRegistry.add(NoticeExecutor::new);

		List<Throwable> logged = new CopyOnWriteArrayList<>();
		Log.sink((loggerName, level, message, data, throwable) -> {
			if (throwable != null) {
				logged.add(throwable);
			}
		});

		// 登録の無いキュー（警告だけで終わる）と一緒に回しても、失敗は隠れない
		TaskFailedException ex = assertThrows(TaskFailedException.class
			, () -> MqQueue.startAll(new Canceled(), new MqQueue("mq_empty"), new MqQueue("mq_test")));

		assertInstanceOf(MqException.class, ex.getCause());
		assertEquals(List.of(ex.getCause()), logged, "その場でログに出ていません");

	}

}
