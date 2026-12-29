package io.jimble.web.auth.mfa;

import com.typesafe.config.Config;
import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.FrameworkTables;
import io.jimble.util.data.Data;
import io.jimble.util.hash.Hash;
import io.jimble.web.auth.Auth;
import io.jimble.web.auth.Lockout;
import io.jimble.web.auth.Principal;
import io.jimble.web.context.WebContext;
import io.jimble.web.http.HttpException;
import io.jimble.web.session.SessionStores;
import io.jimble.web.support.Fakes;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static io.jimble.web.auth.mfa.MfaTestSupport.clean;
import static io.jimble.web.auth.mfa.MfaTestSupport.codeFor;
import static io.jimble.web.auth.mfa.MfaTestSupport.enrollAndActivate;
import static io.jimble.web.auth.mfa.MfaTestSupport.lockoutKey;
import static io.jimble.web.auth.mfa.MfaTestSupport.withConf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 待たせるときに例外を投げない確かめ方（{@link Mfa#check} / {@link Mfa#tryComplete}）
 *
 * <p>
 * 例外にするか結果で返すかだけが違い、<b>数え方も通し方も {@link Mfa#verify} / {@link Mfa#complete} と同じ</b>である。
 * </p>
 *
 * <p><b>開発用 DB が必要</b>（要件 D-16）。</p>
 */
@Tag("db")
class MfaCheckIntegrationTest {

	/** 利用者 */
	private static final long USER_ID = 9301;

	/** 種別 */
	private static final String OPERATOR = "operator";

	/** 必ず違うコード（6桁ではないので、たまたま合うことが無い） */
	private static final String WRONG_CODE = "0";

	/* 元の設定 */
	private static Config originalConf;

	@BeforeAll
	static void open () {

		originalConf = MfaTestSupport.open(MfaCheckIntegrationTest.class);

	}

	@AfterAll
	static void close () {

		cleanAll();
		MfaTestSupport.close(originalConf);

	}

	@BeforeEach
	void setUp () {

		SessionStores.reset();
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
	 * 数えてある失敗の回数
	 *
	 * @param realm	種別
	 * @return	回数
	 */
	private static long failedCount (String realm) {

		try (DB db = DBUtil.getMainDB()) {
			return db.select("SELECT failed_count FROM %s WHERE attempt_key = ?"
				.formatted(MfaTestSupport.table(db, FrameworkTables.AUTH_ATTEMPT)), Hash.sha256(lockoutKey(realm, USER_ID)))
				.map((Data row) -> row.getLong("failed_count")).orElse(0L);
		}

	}

	/**
	 * 待たされるまで間違える
	 */
	private static void lockOut () {

		for (int i = 0; i < 4; i++) {
			assertEquals(MfaResult.Status.WRONG, Mfa.check(USER_ID, WRONG_CODE).status());
		}

	}

	// region check

	@Test
	@DisplayName("合えば OK、違えば WRONG（どちらも待つ秒数は 0）")
	void okAndWrong () {

		Mfa.Enrollment enrollment = enrollAndActivate("", USER_ID);

		MfaResult wrong = Mfa.check(USER_ID, WRONG_CODE);

		assertEquals(MfaResult.Status.WRONG, wrong.status());
		assertFalse(wrong.isOk());
		assertEquals(0, wrong.waitSeconds());

		MfaResult ok = Mfa.check(USER_ID, codeFor(enrollment));

		assertEquals(MfaResult.Status.OK, ok.status());
		assertTrue(ok.isOk());
		assertEquals(0, ok.waitSeconds());
		assertEquals(0, failedCount(""), "通ったのに失敗の数えが残っています");

	}

	@Test
	@DisplayName("試しすぎなら例外ではなく LOCKED で、残りの秒数が取れる（正しいコードでも通さない）")
	void lockedInsteadOfException () {

		// 1秒で開くと、遅い環境で待ちが終わってしまう
		withConf("auth.lockout.base = 60s", () -> {

			Mfa.Enrollment enrollment = enrollAndActivate("", USER_ID);

			lockOut();

			MfaResult locked = Mfa.check(USER_ID, codeFor(enrollment));

			assertEquals(MfaResult.Status.LOCKED, locked.status());
			assertFalse(locked.isOk());
			assertTrue(locked.waitSeconds() > 0 && locked.waitSeconds() <= 60, "秒数: " + locked.waitSeconds());

			// 待たせている間は数えない（verify と同じ）
			assertEquals(4, failedCount(""));

			// verify は、これまでどおり 429 の例外
			HttpException thrown = assertThrows(HttpException.class, () -> Mfa.verify(USER_ID, codeFor(enrollment)));
			assertEquals(429, thrown.statusCode());

		});

	}

	@Test
	@DisplayName("check と verify は同じ数えを使い、1回を1回として数える")
	void sharesTheCountWithVerify () {

		enrollAndActivate("", USER_ID);

		assertEquals(MfaResult.Status.WRONG, Mfa.check(USER_ID, WRONG_CODE).status());
		assertEquals(1, failedCount(""));

		assertFalse(Mfa.verify(USER_ID, WRONG_CODE));
		assertEquals(2, failedCount(""));

	}

	@Test
	@DisplayName("同じコードは二度通らない（verify で使ったコードも check では通らない）")
	void rejectsReplay () {

		Mfa.Enrollment enrollment = enrollAndActivate("", USER_ID);

		String code = codeFor(enrollment);

		assertTrue(Mfa.verify(USER_ID, code));
		assertEquals(MfaResult.Status.WRONG, Mfa.check(USER_ID, code).status());

	}

	@Test
	@DisplayName("回復コードは一度だけ使える")
	void recoveryCodeIsSingleUse () {

		Mfa.Enrollment enrollment = enrollAndActivate("", USER_ID);

		String code = enrollment.recoveryCodes().getFirst();

		assertTrue(Mfa.check(USER_ID, code).isOk());
		assertEquals(MfaResult.Status.WRONG, Mfa.check(USER_ID, code).status());
		assertEquals(9, Mfa.remainingRecoveryCodes(USER_ID));

	}

	@Test
	@DisplayName("種別ごとに分かれ、有効にしていない人は WRONG（verify の false と同じ）")
	void realmAndNotActive () {

		Mfa.Enrollment enrollment = enrollAndActivate(OPERATOR, USER_ID);

		assertEquals(MfaResult.Status.WRONG, Mfa.check(USER_ID, codeFor(enrollment)).status());
		assertEquals(0, failedCount(OPERATOR));
		assertTrue(Mfa.check(OPERATOR, USER_ID, codeFor(enrollment)).isOk());

	}

	@Test
	@DisplayName("使えない設定は、結果ではなく例外のまま（コードの間違いに見せない）")
	void misconfigurationStillThrows () {

		withConf("auth.mfa.enabled = false"
			, () -> assertThrows(IllegalStateException.class, () -> Mfa.check(USER_ID, WRONG_CODE)));

	}

	// endregion

	// region tryComplete

	@Test
	@DisplayName("tryComplete は、通ればログインまで済ませ、違えば途中のまま")
	void tryCompleteLogsIn () {

		Mfa.Enrollment enrollment = enrollAndActivate(OPERATOR, USER_ID);

		try (WebContext context = Fakes.context("POST", "/login/code")) {

			Mfa.pending(context, Principal.of(USER_ID, "運用 太郎", "ops"), OPERATOR);

			assertEquals(MfaResult.Status.WRONG, Mfa.tryComplete(context, WRONG_CODE).status());
			assertTrue(Mfa.isPending(context));
			assertFalse(Auth.principal(context).isAuthenticated());

			assertTrue(Mfa.tryComplete(context, codeFor(enrollment)).isOk());
			assertTrue(Auth.principal(context).isAuthenticated());
			assertFalse(Mfa.isPending(context), "途中の印が残っています");

		}

	}

	@Test
	@DisplayName("tryComplete は、待たせるときも LOCKED を返し、途中の人を残す（complete は 429 の例外のまま）")
	void tryCompleteLocked () {

		withConf("auth.lockout.base = 60s", () -> {

			Mfa.Enrollment enrollment = enrollAndActivate("", USER_ID);

			lockOut();

			try (WebContext context = Fakes.context("POST", "/login/code")) {

				Mfa.pending(context, Principal.of(USER_ID, "申請 太郎", "member"));

				MfaResult locked = Mfa.tryComplete(context, codeFor(enrollment));

				assertEquals(MfaResult.Status.LOCKED, locked.status());
				assertTrue(locked.waitSeconds() > 0);
				assertTrue(Mfa.isPending(context), "待てば続けられるはずの人が消えています");
				assertFalse(Auth.principal(context).isAuthenticated());

				HttpException thrown = assertThrows(HttpException.class
					, () -> Mfa.complete(context, codeFor(enrollment)));
				assertEquals(429, thrown.statusCode());

			}

		});

	}

	@Test
	@DisplayName("途中の人がいない・猶予を過ぎたときは NOT_PENDING（complete は 401 の例外のまま）")
	void tryCompleteNotPending () {

		Mfa.Enrollment enrollment = enrollAndActivate("", USER_ID);

		try (WebContext context = Fakes.context("POST", "/login/code")) {

			assertEquals(MfaResult.Status.NOT_PENDING, Mfa.tryComplete(context, codeFor(enrollment)).status());

			Mfa.pending(context, Principal.of(USER_ID, "申請 太郎", "member"));
			context.session().put("__mfa_pending_at", Instant.now().getEpochSecond() - 3600);

			assertEquals(MfaResult.Status.NOT_PENDING, Mfa.tryComplete(context, codeFor(enrollment)).status());
			assertFalse(Auth.principal(context).isAuthenticated());

			HttpException thrown = assertThrows(HttpException.class
				, () -> Mfa.complete(context, codeFor(enrollment)));
			assertEquals(401, thrown.statusCode());

		}

		assertEquals(0, failedCount(""), "確かめていないのに数えています");
		assertEquals(0, Lockout.waitSeconds(lockoutKey("", USER_ID)));

	}

	// endregion

}
