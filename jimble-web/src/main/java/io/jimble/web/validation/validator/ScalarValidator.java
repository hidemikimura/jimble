package io.jimble.web.validation.validator;

import io.jimble.db.DB;
import io.jimble.util.data.Data;
import io.jimble.web.internal.Scalar;
import io.jimble.web.validation.error.ValidationErrorType;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * 型を決めた値（{@code ValidationRule.int32()} / {@code int64()} / {@code decimal()}。要件 D-316）
 *
 * <p>{@link io.jimble.web.input.InputField} と同じ変換で読む。空は通す（必須は {@code required()}）。</p>
 *
 * @since 3.6.0
 */
public final class ScalarValidator implements IValidator {

	private final Scalar<?> scalar;

	private ScalarValidator (Scalar<?> scalar) {

		this.scalar = Objects.requireNonNull(scalar, "scalar");

	}

	/**
	 * 32 ビット整数
	 *
	 * @param min	最小値
	 * @param max	最大値
	 * @return	検証器
	 */
	public static ScalarValidator int32 (int min, int max) {

		return new ScalarValidator(Scalar.INT32.range(min, max));

	}

	/**
	 * 64 ビット整数
	 *
	 * @param min	最小値
	 * @param max	最大値
	 * @return	検証器
	 */
	public static ScalarValidator int64 (long min, long max) {

		return new ScalarValidator(Scalar.INT64.range(min, max));

	}

	/**
	 * 正確な小数
	 *
	 * @return	検証器
	 */
	public static ScalarValidator decimal () {

		return new ScalarValidator(Scalar.DECIMAL);

	}

	/**
	 * 正確な小数（{@code DECIMAL(precision, scale)} に入る値）
	 *
	 * @param precision	全体の桁
	 * @param scale		小数部の桁
	 * @param min		最小値（null なら決めない）
	 * @param max		最大値（null なら決めない）
	 * @return	検証器
	 */
	public static ScalarValidator decimal (int precision, int scale, BigDecimal min, BigDecimal max) {

		return new ScalarValidator(Scalar.decimal(precision, scale).range(min, max));

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public boolean validate (DB db, Data req, boolean isInsertRequest, Object value) {

		return value == null || "".equals(value) || scalar.read(value) != null;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public ValidationErrorType errorType () {

		return scalar.errorType();

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public Data settings () {

		return scalar.settings();

	}

}
