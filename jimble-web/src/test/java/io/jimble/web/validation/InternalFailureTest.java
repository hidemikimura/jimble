package io.jimble.web.validation;

import com.typesafe.config.ConfigFactory;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.data.DataConversionException;
import io.jimble.util.log.Log;
import io.jimble.web.http.HttpException;
import io.jimble.web.validation.ValidationTest.Item;
import io.jimble.web.validation.error.ValidationErrorType;
import io.jimble.web.validation.validator.IValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 検証器の失敗を、入力違反（422）から分ける（要件 D-315）
 */
class InternalFailureTest {

	private static final IllegalStateException BROKEN = new IllegalStateException("BROKEN_VALIDATOR");

	private static ValidationRule broken () {

		return throwing(BROKEN);

	}

	private static ValidationRule throwing (Exception ex) {

		return new ValidationRule().custom((db, req, insert, value) -> sneaky(ex));

	}

	@SuppressWarnings("unchecked")
	private static <E extends Exception> boolean sneaky (Exception ex) throws E {

		throw (E) ex;

	}

	private static Data item (Object name) {

		return new Data().putData(Item.name, name);

	}

	private static ValidatorFailedException assertFails (org.junit.jupiter.api.function.Executable body) {

		ValidatorFailedException ex = assertThrows(ValidatorFailedException.class, body);
		assertSame(BROKEN, ex.getCause(), "原因が残っていない");
		return ex;

	}

	@AfterEach
	void restore () {

		Conf.reload();
		Log.resetSink();

	}

	// region 内部の失敗

	@Test
	@DisplayName("相関・列・必須（キーなし）・一覧の要素・登録の判定・複数行・入口のどこでも、原因つきで止まる")
	void everyPathKeepsTheCause () {

		ValidationRules column = new ValidationRules().put(Item.name, broken());

		assertEquals("(相関)", assertFails(() -> new ValidationRules().put(broken()).validate(null, new Data())).item());
		assertEquals("item.name", assertFails(() -> column.validate(null, item("x"))).item());
		assertFails(() -> column.errors(null, item(List.of("a", "b"))));
		assertFails(() -> new ValidationRules().put(Item.name, new ValidationRule()
			.custom((db, req, insert, value) -> sneaky(BROKEN)).required()).validate(null, new Data()));
		assertFails(() -> new ValidationRules().insertRequestChecker(req -> InternalFailureTest.<RuntimeException>sneaky(BROKEN))
			.validate(null, new Data()));
		assertFails(() -> column.validate(null, List.of(item("x"))));
		assertFails(() -> column.errors(null, List.of(item("x"))));
		assertFails(() -> Validator.validate(null, item("x"), column));
		assertFails(() -> Validator.errors(null, item("x"), column));

	}

	@Test
	@DisplayName("どの検証器かは言うが、入力値は言わない")
	void messageNamesTheRuleNotTheValue () {

		ValidatorFailedException ex = assertFails(
			() -> new ValidationRules().put(Item.name, broken()).validate(null, item("SECRET-INPUT")));

		assertTrue(ex.getMessage().contains("item.name"), ex.getMessage());
		assertTrue(ex.validator().contains("InternalFailureTest"), ex.validator());
		assertFalse(ex.getMessage().contains("SECRET-INPUT"), ex.getMessage());

	}

	@Test
	@DisplayName("Error はそのまま、割込みは印を戻して止まる")
	void errorsAndInterruptions () {

		ValidationRules error = new ValidationRules().put(new ValidationRule().custom((db, req, insert, value) -> {
			throw new AssertionError("x");
		}));
		assertThrows(AssertionError.class, () -> error.validate(null, new Data()));

		for (String mode : List.of("throw", "invalid")) {
			mode(mode);
			ValidatorFailedException ex = assertThrows(ValidatorFailedException.class
				, () -> new ValidationRules().put(throwing(new InterruptedException())).validate(null, new Data()));
			assertTrue(Thread.interrupted(), "割込みの印が消えている");
			assertInstanceOf(InterruptedException.class, ex.getCause());
		}

	}

	@Test
	@DisplayName("検証器の設定の書き間違い（日時の書式）は、入力違反ではない")
	void brokenSettingsAreNotInputErrors () {

		ValidationRules rules = new ValidationRules().put(Item.name, new ValidationRule().date("これは書式ではない bbb jjj"));

		assertThrows(ValidatorFailedException.class, () -> rules.validate(null, item("2026-01-01")));

	}

	@Test
	@DisplayName("検証器が決めた HTTP の応答（403 など）は、そのまま上へ")
	void httpExceptionPassesThrough () {

		HttpException forbidden = new HttpException(403, "だめ");

		assertSame(forbidden, assertThrows(HttpException.class
			, () -> new ValidationRules().put(throwing(forbidden)).validate(null, new Data())));

	}

	// endregion

	// region 入力違反

	@Test
	@DisplayName("false は 422。対象列の無い相関チェックも素通りしない（3.5 までは通っていた）")
	void falseIsInvalid () {

		IValidator no = (db, req, insert, value) -> false;

		ValidationException column = assertThrows(ValidationException.class
			, () -> new ValidationRules().put(Item.name, new ValidationRule().custom(no)).validate(null, item("x")));
		assertEquals(422, column.statusCode());

		ValidationException cross = assertThrows(ValidationException.class
			, () -> new ValidationRules().put(new ValidationRule().custom(no)).validate(null, new Data()));
		assertEquals(List.of("入力内容を確認してください")
			, ValidationMessages.toMessages(cross.errors()).getStringList("unknown"));

	}

