package io.jimble.web.auth.mfa;

import io.jimble.db.DBUtil;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * DB を使わない設定のときの二要素認証
 *
 * <p>「二要素を使っていないアプリ」が、調べる口を呼んだだけで落ちないことを固定する。</p>
 */
class MfaWithoutDbTest {

	/** 利用者 */
	private static final long USER_ID = 1;

	@BeforeEach
	void requireNoDb () {

		assertFalse(DBUtil.isUseDB(), "DB が開いています（このテストは DB の無い JVM で走らせる）");

	}

	@Test
	@DisplayName("activeUserIds は isActive と同じで、誰も有効ではない")
	void nobodyIsActive () {

		assertFalse(Mfa.isActive(USER_ID));
		assertEquals(Set.of(), Mfa.activeUserIds(List.of(USER_ID)));
		assertEquals(Set.of(), Mfa.activeUserIds("operator", List.of(USER_ID)));

	}

	@Test
	@DisplayName("目印は空、disableIf は false")
	void nothingToDisable () {

		assertEquals(Optional.empty(), Mfa.enrollmentId(USER_ID));
		assertFalse(Mfa.disableIf(USER_ID, "x"));

	}

	@Test
	@DisplayName("check は verify と同じで例外（コードが違うように見せない）")
	void checkThrows () {

		assertThrows(IllegalStateException.class, () -> Mfa.verify(USER_ID, "000000"));
		assertThrows(IllegalStateException.class, () -> Mfa.check(USER_ID, "000000"));

	}

}
