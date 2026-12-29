package io.jimble.web.auth.mfa;

import com.typesafe.config.Config;
import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.FrameworkTables;
import io.jimble.db.Tx;
import io.jimble.util.crypto.Aead;
import io.jimble.util.data.Data;
import io.jimble.web.auth.Lockout;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static io.jimble.web.auth.mfa.MfaTestSupport.clean;
import static io.jimble.web.auth.mfa.MfaTestSupport.codeAt;
import static io.jimble.web.auth.mfa.MfaTestSupport.codeFor;
import static io.jimble.web.auth.mfa.MfaTestSupport.enrollAndActivate;
import static io.jimble.web.auth.mfa.MfaTestSupport.lockoutKey;
import static io.jimble.web.auth.mfa.MfaTestSupport.table;
import static io.jimble.web.auth.mfa.MfaTestSupport.withConf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 目印が同じときだけ外す（{@link Mfa#enrollmentId} / {@link Mfa#disableIf}）
 *
 * <p>
 * 管理者が「外す」を確定してから消えるまでの間に本人が設定し直したとき、
 * <b>新しい設定まで消さない</b>ことを固定する。
 * </p>
 *
 * <p><b>開発用 DB が必要</b>（要件 D-16）。</p>
 */
@Tag("db")
class MfaDisableIfIntegrationTest {

	/** 利用者 */
	private static final long USER_ID = 9401;

	/** 種別 */
	private static final String OPERATOR = "operator";

	/** 同時に走らせる回数 */
	private static final int RACES = 30;

	/* 元の設定 */
	private static Config originalConf;

	@BeforeAll
	static void open () {

		originalConf = MfaTestSupport.open(MfaDisableIfIntegrationTest.class);

	}

	@AfterAll
	static void close () {

		cleanAll();
		MfaTestSupport.close(originalConf);

	}

	@BeforeEach
	void setUp () {

		cleanAll();

	}

	/**
	 * 登録とロックアウトを消す
	 */
	private static void cleanAll () {

		clean("", USER_ID);
		clean(OPERATOR, USER_ID);

	}

	/**
	 * いまの目印
	 *
	 * @return	目印
	 */
	private static String currentId () {

		return Mfa.enrollmentId(USER_ID).orElseThrow();

	}

	/**
	 * 秘密鍵を暗号化し直して入れ、そのときの目印を取る（有効にした時刻は固定）
	 *
	 * @param secret	秘密鍵（base32）
	 * @return	目印
	 */
	private static String idOfStored (String secret) {

		try (DB db = DBUtil.getMainDB()) {
			db.update("UPDATE %s SET secret = ?, activated_at = 1 WHERE realm = '' AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), Aead.encrypt(secret, MfaConf.secretKey()), USER_ID);
		}

		return currentId();

	}

	/**
	 * 表に残っている行の数（控えも含む）
	 *
	 * @param name	表
	 * @return	数
	 */
	private static int rows (String name) {

		try (DB db = DBUtil.getMainDB()) {
			return db.select("SELECT count(*) AS cnt FROM %s WHERE realm = '' AND user_id = ?".formatted(table(db, name)), USER_ID)
				.orElseThrow().getInt("cnt");
		}

	}

	// region 目印

	@Test
	@DisplayName("目印は有効な設定にだけあり、取り直しても・コードを使っても変わらない")
	void idIsStable () {

		assertEquals(Optional.empty(), Mfa.enrollmentId(USER_ID));

		Mfa.enroll(USER_ID, "member@example.com");
		assertEquals(Optional.empty(), Mfa.enrollmentId(USER_ID), "まだ有効でない登録に目印が出ています");

		Mfa.Enrollment enrollment = enrollAndActivate("", USER_ID);
		String id = currentId();

		assertTrue(Mfa.verify(USER_ID, codeFor(enrollment)));
		assertTrue(Mfa.verify(USER_ID, enrollment.recoveryCodes().getFirst()));

		assertEquals(id, currentId(), "ログインしただけで目印が変わっています");

	}

	@Test
	@DisplayName("設定し直すと、同じ秒でも・同じ秘密鍵でも別の目印になる")
	void idChangesOnEveryEnrollment () {

		enrollAndActivate("", USER_ID);
		String first = currentId();

		enrollAndActivate("", USER_ID);
		String second = currentId();

		assertNotEquals(first, second);

		// 有効にした時刻も秘密鍵も同じでも、暗号化し直せば違う
		String secret = Totp.toBase32(Totp.secret());

		assertNotEquals(idOfStored(secret), idOfStored(secret));

	}

	@Test
	@DisplayName("目印に、秘密鍵も保存してある暗号文も出てこない")
	void idDoesNotRevealTheSecret () {

		Mfa.Enrollment enrollment = enrollAndActivate("", USER_ID);
		String id = currentId();

		assertTrue(id.matches("[0-9a-f]{64}"), id);
		assertFalse(id.contains(enrollment.secret()));

		try (DB db = DBUtil.getMainDB()) {
			Data row = db.select("SELECT secret FROM %s WHERE realm = '' AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), USER_ID).orElseThrow();
			assertFalse(id.contains(row.getString("secret")));
		}

	}

	// endregion

	// region 外す

	@Test
	@DisplayName("目印が同じなら、設定も回復コードもロックアウトも消して true")
	void disablesWhenSame () {

		withConf("auth.lockout.base = 60s", () -> {

			enrollAndActivate("", USER_ID);

			for (int i = 0; i < 4; i++) {
				assertFalse(Mfa.verify(USER_ID, "0"));
			}

			assertTrue(Lockout.waitSeconds(lockoutKey("", USER_ID)) > 0);
			assertTrue(Mfa.disableIf(USER_ID, currentId()));
			assertEquals(0, Lockout.waitSeconds(lockoutKey("", USER_ID)), "ロックアウトの記録が残っています");

		});

		assertFalse(Mfa.isActive(USER_ID));
		assertEquals(0, rows(FrameworkTables.AUTH_MFA));
		assertEquals(0, rows(FrameworkTables.AUTH_MFA_RECOVERY));

	}

	@Test
	@DisplayName("目印を取ったあとに設定し直されていれば、何も消さずに false（ロックアウトの記録も残す）")
	void keepsTheNewEnrollment () {

		withConf("auth.lockout.base = 60s", () -> {

			enrollAndActivate("", USER_ID);
			String old = currentId();

			Mfa.Enrollment renewed = enrollAndActivate("", USER_ID);

			for (int i = 0; i < 4; i++) {
				assertFalse(Mfa.verify(USER_ID, "0"));
			}

			assertFalse(Mfa.disableIf(USER_ID, old));

			assertTrue(Mfa.isActive(USER_ID), "新しい設定まで消えています");
			assertEquals(10, Mfa.remainingRecoveryCodes(USER_ID));
			assertTrue(Lockout.waitSeconds(lockoutKey("", USER_ID)) > 0, "消していないのにロックアウトが解けています");

			Lockout.clear(lockoutKey("", USER_ID));
			assertTrue(Mfa.verify(USER_ID, codeFor(renewed)));

		});

	}

	@Test
	@DisplayName("登録し直しを始めただけでも false（控えごと消さない）。取り直した目印でなら外せる")
	void keepsTheStagedEnrollment () {

		enrollAndActivate("", USER_ID);
		String old = currentId();

		Mfa.Enrollment staged = Mfa.enroll(USER_ID, "again@example.com");

		assertFalse(Mfa.disableIf(USER_ID, old));
		assertTrue(Mfa.activate(USER_ID, codeAt(staged, 0)), "登録し直しの控えが消えています");

		Mfa.enroll(USER_ID, "again@example.com");

		assertTrue(Mfa.disableIf(USER_ID, currentId()));
		assertEquals(0, rows(FrameworkTables.AUTH_MFA));
		assertEquals(0, rows(FrameworkTables.AUTH_MFA_RECOVERY), "控えの回復コードが残っています");

	}

	@Test
	@DisplayName("目印が null・空・でたらめ、または設定が無ければ false")
	void falseForUnknownIds () {

		enrollAndActivate("", USER_ID);
		String id = currentId();

		assertFalse(Mfa.disableIf(USER_ID, null));
		assertFalse(Mfa.disableIf(USER_ID, ""));
		assertFalse(Mfa.disableIf(USER_ID, "x"));
		assertTrue(Mfa.isActive(USER_ID));

		assertTrue(Mfa.disableIf(USER_ID, id));
		assertFalse(Mfa.disableIf(USER_ID, id), "2度目も消せたことになっています");

	}

	@Test
	@DisplayName("種別ごとに分かれる（別の種別の目印では消えない）")
	void perRealm () {

		enrollAndActivate("", USER_ID);
		enrollAndActivate(OPERATOR, USER_ID);

		String operator = Mfa.enrollmentId(OPERATOR, USER_ID).orElseThrow();

		assertNotEquals(currentId(), operator);
		assertFalse(Mfa.disableIf(USER_ID, operator));
		assertTrue(Mfa.disableIf(OPERATOR, USER_ID, operator));

		assertTrue(Mfa.isActive(USER_ID), "別の種別まで消えています");
		assertThrows(IllegalArgumentException.class, () -> Mfa.enrollmentId("ops:admin", USER_ID));
		assertThrows(IllegalArgumentException.class, () -> Mfa.disableIf("ops:admin", USER_ID, operator));

	}

	@Test
	@DisplayName("auth.mfa.enabled = false でも外せる（disable と同じ）")
	void disablesEvenWhenTurnedOff () {

		enrollAndActivate("", USER_ID);

		withConf("auth.mfa.enabled = false", () -> assertTrue(Mfa.disableIf(USER_ID, currentId())));
		assertFalse(Mfa.isActive(USER_ID));

	}

	// endregion

	// region 原子的に

	@Test
	@DisplayName("回復コードを消せなければ、設定も消さない（片方だけ残さない）")
	void rollsBackWhenRecoveryDeleteFails () {

		enrollAndActivate("", USER_ID);
		String id = currentId();

		String hidden = "auth_mfa_recovery_hidden";

		try (DB db = DBUtil.getMainDB()) {

			db.execute("ALTER TABLE %s RENAME TO %s".formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY), table(db, hidden)));

			try {
				assertThrows(IllegalStateException.class, () -> Mfa.disableIf(USER_ID, id));
			} finally {
				db.execute("ALTER TABLE %s RENAME TO %s".formatted(table(db, hidden), table(db, FrameworkTables.AUTH_MFA_RECOVERY)));
			}

		}

		assertTrue(Mfa.isActive(USER_ID), "回復コードだけが残っています");
		assertEquals(10, Mfa.remainingRecoveryCodes(USER_ID));

	}

	@Test
	@DisplayName("設定し直しが確定する途中なら、終わるのを待ってから照らし合わせる")
	void waitsForTheConcurrentChange () throws Exception {

		enrollAndActivate("", USER_ID);
		String old = currentId();

		try (ExecutorService executor = Executors.newSingleThreadExecutor();
			DB db = DBUtil.getMainDB(); Tx tx = db.begin()) {

			// ほかの接続が設定を入れ替えている途中（まだ確定していない）
			db.update("UPDATE %s SET secret = 'replaced' WHERE realm = '' AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), USER_ID);

			Future<Boolean> disabled = executor.submit(() -> Mfa.disableIf(USER_ID, old));

			assertThrows(TimeoutException.class, () -> disabled.get(500, TimeUnit.MILLISECONDS), "行の鍵を待っていません");

			tx.commit();

			assertFalse(disabled.get(10, TimeUnit.SECONDS), "確定前の設定と照らし合わせて消しています");

		}

		assertEquals(1, rows(FrameworkTables.AUTH_MFA));
		assertEquals(10, rows(FrameworkTables.AUTH_MFA_RECOVERY));

	}

	@Test
	@DisplayName("設定し直しと同時に走っても、設定と回復コードの片方だけが残らず、デッドロックもしない")
	void racesWithReEnrollment () throws Exception {

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {

			for (int i = 0; i < RACES; i++) {

				cleanAll();
				// いまの窓のコードで有効にする（前の窓だと、30 秒の境目をまたいだときに落ちる）
				assertTrue(Mfa.activate(USER_ID, codeAt(Mfa.enroll(USER_ID, "member@example.com"), 0)));
				// 前に途中でやめた控えがある状態（enroll が消す行がある）
				Mfa.enroll(USER_ID, "abandoned@example.com");

				String id = currentId();
				CountDownLatch start = new CountDownLatch(1);

				Future<Boolean> disabled = executor.submit(() -> {
					start.await();
					return Mfa.disableIf(USER_ID, id);
				});
				Future<Boolean> renewed = executor.submit(() -> {
					start.await();
					Mfa.Enrollment enrollment = Mfa.enroll(USER_ID, "again@example.com");
					return Mfa.activate(USER_ID, codeAt(enrollment, 0));
				});

				start.countDown();

				// どちらが先でも、設定し直したほうは必ず残る（例外なら get が投げる）
				disabled.get(30, TimeUnit.SECONDS);
				assertTrue(renewed.get(30, TimeUnit.SECONDS), "%d 回目: 新しい登録が消えています".formatted(i));

				assertEquals(1, rows(FrameworkTables.AUTH_MFA));
				assertTrue(Mfa.isActive(USER_ID));
				assertEquals(10, rows(FrameworkTables.AUTH_MFA_RECOVERY), "%d 回目: 回復コードがそろっていません".formatted(i));

			}

		}

	}

	// endregion

}
