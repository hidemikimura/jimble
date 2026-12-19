package io.jimble.web.validation;

import io.jimble.util.data.Data;
import io.jimble.web.validation.error.ValidationErrorType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code single()}：値は1つだけ（3.2.0）
 *
 * <p>
 * 規則はリストの要素を1つずつ見るので、{@code ?age=5&age=6} は {@code integer()} を通り、
 * そのあとの {@code getInt} が {@code DataConversionException}（500）になっていた。
 * </p>
 */
class SingleValueRuleTest {

	private static ValidationRules rules () {

		return new ValidationRules()
			.put(ValidationTest.Item.age, new ValidationRule().single().integer(1, 120));

	}

	private static Data request (Object age) {

		return new Data().putData(ValidationTest.Item.age, age);

	}

	/* 列で入れたエラーは表の名前で入れ子になる */
	private static Data ageError (Data errors) {

		return errors.getDataOptional("item").getDataOptional(ValidationTest.Item.age.name());

	}

	@Test
	@DisplayName("1つの値と、1つの値だけのリストは通る")
	void singleValuePasses () {

		assertTrue(rules().errors(null, request("5")).isEmpty());
		assertTrue(rules().errors(null, request(new ArrayList<>(List.of("5")))).isEmpty());

	}

	@Test
	@DisplayName("2つ以上の値は 422 の Single")
	void multipleValuesFail () {

		Data errors = rules().errors(null, request(new ArrayList<>(List.of("5", "6"))));

		assertFalse(errors.isEmpty(), "2つの値が通っている");
		assertEquals(ValidationErrorType.Single, ageError(errors).getObject("validation_type"));

	}

	@Test
	@DisplayName("入れ子（Data・リストの入ったリスト）は 422 の Single")
	void nestedFails () {

		assertFalse(rules().errors(null, request(new Data().putData("a", "5"))).isEmpty());
		assertFalse(rules().errors(null, request(new ArrayList<>(List.of(List.of("5"))))).isEmpty());

	}

	@Test
	@DisplayName("single() が無ければ、これまでどおり要素ごとに見る")
	void withoutSingleChecksEachElement () {

		ValidationRules rules = new ValidationRules()
			.put(ValidationTest.Item.age, new ValidationRule().integer(1, 120));

		assertTrue(rules.errors(null, request(new ArrayList<>(List.of("5", "6")))).isEmpty());

	}

	@Test
	@DisplayName("single() だけでは必須にならない（空・送られないは通る）")
	void singleIsNotRequired () {

		assertTrue(rules().errors(null, new Data()).isEmpty());
		assertTrue(rules().errors(null, request("")).isEmpty());
		assertTrue(rules().errors(null, request(new ArrayList<>())).isEmpty());

	}

	@Test
	@DisplayName("文言は「1つだけ」")
	void message () {

		Data errors = rules().errors(null, request(new ArrayList<>(List.of("5", "6"))));

		assertEquals("値は1つだけ指定してください", ValidationMessages.message(ageError(errors)));

	}

}
