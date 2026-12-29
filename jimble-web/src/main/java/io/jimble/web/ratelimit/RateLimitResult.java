package io.jimble.web.ratelimit;

/**
 * 1回ぶん数えた結果
 *
 * @param allowed			通してよいか
 * @param remaining			あと何回通せるか（数えなかったときは上限）
 * @param retryAfterMillis	通せないとき、次に1回ぶん戻るまでの時間（ミリ秒）
 * @param counted			数えたか。false なら、設定でオフ・除外・鍵が空・置き場が使えない、のどれかで数えずに通した
 */
public record RateLimitResult (boolean allowed, long remaining, long retryAfterMillis, boolean counted) {

	/* 1秒のミリ秒 */
	private static final long MILLIS_PER_SECOND = 1000;

	/**
	 * 数えた結果
	 *
	 * @param allowed			通してよいか
	 * @param remaining			あと何回通せるか
	 * @param retryAfterMillis	通せないとき、次に1回ぶん戻るまでの時間（ミリ秒）
	 */
	public RateLimitResult (boolean allowed, long remaining, long retryAfterMillis) {

		this(allowed, remaining, retryAfterMillis, true);

	}

	/**
	 * 通す
	 *
	 * @param remaining	残り
	 * @return	結果
	 */
	public static RateLimitResult allow (long remaining) {

		return new RateLimitResult(true, Math.max(0, remaining), 0);

	}

	/**
	 * 止める
	 *
	 * @param retryAfterMillis	待つ時間
	 * @return	結果
	 */
	public static RateLimitResult deny (long retryAfterMillis) {

		return new RateLimitResult(false, 0, Math.max(1, retryAfterMillis));

	}

	/**
	 * 数えずに通す
	 *
	 * @param limit	上限（1回も使っていないので、そのまま残りになる）
	 * @return	結果
	 */
	static RateLimitResult notCounted (long limit) {

		return new RateLimitResult(true, limit, 0, false);

	}

	/**
	 * 待つ秒数（{@code Retry-After} にそのまま書ける値）
	 *
	 * @return	切り上げた秒数。止めたなら最低 1、通したなら 0
	 * @since 3.3.0
	 */
	public long retryAfterSeconds () {

		return allowed ? 0 : Math.max(1, Math.ceilDiv(retryAfterMillis, MILLIS_PER_SECOND));

	}

}
