package io.jimble.web.validation;

import io.jimble.util.annotation.CheckReturnValue;

import io.jimble.util.data.Data;
import io.jimble.db.DB;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.web.validation.error.ValidationErrorType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * validation rules
 */
public class ValidationRules {

	/* validation rules */
	/*
	 * 登録順を保つ。移送元は HashMap で、
	 * エラーの並び順が実行ごとに変わっていた（Router の D-8 と同じ性質の問題）。
	 */
	private final Map<Column, ValidationRule> validationRules = new LinkedHashMap<>();

	/* other validation rules */
	private final List<ValidationRule> otherValidationRules = new ArrayList<>();

	/**
	 * その他バリデーションルールを設定する
	 *
	 * @param validationRule	バリデーションルール
	 * @return	ValidationRules
	 */
	public ValidationRules put (ValidationRule validationRule) {

		otherValidationRules.add(validationRule);
		return this;

	}

	/**
	 * バリデーションルールを設定する
	 *
	 * @param column			列
	 * @param validationRule	バリデーションルール
	 * @return	ValidationRules
	 */
	public ValidationRules put (Column column, ValidationRule validationRule) {

		validationRules.put(column, validationRule);
		return this;

	}

	/* insertリクエスト判定関数 */
	private Function<Data, Boolean> insertRequestChecker = null;

	/**
	 * insertリクエスト判定関数を設定する
	 *
	 * @param insertRequestChecker	insertリクエスト判定関数
	 * @return	ValidationRules
	 */
	public ValidationRules insertRequestChecker (Function<Data, Boolean> insertRequestChecker) {

		this.insertRequestChecker = insertRequestChecker;
		return this;

	}

	/**
	 * 検査して、エラーの一覧を返す
	 *
	 * <p>
	 * <b>止めない。</b>一覧を見て自分で分岐したいときに使う。止めてよいなら {@link #validate(DB, Data)}（422 の例外）。
	 * </p>
	 *
	 * @param db	DB
	 * @param req	リクエスト情報
	 * @return	エラー情報（無ければ空。{@code null} は返らない）
	 * @throws ValidatorFailedException	検証器そのものが失敗したとき（入力の誤りではない。3.6.0）
	 * @since 1.5.0
	 */
	@CheckReturnValue
	public Data errors (DB db, Data req) {

		Data errorData = new Data();

		// 判定も検証器と同じ扱い（submit=abc を getBoolean で読んで落ちたら、500 ではなく入力違反）
		boolean[] insert = {false};
		if (insertRequestChecker != null) {
			RuleGuard.run(req, errorData, RuleGuard.Target.CROSS, null, running -> {
				running[0] = "insertRequestChecker";
				insert[0] = insertRequestChecker.apply(req);
			});
		}
		boolean isInsertRequest = insert[0];

		for (Map.Entry<Column, ValidationRule> entry : validationRules.entrySet()) {

			Column column = entry.getKey();

			RuleGuard.run(req, errorData, RuleGuard.Target.of(column), null
				, running -> checkColumn(db, req, isInsertRequest, column, entry.getValue(), errorData));

		}

		/*
		 * 列に紐づかないルール（項目をまたぐ相関チェックなど）。
		 *
		 * 移送元は最初の1件で break していて、列ごとのチェックが全部集めるのと
		 * 挙動が食い違っていた。エラーは一覧で返す約束（要件 F-V-03）なので、
		 * ここも最後まで回して全部集める。
		 */
		for (ValidationRule rule : otherValidationRules) {

			RuleGuard.run(req, errorData, RuleGuard.Target.CROSS, null, running -> {

				ValidationResult result = rule.validate(db, req, isInsertRequest, null, running);
				if (!result.error()) {
					return;
				}

				if (result.getTargetColumnList().isEmpty()) {
					/*
					 * 3.5 までは対象列の数だけ入れていたので、対象列の無い規則
					 * （{@code custom(...)} が false を返しただけ）は<b>落ちても素通り</b>していた（D-315）
					 */
					errorData.putData(RuleGuard.UNKNOWN, error(result));
				}
				for (Column column : result.getTargetColumnList()) {
					errorData.putData(column, error(result));
				}

			});

		}

		return errorData;

	}

