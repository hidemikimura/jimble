package io.jimble.web.validation;

import io.jimble.db.sql.definition.column.Column;
import io.jimble.util.data.Data;
import io.jimble.util.data.DataConversionException;
import io.jimble.util.json.Dson;
import io.jimble.util.json.JsonParseException;
import io.jimble.util.log.Log;
import io.jimble.web.http.HttpException;
import io.jimble.web.internal.Scalar;
import io.jimble.web.validation.error.ValidationErrorType;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 規則を1つ走らせ、例外を「入力違反」と「検証器の失敗」に分ける（要件 D-315）
 *
 * <p>必須・列ごと・相関・登録の判定が、全部ここを通る（同じ方針にするため）。</p>
 *
 * <table>
 *   <caption>例外の扱い</caption>
 *   <tr><th>例外</th><th>扱い</th></tr>
 *   <tr><td>{@link InvalidInputException}</td><td>入力違反</td></tr>
 *   <tr><td>{@link DataConversionException}（<b>読めなかった値が、このリクエストの値</b>）</td><td>入力違反</td></tr>
 *   <tr><td>{@link ValidationException}（検証器の中で別の規則を回した）</td><td>入力違反。中のエラーを重ねる</td></tr>
 *   <tr><td>ほかの {@link HttpException}</td><td>そのまま上へ（検証器が決めた応答）</td></tr>
 *   <tr><td>そのほか</td><td>{@link ValidatorFailedException}（500）</td></tr>
 * </table>
 */
final class RuleGuard {

	/** 列に結びつかない規則のエラーを入れるキー */
	static final String UNKNOWN = "unknown";

	/** 値を探す深さの上限 */
	private static final int MAX_DEPTH = 64;

	/** 走らせるもの */
	@FunctionalInterface
	interface Body {

		/**
		 * 走らせる
		 *
		 * @param running	いま走っている検証器の名前（[0] に入れる）
		 * @throws Exception	検証器の例外（検査例外を黙って投げる実装もある）
		 */
		void run (String[] running) throws Exception;

	}

	/**
	 * 規則を結びつけた先（列か、位置の名前）
	 *
	 * @param column	列（無ければ null）
	 * @param name		エラーのキー（列なら使わない）
	 */
	record Target (Column column, String name) {

		/** 列に結びつかない規則 */
		static final Target CROSS = new Target(null, UNKNOWN);

		Target (String name) {
			this(null, name);
		}

		static Target of (Column column) {
			return new Target(column, column.name());
		}

		void put (Data errors, Data error) {
			if (column == null) {
				errors.putData(name, error);
			} else {
				errors.putData(column, error);
			}
		}

		String label () {
			return column != null ? column.table().name() + "." + name : this == CROSS ? "(相関)" : name;
		}

	}

	private RuleGuard () {
	}

	/**
	 * 走らせる
	 *
	 * @param req		リクエスト
	 * @param errors	エラーの入れ先
	 * @param target	規則を結びつけた先
	 * @param value		見ている値
	 * @param body		走らせるもの
	 * @return	例外が出なかった場合 = true（false なら、エラーを入れてある）
	 */
	static boolean run (Data req, Data errors, Target target, Object value, Body body) {

		String[] running = {"-"};

		try {
			body.run(running);
			return true;
		} catch (InvalidInputException ex) {
			(ex.column() == null ? target : Target.of(ex.column())).put(errors
				, error(ValidationErrorType.Custom, new Data().putData(ValidationMessages.KEY_MESSAGE, ex.getMessage()), value));
		} catch (ValidationException ex) {
			Validator.merge(errors, ex.errors());
		} catch (ValidatorFailedException ex) {
			// 検証器の中で回した規則の失敗。包み直さない
			throw ex;
		} catch (DataConversionException ex) {
			String position = positionOf(req, ex.value(), 0);
			if (position == null) {
				position = positionInText(req, ex);
			}
			if (position == null) {
				// 読めなかったのはリクエストの値ではない（DB の行・設定など）
				failed(errors, target, value, running[0], ex);
			} else {
				Data unreadable = unreadable(ex);
				if (target.name().equals(ex.key())) {
					target.put(errors, unreadable);
				} else {
					errors.putIfAbsent(position, unreadable);
				}
			}
		} catch (Exception ex) {
			failed(errors, target, value, running[0], ex);
		}

		return false;

	}

	/**
	 * 検証器そのものの失敗
	 */
	private static void failed (Data errors, Target target, Object value, String validator, Exception cause) {

		String item = target.label();

		if (cause instanceof InterruptedException) {
			// 止めてくれと言われている。印を戻し、422 にはしない
			Thread.currentThread().interrupt();
			throw new ValidatorFailedException(item, validator, cause);
		}

		if (ValidationConf.internalErrorAsInvalid()) {
			Log.error(cause, ValidatorFailedException.message(item, validator));
			target.put(errors, error(ValidationErrorType.Error, new Data(), value));
			return;
		}

		if (cause instanceof HttpException http) {
			throw http;
		}

		throw new ValidatorFailedException(item, validator, cause);

	}

