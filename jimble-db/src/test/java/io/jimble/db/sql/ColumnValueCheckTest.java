package io.jimble.db.sql;

import com.typesafe.config.ConfigValueFactory;
import io.jimble.db.sql.ValueCheckSamples.Item;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.definition.column.TemporaryColumn;
import io.jimble.db.sql.query.dsl.Dsl;
import io.jimble.db.sql.query.where.IWhere;
import io.jimble.util.conf.Conf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 比べる値を列の型と照らす（D-308）
 *
 * <p>
 * MySQL / MariaDB は {@code 'abc'} を 0、{@code '12abc'} を 12 として数の列と比べるので、
 * 誤った値が<b>黙って違う行に当たる</b>。組み立てのところで断る。
 * </p>
 */
class ColumnValueCheckTest {

	@AfterEach
	void restore () {
		Conf.reload();
	}

	private static void passes (Column column, List<Object> values) {
		for (Object value : values) {
			assertDoesNotThrow(() -> column.eq(value), () -> column + " に通すはず: " + value + " (" + value.getClass() + ")");
		}
	}

	private static void rejects (Column column, List<Object> values) {
		for (Object value : values) {
			assertThrows(SqlBuildException.class, () -> column.eq(value)
				, () -> column + " で断るはず: " + value + " (" + value.getClass() + ")");
		}
	}

	@Test
	@DisplayName("数の列（long / int / double）")
	void numbers () {
		for (Column column : List.of(Item.c_long, Item.c_int, Item.c_double)) {
			passes(column, ValueCheckSamples.NUMBER_OK);
			rejects(column, ValueCheckSamples.NUMBER_NG);
		}
	}

	@Test
	@DisplayName("手書きの列：箱の型・BigDecimal も数として見る")
	void handWrittenNumbers () {
		for (Class<?> type : List.of(Long.class, Integer.class, Short.class, short.class, float.class, BigDecimal.class)) {
			Column column = new Column(Item.instance(), "n", type);
			passes(column, ValueCheckSamples.NUMBER_OK);
			rejects(column, ValueCheckSamples.NUMBER_NG);
		}
	}

	@Test
	@DisplayName("boolean の列")
	void booleans () {
		passes(Item.c_boolean, ValueCheckSamples.BOOLEAN_OK);
		rejects(Item.c_boolean, ValueCheckSamples.BOOLEAN_NG);
	}

	@Test
	@DisplayName("Date の列")
	void dates () {
		passes(Item.c_date, ValueCheckSamples.DATE_OK);
		rejects(Item.c_date, ValueCheckSamples.DATE_NG);
	}

	@Test
	@DisplayName("String・Data・Object・仮の列は見ない")
	void uncheckedColumns () {
		passes(Item.c_string, ValueCheckSamples.ANY);
		passes(Item.c_json, ValueCheckSamples.ANY);
		passes(new Column(Item.instance(), "o", Object.class), ValueCheckSamples.ANY);
		passes(new Column(Item.instance(), "o", null), ValueCheckSamples.ANY);
		passes(new TemporaryColumn("value_check", "c_long"), ValueCheckSamples.ANY);
		passes(Item.c_long.customTable("v"), ValueCheckSamples.ANY);
	}

	@Test
	@DisplayName("継承した列は見ない（比べる値の形を自分で決めているかもしれない）")
	void subclassedColumn () {
		passes(new Column(Item.instance(), "c_long", long.class) {}, ValueCheckSamples.ANY);
	}

	@Test
	@DisplayName("知らない型はドライバに任せる")
	void unknownTypes () {
		assertDoesNotThrow(() -> Item.c_long.eq(new StringBuilder("12")));
		assertDoesNotThrow(() -> Item.c_date.eq(Calendar.getInstance()));
	}

