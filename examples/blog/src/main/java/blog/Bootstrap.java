package blog;

import blog.mq.NoticeExecutor;

import io.jimble.batch.BatchConfSchema;
import io.jimble.batch.BatchTables;
import io.jimble.batch.manager.BatchManagerConfSchema;
import io.jimble.core.lifecycle.Startup;
import io.jimble.db.DBUtil;
import io.jimble.db.migration.Migration;
import io.jimble.mcp.McpConfSchema;
import io.jimble.mq.MqConfSchema;
import io.jimble.mq.MqQueue;
import io.jimble.util.conf.Conf;
import io.jimble.util.conf.ConfCheck;
import io.jimble.web.server.WebConfSchema;

/**
 * 起動のときに必ず通すところ
 *
 * <p>
 * <b>入口が3つある</b>（{@link BlogApp} / {@link BlogBatch} / {@link BlogScheduler}）。
 * それぞれが自分の分だけ用意していると、<b>入口ごとに違う状態で動く。</b>
 * </p>
 *
 * <h2>実際に壊れた</h2>
 * <p>
 * MQ のテーブルを作っていたのは {@code BlogBatch} と {@code BlogScheduler} だけだった。
 * ところが<b>記事を登録するのは Web のほう</b>で、その中でキューに積んでいる。
 * </p>
 * <p>
 * <b>いちどでもバッチを動かしたマシンでは動いてしまう。</b>
 * まっさらな DB で Web だけ立てると、
 * 記事の登録が「トランザクションのコミットに失敗しました」で 500 になる。
 * 手元では気づけず、CI（まっさらな DB）で初めて出た。
 * </p>
 *
 * <h2>原則1 との折り合い</h2>
 * <p>
 * 「起動の順番が入口に全部書いてある」のが原則だが、
 * <b>同じことを3か所に書くと、そのうち1か所だけ古くなる。</b>
 * 順番そのものはここに上から書いてあるので、入口からは1行辿れば読める。
 * </p>
 */
public final class Bootstrap {

	/**
	 * 起動の手順。書いた順に走る（順番違いは、1つも走らせずに例外になる）
	 */
	public static final Startup STARTUP = Startup.named("blog")
		// 書き間違いを、DB に繋ぐ前に言う（要件 D-320）
		.step("設定", () -> ConfCheck.enforce(WebConfSchema.schema(), BatchConfSchema.schema(), MqConfSchema.schema()
			, BatchManagerConfSchema.schema(), McpConfSchema.schema()))
		// 起動時マイグレーション（要件 F-G-07）。ここで登録したものが「DB」の中で走る
		.step("マイグレーション", Migration::install).after("設定")
		// 繋がらなければ例外で止まる
		.step("DB", () -> DBUtil.load(Conf.conf().config(), Bootstrap.class), DBUtil::stop).after("マイグレーション")
		// Web でも要る。BlogApp がバッチ管理画面を組み込み、記事を登録したときにキューへ積む
		.step("バッチの表", () -> BatchTables.install(DBUtil.getMainDB())).after("DB")
		.step("キューの表", () -> new MqQueue(NoticeExecutor.QUEUE_NAME).install()).after("DB")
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
