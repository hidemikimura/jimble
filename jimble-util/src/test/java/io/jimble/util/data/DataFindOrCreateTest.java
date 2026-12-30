package io.jimble.util.data;

import io.jimble.util.data.async.AsyncData;
import io.jimble.util.data.async.AsyncList;
import io.jimble.util.data.definition.IColumn;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Data の「読むだけで探す（find）」と「無ければ作って入れる（getOrCreate）」（D-323）
 *
 * <p>
 * 前からある {@code getXxxOptional} は「無ければ作って入れる」で、名前から分からない。
 * <b>そちらの動きは変えていない</b>ことも、ここで固定する。
 * </p>
 */
class DataFindOrCreateTest {

	private static final IColumn PROFILE = TestTable.SITE.column("profile", Data.class);

	private static Map<String, Object> map (String key, Object value) {

		Map<String, Object> map = new HashMap<>();
		map.put(key, value);
		return map;

	}

	// region 探す

	// docs:begin data-find-or-create
	@Test
	@DisplayName("D-323 find は読むだけ、getOrCreate は無ければ作って入れる")
	void findReadsAndGetOrCreateWrites () {

		Data data = new Data();

		// 読むだけ。無ければ空の Optional で、キーは増えない
		String theme = data.findData("settings").map(s -> s.getString("theme")).orElse("light");
		List<String> tags = data.findList("tags", String.class).orElse(List.of());

		assertEquals("light", theme);
		assertTrue(tags.isEmpty());
		assertTrue(data.isEmpty());

		// 無ければ作って入れる。書いた値は data に残る
		data.getOrCreateData("settings").put("theme", "dark");
		data.getOrCreateStringList("tags").add("java");

		assertEquals("dark", data.findData("settings").orElseThrow().getString("theme"));
		assertEquals(List.of("java"), data.getStringList("tags"));

	}
	// docs:end

	@Test
	@DisplayName("D-323 欠落も null も空。どちらかは containsKey で分ける。どちらもキーは変わらない")
	void missingAndNull () {

		Data data = new Data().putData("nul", null);

		for (String key : List.of("missing", "nul")) {
			assertEquals(Optional.empty(), data.findData(key), key);
			assertEquals(Optional.empty(), data.findDataList(key), key);
			assertEquals(Optional.empty(), data.findList(key, String.class), key);
		}

		assertFalse(data.containsKey("missing"));
		assertTrue(data.containsKey("nul"));
		assertEquals(1, data.size());
		assertNull(data.get("nul"));

	}

	@Test
	@DisplayName("D-323 入っている Data / List<Data> はそのもの（書けば元に届く）")
	void existingIsReturnedAsIs () {

		Data child = new Data();
		List<Data> rows = new ArrayList<>(List.of(new Data()));
		Data data = new Data().putData("child", child).putData("rows", rows).putData("empty", new ArrayList<>());

		assertSame(child, data.findData("child").orElseThrow());
		assertSame(rows, data.findDataList("rows").orElseThrow());
		assertEquals(Optional.of(List.of()), data.findDataList("empty"), "空の一覧は「無い」ではない");

	}

	@Test
	@DisplayName("D-323 Map は Data の写しで返し、元は Map のまま。写しには書けない")
	void mapIsNotReplaced () {

		Map<String, Object> raw = map("name", "田中");
		List<Object> rows = new ArrayList<>(List.of(map("id", 1), new Data().putData("id", 2)));
		Data data = new Data().putData("m", raw).putData("rows", rows);

		Data found = data.findData("m").orElseThrow();
		List<Data> list = data.findDataList("rows").orElseThrow();

		assertEquals("田中", found.getString("name"));
		assertEquals(List.of(1, 2), list.stream().map(d -> d.getInt("id")).toList());

		assertSame(raw, data.get("m"), "読んだだけで元の値が替わっています");
		assertSame(rows, data.get("rows"), "読んだだけで元の一覧が替わっています");
		assertEquals(HashMap.class, rows.getFirst().getClass());

		assertThrows(UnsupportedOperationException.class, () -> found.put("name", "x"));
		assertThrows(UnsupportedOperationException.class, () -> list.add(new Data()));
		assertThrows(UnsupportedOperationException.class, () -> list.getFirst().put("id", 9));

		// これまでの getData は Map を置き換える（変えていない）
		assertSame(data.getData("m"), data.get("m"));

	}

