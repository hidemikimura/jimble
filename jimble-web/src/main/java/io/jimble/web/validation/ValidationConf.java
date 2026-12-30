package io.jimble.web.validation;

import io.jimble.util.conf.ConfValue;

/**
 * 検証の設定（要件 D-315）
 *
 * <pre>
 * validation {
 *   internal_error = "throw"   # 検証器そのものが失敗したとき。throw = 500 / invalid = 422（3.5 までの返し方）
 * }
 * </pre>
 *
 * @since 3.6.0
 */
public final class ValidationConf {

	/** 設定キー：検証器そのものが失敗したときの扱い */
	public static final String KEY_INTERNAL_ERROR = "validation.internal_error";

	/** {@value #KEY_INTERNAL_ERROR} の値：例外で止める（既定） */
	public static final String THROW = "throw";

	/** {@value #KEY_INTERNAL_ERROR} の値：入力違反（422）として返す（3.5 まで） */
	public static final String INVALID = "invalid";

	private static final ConfValue<Boolean> INTERNAL_ERROR_AS_INVALID = ConfValue.of(conf -> {

		String value = conf.getString(KEY_INTERNAL_ERROR, THROW);

		return switch (value) {
			case THROW -> false;
			case INVALID -> true;
			default -> throw new IllegalStateException(
				"%s は \"%s\" か \"%s\" です: %s".formatted(KEY_INTERNAL_ERROR, THROW, INVALID, value));
		};

	});

	private ValidationConf () {
	}

	/**
	 * 検証器そのものの失敗を、入力違反（422）として返すか
	 *
	 * @return	3.5 までの返し方にする場合 = true
	 */
	public static boolean internalErrorAsInvalid () {

		return INTERNAL_ERROR_AS_INVALID.get();

	}

}
