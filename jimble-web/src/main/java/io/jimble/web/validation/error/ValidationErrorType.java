package io.jimble.web.validation.error;

/**
 * validation error type
 */
public enum ValidationErrorType {

	Unknown

	/* カスタム */
	, Custom

	/* エラー */
	, Error

	/* 空文字 */
	, Empty


	/* 文字列長 */
	, TextLength

	/* 文字列Byte長 */
	, TextByteLength


	/* 真偽値 */
	, Boolean


	/* 整数 */
	, Integer


	/* 数値 */
	, Number


	/* メールアドレス */
	, Email

	/* URL */
	, Url


	/* ドメイン */
	, Domain


	/* 文字種別 */
	, CharacterType


	/* 日時 */
	, Date


	/* 正規表現 */
	, Regex


	/* enum */
	, Enum


	/* 値は1つだけ（ValidationRule#single()。3.2.0） */
	, Single


	/* 桁と範囲を決めた小数（ValidationRule#decimal / InputField#decimal。3.6.0） */
	, Decimal


	/* 一覧の件数（InputField#count。3.6.0） */
	, Count


	/* オブジェクトのところに、ほかのものが来た（InputField。3.6.0） */
	, Structure


	;

}