	@Test
	@DisplayName("値 1 つの比較はどれも見る。null は今までどおり")
	void everyComparison () {

		List<Function<Object, IWhere>> comparisons = List.of(
			Item.c_long::eq, Item.c_long::not, Item.c_long::gt, Item.c_long::lt, Item.c_long::ge, Item.c_long::le);

		for (Function<Object, IWhere> comparison : comparisons) {
			assertDoesNotThrow(() -> comparison.apply("12"));
			assertThrows(SqlBuildException.class, () -> comparison.apply("abc"));
		}

		assertDoesNotThrow(() -> Item.c_long.gt(null));

	}

	@Test
	@DisplayName("between は両端を見る")
	void between () {
		assertDoesNotThrow(() -> Item.c_long.between("1", 2));
		assertThrows(SqlBuildException.class, () -> Item.c_long.between("a", 2));
		assertThrows(SqlBuildException.class, () -> Item.c_long.between(1, "b"));
	}

	@Test
	@DisplayName("in / not_in は要素ごとに見る（リスト・配列・素の配列・1 つの値）")
	void in () {

		for (Function<Object, IWhere> in : List.<Function<Object, IWhere>>of(Item.c_long::in, Item.c_long::not_in)) {
			assertDoesNotThrow(() -> in.apply(List.of(1, "2", 3L)));
			assertDoesNotThrow(() -> in.apply(new Object[] {1, "2"}));
			assertDoesNotThrow(() -> in.apply(new String[] {"1", "2"}));
			assertDoesNotThrow(() -> in.apply(new long[] {1, 2}));
			assertDoesNotThrow(() -> in.apply(new int[] {1, 2}));
			assertDoesNotThrow(() -> in.apply(Arrays.asList(1, null)));
			assertDoesNotThrow(() -> in.apply(1));
			assertThrows(SqlBuildException.class, () -> in.apply(List.of(1, "abc")));
			assertThrows(SqlBuildException.class, () -> in.apply(new Object[] {1, "abc"}));
			assertThrows(SqlBuildException.class, () -> in.apply(new String[] {"1", ""}));
			assertThrows(SqlBuildException.class, () -> in.apply("abc"));
		}

		assertThrows(SqlBuildException.class, () -> Item.c_date.in(new long[] {1764550800000L}));

	}

	@Test
	@DisplayName("列・式・副問い合わせはそのまま通す")
	void sqlParts () {
		assertDoesNotThrow(() -> Item.c_long.eq(Item.c_string));
		assertDoesNotThrow(() -> Item.c_date.le(Dsl.now()));
		assertDoesNotThrow(() -> Item.c_long.eq(Dsl.max(Item.c_long)));
		assertDoesNotThrow(() -> Item.c_long.in(SQL.select(Item.id).from(Item.instance())));
		assertDoesNotThrow(() -> Item.c_long.between(Item.c_int, Dsl.max(Item.c_long)));
	}

	@Test
	@DisplayName("文字の照合（like など）は見ない")
	void likeIsNotChecked () {
		assertDoesNotThrow(() -> Item.c_date.like("2026-12%"));
		assertDoesNotThrow(() -> Item.c_long.not_like("abc%"));
		assertDoesNotThrow(() -> Item.c_long.contains("a"));
		assertDoesNotThrow(() -> Item.c_long.starts_with("a"));
		assertDoesNotThrow(() -> Item.c_long.ends_with("a"));
	}

	@Test
	@DisplayName("通した値はそのまま（変換しない）")
	void valuesAreNotConverted () {
		assertEquals(List.of(" 12 ", "0", "2026-12-01")
			, SQL.select().from(Item.instance()).where(Item.c_long.eq(" 12 "), Item.c_boolean.eq("0"), Item.c_date.ge("2026-12-01")).params());
	}

