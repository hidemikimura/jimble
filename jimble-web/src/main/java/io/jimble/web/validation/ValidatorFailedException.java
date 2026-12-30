package io.jimble.web.validation;

/**
 * 検証器そのものが失敗した（要件 D-315）
 *
 * <p>
 * <b>入力の誤りではない。</b>検証器のバグ・DB につながらない、などである。
 * {@link ValidationRules#errors} / {@link ValidationRules#validate} / {@link Validator} が投げ、何もしなければ 500 になる。
 * 元の例外は {@link #getCause()}、どの規則かは {@link #item()} と {@link #validator()} にある
 * （<b>入力値は載せない</b>）。3.5 までは 422 の「検証できませんでした」になり、原因はどこにも残らなかった。
 * </p>
 *
 * <p>
 * 入力の誤りとして返したいときは、検証器で false を返すか {@link InvalidInputException} を投げる。
 * 3.5 までの返し方（422）に戻すには {@code validation.internal_error = "invalid"}
 * （{@link ValidationConf}。原因は ERROR でログに出る）。
 * </p>
 *
 * @since 3.6.0
 */
public class ValidatorFailedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/* 項目 */
	private final String item;

	/* 検証器 */
	private final String validator;

	/**
	 * コンストラクタ
	 *
	 * @param item		項目（列に結びつかない規則なら {@code "(相関)"}）
	 * @param validator	検証器のクラス名
	 * @param cause		元の例外
	 */
	ValidatorFailedException (String item, String validator, Throwable cause) {

		super(message(item, validator), cause);
		this.item = item;
		this.validator = validator;

	}

	/**
	 * 文言（入力値を入れない）
	 */
	static String message (String item, String validator) {

		return "入力の検証器が失敗しました（入力の誤りではありません）: 項目=%s 検証器=%s".formatted(item, validator);

	}

	/**
	 * 項目
	 *
	 * @return	{@code 表.列}。列に結びつかない規則なら {@code "(相関)"}
	 */
	public String item () {

		return item;

	}

	/**
	 * 検証器
	 *
	 * @return	クラス名（ラムダなら、書いたクラスの名前が頭に付く）
	 */
	public String validator () {

		return validator;

	}

}
