package io.jimble.util.data;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 1つの値だけのリストを、その値として読む（3.2.0）
 *
 * <p>
 * クエリとフォームの値は、1つでもリストで届く（{@code bodyQuery()} の {@code ?page=5} は {@code ["5"]}）。
 * {@code getString} は前から先頭の値を返していたが、数・真偽・日付・enum の getter は
 * {@code DataConversionException} を投げ、{@code bodyQuery().getInt("page")} が 500 になっていた。
 * </p>
 */
class DataSingleValueListTest {

	enum Status { draft, published }

	private static Data data (Object value) {

		Data d = new Data();
		d.put("v", value);
		return d;

	}

	private static List<Object> list (Object...values) {

		return new ArrayList<>(List.of(values));

	}

	@Test
	@DisplayName("1つの文字のリストは、数・真偽・小数・enum・日付として読める")
	void singleStringListReadsAsValue () {

		assertEquals(5, data(list("5")).getInt("v"));
		assertEquals(5L, data(list("5")).getLong("v"));
		assertEquals(5, data(list(" 5 ")).getIntObject("v"));
		assertEquals(1.5d, data(list("1.5")).getDouble("v"));
		assertEquals(new BigDecimal("1.5"), data(list("1.5")).getBigDecimal("v"));
		assertTrue(data(list("true")).getBoolean("v"));
		assertFalse(data(list("0")).getBoolean("v"));
		assertEquals(Status.published, data(list("published")).getEnum("v", Status.class));
		assertNotNull(data(list("2026-12-19")).getDate("v"));
		assertEquals("x", data(list("x")).getString("v", "D"));

	}

	@Test
	@DisplayName("1つの数のリストも、その数として読める")
	void singleNumberList () {

		assertEquals(7, data(list(7)).getInt("v"));
		assertEquals(7L, data(list(7L)).getLong("v"));

	}

	@Test
	@DisplayName("空欄だけのリスト（?e=）は、空欄と同じく「無い」")
	void singleBlankListIsAbsent () {

		Data d = data(list(""));

		assertEquals(0, d.getInt("v"));
		assertNull(d.getIntObject("v"));
		assertFalse(d.getBoolean("v"));
		assertNull(d.getBooleanObject("v"));
		assertEquals(BigDecimal.ZERO, d.getBigDecimal("v"));
		assertEquals("D", d.getString("v", "D"));
		assertEquals(3, d.getInt("v", 3));

	}

	@Test
	@DisplayName("2つ以上のリストは、これまでどおり数としては読めない")
	void multiValueListStillThrows () {

		Data d = data(list("5", "6"));

		assertThrows(DataConversionException.class, () -> d.getInt("v"));
		assertThrows(DataConversionException.class, () -> d.getLong("v"));
		assertThrows(DataConversionException.class, () -> d.getBoolean("v"));
		assertEquals("5", d.getString("v"), "getString は前から先頭の値");

	}

	@Test
	@DisplayName("中身が入れ物のリストや空のリストは、その値として読まない")
	void nestedOrEmptyListStillThrows () {

		assertThrows(DataConversionException.class, () -> data(list(list("5"))).getInt("v"));
		assertThrows(DataConversionException.class, () -> data(list(Map.of("a", "5"))).getInt("v"));
		assertThrows(DataConversionException.class, () -> data(list()).getInt("v"));

	}

	@Test
	@DisplayName("読んでも、入っているリストは書き換えない")
	void readDoesNotRewrite () {

		Data d = data(list("5"));

		d.getInt("v");

		assertEquals(List.of("5"), d.get("v"));

	}

}
