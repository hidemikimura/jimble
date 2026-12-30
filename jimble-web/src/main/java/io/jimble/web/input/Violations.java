package io.jimble.web.input;

import io.jimble.util.data.Data;
import io.jimble.web.validation.ValidationMessages;
import io.jimble.web.validation.ValidationRule;
import io.jimble.web.validation.ValidationRules;
import io.jimble.web.validation.error.ValidationErrorType;

/**
 * 集めた違反（位置 → 種別・設定・入力値。{@link ValidationRules#errors} と同じ形）
 */
final class Violations {

	/** 集める数の上限（大きな一覧の全部の要素が誤りでも、応答を膨らませない） */
	static final int MAX = 100;

	private final Data errors = new Data();

	/**
	 * 足す（同じ位置なら、先のものを残す）
	 */
	void add (String path, ValidationErrorType type, Data settings, Object input) {

		if (isFull()) {
			return;
		}

		errors.putIfAbsent(path, new Data()
			.putData(ValidationMessages.KEY_TYPE, type)
			.putData(ValidationMessages.KEY_SETTING, settings)
			.putData(ValidationMessages.KEY_INPUT, input));

	}

	/**
	 * 規則を当てる
	 *
	 * @return	通った場合 = true
	 */
	boolean check (ValidationRule rule, String path, Object value) {

		Data found = ValidationRules.errorsOf(rule, path, value);

		if (found.isEmpty()) {
			return true;
		}

		if (!isFull()) {
			found.forEach(errors::putIfAbsent);
		}

		return false;

	}

	/**
	 * もう集めないか
	 */
	boolean isFull () {

		return errors.size() >= MAX;

	}

	/**
	 * 集めたもの
	 */
	Data errors () {

		return errors;

	}

}
