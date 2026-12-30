package io.jimble.web.input;

/**
 * 項目がどう送られてきたか（要件 D-316）
 *
 * <p>
 * <b>「無い」と「0」を取り違えないため。</b>値が取れるのは {@link #VALUE} のときだけで、
 * ほかの3つは {@link InputValues#get(InputField)} が null を返す。
 * </p>
 *
 * @since 3.6.0
 */
public enum InputState {

	/** キーが送られてこなかった */
	MISSING

	/** キーはあるが、値が null（JSON の {@code null}） */
	, NULL

	/** キーはあるが、空文字（フォームの空欄） */
	, BLANK

	/** 値がある（0・false・空の一覧も、ここ） */
	, VALUE

}
