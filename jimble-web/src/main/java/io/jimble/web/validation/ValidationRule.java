package io.jimble.web.validation;

import io.jimble.util.data.Data;
import io.jimble.db.DB;
import io.jimble.util.exception.CodeException;
import io.jimble.web.validation.error.ValidationError;
import io.jimble.web.validation.validator.*;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * validation rule
 */
public class ValidationRule {

	/* validator list */
	private final List<IValidator> validatorList = new ArrayList<>();

	/* insertリクエスト時に必須かどうか */
	private boolean insertRequired = false;

	/**
	 * insertリクエスト時に必須に設定する
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule insertRequired() {

		this.insertRequired = true;
		return this;

	}

	/**
	 * insertリクエスト時に必須かどうかを取得する
	 *
	 * @return	insertリクエスト時に必須かどうかを取得する
	 */
	public boolean isInsertRequired() {

		return this.insertRequired;

	}

	/* 値は1つだけか */
	private boolean single = false;

	/* 型を決めた規則（int32 など）か。空の一覧も「1つの値」とみなさない（取り出しで落ちるため） */
	private boolean scalar = false;

	/**
	 * 値は1つだけにする（3.2.0）
	 *
	 * <p>
	 * <b>2つ以上の値（{@code ?age=5&age=6}）と入れ子（{@code age[a]=5}・リストの入ったリスト）を、
	 * {@link io.jimble.web.validation.error.ValidationErrorType#Single} で落とします。</b>
	 * 付けなければ、リストは要素ごとに見るので、{@code ?age=5&age=6} は {@code integer()} を通り、
	 * あとの {@code getInt} が {@code DataConversionException}（500）になります。
	 * 1つの値だけのリスト（{@code ["5"]}）は通します（getter はその値として読みます）。
	 * </p>
	 * <p>
	 * 必須にはしません。空・送られない値は通すので、必須なら {@link #required()} も積みます。
	 * </p>
	 *
	 * @return	ValidationRule
	 * @since 3.2.0
	 */
	public ValidationRule single () {

		this.single = true;
		return this;

	}

	/**
	 * 値は1つだけか
	 *
	 * @return	{@link #single()} を付けた場合 = true
	 * @since 3.2.0
	 */
	public boolean isSingle () {

		return this.single;

	}

	/**
	 * 値が2つ以上でもよいことにする（要素を1つずつ見る）
	 *
	 * <p>
	 * {@link #int32()} / {@link #int64()} / {@link #decimal()} は、取り出し（{@code getInt} など）と揃えるために
	 * {@link #single()} も付ける。{@code getIntList} などで一覧として取り出す項目には、<b>そのあとに</b>これを積む。
	 * </p>
	 *
	 * @return	ValidationRule
	 * @since 3.6.0
	 */
	public ValidationRule multiple () {

		this.single = false;
		return this;

	}

	/**
	 * validation
	 *
	 * @param db				DB
	 * @param req				リクエスト情報
	 * @param isInsertRequest	登録リクエスト判定
	 * @param value				値
	 * @return	結果
	 */
	public ValidationResult validate (DB db, Data req, boolean isInsertRequest, Object value) throws CodeException {

		return run(db, req, isInsertRequest, value, new String[1]);

	}

	/**
	 * validation（いま走っている検証器の名前を残す。失敗したときに、どの規則かを言うため）
	 *
	 * @param running	[0] に検証器のクラス名を入れる
	 */
	ValidationResult validate (DB db, Data req, boolean isInsertRequest, Object value, String[] running) throws CodeException {

		if (getClass() != ValidationRule.class) {
			// 継承して validate を書き換えたものは、そちらを呼ぶ
			running[0] = getClass().getName();
			return validate(db, req, isInsertRequest, value);
		}

		return run(db, req, isInsertRequest, value, running);

	}

	private ValidationResult run (DB db, Data req, boolean isInsertRequest, Object value, String[] running) throws CodeException {

		ValidationResult result = new ValidationResult();

		for (IValidator validator : validatorList) {
			running[0] = validator.getClass().getName();
			if (!validator.validate(db, req, isInsertRequest, value)) {
				ValidationError error = createError(value, validator);
				result.setValidationError(error);
				return result;
			}
		}

		return result;

	}

