package io.jimble.web.validation.validator;

import io.jimble.util.data.Data;
import io.jimble.db.DB;
import io.jimble.util.exception.CodeException;
import io.jimble.util.internal.convertor.Conversions;
import io.jimble.web.validation.error.ValidationErrorType;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.DateTimeException;
import java.util.Date;

/**
 * 日時
 */
public class DateValidator implements IValidator {

	/* 設定 */
	private final Data settings = new Data();

	/**
	 * フォーマット
	 *
	 * @param format	フォーマット
	 * @return	DateValidator
	 */
	public DateValidator format (String format) {

		this.settings.put("format", format);
		return this;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public boolean validate(DB db, Data req, boolean isInsertRequest, Object value) throws CodeException {

		if (value == null) {
			return true;
		}

		String str = String.valueOf(value);
		if (str.isEmpty()) {
			return true;
		}

		if (this.settings.containsKey("format")) {
			// 書式の書き間違いは入力の誤りではないので、try の外で落とす（D-315）
			SimpleDateFormat sdf = new SimpleDateFormat(this.settings.getString("format"));
			try {
				return sdf.parse(str) != null;
			} catch (ParseException ex) {
				return false;
			}
		}

		try {
			Date date = Conversions.convert(value, Date.class);
			return date != null;
		} catch (IllegalArgumentException | DateTimeException | CodeException ex) {
			return false;
		}

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public ValidationErrorType errorType() {

		return ValidationErrorType.Date;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public Data settings() {

		return this.settings;

	}

}
