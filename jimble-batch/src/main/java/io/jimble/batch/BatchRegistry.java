package io.jimble.batch;

import io.jimble.util.internal.Docs;
import io.jimble.batch.status.BatchMasterStatus;
import io.jimble.db.DB;
import io.jimble.db.SqlExecuteException;
import io.jimble.util.data.Data;
import io.jimble.db.data.SQLParameterList;
import io.jimble.db.dialect.Sqls;
import io.jimble.util.log.Log;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * バッチの登録（要件 F-B-09）
 *
 * <p>
 * <b>明示的に登録する。</b>パッケージ名を渡してクラスパスを走査することはしない。
 * </p>
 *
 * <pre>
 * // アプリの起動コード
 * BatchRegistry.add(RssFetchBatch::new);
 * BatchRegistry.add(SitemapBatch::new);
 * BatchRegistry.sync(DBUtil.getMainDB());
 * </pre>
 *
 * <h2>なぜ走査をやめたか</h2>
 * <p>
 * 移送元は Guava の {@code ClassPath} でパッケージを走査し、
 * {@code AbstractBatch} を継承しているクラスを拾っていた。
 * </p>
 * <ul>
 *   <li>原則2（アノテーション・リフレクション走査を使わない）に反する</li>
 *   <li>要件 NF-P-03（起動時のリフレクションスキャンを行わない）に反する。
 *       <b>起動時間がクラスパスの大きさに比例する</b></li>
 *   <li><b>どのバッチが登録されるかがコードから読めない。</b>
 *       パッケージを移動しただけでバッチが消える</li>
 *   <li>jar の中と外で走査の結果が変わりうる</li>
 * </ul>
 * <p>コードマイグレーションで同じ判断をしている（D-19）。</p>
 *
 * <h2>登録されていないクラスは実行できない</h2>
 * <p>
 * 移送元は CLI の {@code class=} を {@code Class.forName} に渡していた。
 * <b>コマンドラインの文字列から任意のクラスを組み立てていた</b>ことになる。
 * jimble は登録済みのものだけを引く。
 * </p>
 */
public final class BatchRegistry {

	/* 登録されたバッチ（登録順を保つ） */
	private static final Map<String, Supplier<AbstractBatch>> BATCHES = new LinkedHashMap<>();

	/* 登録の排他 */
	private static final ReentrantLock LOCK = new ReentrantLock();

	private BatchRegistry () {}

	/**
	 * バッチを登録する
	 *
	 * <p>
	 * 登録のたびに1つ作って、クラス名とバッチ名を確かめる。
	 * <b>実行のたびに作り直す</b>ので、ここで作ったものは持ち回さない（原則3）。
	 * </p>
	 *
	 * @param supplier	バッチを作るもの（{@code MyBatch::new}）
	 * @return	登録したバッチのクラス名
	 */
	public static String add (Supplier<AbstractBatch> supplier) {

		AbstractBatch batch = supplier.get();

		if (batch == null) {
			throw new IllegalArgumentException("バッチを作れませんでした");
		}

		/*
		 * getCanonicalName() ではなく getName() を使う。
		 * 移送元は canonical name をキーにしていたが、これは
		 * 入れ子クラスで "a.B.C"（Class.forName では読めない形）になり、
		 * 無名クラスでは null になる。
		 */
		String className = batch.getClass().getName();

		LOCK.lock();

		try {

			if (BATCHES.containsKey(className)) {
				throw new IllegalStateException("バッチが二重に登録されています: " + className);
			}

			BATCHES.put(className, supplier);

		} finally {

			LOCK.unlock();

		}

		return className;

	}

	/**
	 * 登録に無いバッチを {@code nothing} にする
	 *
	 * <p>
	 * <b>移送元は {@code created_at} を世代マーカーにしていた</b>
	 * （「今回書いた時刻と違う行 = 消えたバッチ」）。
	 * MySQL の {@code datetime} は秒までしか持たないので、
	 * <b>同じ秒のうちに2回反映すると、消えたバッチを取りこぼす。</b>
	 * クラス名で直接判定する。
	 * </p>
	 *
	 * <h2>登録が0件のときも動く</h2>
	 * <p>
	 * <b>「1つも登録されていない」は「全部消えた」である。</b>
	 * 空のときだけ何もしないと、最後のバッチを消したときにだけ
	 * <b>行が {@code enable} のまま残る</b>。
	 * </p>
	 * <p>
	 * <b>そのかわり、{@code sync} を呼ぶ入口は登録を済ませてから呼ぶこと。</b>
	 * 登録し忘れたまま呼ぶと<b>全部の行が {@code nothing} になる</b>
	 * （スケジューラが1つも動かなくなる）。
	 * バッチを持たないアプリは {@code sync} を呼ばないこと。
	 * </p>
	 * <p>
	 * 空のときは {@code NOT IN ()} を書けないので、その節ごと落とす。
	 * </p>
	 *
	 * @param db		DB
	 * @param batches	登録されているバッチ
	 */
	private static void markDisappeared (DB db, List<AbstractBatch> batches) {

		StringBuilder placeholders = new StringBuilder();
		List<Object> params = new ArrayList<>();

		params.add(BatchMasterStatus.nothing.name());

		for (AbstractBatch batch : batches) {

			if (!placeholders.isEmpty()) {
				placeholders.append(", ");
			}

			placeholders.append('?');
			params.add(batch.getClass().getName());

		}

		params.add(BatchMasterStatus.nothing.name());

		/*
		 * NOT IN () は構文エラーになる。
		 * 登録が0件なら「残っている行は全部消えたもの」なので、節ごと要らない。
		 */
		String keep = placeholders.isEmpty()
			? ""
			: "class_name NOT IN (%s) AND ".formatted(placeholders);

		/*
		 * status_before_nothing を先に書く。
		 * MySQL は SET を左から順に当て、右辺は書き換えたあとの値を読む。
		 * status を先に書くと、前の状態ではなく nothing が残る（PostgreSQL は順によらず元の値を読む）
		 */
		db.update("""
				UPDATE batch_master SET
					status_before_nothing = status
					, status = ?
				WHERE
					%sstatus <> ?
			""".formatted(keep)
			, params.toArray());

	}