	/**
	 * エラーの1件
	 *
	 * @param type		種別
	 * @param settings	設定
	 * @param input		入力値
	 * @return	エラー
	 */
	static Data error (ValidationErrorType type, Data settings, Object input) {

		return new Data()
			.putData(ValidationMessages.KEY_TYPE, type)
			.putData(ValidationMessages.KEY_SETTING, settings)
			.putData(ValidationMessages.KEY_INPUT, input);

	}

	/**
	 * 読めなかったリクエストの値のエラー
	 */
	private static Data unreadable (DataConversionException ex) {

		Class<?> type = ex.type();

		if (type == Integer.class) {
			return error(Scalar.INT32.errorType(), Scalar.INT32.settings(), ex.value());
		}
		if (type == Long.class) {
			return error(Scalar.INT64.errorType(), Scalar.INT64.settings(), ex.value());
		}
		if (type == Boolean.class) {
			return error(ValidationErrorType.Boolean, new Data(), ex.value());
		}
		if (type == Short.class || type == Byte.class) {
			return error(ValidationErrorType.Integer, new Data(), ex.value());
		}
		if (type == Double.class || type == Float.class || type == BigDecimal.class) {
			return error(ValidationErrorType.Number, new Data(), ex.value());
		}
		if (Date.class.isAssignableFrom(type)) {
			return error(ValidationErrorType.Date, new Data(), ex.value());
		}

		return error(ValidationErrorType.Custom, new Data(), ex.value());

	}

	/**
	 * リクエストの中で、その値がある位置
	 *
	 * <p>
	 * <b>等しいかではなく、同じ物かで見る。</b>{@link DataConversionException} は {@link Data} に入っていた値そのものを持つので、
	 * DB の行を読んで落ちたのを、たまたま同じ文字のリクエストの値と取り違えない。
	 * </p>
	 *
	 * @return	位置（{@code items[2].count}）。無ければ null
	 */
	private static String positionOf (Object container, Object value, int depth) {

		if (value == null || depth > MAX_DEPTH) {
			return null;
		}

		if (container instanceof Map<?, ?> map) {
			for (Map.Entry<?, ?> entry : map.entrySet()) {
				if (entry.getValue() == value || isOnlyElement(entry.getValue(), value)) {
					return String.valueOf(entry.getKey());
				}
				String inner = positionOf(entry.getValue(), value, depth + 1);
				if (inner != null) {
					return entry.getKey() + (inner.startsWith("[") ? "" : ".") + inner;
				}
			}
		}

		if (container instanceof List<?> list) {
			for (int i = 0; i < list.size(); i++) {
				String inner = list.get(i) == value ? "" : positionOf(list.get(i), value, depth + 1);
				if (inner != null) {
					return "[" + i + "]" + (inner.isEmpty() || inner.startsWith("[") ? "" : ".") + inner;
				}
			}
		}

		return null;

	}

	/**
	 * JSON の文字で届いた入れ子（{@code "profile": "{\"age\":\"abc\"}"}）の中の位置
	 *
	 * <p>
	 * {@code getData} / {@code getDataList} は文字を読むたびに写しを作るので、同じ物かでは探せない。
	 * <b>キーと値の両方が等しいとき</b>だけ、リクエストの値とみる。
	 * </p>
	 *
	 * @return	位置（{@code profile.age}）。無ければ null
	 */
	private static String positionInText (Data req, DataConversionException ex) {

		if (ex.key() == null || ex.value() == null) {
			return null;
		}

		for (Map.Entry<String, Object> entry : req.entrySet()) {
			if (entry.getValue() instanceof String text && (text.stripLeading().startsWith("{") || text.stripLeading().startsWith("["))) {
				String inner = equalPosition(parsed(text), ex.key(), ex.value(), 0);
				if (inner != null) {
					return entry.getKey() + (inner.startsWith("[") ? "" : ".") + inner;
				}
			}
		}

		return null;

	}

	private static Object parsed (String text) {

		try {
			return text.stripLeading().startsWith("[") ? Dson.decodes(text, List.class) : Dson.decodes(text);
		} catch (JsonParseException _) {
			// JSON ではない、ただの文字
			return null;
		}

	}

	private static String equalPosition (Object container, String key, Object value, int depth) {

		if (depth > MAX_DEPTH) {
			return null;
		}

		if (container instanceof Map<?, ?> map) {
			if (value.equals(map.get(key))) {
				return key;
			}
			for (Map.Entry<?, ?> entry : map.entrySet()) {
				String inner = equalPosition(entry.getValue(), key, value, depth + 1);
				if (inner != null) {
					return entry.getKey() + (inner.startsWith("[") ? "" : ".") + inner;
				}
			}
		}

		if (container instanceof List<?> list) {
			for (int i = 0; i < list.size(); i++) {
				String inner = equalPosition(list.get(i), key, value, depth + 1);
				if (inner != null) {
					return "[" + i + "]" + (inner.startsWith("[") ? "" : ".") + inner;
				}
			}
		}

		return null;

	}

	private static boolean isOnlyElement (Object container, Object value) {

		return container instanceof List<?> list && list.size() == 1 && list.getFirst() == value;

	}

}