	@Test
	@DisplayName("InvalidInputException は、文言と列を添えた 422")
	void invalidInput () {

		ValidationRules rules = new ValidationRules()
			.put(Item.age, throwing(new InvalidInputException("偶数にしてください")))
			.put(throwing(new InvalidInputException(Item.name, "年齢と合いません")));

		Data messages = ValidationMessages.toMessages(rules.errors(null, new Data().putData(Item.age, "3")));

		assertEquals(List.of("偶数にしてください"), messages.getStringList("age"));
		assertEquals(List.of("年齢と合いません"), messages.getStringList("name"));

	}

	@Test
	@DisplayName("リクエストの値を読めなかった DataConversionException は 422。位置と直し方が付く")
	void unreadableRequestValue () {

		ValidationRules rules = new ValidationRules()
			.put(new ValidationRule().custom((db, req, insert, value) -> req.getInt("start") < req.getInt("end")))
			.put(new ValidationRule().custom((db, req, insert, value) ->
				req.getDataList("rows").get(1).getBoolean("done")));

		Data req = new Data().putData("start", "abc").putData("end", "5")
			.putData("rows", new ArrayList<>(List.of(new Data(), new Data().putData("done", "yes"))));

		Data messages = ValidationMessages.toMessages(rules.errors(null, req));

		assertEquals(List.of("-2147483648 以上 2147483647 以下の整数で入力してください"), messages.getStringList("start"));
		assertTrue(messages.containsKey("rows[1].done"), messages.toString());

		// 登録の判定も同じ
		assertFalse(new ValidationRules().insertRequestChecker(r -> r.getBoolean("submit"))
			.errors(null, new Data().putData("submit", "abc")).isEmpty());

	}

	@Test
	@DisplayName("入れ子を JSON の文字で送られても、読めない値は 422（クライアントが 500 を起こせない）")
	void unreadableInJsonText () {

		Data object = new ValidationRules()
			.put(new ValidationRule().custom((db, req, insert, value) -> req.getData("profile").getInt("age") > 0))
			.errors(null, new Data().putData("profile", "{\"age\":\"abc\"}"));
		assertTrue(object.containsKey("profile.age"), object::toString);

		Data list = new ValidationRules()
			.put(new ValidationRule().custom((db, req, insert, value) -> req.getDataList("items").get(1).getInt("n") > 0))
			.errors(null, new Data().putData("items", "[{\"n\":1},{\"n\":\"x\"}]"));
		assertTrue(list.containsKey("items[1].n"), list::toString);

	}

	@Test
	@DisplayName("DB の行などを読めなかった DataConversionException は、同じキー・同じ文字でも内部の失敗")
	void unreadableOtherValue () {

		Data row = new Data().putData("status", new String("abc"));
		ValidationRules rules = new ValidationRules()
			.put(new ValidationRule().custom((db, req, insert, value) -> row.getInt("status") > 0));

		ValidatorFailedException ex = assertThrows(ValidatorFailedException.class
			, () -> rules.validate(null, new Data().putData("status", new String("abc"))));
		assertInstanceOf(DataConversionException.class, ex.getCause());

	}

	@Test
	@DisplayName("検証器の中で別の規則を回したら、中のエラーが重なる")
	void nestedRules () {

		ValidationRules inner = new ValidationRules().put(Item.name, new ValidationRule().required());
		ValidationRules outer = new ValidationRules()
			.put(Item.age, new ValidationRule().required())
			.put(new ValidationRule().custom((db, req, insert, value) -> {
				inner.validate(db, req);
				return true;
			}));

		Data messages = ValidationMessages.toMessages(outer.errors(null, new Data()));
		assertEquals(java.util.Set.of("name", "age"), messages.keySet());

	}

	// endregion

	// region 互換設定

	private static void mode (String value) {

		Conf.replace(ConfigFactory.parseString("validation.internal_error = \"" + value + "\"")
			.withFallback(ConfigFactory.load()));

	}

	@Test
	@DisplayName("validation.internal_error = invalid：3.5 までの 422。原因はログに出る")
	void compatibleMode () {

		mode(ValidationConf.INVALID);
		List<Throwable> logged = new ArrayList<>();
		Log.sink((logger, level, message, data, throwable) -> logged.add(throwable));

		Data errors = new ValidationRules().put(Item.name, broken()).put(broken()).errors(null, item("x"));

		assertEquals(ValidationErrorType.Error, errors.getData("item").getData("name").getObject("validation_type"));
		assertEquals(ValidationErrorType.Error, errors.getData("unknown").getObject("validation_type"));
		assertEquals(List.of(BROKEN, BROKEN), logged);

	}

	@Test
	@DisplayName("知らない設定値は、黙って既定にしない")
	void unknownMode () {

		mode("ignore");
		assertThrows(IllegalStateException.class, () -> new ValidationRules().put(broken()).validate(null, new Data()));

	}

	// endregion

}