	/**
	 * validationエラー情報を作成する
	 *
	 * @param value		値
	 * @param validator	validator
	 * @return	validationエラー情報
	 */
	private ValidationError createError (Object value, IValidator validator) {

		return new ValidationError(validator.errorType(), validator.settings(), value);

	}

	// region カスタムチェック

	/**
	 * カスタムチェック
	 *
	 * @param validator	IValidator
	 * @return	ValidationRule
	 */
	public ValidationRule custom (IValidator validator) {

		this.validatorList.add(validator);
		return this;

	}

	// endregion

	/**
	 * 必須の検査（{@link #required()} / {@link #empty()}）を含むか
	 *
	 * @return	含めば true
	 */
	boolean hasRequiredCheck () {

		return validatorList.stream().anyMatch(v -> v instanceof io.jimble.web.validation.validator.EmptyValidator);

	}

	// region 空チェック

	/**
	 * 空チェック
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule empty () {

		validatorList.add(new EmptyValidator());
		return this;

	}

	/**
	 * 必須チェック（{@link #empty()} の別名）
	 *
	 * <p>
	 * {@code empty()} は「空を許す」と読めてしまうが、実際は<b>空だとエラー</b>にする。
	 * 読み違えると必須チェックが外れたまま気づかないので、素直な名前を足した。
	 * 既存コードのために {@code empty()} も残す。
	 * </p>
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule required () {

		return empty();

	}

	// endregion

	// region 文字列長

	/**
	 * 文字列長
	 *
	 * @param min	最小値
	 * @param max	最大値
	 * @return	ValidationRule
	 */
	public ValidationRule textLength (int min, int max) {

		validatorList.add(new TextLengthValidator()
			.min(min)
			.max(max)
		);
		return this;

	}

	/**
	 * 文字列長（最小値のみ）
	 *
	 * @param min	最小値
	 * @return	ValidationRule
	 */
	public ValidationRule textLengthMin (int min) {

		validatorList.add(new TextLengthValidator()
			.min(min)
		);
		return this;

	}

	/**
	 * 文字列長（最大値のみ）
	 *
	 * @param max	最大値
	 * @return	ValidationRule
	 */
	public ValidationRule textLengthMax (int max) {

		validatorList.add(new TextLengthValidator()
			.max(max)
		);
		return this;

	}

	// endregion

	// region 文字列Byte長

	/**
	 * 文字列Byte長
	 *
	 * @param min		最小値
	 * @param max		最大値
	 * @param charset	文字コード
	 * @return	ValidationRule
	 */
	public ValidationRule textByteLength (int min, int max, Charset charset) {

		validatorList.add(new TextByteLengthValidator()
			.min(min)
			.max(max)
			.charset(charset)
		);
		return this;

	}

	/**
	 * 文字列Byte長（UTF-8）
	 *
	 * @param min		最小値
	 * @param max		最大値
	 * @return	ValidationRule
	 */
	public ValidationRule textByteLength (int min, int max) {

		validatorList.add(new TextByteLengthValidator()
			.min(min)
			.max(max)
		);
		return this;

	}

	/**
	 * 文字列Byte長（UTF-8、最小値のみ）
	 *
	 * @param min		最小値
	 * @return	ValidationRule
	 */
	public ValidationRule textByteLengthMin (int min) {

		validatorList.add(new TextByteLengthValidator()
			.min(min)
		);
		return this;

	}

	/**
	 * 文字列Byte長（最小値のみ）
	 *
	 * @param min		最小値
	 * @param charset	文字コード
	 * @return	ValidationRule
	 */
	public ValidationRule textByteLengthMin (int min, Charset charset) {

		validatorList.add(new TextByteLengthValidator()
			.min(min)
			.charset(charset)
		);
		return this;

	}

	/**
	 * 文字列Byte長（UTF-8、最大値のみ）
	 *
	 * @param max		最大値
	 * @return	ValidationRule
	 */
	public ValidationRule textByteLengthMax (int max) {

		validatorList.add(new TextByteLengthValidator()
			.max(max)
		);
		return this;

	}