	/**
	 * 登録されているバッチの行を、{@code nothing} から元の状態へ戻す
	 *
	 * <p>
	 * <b>古い版（そのバッチを登録していない版）が同じ DB で起動すると、行は {@code nothing} になる。</b>
	 * 新旧の版が同時に動くリリース・版を戻したとき・古いブランチを検証の環境に出したときに起きる。
	 * upsert は {@code status} を上書きしないので、ここで戻さないと、登録した版を起動し直しても
	 * {@code nothing} のまま止まり、バッチ管理の画面からも消える。
	 * </p>
	 *
	 * <p>
	 * 戻す先は {@code status_before_nothing}（{@code nothing} にする前の状態）。
	 * <b>人が無効にしたバッチは無効のまま戻る。</b>
	 * 前の状態が分からない行（この列を足す前に {@code nothing} になった行）は {@code enable} に戻し、WARN を出す。
	 * </p>
	 *
	 * <p>
	 * 戻したあと、登録されている行の {@code status_before_nothing} を今の状態にそろえる。
	 * <b>この列を書かない古い jimble が {@code nothing} にしても</b>、次の起動で正しい状態へ戻すため。
	 * </p>
	 *
	 * @param db		DB
	 * @param batches	登録されているバッチ（1件以上）
	 */
	private static void restoreRegistered (DB db, List<AbstractBatch> batches) {

		List<Object> classNames = new ArrayList<>();

		for (AbstractBatch batch : batches) {
			classNames.add(batch.getClass().getName());
		}

		String in = String.join(", ", Collections.nCopies(classNames.size(), "?"));
		String nothing = BatchMasterStatus.nothing.name();

		List<Data> restoring = db.selectList("""
				SELECT class_name, status_before_nothing
				FROM batch_master
				WHERE status = ? AND class_name IN (%s)
			""".formatted(in)
			, params(List.of(nothing), classNames));

		for (Data row : restoring) {

			String before = row.getStringOptional("status_before_nothing");

			if (!BatchMasterStatus.enable.name().equals(before) && !BatchMasterStatus.disable.name().equals(before)) {
				Log.warn("nothing になっていたバッチを enable に戻しました（前の状態が分からないため。無効にしていたなら、バッチ管理の画面で無効にし直してください）: %s"
					.formatted(row.getString("class_name")));
			} else {
				Log.info("nothing になっていたバッチを %s に戻しました: %s".formatted(before, row.getString("class_name")));
			}

		}

		if (!restoring.isEmpty()) {

			/*
			 * 前の状態が enable / disable のときだけそれに戻し、ほかは enable。
			 * WHERE で nothing の行だけに絞るので、enable / disable の行には触らない
			 */
			db.update("""
					UPDATE batch_master SET
						status = CASE WHEN status_before_nothing = ? THEN ? ELSE ? END
					WHERE status = ? AND class_name IN (%s)
				""".formatted(in)
				, params(List.of(BatchMasterStatus.disable.name(), BatchMasterStatus.disable.name()
					, BatchMasterStatus.enable.name(), nothing), classNames));

		}

		db.update("""
				UPDATE batch_master SET
					status_before_nothing = status
				WHERE
					class_name IN (%s)
					AND (status_before_nothing IS NULL OR status_before_nothing <> status)
			""".formatted(in)
			, classNames.toArray());

	}

	/**
	 * 前に置く値とクラス名をつないで、SQL の引数にする
	 *
	 * @param head			前に置く値
	 * @param classNames	クラス名
	 * @return	引数
	 */
	private static Object[] params (List<Object> head, List<Object> classNames) {

		List<Object> params = new ArrayList<>(head);
		params.addAll(classNames);

		return params.toArray();

	}

