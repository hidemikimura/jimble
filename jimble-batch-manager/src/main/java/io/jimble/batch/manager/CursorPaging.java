package io.jimble.batch.manager;

import io.jimble.util.data.Data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 管理画面の一覧のカーソル型ページング
 *
 * <p>
 * <b>かつては LIMIT / OFFSET だった。</b>{@code batch_history} は動くたびに増え続けるので、
 * 後ろのページほど読み飛ばす行が増えて遅くなり、件数を数える SQL も毎回全件を読んでいた。
 * また、開いている間にバッチが動くと行が先頭に足され、「次へ」で同じ行が二度出た。
 * </p>
 *
 * <p>
 * 一意で NOT NULL の列 1 つ（履歴は {@code id}、バッチは {@code class_name}）をキーにして、
 * 「前のページの最後の行のキーより後ろ」を WHERE で引く。次があるかは 1 件多く引いて確かめる。
 * 総件数とページ番号は出さない。
 * </p>
 *
 * <p>
 * カーソルは<b>キーの値そのもの</b>で、署名はしない。値は SQL の引数として渡すだけで、
 * 書き換えられても見えるのは Basic 認証を通った人がもともと見られる行だけだから。
 * {@code io.jimble.db.sql.Keyset} を使わないのは、{@code paging.cursor_secret} が無いアプリで
 * 管理画面が動かなくなるのを避けるため。
 * </p>
 */
final class CursorPaging {

	/** 1 ページの既定の件数 */
	static final int DEFAULT_PER = 20;

	/** 1 ページの件数の上限 */
	static final int MAX_PER = 100;

	/**
	 * 行を引くもの
	 */
	@FunctionalInterface
	interface Query {

		/**
		 * 引く
		 *
		 * @param keyCondition	キーの条件（{@code "id < ?"} など。1 ページ目は null）
		 * @param keyValue		キーの値（1 ページ目は null）
		 * @param order			並び（{@code "id DESC"} など）
		 * @param limit			件数
		 * @return	行
		 */
		List<Data> select (String keyCondition, Object keyValue, String order, int limit);

	}

	/**
	 * 1 ページ
	 *
	 * @param rows		行（画面の順）
	 * @param next		「次へ」のカーソル（次が無ければ null）
	 * @param previous	「前へ」のカーソル（前が無ければ null）
	 */
	record Page (List<Data> rows, Object next, Object previous) {

		Page {
			rows = List.copyOf(rows);
		}

	}

	/* キーの列 */
	private final String key;

	/* 画面の並びが降順か */
	private final boolean descending;

	/**
	 * コンストラクタ
	 *
	 * @param key			キーの列（一意で NOT NULL）
	 * @param descending	画面の並びが降順か
	 */
	CursorPaging (String key, boolean descending) {

		this.key = key;
		this.descending = descending;

	}

	/**
	 * 1 ページ引く
	 *
	 * @param query		引くもの
	 * @param after		このキーより後ろ（「次へ」。無ければ null）
	 * @param before	このキーより前（「前へ」。無ければ null）
	 * @param per		件数（{@link #per(String)} で確かめたもの）
	 * @return	ページ
	 */
	Page fetch (Query query, Object after, Object before, int per) {

		if (after != null) {
			return nextPage(query, after, per);
		}

		if (before != null) {
			return previousPage(query, before, per);
		}

		return firstPage(query, per);

	}

	/**
	 * 件数を読む
	 *
	 * @param value	リクエストの値（空なら既定）
	 * @return	件数
	 * @throws IllegalArgumentException	数でない・1 から {@value #MAX_PER} の外のとき
	 */
	static int per (String value) {

		if (value == null || value.isEmpty()) {
			return DEFAULT_PER;
		}

		int per;
		try {
			per = Integer.parseInt(value);
		} catch (NumberFormatException ex) {
			throw new IllegalArgumentException("per は数で指定してください: " + value, ex);
		}

		if (per < 1 || per > MAX_PER) {
			throw new IllegalArgumentException("per は 1〜%d で指定してください: %d".formatted(MAX_PER, per));
		}

		return per;

	}

	/**
	 * 1 ページ目
	 */
	private Page firstPage (Query query, int per) {

		List<Data> rows = query.select(null, null, order(false), per + 1);
		boolean hasNext = rows.size() > per;
		List<Data> page = head(rows, per);

		return new Page(page, hasNext ? keyOf(page.getLast()) : null, null);

	}

	/**
	 * 次へ
	 */
	private Page nextPage (Query query, Object after, int per) {

		List<Data> rows = query.select(condition(false), after, order(false), per + 1);
		boolean hasNext = rows.size() > per;
		List<Data> page = head(rows, per);

		/*
		 * 後ろの行が消されて空になった。前へ戻る基準の行が無いので、
		 * どちらのカーソルも付けない。画面は「最初へ」で 1 ページ目に戻る。
		 */
		if (page.isEmpty()) {
			return new Page(page, null, null);
		}

		return new Page(page, hasNext ? keyOf(page.getLast()) : null, keyOf(page.getFirst()));

	}

	/**
	 * 前へ（並びを逆にして引き、画面の順に戻す）
	 */
	private Page previousPage (Query query, Object before, int per) {

		List<Data> rows = query.select(condition(true), before, order(true), per + 1);
		boolean hasPrevious = rows.size() > per;

		/*
		 * 満たなかった＝先頭まで戻った。前の行が消されていると件数が足りないので、
		 * 1 ページ目を引き直していつもと同じ件数を出す。
		 */
		if (!hasPrevious && rows.size() < per) {
			return firstPage(query, per);
		}

		List<Data> page = new ArrayList<>(head(rows, per));
		Collections.reverse(page);

		return new Page(page, keyOf(page.getLast()), hasPrevious ? keyOf(page.getFirst()) : null);

	}

	/**
	 * キーの条件
	 *
	 * @param reverse	画面と逆へ進むか
	 */
	private String condition (boolean reverse) {

		boolean less = descending != reverse;

		return key + (less ? " < ?" : " > ?");

	}

	/**
	 * 並び
	 *
	 * @param reverse	画面と逆にするか
	 */
	private String order (boolean reverse) {

		return key + (descending != reverse ? " DESC" : " ASC");

	}

	/**
	 * 行のキー
	 */
	private Object keyOf (Data row) {

		Object value = row.get(key);

		if (value == null) {
			throw new IllegalStateException("一覧の行にキーの列 %s がありません".formatted(key));
		}

		return value;

	}

	/**
	 * 先頭から n 件
	 */
	private static List<Data> head (List<Data> rows, int n) {

		return rows.size() > n ? rows.subList(0, n) : rows;

	}

}
