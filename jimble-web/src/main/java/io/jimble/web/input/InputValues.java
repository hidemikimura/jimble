package io.jimble.web.input;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * 検査を通った入力（要件 D-316）
 *
 * <p>{@link Input#validate()} が返す。<b>違反が1つでもあれば作られない</b>ので、ここにある値はどれも契約を満たしている。</p>
 *
 * @since 3.6.0
 */
public final class InputValues {

	/* 項目は同じ物かで引く（同じ名前の項目が、パスと本文の両方にあってよい） */
	private final Map<InputField<?>, InputField.Slot> slots = new IdentityHashMap<>();

	InputValues () {
	}

	/**
	 * 値
	 *
	 * <p>
	 * <b>任意の項目は null になりうる。</b>{@code int page = values.get(PAGE)} は、送られてこないと落ちるので、
	 * 既定値のある {@link #get(InputField, Object)} で取る。
	 * </p>
	 *
	 * @param field	項目（読むときに渡したもの）
	 * @param <T>	型
	 * @return	値。送られない・null・空文字なら null
	 * @throws IllegalArgumentException	読んでいない項目
	 */
	public <T> T get (InputField<T> field) {

		@SuppressWarnings("unchecked") // 入れたのは同じ項目の read なので、型は合っている
		T value = (T) slot(field).value();
		return value;

	}

	/**
	 * 値（無ければ既定値）
	 *
	 * @param field			項目
	 * @param defaultValue	送られない・null・空文字のときの値
	 * @param <T>			型
	 * @return	値
	 * @throws IllegalArgumentException	読んでいない項目
	 */
	public <T> T get (InputField<T> field, T defaultValue) {

		T value = get(field);
		return value == null ? defaultValue : value;

	}

	/**
	 * どう送られてきたか
	 *
	 * @param field	項目
	 * @return	送られ方
	 * @throws IllegalArgumentException	読んでいない項目
	 */
	public InputState state (InputField<?> field) {

		return slot(field).state();

	}

	/**
	 * 送られてきたか（部分更新で「送った項目だけ変える」ときに見る）
	 *
	 * @param field	項目
	 * @return	キーがある場合 = true（null と空文字も含む）
	 * @throws IllegalArgumentException	読んでいない項目
	 */
	public boolean isSent (InputField<?> field) {

		return state(field) != InputState.MISSING;

	}

	void put (InputField<?> field, InputField.Slot slot) {

		if (slots.putIfAbsent(field, slot) != null) {
			throw new IllegalArgumentException("同じ項目を2回読んでいます: " + field);
		}

	}

	private InputField.Slot slot (InputField<?> field) {

		InputField.Slot slot = slots.get(field);

		if (slot == null) {
			throw new IllegalArgumentException(
				"読んでいない項目です（Input に渡したものと同じ InputField を使ってください）: " + field);
		}

		return slot;

	}

}