	@Test
	@DisplayName("D-323 Map の中の Map も、続けて読める")
	void nestedMapIsReadable () {

		Data data = new Data().putData("a", map("b", map("c", 1)));

		assertEquals(1, data.findData("a").orElseThrow().getData("b").getInt("c"));
		assertEquals(1, data.findData("a").flatMap(a -> a.findData("b")).orElseThrow().getInt("c"));

	}

	@Test
	@DisplayName("D-323 JSON の文字も読めて、元は文字のまま。型違いは例外で、元の値は残る")
	void textAndWrongType () {

		Data data = new Data().putData("json", "{\"a\":1}").putData("rows", "[{\"a\":1}]")
			.putData("bad", "abc").putData("n", 5).putData("words", List.of("a", "b"));

		assertEquals(1, data.findData("json").orElseThrow().getInt("a"));
		assertEquals(1, data.findDataList("rows").orElseThrow().getFirst().getInt("a"));
		assertEquals("{\"a\":1}", data.get("json"));

		for (Function<Data, Object> read : List.<Function<Data, Object>>of(
			d -> d.findData("bad"), d -> d.getOrCreateData("bad")
			, d -> d.findDataList("n"), d -> d.getOrCreateDataList("n")
			, d -> d.findList("words", Integer.class), d -> d.getOrCreateIntList("words"))) {
			assertThrows(DataConversionException.class, () -> read.apply(data));
		}

		assertEquals("abc", data.get("bad"));
		assertEquals(5, data.get("n"));
		assertEquals(List.of("a", "b"), data.get("words"));

	}

	@Test
	@DisplayName("D-323 findList は型を変えた写し。元は変わらず、写しには書けない")
	void findListIsCopy () {

		List<Object> numbers = new ArrayList<>(List.of(1, 2));
		Data data = new Data().putData("numbers", numbers);

		List<String> found = data.findList("numbers", String.class).orElseThrow();
		numbers.add(3);

		assertEquals(List.of("1", "2"), found);
		assertEquals(List.of(1, 2, 3), data.get("numbers"));
		assertThrows(UnsupportedOperationException.class, () -> found.add("x"));

	}

	// endregion

	// region 作って入れる

	@Test
	@DisplayName("D-323 getOrCreate は null のキーにも入れる。入っていればそのもの")
	void createsForNullAndReturnsExisting () {

		Data child = new Data();
		Data data = new Data().putData("nul", null).putData("child", child);

		data.getOrCreateData("nul").put("a", 1);

		assertEquals(1, data.getData("nul").getInt("a"));
		assertSame(child, data.getOrCreateData("child"));

	}

	@Test
	@DisplayName("D-323 変換が要った値でも、返したものに書けば元に残る（Optional 版は写しなので残らない）")
	void convertedValueIsStored () {

		Data data = new Data()
			.putData("map", map("a", 1)).putData("json", "{\"a\":1}")
			.putData("rows", new ArrayList<>(List.of(map("id", 1)))).putData("rowsJson", "[{\"id\":1}]")
			.putData("numbers", List.of(1, 2)).putData("old", List.of(1, 2));

		data.getOrCreateData("map").put("b", 2);
		data.getOrCreateData("json").put("b", 2);
		data.getOrCreateDataList("rows").add(new Data());
		data.getOrCreateDataList("rowsJson").add(new Data());
		data.getOrCreateStringList("numbers").add("3");

		assertEquals(2, data.getData("map").getInt("b"));
		assertEquals(2, data.getData("json").getInt("b"));
		assertEquals(2, data.getDataList("rows").size());
		assertEquals(2, data.getDataList("rowsJson").size());
		assertEquals(List.of("1", "2", "3"), data.get("numbers"));

		// これまでの Optional 版は、あった値を変換した写しを返す（変えていない）
		data.getStringListOptional("old").add("3");
		assertEquals(List.of(1, 2), data.get("old"));

	}

