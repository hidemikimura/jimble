package io.jimble.db.sql;

import io.jimble.util.data.Data;

import java.util.List;

/**
 * キーセットのページングの結果（3.1.0）
 *
 * <pre>
 * KeysetPage page = db.selectKeyset(builder, NEWEST, cursor, 20);
 *
 * // そのまま JSON になる: {"list": [...], "hasNext": true, "hasPrevious": false,
 * //   "nextCursor": "1.n.l...~...", "previousCursor": null, "invalidCursor": false}
 * context.response().put("page", page);
 * </pre>
 *
 * <p>
 * <b>総件数と最終ページ番号は無い。</b>数えるには全件を読むことになり、キーセットにした意味が無くなる。
 * 「次があるか」は 1 件多く引いて確かめている（{@code LIMIT per + 1}）ので、追加の SQL は無い。
 * </p>
 *
 * <p>
 * <b>record ではない（D-173）。</b>record にすると項目を足す道が無くなる。
 * </p>
 */
public final class KeysetPage {

	/* 行 */
	private final List<Data> list;

	/* 次のページがあるか */
	private final boolean hasNext;

	/* 前のページがあるか */
	private final boolean hasPrevious;

	/* 次のページのカーソル */
	private final String nextCursor;

	/* 前のページのカーソル */
	private final String previousCursor;

	/* 渡されたカーソルが読めなかったか */
	private final boolean invalidCursor;

	/**
	 * 作る（作るのは {@link Keyset} だけ）
	 */
	KeysetPage (List<Data> list, boolean hasNext, boolean hasPrevious,
		String nextCursor, String previousCursor, boolean invalidCursor) {

		this.list = List.copyOf(list);
		this.hasNext = hasNext;
		this.hasPrevious = hasPrevious;
		this.nextCursor = nextCursor;
		this.previousCursor = previousCursor;
		this.invalidCursor = invalidCursor;

	}

	/**
	 * このページの行（画面に出す順。前へ戻ったときも同じ並び）
	 *
	 * @return	行（変更できない）
	 */
	public List<Data> list () {

		return list;

	}

	/**
	 * 次のページがあるか
	 *
	 * @return	あれば true
	 */
	public boolean hasNext () {

		return hasNext;

	}

	/**
	 * 前のページがあるか
	 *
	 * <p>
	 * 次へ進んで来たページでは「カーソルで来た＝前がある」とみなす（前を数える SQL は投げない）。
	 * 前の行が消されていた場合は、そのカーソルで戻ると 1 ページ目が返る。
	 * </p>
	 *
	 * @return	あれば true
	 */
	public boolean hasPrevious () {

		return hasPrevious;

	}

	/**
	 * 次のページのカーソル
	 *
	 * @return	カーソル（次が無ければ null）
	 */
	public String nextCursor () {

		return nextCursor;

	}

	/**
	 * 前のページのカーソル
	 *
	 * @return	カーソル（前が無ければ null）
	 */
	public String previousCursor () {

		return previousCursor;

	}

	/**
	 * 渡されたカーソルが読めなかったか（改ざん・別の一覧のもの・鍵の入れ替えで古くなったもの）
	 *
	 * <p>
	 * 読めなかったときは<b>1 ページ目を返している</b>。例外にはしない——カーソルは利用者が URL で渡す値なので。
	 * </p>
	 *
	 * @return	読めなかったら true
	 */
	public boolean invalidCursor () {

		return invalidCursor;

	}

	@Override
	public String toString () {

		return "KeysetPage(" + list.size() + "件, next=" + hasNext + ", previous=" + hasPrevious + ")";

	}

}
