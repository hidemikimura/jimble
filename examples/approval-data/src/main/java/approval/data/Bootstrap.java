package approval.data;

import approval.data.migration.SeedRatesCodeMigration;

import io.jimble.core.lifecycle.Startup;
import io.jimble.db.DBUtil;
import io.jimble.db.migration.Migration;
import io.jimble.db.migration.code.CodeMigration;
import io.jimble.util.conf.Conf;
import io.jimble.util.conf.ConfCheck;
import io.jimble.web.server.WebConfSchema;

/**
 * 起動のときに必ず通すところ
 *
 * <p>
 * <b>入口が何であれ、ここを通す。</b>Web も結合テストも同じものを呼ぶ。
 * 入口ごとに用意するものが違うと、
 * 「Web だけ立てたら最初のリクエストが 500」のような形で出る。
 * </p>
 */
public final class Bootstrap {

	/**
	 * 起動の手順。書いた順に走る（順番違いは、1つも走らせずに例外になる）
	 */
	public static final Startup STARTUP = Startup.named("approval-data")
		// 書き間違いを、DB に繋ぐ前に言う（要件 D-320）
		.step("設定", () -> ConfCheck.enforce(WebConfSchema.schema()))
		// コードマイグレーション（要件 F-G-18）。クラスパスは走査しないので、ここに並べたものだけが、「DB」の最後に走る
		.step("コードマイグレーション", () -> CodeMigration.add(new SeedRatesCodeMigration()))
		// 起動時マイグレーション（要件 F-G-07）。ここで登録したものが「DB」の中で走る
		.step("マイグレーション", Migration::install).after("設定")
		// 繋がらなければ例外で止まる
		.step("DB", () -> DBUtil.load(Conf.conf().config(), Bootstrap.class), DBUtil::stop).after("マイグレーション", "コードマイグレーション")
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
