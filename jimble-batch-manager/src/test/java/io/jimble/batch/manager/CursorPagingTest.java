package io.jimble.batch.manager;

import io.jimble.util.data.Data;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 管理画面の一覧のカーソル型ページング
 *
 * <p>DB は使わず、手元の行の並びで SQL の代わりをする。</p>
 */
class CursorPagingTest {

	/** 新しい順（履歴と同じ） */
	private static final CursorPaging NEWEST = new CursorPaging("id", true);

	/**
	 * 手元の行で SQL の代わりをする（{@code id < ?} / {@code id > ?} と {@code id DESC} / {@code id ASC} だけ読む）
	 */
	private record Table (List<Long> ids) implements CursorPaging.Query {

		@Override
		public List<Data> select (String keyCondition, Object keyValue, String order, int limit) {

			long value = keyValue == null ? 0 : (Long) keyValue;
			Comparator<Long> comparator = order.endsWith("DESC") ? Comparator.reverseOrder() : Comparator.naturalOrder();

			return ids.stream()
				.filter(id -> keyCondition == null
					|| (keyCondition.endsWith("< ?") ? id < value : id > value))
				.sorted(comparator)
				.limit(limit)
				.map(id -> new Data().putData("id", id))
				.toList();

		}

	}

	/**
	 * 1〜n の id
	 */
	private static Table table (long n) {

		return new Table(LongStream.rangeClosed(1, n).boxed().toList());

	}

	/**
	 * ページの id
	 */
	private static List<Object> ids (CursorPaging.Page page) {

		return page.rows().stream().map(row -> row.get("id")).toList();

	}

	@Test
	@DisplayName("1 ページ目は新しい順に per 件、次があれば最後の id が next")
	void firstPage () {

		CursorPaging.Page page = NEWEST.fetch(table(5), null, null, 2);

		assertEquals(List.of(5L, 4L), ids(page));
		assertEquals(4L, page.next());
		assertNull(page.previous());

	}

	@Test
	@DisplayName("next で次へ進み、最後のページは next が null")
	void walkForward () {

		Table table = table(5);

		CursorPaging.Page second = NEWEST.fetch(table, 4L, null, 2);
		CursorPaging.Page last = NEWEST.fetch(table, second.next(), null, 2);

		assertEquals(List.of(3L, 2L), ids(second));
		assertEquals(5L, NEWEST.fetch(table, null, second.previous(), 2).rows().getFirst().get("id"));
		assertEquals(List.of(1L), ids(last));
		assertNull(last.next());
		assertEquals(1L, last.previous());

	}

	@Test
	@DisplayName("previous で前へ戻ると画面の順のまま、先頭まで戻れば previous が null")
	void walkBackward () {

		Table table = table(7);

		CursorPaging.Page middle = NEWEST.fetch(table, null, 2L, 2);
		CursorPaging.Page upper = NEWEST.fetch(table, null, middle.previous(), 2);
		CursorPaging.Page top = NEWEST.fetch(table, null, upper.previous(), 2);

		assertEquals(List.of(4L, 3L), ids(middle));
		assertEquals(3L, middle.next());
		assertEquals(4L, middle.previous());
		assertEquals(List.of(6L, 5L), ids(upper));
		assertEquals(6L, upper.previous());
		assertEquals(List.of(7L, 6L), ids(top));
		assertNull(top.previous());

	}

	@Test
	@DisplayName("前の行が消されて前へで件数が足りなければ 1 ページ目を返す")
	void backwardShortFallsBackToFirstPage () {

		Table table = new Table(List.of(1L, 2L, 3L, 4L, 10L));

		CursorPaging.Page page = NEWEST.fetch(table, null, 4L, 2);

		assertEquals(List.of(10L, 4L), ids(page));
		assertNull(page.previous());
		assertEquals(4L, page.next());

	}

	@Test
	@DisplayName("開いている間に新しい行が足されても、次へで同じ行が二度出ない")
	void insertWhileBrowsing () {

		List<Long> ids = new ArrayList<>(table(4).ids());
		CursorPaging.Page first = NEWEST.fetch(new Table(ids), null, null, 2);

		ids.add(5L);
		ids.add(6L);
		CursorPaging.Page second = NEWEST.fetch(new Table(ids), first.next(), null, 2);

		assertEquals(List.of(4L, 3L), ids(first));
		assertEquals(List.of(2L, 1L), ids(second));

	}

	@Test
	@DisplayName("カーソルの先が消されて空なら、どちらのカーソルも返さない")
	void emptyAfterDeletion () {

		CursorPaging.Page page = NEWEST.fetch(table(3), 1L, null, 2);

		assertEquals(List.of(), page.rows());
		assertNull(page.next());
		assertNull(page.previous());

	}

	@Test
	@DisplayName("昇順（バッチ一覧）は > と ASC で引く")
	void ascending () {

		CursorPaging ascending = new CursorPaging("id", false);

		CursorPaging.Page page = ascending.fetch(table(5), 2L, null, 2);

		assertEquals(List.of(3L, 4L), ids(page));
		assertEquals(4L, page.next());
		assertEquals(3L, page.previous());

	}

	@Test
	@DisplayName("per は空なら既定、1〜100 の外や数でなければ IllegalArgumentException")
	void per () {

		assertEquals(CursorPaging.DEFAULT_PER, CursorPaging.per(""));
		assertEquals(CursorPaging.DEFAULT_PER, CursorPaging.per(null));
		assertEquals(100, CursorPaging.per("100"));
		assertThrows(IllegalArgumentException.class, () -> CursorPaging.per("0"));
		assertThrows(IllegalArgumentException.class, () -> CursorPaging.per("101"));
		assertThrows(IllegalArgumentException.class, () -> CursorPaging.per("all"));

	}

}