	@Test
	@DisplayName("D-323 型ごとの一覧は、どれも足した値が残る")
	void typedLists () {

		Data data = new Data();

		data.getOrCreateStringList("s").add("a");
		data.getOrCreateByteList("b").add((byte) 1);
		data.getOrCreateShortList("h").add((short) 1);
		data.getOrCreateIntList("i").add(1);
		data.getOrCreateLongList("l").add(1L);
		data.getOrCreateFloatList("f").add(1f);
		data.getOrCreateDoubleList("d").add(1d);
		data.getOrCreateObjectList("o").add(1);
		data.getOrCreateObjectList("ot", Long.class).add(1L);

		for (String key : List.of("s", "b", "h", "i", "l", "f", "d", "o", "ot")) {
			assertEquals(1, ((List<?>) data.get(key)).size(), key);
		}

		// 2度目も同じ一覧
		assertSame(data.get("s"), data.getOrCreateStringList("s"));
		data.getOrCreateObjectList("ot", Long.class).add(2L);
		assertEquals(List.of(1L, 2L), data.get("ot"));

	}

	// endregion

	// region 列・テーブル

	@Test
	@DisplayName("D-323 列で探しても、テーブルの Map を置き換えない")
	void findByColumnDoesNotWrite () {

		Map<String, Object> site = new LinkedHashMap<>();
		site.put("profile", map("name", "田中"));
		site.put("tags", List.of("a"));
		Data data = new Data().putData("site", site);

		assertTrue(data.containsKey(PROFILE));
		assertEquals("田中", data.findData(PROFILE).orElseThrow().getString("name"));
		assertEquals(List.of("a"), data.findList(TestTable.SITE.column("tags", List.class), String.class).orElseThrow());
		assertTrue(data.findData(TestTable.SITE).isPresent());
		assertTrue(data.findData(TestTable.FEED).isEmpty());

		assertSame(site, data.get("site"), "読んだだけでテーブルの値が替わっています");
		assertEquals(1, data.size());

	}

	@Test
	@DisplayName("D-323 テーブルのキーがあって null でも、探すのは空、作るのは中に入る")
	void nullTable () {

		Data data = new Data().putData("site", null);

		assertFalse(data.containsKey(PROFILE));
		assertTrue(data.findData(PROFILE).isEmpty());
		assertTrue(data.findDataList(PROFILE).isEmpty());
		assertNull(data.get("site"));

		data.getOrCreateData(PROFILE).put("name", "田中");
		assertEquals("田中", data.getData("site").getData("profile").getString("name"));

	}

	@Test
	@DisplayName("D-323 平らな行では、列で作っても平らに入る（テーブルのキーは増えない）")
	void flatRow () {

		Data data = new Data().putData("id", 1);

		data.getOrCreateData(PROFILE).put("name", "田中");
		data.getOrCreateStringList(TestTable.SITE.column("tags", List.class)).add("a");

		assertEquals("田中", data.getData("profile").getString("name"));
		assertFalse(data.containsKey("site"));
		assertEquals(List.of("a"), data.get("tags"));

		data.getOrCreateData(TestTable.FEED).put("id", 2);
		assertEquals(2, data.getData("feed").getInt("id"));

	}

	// endregion

	// region 読み取り専用の写し

	@Test
	@DisplayName("D-323 readOnlyCopy では getOrCreate は必ず断る。入っている値でも書く口を渡さない")
	void readOnlyRefusesCreate () {

		Data source = new Data().putData("child", new Data()).putData("tags", new ArrayList<>(List.of("a")))
			.putData("rows", new ArrayList<>(List.of(new Data())));
		Data copy = source.readOnlyCopy();

		assertThrows(UnsupportedOperationException.class, () -> copy.getOrCreateData("missing"));
		assertThrows(UnsupportedOperationException.class, () -> copy.getOrCreateData("child"));
		assertThrows(UnsupportedOperationException.class, () -> copy.getOrCreateDataList("rows"));
		assertThrows(UnsupportedOperationException.class, () -> copy.getOrCreateStringList("tags"));
		assertThrows(UnsupportedOperationException.class, () -> copy.getOrCreateObjectList("tags"));
		assertThrows(UnsupportedOperationException.class, () -> copy.getOrCreateData(PROFILE));

	}

