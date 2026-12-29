package io.jimble.web.auth.mfa;

/**
 * コードを確かめた結果（{@link Mfa#check} / {@link Mfa#tryComplete}）
 *
 * <pre>
 * MfaResult result = Mfa.check(userId, code);
 *
 * switch (result.status()) {
 *     case OK          -&gt; ...
 *     case WRONG       -&gt; ...   // コードが違う
 *     case LOCKED      -&gt; ...   // 試しすぎ。result.waitSeconds() 秒待たせる
 *     case NOT_PENDING -&gt; ...   // tryComplete だけ。はじめからやり直し
 * }
 * </pre>
 *
 * <p>
 * <b>「通ったか」は {@link #isOk()} で見る。</b>LOCKED を「通らなかった」以外に倒さないこと。
 * </p>
 *
 * @since 3.3.0
 */
public final class MfaResult {

	/**
	 * 結果の種類
	 */
	public enum Status {

		/** 合っていた */
		OK

		/** 違っていた（有効にしていない人・使い終わったコードも、これになる） */
		, WRONG

		/** 試しすぎ。コードは見ていない（合っているかどうかは分からない） */
		, LOCKED

		/** コードを待っている人がいない・猶予を過ぎた（{@link Mfa#tryComplete} だけが返す） */
		, NOT_PENDING

	}

	/** 合っていた */
	static final MfaResult OK = new MfaResult(Status.OK, 0);

	/** 違っていた */
	static final MfaResult WRONG = new MfaResult(Status.WRONG, 0);

	/** 待っている人がいない */
	static final MfaResult NOT_PENDING = new MfaResult(Status.NOT_PENDING, 0);

	/* 種類 */
	private final Status status;

	/* あと何秒待たせるか */
	private final long waitSeconds;

	private MfaResult (Status status, long waitSeconds) {

		this.status = status;
		this.waitSeconds = waitSeconds;

	}

	/**
	 * 試しすぎ
	 *
	 * @param waitSeconds	あと何秒待たせるか
	 * @return	結果
	 */
	static MfaResult locked (long waitSeconds) {

		return new MfaResult(Status.LOCKED, waitSeconds);

	}

	/**
	 * 種類
	 *
	 * @return	種類
	 */
	public Status status () {

		return status;

	}

	/**
	 * 合っていたか
	 *
	 * @return	合っていた場合 = true
	 */
	public boolean isOk () {

		return status == Status.OK;

	}

	/**
	 * あと何秒待たせるか
	 *
	 * <p>{@code Retry-After} ヘッダにそのまま入れられる。</p>
	 *
	 * @return	秒。{@link Status#LOCKED} のときだけ 1 以上で、ほかは 0
	 */
	public long waitSeconds () {

		return waitSeconds;

	}

	@Override
	public String toString () {

		return status == Status.LOCKED ? "LOCKED（あと %d 秒）".formatted(waitSeconds) : status.name();

	}

}
