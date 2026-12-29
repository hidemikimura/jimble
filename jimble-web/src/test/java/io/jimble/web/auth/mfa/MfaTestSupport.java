package io.jimble.web.auth.mfa;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import io.jimble.core.trace.RecordingTracer;
import io.jimble.core.trace.Tracing;
import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.util.conf.Conf;
import io.jimble.web.auth.Lockout;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 二要素認証の結合テストで使い回すもの
 */
final class MfaTestSupport {

	/** 秘密鍵を暗号化する鍵を足す設定 */
	private static final String BASE_CONF = """
		session.store = "none"
		auth.mfa.secret_key = "0123456789abcdef0123456789abcdef"
		""";

	private MfaTestSupport () {
	}

	/**
	 * テスト用の設定にして DB を開く
	 *
	 * @param owner	テストのクラス
	 * @return	元の設定
	 */
	static Config open (Class<?> owner) {

		Conf.reload();

		Config original = Conf.conf().config();

		Conf.replace(ConfigFactory.parseString(BASE_CONF).withFallback(original));
		DBUtil.load(Conf.conf().config(), owner);

		return original;

	}

	/**
	 * 閉じて、設定を戻す
	 *
	 * @param original	元の設定
	 */
	static void close (Config original) {

		DBUtil.stop();

		if (original != null) {
			Conf.replace(original);
		}

	}

	/**
	 * 設定を少しだけ変えて走らせ、終わったら戻す
	 *
	 * @param hocon	変える設定
	 * @param body	中身
	 */
	static void withConf (String hocon, Runnable body) {

		Config before = Conf.conf().config();

		Conf.replace(ConfigFactory.parseString(hocon).withFallback(before));

		try {
			body.run();
		} finally {
			Conf.replace(before);
		}

	}

	/**
	 * 流れた SQL を集める
	 *
	 * @param body	中身
	 * @return	SQL（流れた順）
	 */
	static List<String> sqlOf (Runnable body) {

		RecordingTracer tracer = new RecordingTracer();

		Tracing.use(tracer);

		try {
			body.run();
		} finally {
			Tracing.off();
		}

		return tracer.spans().stream()
			.map(span -> String.valueOf(span.attributes().get("db.statement")))
			.toList();

	}

	/**
	 * 登録とロックアウトを消す
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 */
	static void clean (String realm, long userId) {

		Mfa.disable(realm, userId);
		Lockout.clear(lockoutKey(realm, userId));

	}

	/**
	 * ロックアウトの単位
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @return	単位
	 */
	static String lockoutKey (String realm, long userId) {

		return realm.isEmpty() ? "mfa:" + userId : "mfa:" + realm + ":" + userId;

	}

	/**
	 * 登録して有効にする（1つ前の窓のコードで。いまのコードをテストで使えるように）
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @return	登録したもの
	 */
	static Mfa.Enrollment enrollAndActivate (String realm, long userId) {

		Mfa.Enrollment enrollment = Mfa.enroll(realm, userId, "member@example.com");

		assertTrue(Mfa.activate(realm, userId, codeAt(enrollment, -MfaConf.period())));

		return enrollment;

	}

	/**
	 * いまのコード
	 *
	 * @param enrollment	登録したもの
	 * @return	コード
	 */
	static String codeFor (Mfa.Enrollment enrollment) {

		return codeAt(enrollment, 0);

	}

	/**
	 * ずらした時刻のコード
	 *
	 * @param enrollment	登録したもの
	 * @param offset		ずらす秒数
	 * @return	コード
	 */
	static String codeAt (Mfa.Enrollment enrollment, long offset) {

		return Totp.at(Totp.fromBase32(enrollment.secret())
			, Instant.now().getEpochSecond() + offset, MfaConf.period(), MfaConf.digits());

	}

	/**
	 * 表の名前（製品ごとの囲みつき）
	 *
	 * @param db	DB
	 * @param name	名前
	 * @return	囲んだ名前
	 */
	static String table (DB db, String name) {

		return db.dialect().identifier(name);

	}

}
