package io.jimble.web.auth.mfa;

import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.db.FrameworkTables;
import io.jimble.db.Tx;
import io.jimble.db.internal.version.DBVersion;
import io.jimble.util.annotation.CheckReturnValue;
import io.jimble.util.data.Data;
import io.jimble.util.crypto.Aead;
import io.jimble.util.hash.Hash;
import io.jimble.util.log.Log;
import io.jimble.web.auth.Auth;
import io.jimble.web.auth.Lockout;
import io.jimble.web.auth.Principal;
import io.jimble.web.context.WebContext;
import io.jimble.web.internal.AuthSlots;
import io.jimble.web.http.HttpException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 二要素認証（TOTP。要件 F-W-32）
 *
 * <h2>ログインの流れ</h2>
 * <pre>
 * // パスワードが合ったあと
 * if (Mfa.isActive(staffId)) {
 *     Mfa.pending(context, principal);          // <b>まだログインさせない</b>
 *     context.response().redirect("/login/code");
 *     return;
 * }
 *
 * Auth.login(context, principal);
 * </pre>
 *
 * <pre>
 * // POST /login/code
 * if (!Mfa.complete(context, code)) {           // 通れば中で Auth.login まで済む
 *     context.flash().put("message", "コードが違います");
 *     context.response().redirect("/login/code");
 * }
 * </pre>
 *
 * <p>
 * <b>コードを入れるまでは「ログインしていない」。</b>
 * {@link Auth#principal} は {@link Principal#ANONYMOUS} を返す——
 * <b>ルートを足した人が何もしなければ入れない</b>（{@code Auth.PUBLIC} の既定と同じ考え）。
 * </p>
 *
 * <h2>登録の流れ</h2>
 * <pre>
 * Mfa.Enrollment enrollment = Mfa.enroll(staffId, "member1@example.com");
 *
 * // enrollment.uri() を QR にして見せる。回復コードは<b>この一度だけ</b>見せる
 * // 認証アプリに入れてもらってから
 * Mfa.activate(staffId, code);
 * </pre>
 *
 * <h2>ログインの種別が複数あるとき（D-182）</h2>
 * <p>
 * 運用者の画面と利用者の管理画面のように<b>別々の表から引く ID</b> があると、
 * {@code staff.id = 1} と {@code member.id = 1} が<b>同じ「利用者 1」として扱われる</b>——
 * 片方が登録すると<b>もう片方の秘密鍵を上書きし</b>、片方のコードでもう片方のログインが通る。
 * </p>
 *
 * <p>
 * <b>種別（realm）を渡すと、ID の数字が同じでも別の人として扱う。</b>
 * 渡さなければ、これまでどおりの1つの種別として動く（既存の登録もそのまま使える）。
 * </p>
 *
 * <pre>
 * Mfa.isActive("operator", staffId);
 * Mfa.pending(context, principal, "operator");  // complete() は、ここで渡した種別で確かめる
 * Mfa.enroll("operator", staffId, "ops@example.com");
 * </pre>
 *
 * <p>
 * 種別に使えるのは<b>英数字・{@code _}・{@code -} の 64 文字まで</b>。
 * 空文字は「種別なし」（渡さないのと同じ）。
 * </p>
 *
 * <h2>秘密鍵は暗号化して持つ</h2>
 * <p>
 * <b>{@code auth.mfa.secret_key} が無ければ有効化を断る。</b>
 * TOTP の秘密鍵はパスワードのハッシュと違って<b>漏れたらその場で使える</b>——
 * 解読の手間が無い。「2FA を入れたのに DB が漏れたら全員突破される」を作らせない。
 * </p>
 *
 * <p>
 * <b>{@code cipher.key} は流用しない</b>（D-154）。流用すると、
 * その鍵を持っていなかったアプリが二要素認証を入れた瞬間に
 * <b>保存済みのパスワードハッシュが読めなくなり、全員がログインできなくなる</b>——
 * 理由は {@link MfaConf} に書いてある。暗号化は
 * {@link Aead}（AES-256-GCM）で、<b>改ざんも検知する</b>。
 * </p>
 */
public final class Mfa {

	/* セッションに入れる鍵（Auth.logout もこれを消すので、鍵の名前は AuthSlots に置いてある。D-185） */
	private static final String KEY_PENDING_ID = AuthSlots.MFA_PENDING_ID;
	private static final String KEY_PENDING_NAME = AuthSlots.MFA_PENDING_NAME;
	private static final String KEY_PENDING_ROLE = AuthSlots.MFA_PENDING_ROLE;
	private static final String KEY_PENDING_AT = AuthSlots.MFA_PENDING_AT;
	private static final String KEY_PENDING_REALM = AuthSlots.MFA_PENDING_REALM;

	/**
	 * 種別なし（D-182）
	 *
	 * <p>
	 * 種別を渡さない呼び方はこれを使う。<b>種別を入れる前の登録は、すべてこの種別になる</b>
	 * （表に列を足したとき、既定値を空文字にしてある）。
	 * </p>
	 */
	private static final String NO_REALM = "";

	/** 種別に使える形 */
	private static final java.util.regex.Pattern REALM_PATTERN =
		java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,64}");

	/** 乱数 */
	private static final SecureRandom RANDOM = new SecureRandom();

	/** 回復コードの文字（紛らわしいものを外してある） */
	private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

	/** {@link #activeUserIds} が1本の SQL で調べる人数 */
	static final int ACTIVE_CHUNK_SIZE = 1000;

	/** 待たせるとき・やり直しのときのステータスコード（{@link #verify} / {@link #complete}） */
	private static final int LOCKED_STATUS_CODE = 429;
	private static final int NOT_PENDING_STATUS_CODE = 401;

	/* テーブルを作ったか */
	private static volatile boolean initialized = false;

	private Mfa () {
	}

	/**
	 * 有効にするときに出すもの
	 *
	 * @param secret		秘密鍵（base32）
	 * @param uri			認証アプリに読ませる {@code otpauth://} の URI
	 * @param recoveryCodes	回復コード。<b>ここでしか見られない</b>
	 */
	public record Enrollment(String secret, String uri, List<String> recoveryCodes) {}

	// region 登録

	/**
	 * 有効にする準備をする
	 *
	 * <p>
	 * <b>まだ有効にはならない。</b>{@link #activate} でコードが合って初めて有効になる——
	 * <b>認証アプリに入れ損ねた人が締め出される</b>のを防ぐため。
	 * </p>
	 *
	 * <p>
	 * <b>もう有効な人が登録し直しても、いまの設定はそのまま効く</b>（D-259）。
	 * 新しい秘密鍵と回復コードは控えに置き、{@link #activate} でコードが合ったときに入れ替える。
	 * かつては登録し直しを始めた時点でいまの設定を消していたので、
	 * 途中でやめると二要素認証が外れたままになり、セッションを盗んだ人が登録の画面を開くだけで外せた。
	 * </p>
	 *
	 * <p><b>回復コードはここでしか見られない。</b>DB にはハッシュしか残らない。</p>
	 *
	 * @param userId		利用者 ID
	 * @param accountName	認証アプリに出る名前（ログイン ID やメール）
	 * @return	出すもの
	 */
	public static Enrollment enroll (long userId, String accountName) {

		return enroll(NO_REALM, userId, accountName);

	}

	/**
	 * 有効にする準備をする（種別つき。D-182）
	 *
	 * @param realm			種別（{@code "operator"} など）。空文字なら種別なし
	 * @param userId		利用者 ID
	 * @param accountName	認証アプリに出る名前（ログイン ID やメール）
	 * @return	出すもの
	 */
	public static Enrollment enroll (String realm, long userId, String accountName) {

		checkRealm(realm);

		requireUsable();

		/*
		 * <b>暗号鍵が無ければ断る。</b>
		 * 秘密鍵を平文で持つと、DB が漏れた時点で<b>全員の2要素が無効になる</b>——
		 * しかもパスワードと違って<b>破る手間がゼロ</b>である。
		 */
		String key = MfaConf.secretKey();

		if (key.isEmpty()) {
			throw new IllegalStateException("""
				二要素認証には %s が要ります（秘密鍵を平文で持たないため）。
				  application.conf に次を足すか、環境変数で渡してください。
				    auth { mfa { secret_key = ${?MFA_SECRET_KEY} } }

				  cipher.key を流用しないでください。hash.password.encrypt の既定が
				  「cipher.key があれば true」なので、いま平文の BCrypt を保存しているなら
				  全員がログインできなくなります。
				""".formatted(MfaConf.KEY_SECRET_KEY));
		}

		byte[] secret = Totp.secret();
		String base32 = Totp.toBase32(secret);

		List<String> codes = recoveryCodes();
		long now = nowSeconds();

		try (DB db = DBUtil.getMainDB(); Tx tx = db.begin()) {

			/*
			 * <b>控えに置く</b>（D-259）。行があれば控えの列だけ書き換え、いまの秘密鍵には触らない。
			 * 行が無ければ（初めての登録）、まだ有効でない行を作る。
			 *
			 * <b>設定の行を、回復コードより先に触る。</b>activate・disableIf と順番をそろえないと、
			 * 同時に走ったときに互いの行を待ち合ってデッドロックになる
			 */
			int updated = db.update("UPDATE %s SET staged_secret = ?, staged_at = ? WHERE realm = ? AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), Aead.encrypt(base32, key), now, realm, userId);

			if (updated == 0) {
				db.insert(("INSERT INTO %s (realm, user_id, secret, activated_at, last_counter, staged_secret, staged_at)"
					+ " VALUES (?, ?, '', 0, 0, ?, ?)").formatted(table(db, FrameworkTables.AUTH_MFA))
					, realm, userId, Aead.encrypt(base32, key), now);
			}

			// 前に途中でやめた控えを消す（いま使っている回復コードは残す）
			db.delete("DELETE FROM %s WHERE realm = ? AND user_id = ? AND staged = 1"
				.formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY)), realm, userId);

			for (String code : codes) {
				db.insert("INSERT INTO %s (realm, user_id, code_hash, created_at, staged) VALUES (?, ?, ?, ?, 1)"
					.formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY)), realm, userId, recoveryHash(realm, userId, code), now);
			}

			tx.commit();

		} catch (Exception cause) {
			throw new IllegalStateException("二要素認証を登録できませんでした", cause);
		}

		return new Enrollment(base32, uri(base32, accountName), codes);

	}

	/**
	 * コードが合ったら有効にする
	 *
	 * @param userId	利用者 ID
	 * @param code		認証アプリのコード
	 * @return	有効になった場合 = true
	 */
	public static boolean activate (long userId, String code) {

		return activate(NO_REALM, userId, code);

	}

	/**
	 * コードが合ったら有効にする（種別つき。D-182）
	 *
	 * @param realm		種別。空文字なら種別なし
	 * @param userId	利用者 ID
	 * @param code		認証アプリのコード
	 * @return	有効になった場合 = true
	 */
	public static boolean activate (String realm, long userId, String code) {

		checkRealm(realm);

		requireUsable();

		Data row = row(realm, userId);

		if (row == null) {
			return false;
		}

		String staged = row.getStringOptional("staged_secret");

		if (staged.isEmpty()) {
			return activateLegacy(realm, userId, row, code);
		}

		long counter = Totp.verify(secretOf(staged), code, nowSeconds()
			, MfaConf.period(), MfaConf.digits(), MfaConf.window());

		if (counter == Totp.NO_MATCH) {
			return false;
		}

		try (DB db = DBUtil.getMainDB(); Tx tx = db.begin()) {

			/*
			 * <b>控えを本物に入れ替える</b>（D-259）。読んだときと同じ控えのときだけ——
			 * 同時に登録し直されていたら、どちらのコードが合ったのか分からないので、入れ替えない
			 */
			int updated = db.update(("UPDATE %s SET secret = staged_secret, staged_secret = NULL, staged_at = 0"
				+ ", activated_at = ?, last_counter = ? WHERE realm = ? AND user_id = ? AND staged_secret = ?")
				.formatted(table(db, FrameworkTables.AUTH_MFA)), nowSeconds(), counter, realm, userId, staged);

			if (updated == 0) {
				return false;
			}

			// 前の回復コードを消して、控えの回復コードを使えるようにする
			db.delete("DELETE FROM %s WHERE realm = ? AND user_id = ? AND staged = 0"
				.formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY)), realm, userId);
			db.update("UPDATE %s SET staged = 0 WHERE realm = ? AND user_id = ? AND staged = 1"
				.formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY)), realm, userId);

			tx.commit();

		} catch (Exception cause) {
			throw new IllegalStateException("二要素認証を有効にできませんでした", cause);
		}

		return true;

	}

	/**
	 * 2.2.3 までに登録して、まだ有効にしていない行を有効にする
	 *
	 * <p>
	 * 2.2.3 までは、登録した秘密鍵を（控えではなく）そのまま secret に入れていた。
	 * 上げる前に登録を始めた人が、上げたあとにコードを入れられるようにする。
	 * </p>
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @param row		行
	 * @param code		認証アプリのコード
	 * @return	有効になった場合 = true（もう有効なら、入れ替えるものが無いので false）
	 */
	private static boolean activateLegacy (String realm, long userId, Data row, String code) {

		if (row.getLong("activated_at") > 0 || row.getStringOptional("secret").isEmpty()) {
			return false;
		}

		long counter = Totp.verify(secretOf(row), code, nowSeconds()
			, MfaConf.period(), MfaConf.digits(), MfaConf.window());

		if (counter == Totp.NO_MATCH) {
			return false;
		}

		try (DB db = DBUtil.getMainDB()) {
			db.update("UPDATE %s SET activated_at = ?, last_counter = ? WHERE realm = ? AND user_id = ? AND activated_at = 0"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), nowSeconds(), counter, realm, userId);
		} catch (Exception cause) {
			throw new IllegalStateException("二要素認証を有効にできませんでした", cause);
		}

		return true;

	}

	/**
	 * 設定で切っているのに、登録済みの人が残っている数（D-173）
	 *
	 * <p>
	 * <b>{@code auth.mfa.enabled = false} にすると、登録済みの二要素認証が黙って外れる。</b>
	 * 運用が「一時的に止める」つもりで書くと、
	 * <b>登録済みの全員がパスワードだけで入れる状態</b>になる——警告も出ない。
	 * </p>
	 *
	 * <p>起動のときに1度だけ数えて、人数を出すために在る。</p>
	 *
	 * @return	人数。切っていない・DB が無い・数えられないときは 0
	 */
	public static long disabledWithEnrollments () {

		if (MfaConf.enabled() || !DBUtil.isUseDB()) {
			return 0;
		}

		try (DB db = DBUtil.getMainDB()) {

			/*
			 * <b>表を作りには行かない。</b>切っている設定で {@code install()} を走らせると、
			 * 使わない表が生える。無ければ 0 でよい（select が落ちる）。
			 */
			Data row = db.select("SELECT COUNT(*) AS cnt FROM %s WHERE activated_at > 0"
				.formatted(table(db, FrameworkTables.AUTH_MFA))).orElse(null);

			return row == null ? 0 : row.getLong("cnt");

		} catch (Exception ex) {

			// 数えられないだけなので、起動は止めない
			Log.debug("二要素認証の登録数を数えられませんでした: " + ex.getMessage());
			return 0;

		}

	}

	/**
	 * 有効になっているか
	 *
	 * <p>
	 * <b>設定で切っていれば false を返す。</b>推奨の書き方
	 * （{@code if (Mfa.isActive(id)) { Mfa.pending(...); return; } Auth.login(...);}）は、
	 * false なら<b>そのままログインさせる</b>——つまり
	 * <b>{@code auth.mfa.enabled = false} は、登録済みの人も含めて全員を素通しにする</b>。
	 * それが分かるように、起動のときに人数を出す（{@link #disabledWithEnrollments()}）。
	 * </p>
	 *
	 * <p>
	 * <b>{@code verify} / {@code enroll} は同じ設定で例外に倒れる。</b>
	 * 「使えない」を2つの違う形で表しているが、
	 * <b>ここで例外にすると「2要素を使っていないアプリ」が動かなくなる</b>ので、
	 * 1.0 ではこの形のままにする（D-173）。
	 * </p>
	 *
	 * @param userId	利用者 ID
	 * @return	有効な場合 = true
	 */
	public static boolean isActive (long userId) {

		return isActive(NO_REALM, userId);

	}

	/**
	 * 有効になっているか（種別つき。D-182）
	 *
	 * @param realm		種別。空文字なら種別なし
	 * @param userId	利用者 ID
	 * @return	有効な場合 = true
	 */
	public static boolean isActive (String realm, long userId) {

		checkRealm(realm);

		if (!MfaConf.enabled() || !DBUtil.isUseDB()) {
			return false;
		}

		install();

		Data row = row(realm, userId);

		return row != null && row.getLong("activated_at") > 0;

	}

	/**
	 * 有効になっている人をまとめて調べる
	 *
	 * <p>
	 * 利用者の一覧に「二要素を設定しているか」を出すときに使う。{@link #isActive(long)} を1人ずつ呼ぶと、
	 * 行の数だけ SQL が流れる。
	 * </p>
	 *
	 * @param userIds	利用者 ID。{@code null} の要素は飛ばし、重複は1人として扱う
	 * @return	有効な人の ID（渡した順。書き換えられない）
	 * @throws IllegalArgumentException	一覧が null のとき
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static Set<Long> activeUserIds (Collection<Long> userIds) {

		return activeUserIds(NO_REALM, userIds);

	}

	/**
	 * 有効になっている人をまとめて調べる（種別つき）
	 *
	 * <p>
	 * <b>答えは1人ずつの {@link #isActive(String, long)} と同じ。</b>
	 * {@code auth.mfa.enabled = false} のとき・DB を使わないときは空を返す。
	 * </p>
	 *
	 * <p>
	 * <b>SQL は1本</b>（1000 人を超えたら、その人数ごとに1本）。空の一覧なら流さない。
	 * 秘密鍵と回復コードは読まない。
	 * </p>
	 *
	 * @param realm		種別。空文字なら種別なし
	 * @param userIds	利用者 ID。{@code null} の要素は飛ばし、重複は1人として扱う
	 * @return	有効な人の ID（渡した順。書き換えられない）
	 * @throws IllegalArgumentException	種別の形が違うとき、一覧が null のとき
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static Set<Long> activeUserIds (String realm, Collection<Long> userIds) {

		checkRealm(realm);

		if (userIds == null) {
			throw new IllegalArgumentException("調べる利用者の一覧が null です（誰もいないなら空の一覧を渡してください）");
		}

		List<Long> targets = userIds.stream().filter(Objects::nonNull).distinct().toList();

		if (targets.isEmpty() || !MfaConf.enabled() || !DBUtil.isUseDB()) {
			// Set.of() は contains(null) で落ちるので使わない
			return Collections.emptySet();
		}

		install();

		Set<Long> active = new LinkedHashSet<>();

		try (DB db = DBUtil.getMainDB()) {
			for (int from = 0; from < targets.size(); from += ACTIVE_CHUNK_SIZE) {
				active.addAll(activeIn(db, realm
					, targets.subList(from, Math.min(from + ACTIVE_CHUNK_SIZE, targets.size()))));
			}
		} catch (Exception cause) {
			throw new IllegalStateException("二要素認証の設定を読めませんでした", cause);
		}

		// 渡した順にそろえる
		return targets.stream().filter(active::contains)
			.collect(Collectors.collectingAndThen(
				Collectors.toCollection(LinkedHashSet::new), Collections::unmodifiableSet));

	}

	/**
	 * 1本の SQL で、有効な人を引く
	 *
	 * @param db		DB
	 * @param realm		種別
	 * @param userIds	利用者 ID（1人以上）
	 * @return	有効な人の ID
	 */
	private static List<Long> activeIn (DB db, String realm, List<Long> userIds) {

		List<Object> params = new ArrayList<>();
		params.add(realm);
		params.addAll(userIds);

		String marks = String.join(", ", Collections.nCopies(userIds.size(), "?"));

		return db.selectList("SELECT user_id FROM %s WHERE realm = ? AND user_id IN (%s) AND activated_at > 0"
				.formatted(table(db, FrameworkTables.AUTH_MFA), marks), params.toArray())
			.stream().map(row -> row.getLong("user_id")).toList();

	}

	/**
	 * やめる
	 *
	 * <p>
	 * <b>秘密鍵も回復コードも消える。</b>
	 * 呼ぶ前に<b>本人であることを確かめること</b>——
	 * ここが緩いと、2要素を入れた意味が無くなる（{@code Auth.FULL_AUTH} を付けたルートから呼ぶ）。
	 * </p>
	 *
	 * @param userId	利用者 ID
	 */
	public static void disable (long userId) {

		disable(NO_REALM, userId);

	}

	/**
	 * やめる（種別つき。D-182）
	 *
	 * <p><b>消えるのはこの種別のこの人だけ</b>——同じ ID の別の種別の人は残る。</p>
	 *
	 * @param realm		種別。空文字なら種別なし
	 * @param userId	利用者 ID
	 */
	public static void disable (String realm, long userId) {

		checkRealm(realm);

		if (!DBUtil.isUseDB()) {
			return;
		}

		install();

		try (DB db = DBUtil.getMainDB()) {
			db.delete("DELETE FROM %s WHERE realm = ? AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), realm, userId);
			db.delete("DELETE FROM %s WHERE realm = ? AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY)), realm, userId);
		} catch (Exception cause) {
			throw new IllegalStateException("二要素認証をやめられませんでした", cause);
		}

		Lockout.clear(lockoutKey(realm, userId));

	}

	/**
	 * いま有効な設定の目印
	 *
	 * @param userId	利用者 ID
	 * @return	目印。有効な設定が無ければ空
	 * @see #enrollmentId(String, long)
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static Optional<String> enrollmentId (long userId) {

		return enrollmentId(NO_REALM, userId);

	}

	/**
	 * いま有効な設定の目印（種別つき）
	 *
	 * <p>
	 * {@link #disableIf} に渡して、<b>確かめたときの設定のまま変わっていなければ外す</b>ために使う。
	 * </p>
	 *
	 * <ul>
	 *   <li>設定し直すと、同じ秒のうちでも別の値になる。<b>登録し直しを始めた（{@link #enroll}）だけでも変わる</b></li>
	 *   <li>ログインや回復コードを使っただけでは変わらない</li>
	 *   <li>秘密鍵は割り出せない。画面の hidden に入れてよい</li>
	 *   <li>形は決めていない。比べるほかに使わないこと</li>
	 * </ul>
	 *
	 * <p>
	 * <b>{@code auth.mfa.enabled = false} でも返す</b>——切っている間も {@link #disable} と同じように外せる。
	 * 「いま二要素が掛かるか」は {@link #isActive} で見ること。
	 * </p>
	 *
	 * @param realm		種別。空文字なら種別なし
	 * @param userId	利用者 ID
	 * @return	目印。有効な設定が無い（登録の途中を含む）・DB を使わないなら空
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static Optional<String> enrollmentId (String realm, long userId) {

		checkRealm(realm);

		if (!DBUtil.isUseDB()) {
			return Optional.empty();
		}

		install();

		return enrollmentIdOf(row(realm, userId));

	}

	/**
	 * 目印が同じときだけやめる
	 *
	 * @param userId		利用者 ID
	 * @param enrollmentId	{@link #enrollmentId(long)} で取った目印
	 * @return	やめた場合 = true
	 * @see #disableIf(String, long, String)
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static boolean disableIf (long userId, String enrollmentId) {

		return disableIf(NO_REALM, userId, enrollmentId);

	}

	/**
	 * 目印が同じときだけやめる（種別つき）
	 *
	 * <p>
	 * 管理者が「この人の二要素を外す」を確定してから実際に消えるまでの間に、
	 * 本人が設定し直していたら、<b>何も消さずに false を返す</b>（ロックアウトの記録も残す）。
	 * {@link #disable} は、そのときの設定を無条件に消す。
	 * </p>
	 *
	 * <p>
	 * 照らし合わせと削除は、設定の行に鍵をかけて1つのトランザクションで行う。
	 * 設定と回復コードの片方だけが残ることは無い。
	 * </p>
	 *
	 * <p><b>呼ぶ前に、外してよい人かを確かめること</b>（{@link #disable} と同じ）。</p>
	 *
	 * @param realm			種別。空文字なら種別なし
	 * @param userId		利用者 ID
	 * @param enrollmentId	{@link #enrollmentId(String, long)} で取った目印。null と空文字は、どの設定とも同じにならない
	 * @return	やめた場合 = true。設定が変わっていた・もう無い場合 = false
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static boolean disableIf (String realm, long userId, String enrollmentId) {

		checkRealm(realm);

		if (enrollmentId == null || enrollmentId.isEmpty() || !DBUtil.isUseDB()) {
			return false;
		}

		install();

		try (DB db = DBUtil.getMainDB(); Tx tx = db.begin()) {

			// 行に鍵をかけてから読む。設定し直しが確定する途中なら、終わるのを待って新しいほうと比べる
			Data row = db.select("SELECT secret, activated_at, staged_secret FROM %s WHERE realm = ? AND user_id = ? FOR UPDATE"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), realm, userId).orElse(null);

			if (!enrollmentIdOf(row).equals(Optional.of(enrollmentId))) {
				return false;
			}

			db.delete("DELETE FROM %s WHERE realm = ? AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), realm, userId);
			db.delete("DELETE FROM %s WHERE realm = ? AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY)), realm, userId);

			tx.commit();

		} catch (Exception cause) {
			throw new IllegalStateException("二要素認証をやめられませんでした", cause);
		}

		Lockout.clear(lockoutKey(realm, userId));

		return true;

	}

	/**
	 * 行から目印を作る
	 *
	 * <p>
	 * <b>保存してある暗号文のハッシュにする。</b>{@link Aead} は暗号化のたびに乱数を混ぜるので、
	 * 設定し直せば必ず別の値になる。列を足さないので、前の版が書いた行にもそのまま使える。
	 * </p>
	 *
	 * <p>
	 * <b>登録し直しの控えも混ぜる。</b>外すと控えも消えるので、
	 * 目印を取ったあとに始まった登録し直しを黙って捨てないようにする。
	 * </p>
	 *
	 * @param row	行。無ければ null
	 * @return	目印。有効な設定でなければ空
	 */
	private static Optional<String> enrollmentIdOf (Data row) {

		if (row == null || row.getLong("activated_at") <= 0) {
			return Optional.empty();
		}

		return Optional.of(Hash.sha256(row.getString("secret") + '\n' + row.getStringOptional("staged_secret")));

	}

	// endregion

	// region 確かめる

	/**
	 * コードを確かめる（認証アプリのコード、または回復コード）
	 *
	 * <p>
	 * <b>総当たりは {@link Lockout} で抑える。</b>6桁は 100 万通りしかないので、
	 * 抑えないと<b>1日あれば当たる</b>。
	 * </p>
	 *
	 * @param userId	利用者 ID
	 * @param code		入力されたもの
	 * @return	合っていた場合 = true
	 */
	public static boolean verify (long userId, String code) {

		return verify(NO_REALM, userId, code);

	}

	/**
	 * コードを確かめる（種別つき。D-182）
	 *
	 * <p><b>総当たりの数えも種別ごと</b>——片方の種別で打ち間違えても、もう片方は止まらない。</p>
	 *
	 * @param realm		種別。空文字なら種別なし
	 * @param userId	利用者 ID
	 * @param code		入力されたもの
	 * @return	合っていた場合 = true
	 * @throws HttpException	試しすぎのとき（429）。例外にしたくなければ {@link #check(String, long, String)}
	 */
	public static boolean verify (String realm, long userId, String code) {

		return okOrThrow(check(realm, userId, code));

	}

	/**
	 * コードを確かめて、結果を返す（待たせるときも例外にしない）
	 *
	 * @param userId	利用者 ID
	 * @param code		入力されたもの
	 * @return	結果（{@code OK} / {@code WRONG} / {@code LOCKED}）
	 * @see #check(String, long, String)
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static MfaResult check (long userId, String code) {

		return check(NO_REALM, userId, code);

	}

	/**
	 * コードを確かめて、結果を返す（種別つき。待たせるときも例外にしない）
	 *
	 * <p>
	 * <b>違うのは、待たせることの伝え方だけ</b>——{@link #verify(String, long, String)} もこれを呼んでいる。
	 * 総当たりの数え（両方で1つ）・同じコードを二度通さないこと・回復コードが一度だけなことは同じ。
	 * </p>
	 *
	 * <p>
	 * <b>設定の間違いと DB の失敗は例外のまま</b>（コードが違うように見せない）。
	 * </p>
	 *
	 * @param realm		種別。空文字なら種別なし
	 * @param userId	利用者 ID
	 * @param code		入力されたもの
	 * @return	結果（{@code OK} / {@code WRONG} / {@code LOCKED}。{@code NOT_PENDING} は返さない）
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static MfaResult check (String realm, long userId, String code) {

		checkRealm(realm);

		requireUsable();

		String lockoutKey = lockoutKey(realm, userId);

		// 確かめる前に数える（同時に送られても素通りさせない。D-216）
		long waitSeconds = Lockout.attempt(lockoutKey);

		if (waitSeconds > 0) {
			return MfaResult.locked(waitSeconds);
		}

		Data row = row(realm, userId);

		if (row == null || row.getLong("activated_at") <= 0) {
			return MfaResult.WRONG;
		}

		if (verifyTotp(realm, userId, row, code) || verifyRecovery(realm, userId, code)) {
			Lockout.clear(lockoutKey);
			return MfaResult.OK;
		}

		// 失敗はもう数えてある
		return MfaResult.WRONG;

	}

	/**
	 * 結果を、{@link #verify} / {@link #complete} の形（真偽と例外）に直す
	 *
	 * @param result	結果
	 * @return	合っていた場合 = true
	 */
	private static boolean okOrThrow (MfaResult result) {

		return switch (result.status()) {
			case OK -> true;
			case WRONG -> false;
			case LOCKED -> throw new HttpException(LOCKED_STATUS_CODE, "しばらく待ってからやり直してください");
			case NOT_PENDING -> throw new HttpException(NOT_PENDING_STATUS_CODE, "はじめからやり直してください");
		};

	}

	/**
	 * 認証アプリのコードを見る
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @param row		行
	 * @param code		入力されたもの
	 * @return	合っていた場合 = true
	 */
	private static boolean verifyTotp (String realm, long userId, Data row, String code) {

		long counter = Totp.verify(secretOf(row), code, nowSeconds()
			, MfaConf.period(), MfaConf.digits(), MfaConf.window());

		if (counter == Totp.NO_MATCH) {
			return false;
		}

		/*
		 * <b>同じコードを二度通さない。</b>1つのコードは30秒生きているので、
		 * 抑えないと<b>肩越しに見た人が、その30秒のあいだ同じ数字で入れる</b>。
		 *
		 * 進んだ窓だけを通す（＝一度使った窓とそれ以前は通らない）。
		 */
		if (counter <= row.getLong("last_counter")) {
			Log.warn("二要素のコードが使い回されました: " + who(realm, userId));
			return false;
		}

		try (DB db = DBUtil.getMainDB()) {

			/*
			 * <b>進んだときだけ書く。</b>同時に2本来ても、
			 * 後から来た古いほうが上書きしない（＝戻さない）。
			 */
			int updated = db.update(
				"UPDATE %s SET last_counter = ? WHERE realm = ? AND user_id = ? AND last_counter < ?"
					.formatted(table(db, FrameworkTables.AUTH_MFA)), counter, realm, userId, counter);

			if (updated == 0) {
				// 同時に来たもう1本が先に使った
				return false;
			}

		} catch (Exception cause) {
			throw new IllegalStateException("二要素認証の窓を進められませんでした", cause);
		}

		return true;

	}

	/**
	 * 回復コードを見る
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @param code		入力されたもの
	 * @return	合っていた場合 = true
	 */
	private static boolean verifyRecovery (String realm, long userId, String code) {

		if (code == null) {
			return false;
		}

		String normalized = code.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);

		if (normalized.isEmpty()) {
			return false;
		}

		try (DB db = DBUtil.getMainDB()) {

			/*
			 * <b>消せた1件だけを「使えた」とする。</b>
			 * 「引いてから消す」にすると、<b>同時に2回使える</b>。
			 */
			// 新しい形（鍵つき）と、2.2.3 までの形（塩なしの SHA-256）のどちらでも1度だけ使える（D-246）
			int deleted = db.delete("DELETE FROM %s WHERE realm = ? AND user_id = ? AND staged = 0 AND (code_hash = ? OR code_hash = ?)"
				.formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY))
				, realm, userId, recoveryHash(realm, userId, normalized), Hash.sha256(normalized));

			if (deleted <= 0) {
				return false;
			}

			Log.warn("回復コードで入りました: %s（残り %d 個）"
				.formatted(who(realm, userId), remainingRecoveryCodes(db, realm, userId)));

			return true;

		} catch (Exception cause) {
			throw new IllegalStateException("回復コードを確かめられませんでした", cause);
		}

	}

	/**
	 * 残っている回復コードの数
	 *
	 * @param userId	利用者 ID
	 * @return	数
	 */
	public static int remainingRecoveryCodes (long userId) {

		return remainingRecoveryCodes(NO_REALM, userId);

	}

	/**
	 * 残っている回復コードの数（種別つき。D-182）
	 *
	 * @param realm		種別。空文字なら種別なし
	 * @param userId	利用者 ID
	 * @return	数
	 */
	public static int remainingRecoveryCodes (String realm, long userId) {

		checkRealm(realm);

		if (!DBUtil.isUseDB()) {
			return 0;
		}

		install();

		try (DB db = DBUtil.getMainDB()) {
			return remainingRecoveryCodes(db, realm, userId);
		} catch (Exception cause) {
			throw new IllegalStateException("回復コードを数えられませんでした", cause);
		}

	}

	/**
	 * 残っている回復コードの数
	 *
	 * @param db		DB
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @return	数
	 */
	private static int remainingRecoveryCodes (DB db, String realm, long userId) {

		Data row = db.select("SELECT count(*) as cnt FROM %s WHERE realm = ? AND user_id = ? AND staged = 0"
			.formatted(table(db, FrameworkTables.AUTH_MFA_RECOVERY)), realm, userId).orElse(null);

		return row == null ? 0 : row.getInt("cnt");

	}

	// endregion

	// region ログインの途中

	/**
	 * パスワードは合ったが、コードがまだ、という状態にする
	 *
	 * <p>
	 * <b>ここでは {@link Auth#login} を呼ばない。</b>
	 * 呼んでしまうと、<b>コードを入れる前にログインできている</b>ことになる。
	 * </p>
	 *
	 * @param context	コンテキスト
	 * @param principal	パスワードが合った人
	 */
	public static void pending (WebContext context, Principal principal) {

		pending(context, principal, NO_REALM);

	}

	/**
	 * パスワードは合ったが、コードがまだ、という状態にする（種別つき。D-182）
	 *
	 * <p>
	 * <b>種別はセッションに覚えておく。</b>{@link #complete} はここで渡した種別で確かめるので、
	 * コードを入れる画面の側は種別を知らなくてよい——
	 * <b>コードを受け取る側が種別を選べると、別の種別の秘密鍵で確かめさせる道ができる</b>。
	 * </p>
	 *
	 * @param context	コンテキスト
	 * @param principal	パスワードが合った人
	 * @param realm		種別。空文字なら種別なし
	 */
	public static void pending (WebContext context, Principal principal, String realm) {

		checkRealm(realm);

		if (principal == null || !principal.isAuthenticated()) {
			throw new IllegalArgumentException("待たせる相手がいません（id が 0 です）");
		}

		/*
		 * <b>ここでも振り直す。</b>「パスワードが通った」時点で
		 * セッションの中身が変わるので、仕込まれた ID をここで切る（要件 F-S-13）。
		 */
		context.session().regenerateId();

		context.session().put(slot(context, KEY_PENDING_ID), principal.id());
		context.session().put(slot(context, KEY_PENDING_NAME), principal.name());
		context.session().put(slot(context, KEY_PENDING_ROLE), principal.role());
		context.session().put(slot(context, KEY_PENDING_AT), nowSeconds());
		context.session().put(slot(context, KEY_PENDING_REALM), realm);

		context.session().save();

	}

	/**
	 * 途中の人がいるか
	 *
	 * @param context	コンテキスト
	 * @return	いる場合 = true
	 */
	public static boolean isPending (WebContext context) {

		return pendingPrincipal(context).isAuthenticated();

	}

	/**
	 * 途中の人
	 *
	 * <p><b>{@code null} は返さない。</b>猶予を過ぎていれば {@link Principal#ANONYMOUS}。</p>
	 *
	 * @param context	コンテキスト
	 * @return	途中の人
	 */
	public static Principal pendingPrincipal (WebContext context) {

		long id = context.session().getLong(slot(context, KEY_PENDING_ID));

		if (id <= 0) {
			return Principal.ANONYMOUS;
		}

		/*
		 * <b>猶予を過ぎたら無かったことにする。</b>
		 * 「パスワードだけ通った状態」を長く残さない。
		 */
		if (nowSeconds() - context.session().getLong(slot(context, KEY_PENDING_AT)) > MfaConf.pending().toSeconds()) {
			return Principal.ANONYMOUS;
		}

		return Principal.of(id
			, context.session().get(slot(context, KEY_PENDING_NAME)), context.session().get(slot(context, KEY_PENDING_ROLE)));

	}

	/**
	 * コードを受け取ってログインまで済ませる
	 *
	 * @param context	コンテキスト
	 * @param code		入力されたもの
	 * @return	ログインできた場合 = true
	 * @throws HttpException	試しすぎのとき（429）、途中の人がいない・猶予を過ぎたとき（401）。
	 *							例外にしたくなければ {@link #tryComplete}
	 */
	public static boolean complete (WebContext context, String code) {

		return okOrThrow(tryComplete(context, code));

	}

	/**
	 * コードを受け取ってログインまで済ませ、結果を返す（待たせるとき・やり直しのときも例外にしない）
	 *
	 * <p>
	 * {@link #complete} の、例外を投げない形。{@code OK} なら<b>中で {@link Auth#login} まで済んでいる</b>。
	 * {@code LOCKED} のときは途中の人が残るので、待てば続きから入れられる
	 * （待つ間に {@code auth.mfa.pending} の猶予を過ぎれば {@code NOT_PENDING}）。
	 * </p>
	 *
	 * @param context	コンテキスト
	 * @param code		入力されたもの
	 * @return	結果（{@code OK} / {@code WRONG} / {@code LOCKED} / {@code NOT_PENDING}）
	 * @since 3.3.0
	 */
	@CheckReturnValue
	public static MfaResult tryComplete (WebContext context, String code) {

		Principal principal = pendingPrincipal(context);

		if (!principal.isAuthenticated()) {
			return MfaResult.NOT_PENDING;
		}

		/*
		 * <b>種別は pending のときに覚えたものを使う</b>（D-182）。
		 * 種別を入れる前に始めた途中の人（セッションに無い）は、種別なしで確かめる。
		 */
		String realm = context.session().get(slot(context, KEY_PENDING_REALM));   // 無ければ空文字（種別なし）

		MfaResult result = check(realm, principal.id(), code);

		if (!result.isOk()) {
			return result;
		}

		/*
		 * <b>途中の印は消してから。</b>消さないと、
		 * ログインしたあとも「途中の人」がセッションに残る。
		 *
		 * <b>ここで save は呼ばない</b>——保存は1リクエストに1回で、
		 * 呼ぶと<b>そのあとの Auth.login の保存が黙って捨てられる</b>。
		 */
		context.session().remove(slot(context, KEY_PENDING_ID));
		context.session().remove(slot(context, KEY_PENDING_NAME));
		context.session().remove(slot(context, KEY_PENDING_ROLE));
		context.session().remove(slot(context, KEY_PENDING_AT));
		context.session().remove(slot(context, KEY_PENDING_REALM));

		// 途中の人を預けたのと同じ種別（いまのルートの Auth.REALM）でログインする（D-185）
		Auth.login(context, principal, Auth.realmOf(context));

		return result;

	}

	/**
	 * 途中の状態を預ける置き場所の鍵（いまのルートの {@link Auth#REALM} ごとに分かれる。D-185）
	 *
	 * <p>
	 * 種別を付けたルートの途中の人は、<b>同じ種別のルートでしか読めない</b>。
	 * 同じブラウザで運用者と利用者が同時にログインの途中でも、互いを上書きしない。
	 * 二要素認証の種別（ID の名前空間。{@code pending} の {@code realm}）とは別のもので、
	 * そちらは置き場所の中に覚えておく。
	 * </p>
	 */
	private static String slot (WebContext context, String key) {
		return AuthSlots.key(key, Auth.realmOf(context));
	}

	/**
	 * 途中の状態をやめる
	 *
	 * @param context	コンテキスト
	 */
	public static void cancel (WebContext context) {

		context.session().remove(slot(context, KEY_PENDING_ID));
		context.session().remove(slot(context, KEY_PENDING_NAME));
		context.session().remove(slot(context, KEY_PENDING_ROLE));
		context.session().remove(slot(context, KEY_PENDING_AT));
		context.session().remove(slot(context, KEY_PENDING_REALM));

		context.session().save();

	}

	// endregion

	// region 中身

	/**
	 * {@code otpauth://} の URI
	 *
	 * @param secret		秘密鍵（base32）
	 * @param accountName	認証アプリに出る名前
	 * @return	URI
	 */
	private static String uri (String secret, String accountName) {

		String issuer = MfaConf.issuer();

		return "otpauth://totp/%s:%s?secret=%s&issuer=%s&algorithm=SHA1&digits=%d&period=%d".formatted(
			encode(issuer), encode(accountName), secret, encode(issuer)
			, MfaConf.digits(), MfaConf.period());

	}

	/**
	 * URI に載せる形にする
	 *
	 * @param value	値
	 * @return	載せる形
	 */
	private static String encode (String value) {

		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);

	}

	/**
	 * 回復コードを作る
	 *
	 * @return	回復コード
	 */
	private static List<String> recoveryCodes () {

		List<String> codes = new ArrayList<>();

		for (int i = 0; i < MfaConf.recoveryCodes(); i++) {

			StringBuilder code = new StringBuilder();

			// 10 文字。32^10 ≒ 2^50 通りあるので、総当たりでは当たらない
			for (int letter = 0; letter < 10; letter++) {
				code.append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
			}

			codes.add(code.toString());

		}

		return codes;

	}

	/**
	 * 1件読む
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @return	行。無ければ null
	 */
	private static Data row (String realm, long userId) {

		try (DB db = DBUtil.getMainDB()) {
			return db.select("SELECT secret, activated_at, last_counter, staged_secret FROM %s WHERE realm = ? AND user_id = ?"
				.formatted(table(db, FrameworkTables.AUTH_MFA)), realm, userId).orElse(null);
		} catch (Exception cause) {
			/*
			 * <b>ここで false を返して「コードが違います」にしない。</b>
			 * DB が落ちているのに<b>入力を疑わせる</b>のは、いちばん時間を無駄にさせる。
			 */
			throw new IllegalStateException("二要素認証の設定を読めませんでした", cause);
		}

	}

	/**
	 * 行から秘密鍵を戻す
	 *
	 * @param row	行
	 * @return	秘密鍵
	 */
	private static byte[] secretOf (Data row) {

		return secretOf(row.getString("secret"));

	}

	/**
	 * 暗号化した秘密鍵を戻す
	 *
	 * @param encrypted	暗号化した秘密鍵
	 * @return	秘密鍵
	 */
	private static byte[] secretOf (String encrypted) {

		String secret = Aead.decrypt(encrypted, MfaConf.secretKey());

		/*
		 * <b>{@code Aead.decrypt} は失敗すると null を返す</b>（例外ではない）。
		 * ここで気づかずに進むと <b>NPE の 500</b> になり、
		 * <b>鍵を変えたことが原因だと分からない</b>——
		 * 利用者には「コードが違います」に見える。
		 */
		if (secret == null) {
			throw new IllegalStateException(
				"二要素認証の秘密鍵を復号できません。%s が変わっていませんか"
					.formatted(MfaConf.KEY_SECRET_KEY));
		}

		return Totp.fromBase32(secret);

	}

	/**
	 * 総当たりを数える単位
	 *
	 * <p>
	 * <b>種別なしは、これまでと同じ形にする</b>（{@code mfa:<ID>}）。
	 * 変えると、上げた瞬間にロックアウトの数えが途切れる。
	 * </p>
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @return	単位
	 */
	private static String lockoutKey (String realm, long userId) {

		return realm.isEmpty() ? "mfa:" + userId : "mfa:" + realm + ":" + userId;

	}

	/**
	 * 回復コードを保存する形（D-246）
	 *
	 * <p>
	 * <b>鍵（{@code auth.mfa.secret_key}）と、種別・利用者を混ぜた HMAC にする。</b>かつては塩なしの SHA-256 で、
	 * 回復コードは 50 ビットほどしかないので、DB が漏れると総当たりで全部割り出せた。
	 * 鍵は DB の外にあるので、DB だけが漏れても割り出せない。
	 * </p>
	 *
	 * @param realm		種別
	 * @param userId	利用者
	 * @param code		回復コード（正規化したもの）
	 * @return	{@code h1:} で始まる値（64 文字に収まる）
	 */
	static String recoveryHash (String realm, long userId, String code) {

		try {
			javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
			mac.init(new javax.crypto.spec.SecretKeySpec(
				MfaConf.secretKey().getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
			byte[] digest = mac.doFinal((realm + '\u0000' + userId + '\u0000' + code)
				.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			return "h1:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
		} catch (java.security.GeneralSecurityException ex) {
			throw new IllegalStateException("回復コードを保存する形を作れませんでした", ex);
		}

	}

	/**
	 * ログに出す相手
	 *
	 * @param realm		種別
	 * @param userId	利用者 ID
	 * @return	{@code user_id=1} か {@code realm=operator user_id=1}
	 */
	private static String who (String realm, long userId) {

		return realm.isEmpty() ? "user_id=" + userId : "realm=" + realm + " user_id=" + userId;

	}

	/**
	 * 種別の形を確かめる（D-182）
	 *
	 * <p>
	 * <b>null は書き間違いとして落とす</b>——「種別なし」にしたいなら渡さない形を使う。
	 * 空文字は種別なし。それ以外は英数字・{@code _}・{@code -} の 64 文字まで
	 * （ロックアウトの単位とログに入るので、区切り文字や改行を入れさせない）。
	 * </p>
	 *
	 * @param realm	種別
	 */
	private static void checkRealm (String realm) {

		if (realm == null) {
			throw new IllegalArgumentException("二要素認証の種別が null です（種別なしなら、種別を渡さない形を使ってください）");
		}

		if (!realm.isEmpty() && !REALM_PATTERN.matcher(realm).matches()) {
			throw new IllegalArgumentException(
				"二要素認証の種別に使えない文字があります（英数字・_・- の 64 文字まで）: " + realm);
		}

	}

	/**
	 * いま（秒）
	 *
	 * @return	秒
	 */
	private static long nowSeconds () {

		return Instant.now().getEpochSecond();

	}

	/**
	 * 使えることを確かめる
	 */
	private static void requireUsable () {

		if (!MfaConf.enabled()) {
			throw new IllegalStateException("二要素認証が無効です: " + MfaConf.KEY_ENABLED);
		}

		if (!DBUtil.isUseDB()) {
			throw new IllegalStateException("二要素認証には DB が要ります");
		}

		install();

	}

	/**
	 * テーブル名（製品ごとの囲みを付ける）
	 *
	 * @param db	DB
	 * @param name	テーブル名
	 * @return	テーブル名
	 */
	private static String table (DB db, String name) {

		return db.dialect().identifier(name);

	}

	/**
	 * テーブルを作る
	 */
	private static void install () {

		if (initialized) {
			return;
		}

		synchronized (Mfa.class) {

			if (initialized) {
				return;
			}

			DBVersion secret = new DBVersion(FrameworkTables.AUTH_MFA, "二要素認証");

			secret.add(1)
				.mysql("""
					create table `%s`
					(
						user_id      bigint      not null primary key
						, secret       varchar(512) not null
						, activated_at bigint      not null
						, last_counter bigint      not null
					) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin comment '%s'
					""".formatted(FrameworkTables.AUTH_MFA, secret.placeholder()))
				.postgresql("""
					create table "%s"
					(
						user_id      bigint       not null primary key
						, secret       varchar(512) not null
						, activated_at bigint       not null
						, last_counter bigint       not null
					)
					""".formatted(FrameworkTables.AUTH_MFA));

			/*
			 * 版2：種別（D-182）。<b>既存の行は空文字＝種別なしになる</b>ので、
			 * 種別を渡さないアプリはこれまでどおり動く。主キーも種別つきに張り直す——
			 * 張り直さないと、同じ ID の別の種別の人を入れられない。
			 */
			secret.add(2)
				.mysql("""
					alter table `%s`
						add column realm varchar(64) not null default '' first
						, drop primary key
						, add primary key (realm, user_id)
					""".formatted(FrameworkTables.AUTH_MFA))
				.postgresql(
					"alter table \"%s\" add column realm varchar(64) not null default ''".formatted(FrameworkTables.AUTH_MFA)
					, "alter table \"%s\" drop constraint \"%s_pkey\"".formatted(FrameworkTables.AUTH_MFA, FrameworkTables.AUTH_MFA)
					, "alter table \"%s\" add primary key (realm, user_id)".formatted(FrameworkTables.AUTH_MFA));

			/*
			 * 版3：登録し直しの控え（D-259）。控えに置いた秘密鍵は、activate でコードが合ったときに secret と入れ替える
			 */
			secret.add(3)
				.mysql("""
					alter table `%s`
						add column staged_secret varchar(512) null
						, add column staged_at bigint not null default 0
					""".formatted(FrameworkTables.AUTH_MFA))
				.postgresql(
					"alter table \"%s\" add column staged_secret varchar(512) null".formatted(FrameworkTables.AUTH_MFA)
					, "alter table \"%s\" add column staged_at bigint not null default 0".formatted(FrameworkTables.AUTH_MFA));

			applyOrFail(secret);

			DBVersion recovery = new DBVersion(FrameworkTables.AUTH_MFA_RECOVERY, "二要素認証の回復コード");

			recovery.add(1)
				.mysql("""
					create table `%s`
					(
						user_id    bigint      not null
						, code_hash  varchar(64) not null
						, created_at bigint      not null
						, primary key (user_id, code_hash)
					) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin comment '%s'
					""".formatted(FrameworkTables.AUTH_MFA_RECOVERY, recovery.placeholder()))
				.postgresql("""
					create table "%s"
					(
						user_id    bigint      not null
						, code_hash  varchar(64) not null
						, created_at bigint      not null
						, primary key (user_id, code_hash)
					)
					""".formatted(FrameworkTables.AUTH_MFA_RECOVERY));

			recovery.add(2)
				.mysql("""
					alter table `%s`
						add column realm varchar(64) not null default '' first
						, drop primary key
						, add primary key (realm, user_id, code_hash)
					""".formatted(FrameworkTables.AUTH_MFA_RECOVERY))
				.postgresql(
					"alter table \"%s\" add column realm varchar(64) not null default ''".formatted(FrameworkTables.AUTH_MFA_RECOVERY)
					, "alter table \"%s\" drop constraint \"%s_pkey\"".formatted(FrameworkTables.AUTH_MFA_RECOVERY, FrameworkTables.AUTH_MFA_RECOVERY)
					, "alter table \"%s\" add primary key (realm, user_id, code_hash)".formatted(FrameworkTables.AUTH_MFA_RECOVERY));

			// 版3：控えの回復コード（D-259）。1 は activate を待っているもので、まだ使えない
			recovery.add(3)
				.mysql("alter table `%s` add column staged smallint not null default 0".formatted(FrameworkTables.AUTH_MFA_RECOVERY))
				.postgresql("alter table \"%s\" add column staged smallint not null default 0".formatted(FrameworkTables.AUTH_MFA_RECOVERY));

			applyOrFail(recovery);

			initialized = true;

		}

	}

	/**
	 * 表を作る・直す。できなければ落とす
	 *
	 * <p>
	 * <b>{@code apply} は失敗すると false を返すだけ</b>で、例外にならない。
	 * 見ずに進むと、<b>種別の列が無い表に {@code realm = ?} を投げて</b>、
	 * 「二要素認証の設定を読めませんでした」とだけ出る——表を直せなかったことが分からない。
	 * </p>
	 *
	 * @param version	表の版
	 */
	private static void applyOrFail (DBVersion version) {

		if (!version.apply(DBUtil.getMainDB())) {
			throw new IllegalStateException("二要素認証の表を作れませんでした（直前のエラーログを見てください）");
		}

	}

	// endregion

}