	@Test
	@DisplayName("D-323 readOnlyCopy から探したものには書けない（元のセッションに届かない）")
	void readOnlyFindIsReadOnly () {

		Data child = new Data().putData("grand", new Data());
		List<Data> rows = new ArrayList<>(List.of(new Data()));
		Data copy = new Data().putData("child", child).putData("rows", rows)
			.putData("site", new Data().putData("profile", new Data())).readOnlyCopy();

		assertThrows(UnsupportedOperationException.class, () -> copy.findData("child").orElseThrow().put("a", 1));
		assertThrows(UnsupportedOperationException.class
			, () -> copy.findData("child").flatMap(c -> c.findData("grand")).orElseThrow().put("a", 1));
		assertThrows(UnsupportedOperationException.class, () -> copy.findDataList("rows").orElseThrow().add(new Data()));
		assertThrows(UnsupportedOperationException.class
			, () -> copy.findDataList("rows").orElseThrow().getFirst().put("a", 1));
		assertThrows(UnsupportedOperationException.class, () -> copy.findData(PROFILE).orElseThrow().put("a", 1));

		assertEquals(1, child.size());
		assertEquals(1, rows.size());
		assertTrue(copy.findData("missing").isEmpty());
		assertEquals(3, copy.size());

	}

	@Test
	@DisplayName("D-323 readOnlyCopy に入った Map を getData で読んでも落ちない（3.5 までは読むだけで例外）")
	void readOnlyReadsMap () {

		Data copy = new Data().putData("m", map("a", 1))
			.putData("rows", List.of(Collections.singletonMap("a", 1))).readOnlyCopy();

		assertEquals(1, copy.getData("m").getInt("a"));
		assertEquals(1, copy.getDataList("rows").getFirst().getInt("a"));
		assertEquals(HashMap.class, copy.get("m").getClass());
		assertThrows(UnsupportedOperationException.class, () -> copy.getData("m").put("a", 2));

	}

	// endregion

	// region 遅延読み込み

	/** 読んだ回数を数える */
	private static final class LazyData extends AsyncData {

		private final AtomicInteger loads = new AtomicInteger();

		@Override
		protected Data load () {

			loads.incrementAndGet();
			return new Data().putData("m", map("a", 1)).putData("name", "読んだ");

		}

		@Override
		protected void setData (Data data) {

			putAllData(data);

		}

		@Override
		protected String hashKey () {

			return "LazyData";

		}

	}

	/** 読んだ回数を数える */
	private static final class LazyList extends AsyncList {

		private final AtomicInteger loads = new AtomicInteger();

		@Override
		protected List<Data> load () {

			loads.incrementAndGet();
			return List.of(new Data().putData("id", 1));

		}

		@Override
		protected void setData (Data data) {

			add(data);

		}

		@Override
		protected String hashKey () {

			return "LazyList";

		}

	}

	@Test
	@DisplayName("D-323 遅延読み込みの子は、取り出しただけでは読まない。触れば1回だけ読む")
	void asyncChildIsNotLoadedByFinding () {

		LazyData child = new LazyData();
		Data data = new Data().putData("child", child);

		assertSame(child, data.findData("child").orElseThrow());
		assertSame(child, data.getOrCreateData("child"));
		assertSame(child, data.readOnlyCopy().findData("child").orElseThrow());
		assertEquals(0, child.loads.get(), "取り出しただけで読み込んでいます");

		assertEquals("読んだ", child.getString("name"));
		assertEquals(1, child.loads.get());

	}

	@Test
	@DisplayName("D-323 親が遅延読み込みなら、探す・作るの前に読む（空のまま「無い」と答えない）")
	void asyncParentIsLoadedFirst () {

		LazyData parent = new LazyData();
		assertEquals(1, parent.findData("m").orElseThrow().getInt("a"));
		assertEquals(HashMap.class, parent.get("m").getClass());
		assertEquals(1, parent.loads.get());

		LazyData created = new LazyData();
		created.getOrCreateData("m").put("b", 2);
		assertEquals(Map.of("a", 1, "b", 2), created.get("m"));
		assertEquals(1, created.loads.get());

	}

	@Test
	@DisplayName("D-323 遅延読み込みの一覧は getDataList と同じく読んで、そのものを返す")
	void asyncList () {

		LazyList rows = new LazyList();
		Data data = new Data().putData("rows", rows);

		assertSame(rows, data.findDataList("rows").<Object>map(r -> r).orElseThrow());
		assertSame(rows, (Object) data.getOrCreateDataList("rows"));
		assertEquals(1, data.findDataList("rows").orElseThrow().size());
		assertEquals(1, rows.loads.get());

	}

	// endregion

}