	/**
	 * 文字列Byte長（最大値のみ）
	 *
	 * @param max		最大値
	 * @param charset	文字コード
	 * @return	ValidationRule
	 */
	public ValidationRule textByteLengthMax (int max, Charset charset) {

		validatorList.add(new TextByteLengthValidator()
			.max(max)
			.charset(charset)
		);
		return this;

	}

	// endregion

	// region 真偽値

	/**
	 * 真偽値
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule bool () {

		validatorList.add(new BooleanValidator());
		return this;

	}

	// endregion

	// region 整数

	/**
	 * 整数
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule integer () {

		validatorList.add(new IntegerValidator());
		return this;

	}

	/**
	 * 整数
	 *
	 * @param min	最小値
	 * @param max	最大値
	 * @return	ValidationRule
	 */
	public ValidationRule integer (long min, long max) {

		validatorList.add(new IntegerValidator()
			.min(min)
			.max(max)
		);
		return this;

	}

	/**
	 * 整数（最小値のみ）
	 *
	 * @param min	最小値
	 * @return	ValidationRule
	 */
	public ValidationRule integerMin (long min) {

		validatorList.add(new IntegerValidator()
			.min(min)
		);
		return this;

	}

	/**
	 * 整数（最大値のみ）
	 *
	 * @param max	最大値
	 * @return	ValidationRule
	 */
	public ValidationRule integerMax (long max) {

		validatorList.add(new IntegerValidator()
			.max(max)
		);
		return this;

	}

	// endregion

	// region 型を決めた数（要件 D-316）

	/**
	 * 32 ビット整数
	 *
	 * <p>
	 * <b>通った値は {@code getInt} で必ず読める。</b>{@link #integer()} は long の範囲まで通すので、
	 * {@code "2147483648"} が検査を通ったあと {@code getInt} で落ちる。値は1つだけにする（{@link #single()}。
	 * 一覧なら {@link #multiple()}）。空は通すので、必須なら {@link #required()} も積む。
	 * </p>
	 *
	 * @return	ValidationRule
	 * @since 3.6.0
	 */
	public ValidationRule int32 () {

		return int32(Integer.MIN_VALUE, Integer.MAX_VALUE);

	}

	/**
	 * 32 ビット整数（範囲つき）
	 *
	 * @param min	最小値
	 * @param max	最大値
	 * @return	ValidationRule
	 * @see #int32()
	 * @since 3.6.0
	 */
	public ValidationRule int32 (int min, int max) {

		return scalar(ScalarValidator.int32(min, max));

	}

	/**
	 * 64 ビット整数（通った値は {@code getLong} で必ず読める。値は1つだけ）
	 *
	 * @return	ValidationRule
	 * @see #int32()
	 * @since 3.6.0
	 */
	public ValidationRule int64 () {

		return int64(Long.MIN_VALUE, Long.MAX_VALUE);

	}

	/**
	 * 64 ビット整数（範囲つき）
	 *
	 * @param min	最小値
	 * @param max	最大値
	 * @return	ValidationRule
	 * @see #int32()
	 * @since 3.6.0
	 */
	public ValidationRule int64 (long min, long max) {

		return scalar(ScalarValidator.int64(min, max));

	}

	/**
	 * 正確な小数（通った値は {@code getBigDecimal} で必ず読める。値は1つだけ）
	 *
	 * <p>
	 * {@link #number()} と違い、比べるのに double を通さない。
	 * ただし <b>JSON の小数は、{@code bodyAll()} に入る時点で Double である</b>（17 桁ほど）。
	 * 桁をそのまま受けるなら {@link io.jimble.web.input.Input} で読む。
	 * </p>
	 *
	 * @return	ValidationRule
	 * @since 3.6.0
	 */
	public ValidationRule decimal () {

		return scalar(ScalarValidator.decimal());

	}

	/**
	 * 正確な小数（桁つき。{@code DECIMAL(precision, scale)} の列に入る値）
	 *
	 * @param precision	全体の桁
	 * @param scale		小数部の桁
	 * @return	ValidationRule
	 * @see #decimal()
	 * @since 3.6.0
	 */
	public ValidationRule decimal (int precision, int scale) {

		return decimal(precision, scale, null, null);

	}

