package approval.jobs;

import approval.jobs.mq.JobsQueue;

import io.jimble.batch.BatchConfSchema;
import io.jimble.batch.BatchTables;
import io.jimble.core.lifecycle.Startup;
import io.jimble.db.DBUtil;
import io.jimble.db.migration.Migration;
import io.jimble.mq.MqConfSchema;
import io.jimble.mq.MqQueue;
import io.jimble.util.conf.Conf;
import io.jimble.util.conf.ConfCheck;
import io.jimble.web.server.WebConfSchema;

/**
 * 起動のときに必ず通すところ
 *
 * <h2>入口が3つあるので、ここに集める</h2>
 * <p>
 * {@link JobsApp}（Web）/ {@link JobsBatch}（バッチ）/ {@link JobsScheduler}（cron）の
 * どれから起動しても、同じものが用意されている必要がある。
 * </p>
 * <p>
 * <b>Web でもキューのテーブルを作る。</b>
 * バッチとスケジューラだけで作っていると、まっさらな DB に Web だけ立てたとき、
 * <b>キューに積もうとした最初のリクエストが 500 になる</b>
 * （{@code examples/blog} が実際にそうなった）。
 * </p>
 */
public final class Bootstrap {

	/**
	 * 起動の手順。書いた順に走る（順番違いは、1つも走らせずに例外になる）
	 */
	public static final Startup STARTUP = Startup.named("approval-jobs")
		// 書き間違いを、DB に繋ぐ前に言う（要件 D-320）
		.step("設定", () -> ConfCheck.enforce(WebConfSchema.schema(), BatchConfSchema.schema(), MqConfSchema.schema()))
		// 起動時マイグレーション（要件 F-G-07）。ここで登録したものが「DB」の中で走る
		.step("マイグレーション", Migration::install).after("設定")
		// 繋がらなければ例外で止まる
		.step("DB", () -> DBUtil.load(Conf.conf().config(), Bootstrap.class), DBUtil::stop).after("マイグレーション")
		// Web でも要る（入口のどれから起動しても、同じものが用意されているように）
		.step("バッチの表", () -> BatchTables.install(DBUtil.getMainDB())).after("DB")
		.step("キューの表", () -> new MqQueue(JobsQueue.NOTICE).install()).after("DB")
		.build();

	private Bootstrap () {
	}

	/**
	 * 用意する。<b>入口はどれも、いちばん最初にこれを呼ぶ。</b>
	 */
	public static void load () {

		STARTUP.run();

	}

}