	@Test
	@DisplayName("例外の文に列・型・渡した型・直し方があり、値は無い")
	void message () {

		String number = assertThrows(SqlBuildException.class, () -> Item.c_long.eq("secret-token")).getMessage();
		assertTrue(number.contains("value_check.c_long"), number);
		assertTrue(number.contains("long"), number);
		assertTrue(number.contains("String"), number);
		assertTrue(number.contains("getLong"), number);
		assertFalse(number.contains("secret-token"), number);

		String bool = assertThrows(SqlBuildException.class, () -> Item.c_boolean.eq("true")).getMessage();
		assertTrue(bool.contains("getBoolean"), bool);

		String date = assertThrows(SqlBuildException.class, () -> Item.c_date.ge(1764550800123L)).getMessage();
		assertTrue(date.contains("Long"), date);
		assertFalse(date.contains("1764550800123"), date);

	}

	@Test
	@DisplayName("template：決まった値は作るとき、印の値は bind のときに見る")
	void template () {

		assertThrows(SqlBuildException.class
			, () -> SQL.template(SQL.select().from(Item.instance()).where(Item.c_long.eq("abc"))));

		SelectTemplate template = SQL.template(SQL.select().from(Item.instance())
			.where(Item.c_long.eq(Dsl.param("n")), Item.c_date.between(Dsl.param("from"), Dsl.param("to")))
			.where(Item.id.in(Dsl.params("ids"))));

		assertEquals(List.of("12", "2026-12-01", "2026-12-02", 1, "2")
			, template.bind("n", "12", "from", "2026-12-01", "to", "2026-12-02", "ids", List.of(1, "2")).params());

		String message = assertThrows(SqlBuildException.class
			, () -> template.bind("n", "secret", "from", "2026-12-01", "to", "2026-12-02", "ids", List.of(1))).getMessage();
		assertTrue(message.contains("value_check.c_long"), message);
		assertFalse(message.contains("secret"), message);

		assertThrows(SqlBuildException.class
			, () -> template.bind("n", 1, "from", "2026-12-01", "to", "x", "ids", List.of(1)));
		assertThrows(SqlBuildException.class
			, () -> template.bind("n", 1, "from", "2026-12-01", "to", "2026-12-02", "ids", List.of(1, "x")));

	}

	@Test
	@DisplayName("template：in の並びの中に置いた 1 つの値の印も、bind のときに見る")
	void paramsInsideList () {

		for (Object ids : List.of(List.of(Dsl.param("a"), 1), new Object[] {Dsl.param("a"), 1})) {
			SelectTemplate template = SQL.template(SQL.select().from(Item.instance()).where(Item.c_long.in(ids)));
			assertEquals(List.of("12", 1), template.bind("a", "12").params());
			assertThrows(SqlBuildException.class, () -> template.bind("a", "abc"));
		}

	}

	@Test
	@DisplayName("template：同じ印を型の違う列に置いたら、どちらの列とも照らす")
	void sameParamOnTwoColumns () {

		SelectTemplate template = SQL.template(SQL.select().from(Item.instance())
			.where(Item.c_string.eq(Dsl.param("q")).or(Item.c_long.eq(Dsl.param("q")))));

		assertDoesNotThrow(() -> template.bind("q", "12"));
		assertThrows(SqlBuildException.class, () -> template.bind("q", "abc"));

	}

	@Test
	@DisplayName("sql.value_check = warn なら投げない（組み立ても bind も）")
	void warnMode () {

		Conf.replace(Conf.conf().config().withValue("sql.value_check", ConfigValueFactory.fromAnyRef("warn")));

		assertEquals(List.of("abc"), SQL.select().from(Item.instance()).where(Item.c_long.eq("abc")).params());
		assertEquals(new ArrayList<>(List.of("abc")), SQL.template(SQL.select().from(Item.instance())
			.where(Item.c_long.eq(Dsl.param("n")))).bind("n", "abc").params());

	}

	@Test
	@DisplayName("sql.value_check に知らない値を書いたら、設定の誤りとして知らせる")
	void unknownMode () {

		Conf.replace(Conf.conf().config().withValue("sql.value_check", ConfigValueFactory.fromAnyRef("wran")));

		String message = assertThrows(IllegalStateException.class, () -> Item.c_long.eq("abc")).getMessage();
		assertTrue(message.contains("sql.value_check"), message);

	}

}