	/**
	 * 列1つを検査する
	 *
	 * @param db				DB
	 * @param req				リクエスト情報
	 * @param isInsertRequest	登録リクエスト判定
	 * @param column			列
	 * @param rule				規則
	 * @param errorData			エラーの入れ先
	 */
	private static void checkColumn (DB db, Data req, boolean isInsertRequest, Column column, ValidationRule rule, Data errorData) {

		boolean sent = req.containsKey(column);

		/*
		 * required() / empty() はキーが無ければ失敗（2.0。要件 D-196）。
		 * 1.x の規則はキーがあるときだけ走ったので、キーごと送られてこなければ素通りしていた
		 * （「必須」と読めるのに効いていない。1.5 は警告）。値が null のときと同じに扱う。
		 * insertRequired() を付けた規則は、これまでどおり「登録のときだけ必須、更新は送られたときだけ見る」。
		 */
		boolean checkMissing = rule.isInsertRequired() ? isInsertRequest : rule.hasRequiredCheck();

		if (!sent && !checkMissing) {
			return;
		}

		Object input = sent ? req.getObject(column) : null;

		if (rule.isSingle() && !isSingleValue(input)) {
			// single()：2つ以上・入れ子は、要素ごとに見る前に落とす（3.2.0）
			errorData.putData(column, RuleGuard.error(ValidationErrorType.Single, new Data(), input));
			return;
		}

		for (Object value : elements(input)) {

			boolean[] failed = {false};

			boolean completed = RuleGuard.run(req, errorData, RuleGuard.Target.of(column), value, running -> {
				ValidationResult result = rule.validate(db, req, isInsertRequest, value, running);
				if (result.error()) {
					errorData.putData(column, error(result));
					failed[0] = true;
				}
			});

			if (failed[0] || !completed) {
				return;
			}

		}

		// [] と [null] は「無い」として見た（必須なら上で落ちている）。型を決めた規則では、取り出し（getInt など）で読めないので通さない
		if (rule.isSingleScalar() && input instanceof List<?> list && (list.isEmpty() || list.getFirst() == null)) {
			errorData.putData(column, RuleGuard.error(ValidationErrorType.Single, new Data(), input));
		}

	}

	/**
	 * 1つの値に規則を当てる（{@link io.jimble.web.input.InputField#rule} から使う）
	 *
	 * <p>例外の分け方は {@link #errors(DB, Data)} と同じ。</p>
	 *
	 * @param rule	規則
	 * @param path	位置（エラーのキー）
	 * @param value	値
	 * @return	エラー（位置 → エラー。無ければ空）
	 * @throws ValidatorFailedException	検証器そのものが失敗したとき
	 * @since 3.6.0
	 */
	@CheckReturnValue
	public static Data errorsOf (ValidationRule rule, String path, Object value) {

		Data errors = new Data();
		Data req = new Data().putData(path, value);

		RuleGuard.run(req, errors, new RuleGuard.Target(path), value, running -> {
			ValidationResult result = rule.validate(null, req, false, value, running);
			if (result.error()) {
				errors.putData(path, error(result));
			}
		});

		return errors;

	}

	/**
	 * 1つずつ見る値
	 *
	 * <p>
	 * <b>空の配列は「値が無い」として1回見る</b>（D-211）。
	 * かつては要素ごとに見るだけだったので、{@code {"name": []}} は1度も検証されず、
	 * {@code empty()}（必須）も含めて<b>どの規則も素通り</b>していた。
	 * </p>
	 *
	 * @param input	入力
	 * @return	見る値（1つ以上）
	 */
	private static List<Object> elements (Object input) {

		List<Object> elements = new ArrayList<>();

		if (input instanceof List<?> list && !list.isEmpty()) {
			elements.addAll(list);
		} else {
			elements.add(input instanceof List<?> ? null : input);
		}

		return elements;

	}

