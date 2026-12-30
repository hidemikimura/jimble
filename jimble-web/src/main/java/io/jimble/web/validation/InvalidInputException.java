package io.jimble.web.validation;

import io.jimble.db.sql.definition.column.Column;

/**
 * 検証器が「入力が正しくない」を例外で伝える（要件 D-315）
 *
 * <p>
 * {@link io.jimble.web.validation.validator.IValidator} は false を返せば入力違反になる。
 * <b>理由を添えたいとき・深いところから抜けたいとき</b>に、false の代わりにこれを投げる。
 * 422 の本文に、渡した文言がそのまま載る（種別は {@code Custom}）。
 * </p>
 *
 * <pre>
 * new ValidationRules().put(new ValidationRule().custom((db, req, insert, value) -&gt; {
 *     if (req.getInt(Event.start_hour) &gt;= req.getInt(Event.end_hour)) {
 *         throw new InvalidInputException(Event.end_hour, "終わりは始まりより後にしてください");
 *     }
 *     return true;
 * }));
 * </pre>
 *
 * <p>
 * <b>検証器が投げるほかの例外は、入力違反として扱わない。</b>検証器のバグや DB の失敗を 422 にすると、
 * 利用者は直しようがなく、開発者にも原因が届かない（{@link ValidatorFailedException}。500）。
 * </p>
 *
 * @since 3.6.0
 */
public class InvalidInputException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/* 列（無ければ null） */
	private final transient Column column;

	/**
	 * コンストラクタ（規則を結びつけた列の誤り）
	 *
	 * @param message	利用者に見せる文言（<b>応答に載る</b>。内部の事情を入れない）
	 */
	public InvalidInputException (String message) {

		this(null, message);

	}

	/**
	 * コンストラクタ（どの列の誤りかを決める。項目をまたぐ検査で使う）
	 *
	 * @param column	列（null なら規則を結びつけた列）
	 * @param message	利用者に見せる文言（<b>応答に載る</b>。内部の事情を入れない）
	 */
	public InvalidInputException (Column column, String message) {

		super(message);
		this.column = column;

	}

	/**
	 * 誤りのあった列
	 *
	 * @return	列（決めていなければ null）
	 */
	public Column column () {

		return column;

	}

}
