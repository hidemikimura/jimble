package approval.auth;

import io.jimble.core.lifecycle.Startup;
import io.jimble.db.DBUtil;
import io.jimble.db.migration.Migration;
import io.jimble.util.conf.Conf;
import io.jimble.util.conf.ConfCheck;
import io.jimble.web.server.WebConfSchema;

/**
 * 起動のときに必ず通すところ
 *
 * <p>
 * <b>入口は {@link AuthApp} 1つしかないが、テストからも同じものを呼ぶ。</b>
 * テストだけ別に用意すると、<b>入口が変わったときにテストだけ通る</b>状態になる。
 * </p>
 *
 * <p>
 * セッションのテーブルはここでは作らない。
 * <b>DB セッションは最初に使われたときに自分で作る</b>ので、
 * ここに書くと「2か所で同じテーブルを作る」ことになる。
 * </p>
 */
public final class Bootstrap {

	/**
	 * 起動の手順。書いた順に走る（順番違いは、1つも走らせずに例外になる）
	 */
	public static final Startup STARTUP = Startup.named("approval-auth")
		// 書き間違いを、DB に繋ぐ前に言う（要件 D-320）
		.step("設定", () -> ConfCheck.enforce(WebConfSchema.schema()))
		// 起動時マイグレーション（要件 F-G-07）。ここで登録したものが「DB」の中で走る
		.step("マイグレーション", Migration::install).after("設定")
		// 繋がらなければ例外で止まる
		.step("DB", () -> DBUtil.load(Conf.conf().config(), Bootstrap.class), DBUtil::stop).after("マイグレーション")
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