	/**
	 * バッチを作る
	 *
	 * @param className	クラス名
	 * @return	バッチ（登録されていなければ null）
	 */
	public static AbstractBatch create (String className) {

		Supplier<AbstractBatch> supplier;

		LOCK.lock();
		try {
			supplier = BATCHES.get(className);
		} finally {
			LOCK.unlock();
		}

		return supplier == null ? null : supplier.get();

	}

	/**
	 * 登録されているクラス名
	 *
	 * @return	クラス名（登録順）
	 */
	public static Collection<String> classNames () {

		LOCK.lock();
		try {
			return List.copyOf(BATCHES.keySet());
		} finally {
			LOCK.unlock();
		}

	}

	/**
	 * 登録を全部消す（テスト用）
	 */
	public static void clear () {

		LOCK.lock();
		try {
			BATCHES.clear();
		} finally {
			LOCK.unlock();
		}

	}

	/**
	 * 登録されたバッチをマスタに反映する
	 *
	 * <p>
	 * <b>コードから消えたバッチは {@code nothing} にする。</b>行そのものは残すので、
	 * 過去の履歴からたどれる。<b>1つも登録されていなければ、全部が消えたものとして扱う。</b>
	 * </p>
	 *
	 * <p>
	 * <b>登録されているバッチの行が {@code nothing} なら、元の状態（{@code enable} か {@code disable}）へ戻す</b>（3.1.1）。
	 * 古い版（そのバッチを登録していない版）が同じ DB で起動すると、行は {@code nothing} になる
	 * （新旧の版が同時に動くリリース・版を戻したとき）。戻す先は {@code nothing} にする前の状態
	 * （{@code status_before_nothing} 列）で、<b>人が無効にしたバッチは無効のまま戻る</b>。
	 * 前の状態が分からない行（3.1.0 までに {@code nothing} になった行）は {@code enable} に戻し、WARN を出す。
	 * {@code enable} と {@code disable} の行の {@code status} は変えない。
	 * </p>
	 *
	 * <p>
	 * <b>登録を済ませてから呼ぶこと。</b>登録し忘れたまま呼ぶと
	 * 全部の行が {@code nothing} になる。バッチを持たないアプリは呼ばないこと。
	 * </p>
	 *
	 * <p>
	 * <b>{@code batch_master} を別のアプリと共有しないこと。</b>
	 * 消えた判定はクラス名で行うので、同じテーブルを見る2つのアプリがあると
	 * <b>お互いの行を {@code nothing} にし合う</b>。
	 * </p>
	 *
	 * @param db	DB
	 * @return	反映した件数
	 */
	public static int sync (DB db) {

		List<AbstractBatch> batches = new ArrayList<>();

		for (String className : classNames()) {

			AbstractBatch batch = create(className);

			if (batch == null || batch.isScheduler()) {
				continue;
			}

			batches.add(batch);

		}

		if (batches.isEmpty()) {

			/*
			 * <b>1つも登録されていない = 全部消えた</b>、として扱う。
			 * ここで戻ると、最後のバッチを消したときにだけ
			 * 行が enable のまま残る。
			 */
			markDisappeared(db, batches);

			return 0;

		}

		Date now = new Date();
		List<List<Object>> paramsList = new ArrayList<>();

		for (AbstractBatch batch : batches) {

			paramsList.add(new SQLParameterList(
				batch.getClass().getName()
				, batch.batchName()
				, BatchMasterStatus.enable.name()
				/*
				 * 列は int（MySQL / PostgreSQL とも）。boolean のまま渡すと
				 * PostgreSQL が「integer の列に boolean」と言って落ちる（要件 F-D-30）。
				 * DbScheduler の WHERE も = 1 で見ているので、int に揃える。
				 */
				, batch.isScheduler() ? 1 : 0
				, batch.isEnableScheduler() ? 1 : 0
				, batch.cron()
				, batch.cron()
				, batch.allowConcurrentExecutionCount()
				, batch.allowConcurrentExecutionCount()
				, batch.defaultBatchSettings()
				, batch.defaultBatchSettings()
				, now
			));

		}

		try {
			db.insertBatch("""
				INSERT INTO batch_master (
					class_name
					, name
					, status
					, is_scheduler
					, is_enable_scheduler
					, cron
					, default_cron
					, allow_concurrent_execution
					, default_allow_concurrent_execution
					, settings
					, default_settings
					, created_at
				) VALUES (
					?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?
				)
			""" + Sqls.upsert(db.dialect(), List.of("class_name")
				, "name", "is_scheduler", "is_enable_scheduler", "default_cron"
				, "default_settings", "default_allow_concurrent_execution", "created_at")
			, paramsList);
		} catch (SqlExecuteException ex) {
			// 起動を止める（1.x はログだけ出して 0 を返し、マスタの無いまま動いていた）
			throw new IllegalStateException("バッチマスタの更新に失敗しました: %s（テーブルが無いなら、BatchTables.install(db) を sync より前に呼んでいるか見てください）%s"
				.formatted(ex.getMessage(), Docs.see("batch")), ex);
		}

		restoreRegistered(db, batches);
		markDisappeared(db, batches);

		return batches.size();

	}

}