	private static Data error (ValidationResult result) {

		return RuleGuard.error(result.validationError().errorType()
			, result.validationError().settings(), result.validationError().value());

	}

	/**
	 * 検査して、通らなければ 422 の例外で止める
	 *
	 * <pre>
	 * rules.validate(db, data);      // 通らなければここで 422。返りの本文に項目ごとのメッセージ
	 * db.insert(...);
	 * </pre>
	 *
	 * <p>
	 * <b>2.0 で意味を変えた</b>（要件 D-196）。1.x はエラーの一覧を返すだけだったので、
	 * 文として {@code rules.validate(db, data);} と書くと<b>エラーがあっても素通り</b>していた。
	 * 戻り値の型を {@code void} にしたので、{@code Data e = rules.validate(...)} はコンパイルが通らない——
	 * 一覧が欲しいなら {@link #errors(DB, Data)}。
	 * </p>
	 *
	 * @param db	DB
	 * @param req	リクエスト情報
	 * @throws ValidationException	通らなかったとき（422）
	 */
	public void validate (DB db, Data req) {

		Data errors = errors(db, req);
		if (!errors.isEmpty()) {
			throw new ValidationException(errors);
		}

	}

	/**
	 * バリデーション（複数件）
	 *
	 * <p>
	 * 移送元は単体版の中身を丸ごとコピーしていた（約 80 行の重複）。
	 * 片方だけ直すと挙動がずれるので、単体版を呼ぶ形にした。
	 * </p>
	 *
	 * @param db	DB
	 * @param list	データ一覧
	 * @return	エラー情報一覧（エラーのある行だけ。{@code index} は 1 始まり）
	 * @since 2.0.0
	 */
	@CheckReturnValue
	public List<Data> errors (DB db, List<Data> list) {

		List<Data> errorDataList = new ArrayList<>();

		int rowNumber = 1;
		for (Data req : list) {

			Data errorData = errors(db, req);

			if (!errorData.isEmpty()) {
				errorData.putData(ValidationMessages.KEY_INDEX, rowNumber);
				errorDataList.add(errorData);
			}

			rowNumber++;

		}

		return errorDataList;

	}

	/**
	 * バリデーション（複数件）。通らない行があれば 422 の例外で止める
	 *
	 * <p>1.x は一覧を返していた。一覧が欲しいなら {@link #errors(DB, List)}（要件 D-196）。</p>
	 *
	 * @param db	DB
	 * @param list	データ一覧
	 * @throws ValidationException	通らない行があったとき（{@code errors()} は {@code {"rows": [...]}}）
	 */
	public void validate (DB db, List<Data> list) {

		List<Data> errors = errors(db, list);
		if (!errors.isEmpty()) {
			throw new ValidationException(new Data().putData(ValidationMessages.KEY_ROWS, errors));
		}

	}

	/**
	 * 1つの値か（{@link ValidationRule#single()}）
	 *
	 * <p>無い値・1つの値・空のリスト・1つの値だけのリストを「1つ」とみる。</p>
	 *
	 * @param input	値
	 * @return	1つの場合 = true
	 */
	private static boolean isSingleValue (Object input) {

		if (input instanceof List<?> list) {
			return list.isEmpty() || list.size() == 1 && isScalar(list.getFirst());
		}

		return input == null || isScalar(input);

	}

	/**
	 * 入れ物でない値か
	 *
	 * @param value	値
	 * @return	入れ物（Map・リスト）でない場合 = true
	 */
	private static boolean isScalar (Object value) {

		return !(value instanceof Map<?, ?>) && !(value instanceof java.util.Collection<?>);

	}

}
