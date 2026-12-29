package io.jimble.web.auth.mfa;

import com.typesafe.config.Config;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static io.jimble.web.auth.mfa.MfaTestSupport.clean;
import static io.jimble.web.auth.mfa.MfaTestSupport.enrollAndActivate;
import static io.jimble.web.auth.mfa.MfaTestSupport.sqlOf;
import static io.jimble.web.auth.mfa.MfaTestSupport.withConf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 二要素認証が有効な人をまとめて調べる（{@link Mfa#activeUserIds}）
 *
 * <p><b>1人ずつの {@link Mfa#isActive} と必ず同じ答えになる</b>ことと、<b>人数分の SQL を流さない</b>ことを固定する。</p>
 *
 * <p><b>開発用 DB が必要</b>（要件 D-16）。</p>
 */
@Tag("db")
class MfaActiveUserIdsIntegrationTest {

	/** 種別 */
	private static final String OPERATOR = "operator";

	/** 有効な人 */
	private static final long ACTIVE = 9201;

	/** 登録の途中の人 */
	private static final long ENROLLING = 9202;

	/** 別の種別でだけ有効な人 */
	private static final long OTHER_REALM = 9203;

	/** 有効なまま、登録し直しの途中の人 */
	private static final long RE_ENROLLING = 9204;

	/** 登録していない人 */
	private static final long NONE = 9205;

	/** 全員 */
	private static final List<Long> EVERYONE = List.of(NONE, RE_ENROLLING, OTHER_REALM, ENROLLING, ACTIVE);

	/* 元の設定 */
	private static Config originalConf;

	@BeforeAll
	static void open () {

		originalConf = MfaTestSupport.open(MfaActiveUserIdsIntegrationTest.class);

	}

	@AfterAll
	static void close () {

		cleanAll();
		MfaTestSupport.close(originalConf);

	}

	@BeforeEach
	void setUp () {

		cleanAll();

		enrollAndActivate("", ACTIVE);
		Mfa.enroll(ENROLLING, "enrolling@example.com");
		enrollAndActivate(OPERATOR, OTHER_REALM);
		enrollAndActivate("", RE_ENROLLING);
		Mfa.enroll(RE_ENROLLING, "again@example.com");

	}

	/**
	 * 全員の登録を消す
	 */
	private static void cleanAll () {

		for (long userId : EVERYONE) {
			clean("", userId);
			clean(OPERATOR, userId);
		}

	}

	/**
	 * 1人ずつ調べる
	 *
	 * @param realm		種別
	 * @param userIds	利用者 ID
	 * @return	有効な人
	 */
	private static Set<Long> oneByOne (String realm, Collection<Long> userIds) {

		return userIds.stream().filter(userId -> Mfa.isActive(realm, userId)).collect(Collectors.toSet());

	}

	@Test
	@DisplayName("有効な人だけが返り、1人ずつの isActive と同じ（登録の途中・登録し直しの途中・別の種別を含む）")
	void sameAsIsActive () {

		assertEquals(Set.of(ACTIVE, RE_ENROLLING), Mfa.activeUserIds(EVERYONE));
		assertEquals(Set.of(OTHER_REALM), Mfa.activeUserIds(OPERATOR, EVERYONE));

		for (String realm : new String[] { "", OPERATOR }) {
			assertEquals(oneByOne(realm, EVERYONE), Mfa.activeUserIds(realm, EVERYONE), "種別: " + realm);
		}

	}

	@Test
	@DisplayName("SQL は1本だけで、秘密鍵の列も回復コードの表も読まない")
	void runsOneSqlWithoutSecrets () {

		List<String> statements = sqlOf(() -> assertEquals(2, Mfa.activeUserIds(EVERYONE).size()));

		assertEquals(1, statements.size(), statements.toString());
		assertFalse(statements.getFirst().contains("secret"), statements.toString());
		assertFalse(statements.getFirst().contains("recovery"), statements.toString());
		assertFalse(statements.getFirst().contains("*"), statements.toString());

	}

	@Test
	@DisplayName("人数が多ければ分けるが、人数分は流さない（境目の人も落とさない）")
	void splitsLargeLists () {

		// 有効な人（9201・9204）を、分けた最後のかたまりに置く
		List<Long> many = LongStream.concat(LongStream.rangeClosed(1_000_001, 1_000_000 + Mfa.ACTIVE_CHUNK_SIZE)
			, LongStream.of(ACTIVE, RE_ENROLLING)).boxed().toList();

		List<String> statements = sqlOf(() -> assertEquals(Set.of(ACTIVE, RE_ENROLLING), Mfa.activeUserIds(many)));

		assertEquals(2, statements.size());

		// ちょうどなら1本
		assertEquals(1, sqlOf(() -> Mfa.activeUserIds(many.subList(0, Mfa.ACTIVE_CHUNK_SIZE))).size());

	}

	@Test
	@DisplayName("空の一覧・null だけの一覧は、SQL を流さず空を返す")
	void emptyRunsNoSql () {

		assertTrue(sqlOf(() -> {
			assertEquals(Set.of(), Mfa.activeUserIds(List.of()));
			assertEquals(Set.of(), Mfa.activeUserIds(OPERATOR, List.of()));
			assertEquals(Set.of(), Mfa.activeUserIds(Arrays.asList(null, null)));
		}).isEmpty());

	}

	@Test
	@DisplayName("重複は1人にまとめ、null の要素は飛ばす。一覧そのものが null なら例外")
	void duplicatesAndNulls () {

		assertEquals(Set.of(ACTIVE), Mfa.activeUserIds(Arrays.asList(ACTIVE, null, NONE, ACTIVE)));

		assertThrows(IllegalArgumentException.class, () -> Mfa.activeUserIds(null));
		assertThrows(IllegalArgumentException.class, () -> Mfa.activeUserIds(OPERATOR, null));

	}

	@Test
	@DisplayName("使えない種別は、一覧が空でも落とす（isActive と同じ）")
	void rejectsInvalidRealm () {

		assertThrows(IllegalArgumentException.class, () -> Mfa.activeUserIds(null, List.of()));
		assertThrows(IllegalArgumentException.class, () -> Mfa.activeUserIds("ops:admin", EVERYONE));

	}

	@Test
	@DisplayName("返る集合は書き換えられず、contains(null) でも落ちない")
	void resultIsUnmodifiable () {

		Set<Long> active = Mfa.activeUserIds(EVERYONE);

		assertThrows(UnsupportedOperationException.class, () -> active.add(NONE));
		assertFalse(active.contains(null));
		assertFalse(Mfa.activeUserIds(List.of()).contains(null));

		// 渡した一覧にも触らない
		Set<Long> given = new HashSet<>(EVERYONE);
		Mfa.activeUserIds(given);
		assertEquals(new HashSet<>(EVERYONE), given);

	}

	@Test
	@DisplayName("auth.mfa.enabled = false なら、isActive と同じで誰も有効ではない（SQL も流さない）")
	void disabledByConf () {

		withConf("auth.mfa.enabled = false", () -> {
			assertEquals(oneByOne("", EVERYONE), Mfa.activeUserIds(EVERYONE));
			assertTrue(sqlOf(() -> assertEquals(Set.of(), Mfa.activeUserIds(EVERYONE))).isEmpty());
		});

	}

}