	/**
	 * 正確な小数（桁と範囲つき）
	 *
	 * @param precision	全体の桁
	 * @param scale		小数部の桁
	 * @param min		最小値（null なら決めない）
	 * @param max		最大値（null なら決めない）
	 * @return	ValidationRule
	 * @see #decimal()
	 * @since 3.6.0
	 */
	public ValidationRule decimal (int precision, int scale, BigDecimal min, BigDecimal max) {

		return scalar(ScalarValidator.decimal(precision, scale, min, max));

	}

	private ValidationRule scalar (ScalarValidator validator) {

		this.scalar = true;

		return single().custom(validator);

	}

	/**
	 * 型を決めた規則で、値が1つだけか（{@link #multiple()} を付けていれば false）
	 *
	 * @return	そうなら true
	 */
	boolean isSingleScalar () {

		return this.scalar && this.single;

	}

	// endregion

	// region 数値

	/**
	 * 数値
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule number () {

		validatorList.add(new NumberValidator());
		return this;

	}

	/**
	 * 数値
	 *
	 * @param min	最小値
	 * @param max	最大値
	 * @return	ValidationRule
	 */
	public ValidationRule number (double min, double max) {

		validatorList.add(new NumberValidator()
			.min(min)
			.max(max)
		);
		return this;

	}

	/**
	 * 数値（最小値のみ）
	 *
	 * @param min	最小値
	 * @return	ValidationRule
	 */
	public ValidationRule numberMin (double min) {

		validatorList.add(new NumberValidator()
			.min(min)
		);
		return this;

	}

	/**
	 * 数値（最大値のみ）
	 *
	 * @param max	最大値
	 * @return	ValidationRule
	 */
	public ValidationRule numberMax (double max) {

		validatorList.add(new NumberValidator()
			.max(max)
		);
		return this;

	}

	// endregion

	// region メールアドレス

	/**
	 * メールアドレス
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule email () {

		validatorList.add(new EmailValidator());
		return this;

	}

	// endregion

	// region URL

	/**
	 * URL
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule url () {

		validatorList.add(new UrlValidator());
		return this;

	}

	// endregion

	// region ドメイン

	/**
	 * ドメイン
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule domain () {

		validatorList.add(new DomainValidator());
		return this;

	}

	// endregion

	// region 文字種別

	/**
	 * 文字種別
	 *
	 * @param types			文字種別
	 * @param characters	カスタム文字
	 * @return	ValidationRule
	 */
	public ValidationRule characterType (CharacterTypeValidator.CharacterType[] types, Character[] characters) {

		validatorList.add(new CharacterTypeValidator()
			.characterType(types)
			.character(characters)
		);
		return this;

	}

	/**
	 * 文字種別
	 *
	 * @param types			文字種別
	 * @return	ValidationRule
	 */
	public ValidationRule characterType (CharacterTypeValidator.CharacterType[] types) {

		validatorList.add(new CharacterTypeValidator()
			.characterType(types)
		);
		return this;

	}

	/**
	 * 文字種別
	 *
	 * @param characters	カスタム文字
	 * @return	ValidationRule
	 */
	public ValidationRule characterType (Character[] characters) {

		validatorList.add(new CharacterTypeValidator()
			.character(characters)
		);
		return this;

	}

	// endregion

	// region 日時

	/**
	 * 日時
	 *
	 * @param format	フォーマット
	 * @return	ValidationRule
	 */
	public ValidationRule date (String format) {

		validatorList.add(new DateValidator()
			.format(format)
		);
		return this;

	}

	/**
	 * 日時
	 *
	 * @return	ValidationRule
	 */
	public ValidationRule date () {

		validatorList.add(new DateValidator());
		return this;

	}

	// endregion

	// region 正規表現

	/**
	 * 正規表現
	 *
	 * @param regex	正規表現
	 * @return	ValidationRule
	 */
	public ValidationRule regex (String regex) {

		validatorList.add(new RegexValidator()
			.regex(regex)
		);
		return this;

	}

	// endregion

	// region enum

	/**
	 * enum
	 *
	 * @param enumType	enum
	 * @return	ValidationRule
	 */
	public ValidationRule enumType (Class<? extends Enum<?>> enumType) {

		validatorList.add(new EnumValidator()
			.enumType(enumType)
		);
		return this;

	}

	// endregion

}
