package io.jimble.batch.scheduler;

import io.jimble.batch.AbstractBatch;
import io.jimble.batch.BatchArgs;
import io.jimble.batch.BatchConf;
import io.jimble.batch.BatchRegistry;
import io.jimble.batch.BatchResult;
import io.jimble.batch.scheduler.mq.ExecuteBatchExecutor;
import io.jimble.batch.scheduler.mq.ReExecuteBatchExecutor;
import io.jimble.batch.scheduler.mq.SchedulerQueue;
import io.jimble.batch.status.BatchMasterStatus;
import io.jimble.core.lifecycle.CancelOrderNotify;
import io.jimble.core.lifecycle.Shutdown;
import io.jimble.db.DB;
import io.jimble.db.SqlExecuteException;
import io.jimble.db.DBUtil;
import io.jimble.mq.MqQueue;
import io.jimble.mq.MqRegistry;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import io.jimble.util.thread.VirtualThreadManager;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * DB スケジューラ（要件 F-B-04 / F-B-10）
 *
 * <p>
 * <b>DB だけで動く。Redis は要らない</b>（要件 F-B-10）。
 * </p>
 *
 * <pre>
 * public static void main (String[] args) {
 *
 *     DBUtil.load(Conf.conf().config(), App.class);
 *     BatchTables.install(DBUtil.getMainDB());
 *
 *     BatchRegistry.add(RssFetchBatch::new);
 *     BatchRegistry.sync(DBUtil.getMainDB());
 *
 *     new DbScheduler().start();   // 止められるまで動き続ける
 * }
 * </pre>
 *
 * <h2>やっていること</h2>
 * <ol>
 *   <li>{@code batch_master} を定期的に読み直す（{@code cron} が入っていて有効なもの）</li>
 *   <li>cron の次回時刻を過ぎたバッチを走らせる</li>
 *   <li><b>「いま動かして」の依頼を MQ で受ける</b>（管理画面から。要件 F-B-11）</li>
 *   <li>ハートビートを打つ（{@link SchedulerControl#isRunning()} で見える）</li>
 *   <li>{@link SchedulerControl#disable()} されたら自分から降りる</li>
 * </ol>
 *
 * <h2>移送元から直したところ</h2>
 * <ol>
 *   <li><b>すべて {@code static} だった。</b>2回 {@code start()} を呼べば
 *       スケジューラもフックも二重に登録される。インスタンスにした</li>
 *   <li><b>停止フラグが volatile でなかった。</b>
 *       {@code isExit} / {@code isShutdown} はシャットダウンフックのスレッドが書き、
 *       <b>MQ のワーカースレッドが読む。</b>止めても止まらないことがある</li>
 *   <li><b>やり直し（{@code reExecuteBatch}）が引数を復元できていなかった。</b>
 *       {@code batch_history} の行から {@code getDataOptional("args")} を読んでいたが、
 *       <b>その列は存在しない</b>（引数は {@code execute_info} の中にある）。
 *       いつも空の引数でやり直していた</li>
 *   <li><b>クラス名から {@code Class.forName} でバッチを作っていた</b>（要件 F-B-09）。
 *       {@link BatchRegistry} から引く</li>
 *   <li><b>cron を 100 ミリ秒ごとに確かめていた。</b>cron は分単位なので、
 *       1分に 600 回見る意味がない。既定を1秒にした（設定で変えられる）</li>
 *   <li><b>スケジューラ ID が起動のたびに変わる乱数だった。</b>
 *       これは {@code batch_execute_info.scheduler_id} に入り、
 *       <b>インスタンス間の割り振りのキーになる</b>（{@code AbstractBatch} 参照）。
 *       {@link BatchConf#schedulerId()}（既定はホスト名）に揃えた</li>
 *   <li><b>消えたバッチの cron 情報が残り続けていた</b>（{@code cronExecutionMap} を掃除していない）</li>
 * </ol>
 */
public final class DbScheduler implements CancelOrderNotify {

	/* いま動いているスケジューラ（MQ の Executor から引く） */
	private static final AtomicReference<DbScheduler> CURRENT = new AtomicReference<>();

	/* 識別子 */
	private final String schedulerId;

	/* 止めるか */
	private volatile boolean stopping = false;

	/* 完全に止まったか */
	private volatile boolean stopped = false;

	/* 定期処理 */
	private ScheduledExecutorService ticker;

	/* バッチを走らせるスレッド（要るときに作る。start() しなくても tick() を試せる） */
	private VirtualThreadManager executeThreads;

	/* MQ のスレッド */
	private VirtualThreadManager mqThreads;

	/* 対象のバッチ（cron つき） */
	private volatile List<ScheduledBatch> batches = List.of();

	/* 次に動く時刻（クラス名 → 時刻） */
	private final Map<String, ZonedDateTime> nextExecutions = new LinkedHashMap<>();

	/**
	 * コンストラクタ
	 */
	public DbScheduler () {

		this(BatchConf.schedulerId());

	}

	/**
	 * コンストラクタ
	 *
	 * @param schedulerId	識別子
	 */
	public DbScheduler (String schedulerId) {

		this.schedulerId = schedulerId;

	}

	/**
	 * いま動いているスケジューラ
	 *
	 * @return	スケジューラ（動いていなければ null）
	 */
	public static DbScheduler current () {

		return CURRENT.get();

	}

	/**
	 * 識別子
	 *
	 * @return	識別子
	 */
	public String schedulerId () {

		return schedulerId;

	}

	// region 起動と停止

	/**
	 * 動かす（止められるまで戻らない）
	 *
	 * @param extraQueues	一緒に回す MQ（無くてもよい）
	 */
	public void start (MqQueue...extraQueues) {

		if (!SchedulerControl.isEnabled()) {
			Log.warn("スケジューラは止められています: %s".formatted(SchedulerControl.KEY_ENABLED));
			return;
		}

		if (!CURRENT.compareAndSet(null, this)) {
			throw new IllegalStateException("スケジューラはすでに動いています");
		}

		/*
		 * 「全部止める」に預ける（要件 D-77）。
		 * <b>キューを作る前に預ける。</b>あとにすると、
		 * 立ち上がっている途中に止めろと言われたときに取りこぼす。
		 */
		Shutdown.add("スケジューラ(%s)".formatted(schedulerId)
			, () -> stopCurrent(Duration.ofSeconds(15)));

		Thread hook = new Thread(this::shutdown, "jimble-scheduler-shutdown");

		try {

			/*
			 * <b>キューのテーブルを作ってからハートビートを打つ。</b>
			 *
			 * 逆にすると、「スケジューラは動いている」と見えているのに
			 * 依頼を積む先（mq_scheduler）がまだ無い、という隙間ができる。
			 * バッチ管理画面の「いま動かす」は isRunning() を見てから積むので、
			 * その隙間に押すと 500 になる（要件 D-74）。
			 */
			installSchedulerQueue();

			SchedulerControl.heartbeat(schedulerId);

			executeThreads();

			Runtime.getRuntime().addShutdownHook(hook);

			ticker = Executors.newSingleThreadScheduledExecutor(
				runnable -> Thread.ofPlatform().name("jimble-scheduler").unstarted(runnable));

			// batch_master を読み直す＋ハートビート
			ticker.scheduleWithFixedDelay(this::reload
				, 0, SchedulerConf.reloadInterval().toMillis(), TimeUnit.MILLISECONDS);

			// cron
			ticker.scheduleWithFixedDelay(() -> tick(ZonedDateTime.now())
				, SchedulerConf.tickInterval().toMillis(), SchedulerConf.tickInterval().toMillis(), TimeUnit.MILLISECONDS);

			/*
			 * 止める印（db_value）も同じスレッドで見る。
			 * <b>本体のスレッドは DB を触らずに待つだけ</b>にする——DB を見るスレッドが1本増えるごとに、
			 * DB の応答が遅れたとき接続が1本ずつ埋まる。
			 */
			ticker.scheduleWithFixedDelay(this::checkEnabled
				, SchedulerConf.exitCheck().toMillis(), SchedulerConf.exitCheck().toMillis(), TimeUnit.MILLISECONDS);

			// 「いま動かして」を受ける口（要件 F-B-11）
			mqThreads = startQueues(extraQueues);

			Log.info("スケジューラを開始しました: %s".formatted(schedulerId));

			waitUntilStopped();

		} finally {

			try {
				Runtime.getRuntime().removeShutdownHook(hook);
			} catch (IllegalStateException ignore) {
				// もう終了処理に入っている
			}

			shutdown();

		}

	}

	/**
	 * 止める
	 */
	public void stop () {

		stopping = true;

	}

	/**
	 * 止めて、走らせたものが終わるまで待つ（テストから）
	 *
	 * <p>
	 * <b>{@link #start} を呼ばずに {@link #tick} だけで走らせたときは、{@link #stop} では待たない。</b>
	 * 待たずに次のテストへ進むと、前のテストの回が {@code batch_master} を数え直したあとに走り、
	 * 次のテストの「1回で走った数」に混ざっていた（D-301 のテストが PostgreSQL でときどき落ちた）。
	 * </p>
	 */
	void stopAndAwait () {

		stopping = true;

		VirtualThreadManager threads;

		synchronized (this) {
			threads = executeThreads;
		}

		if (threads != null) {
			threads.waitThread();
		}

	}

	/**
	 * この JVM で動いているスケジューラを止める（要件 D-77）
	 *
	 * <p>
	 * <b>同じ JVM のままアプリを入れ替える開発用</b>の入口である
	 * （{@code jimbleRun}）。プロセスを殺せないので、
	 * 誰かが止めないと<b>入れ替えたあとも古いスケジューラが動き続け、
	 * 同じジョブが2回走る。</b>
	 * </p>
	 *
	 * @param timeout	止まるのを待つ上限
	 * @return	止まった場合 = true（動いていなかった場合も true）
	 */
	public static boolean stopCurrent (Duration timeout) {

		DbScheduler current = CURRENT.get();

		if (current == null) {
			return true;
		}

		current.stop();

		long deadline = System.nanoTime() + timeout.toNanos();

		while (System.nanoTime() < deadline) {

			if (CURRENT.get() == null) {
				return true;
			}

			try {
				Thread.sleep(50);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return false;
			}

		}

		return CURRENT.get() == null;

	}

	/**
	 * 止まるまで待つ
	 */
	private void waitUntilStopped () {

		while (!stopping) {

			// 止める印は ticker が見る（checkEnabled）。ここは DB を触らない
			try {
				Thread.sleep(SchedulerConf.exitCheck().toMillis());
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				stopping = true;
			}

		}

	}

	/**
	 * 止める印を見る（ticker から）
	 *
	 * <p>
	 * <b>例外を外へ出さない。</b>{@code scheduleWithFixedDelay} は、1回でも例外が抜けると以後二度と呼ばない。
	 * </p>
	 */
	private void checkEnabled () {

		try {
			if (!stopping && !SchedulerControl.isEnabled()) {
				Log.info("スケジューラが止められました: %s".formatted(schedulerId));
				stopping = true;
			}
		} catch (RuntimeException ex) {
			Log.error(ex, "スケジューラの止める印を見られませんでした");
		}

	}

	/**
	 * 後始末
	 */
	private synchronized void shutdown () {

		if (stopped) {
			return;
		}

		stopping = true;

		if (ticker != null) {
			ticker.shutdownNow();
		}

		if (mqThreads != null) {
			mqThreads.waitThread();
		}

		if (executeThreads != null) {
			executeThreads.waitThread();
		}

		/*
		 * waitThread は割り込みの印を残して戻る（3.6.0）。印があると DB の接続を借りられず、
		 * ハートビートが消えないまま「動いている」と見え続けるので、消し終えてから戻す
		 */
		boolean interrupted = Thread.interrupted();

		try {
			SchedulerControl.clearHeartbeat(schedulerId);
		} finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}

		CURRENT.compareAndSet(this, null);

		stopped = true;

		Log.info("スケジューラを終了しました: %s".formatted(schedulerId));

	}

	// endregion

	// region MQ（要件 F-B-11）

	/**
	 * スケジューラ用のキューを用意する
	 */
	private void installSchedulerQueue () {

		SchedulerQueue.queue().install();

		if (MqRegistry.create(SchedulerQueue.name(), ExecuteBatchExecutor.KEY) == null) {
			MqRegistry.add(ExecuteBatchExecutor::new);
		}

		if (MqRegistry.create(SchedulerQueue.name(), ReExecuteBatchExecutor.KEY) == null) {
			MqRegistry.add(ReExecuteBatchExecutor::new);
		}

	}

	/**
	 * バッチを走らせるスレッド
	 *
	 * @return	スレッド管理
	 */
	private synchronized VirtualThreadManager executeThreads () {

		if (executeThreads == null) {

			int threads = SchedulerConf.executeThreads();

			executeThreads = threads > 0 ? new VirtualThreadManager(threads) : new VirtualThreadManager();

		}

		return executeThreads;

	}

	/**
	 * MQ を回す
	 *
	 * @param extraQueues	一緒に回す MQ
	 * @return	スレッド管理
	 */
	private VirtualThreadManager startQueues (MqQueue...extraQueues) {

		VirtualThreadManager manager = new VirtualThreadManager();

		runLogged(manager, "MQ", () -> SchedulerQueue.queue().start(this));

		if (extraQueues != null) {
			for (MqQueue queue : extraQueues) {
				runLogged(manager, "MQ(%s)".formatted(queue.queueName()), () -> queue.start(this));
			}
		}

		return manager;

	}

	/**
	 * 裏で走らせ、投げた例外をログに出す（D-317）
	 *
	 * <p>
	 * <b>スケジューラは走らせたものの結果を待たない</b>ので、投げた例外は標準エラーに出るだけで、
	 * ログを集めているところからは見えなかった（キューが回り始めなかった、マスタを読めなかった、など）。
	 * </p>
	 *
	 * @param manager	スレッド管理
	 * @param name		何を走らせたか
	 * @param body		処理
	 */
	private static void runLogged (VirtualThreadManager manager, String name, Runnable body) {

		manager.execute(() -> {
			try {
				body.run();
			} catch (RuntimeException | Error ex) {
				Log.error(ex, "スケジューラが走らせた処理が失敗しました: %s".formatted(name));
			}
		});

	}

	// endregion

	// region cron（要件 F-B-04）

	/**
	 * {@code batch_master} を読み直す
	 */
	void reload () {

		if (stopping) {
			return;
		}

		/*
		 * <b>start() で動いているときだけハートビートを打つ</b>（D-300）。
		 * 動かしていないスケジューラで reload() だけ呼ぶと（テストなど）、ハートビートが消されないまま残り、
		 * しばらくのあいだ「スケジューラが動いている」と見えていた（管理画面の「いま動かす」が通ってしまう）
		 */
		if (CURRENT.get() == this) {
			SchedulerControl.heartbeat(schedulerId);
		}

		DB db = DBUtil.getMainDB();

		List<Data> rows;
		try {
			rows = db.selectList("""
				SELECT
					class_name
					, name
					, cron
				FROM
					batch_master
				WHERE
					status = ?
					AND is_enable_scheduler = 1
					AND cron IS NOT NULL
					AND cron <> ''
				ORDER BY
					class_name
			"""
			, BatchMasterStatus.enable.name());
		} catch (SqlExecuteException ex) {
			// スケジューラは止めない。次の回でもう一度読む
			Log.error(ex, "バッチマスタを読めませんでした");
			return;
		}

		List<ScheduledBatch> loaded = new ArrayList<>();

		for (Data row : rows) {

			String className = row.getStringOptional("class_name");
			CronSchedule cron = CronSchedule.parse(row.getStringOptional("cron"));

			if (cron == null) {
				Log.warn("cron を読めませんでした: %s / %s".formatted(className, row.getStringOptional("cron")));
				continue;
			}

			loaded.add(new ScheduledBatch(className, cron));

		}

		batches = List.copyOf(loaded);

		// 消えたバッチの記録を落とす（移送元は残り続けていた）
		synchronized (nextExecutions) {
			nextExecutions.keySet().removeIf(className ->
				loaded.stream().noneMatch(batch -> batch.className().equals(className)));
		}

	}

	/**
	 * cron を確かめて、時刻が来たものを走らせる
	 *
	 * <p>
	 * <b>時刻を引数で受ける。</b>こうしておくと、実時間を待たずに確かめられる。
	 * </p>
	 *
	 * @param now	いまの時刻
	 * @return	走らせた件数
	 */
	int tick (ZonedDateTime now) {

		if (stopping) {
			return 0;
		}

		int fired = 0;

		for (ScheduledBatch batch : batches) {

			ZonedDateTime next;

			synchronized (nextExecutions) {
				next = nextExecutions.get(batch.className());
			}

			if (next == null) {

				// 初めて見たものは、次の時刻を控えるだけ（起動と同時には走らせない）
				ZonedDateTime first = batch.cron().nextExecution(now);

				if (first != null) {
					synchronized (nextExecutions) {
						nextExecutions.put(batch.className(), first);
					}
				}

				continue;

			}

			if (now.toEpochSecond() < next.toEpochSecond()) {
				continue;
			}

			ZonedDateTime following = batch.cron().nextExecution(now);

			synchronized (nextExecutions) {
				if (following != null) {
					nextExecutions.put(batch.className(), following);
				} else {
					nextExecutions.remove(batch.className());
				}
			}

			fired++;

			long fireAt = next.toEpochSecond();

			runLogged(executeThreads(), batch.className(), () -> {

				/*
				 * <b>この台に登録されていなければ、回を取りにいかない</b>（D-302）。
				 * 先に取ると、台ごとに登録しているバッチが違うときに、登録していない台がその回を取ってしまい、
				 * どの台でも走らなくなる
				 */
				if (BatchRegistry.create(batch.className()) == null) {
					Log.error("バッチが登録されていません: %s".formatted(batch.className()));
					return;
				}

				// 忙しい台は少し待ってから取りにいく（空いている台が先に取る。誰も取らなければ自分が取る）
				if (!waitClaimStagger()) {
					return;
				}

				if (claimFire(batch.className(), fireAt)) {
					execute(batch.className(), batch.cron().expression(), false, null);
				}

			});

		}

		return fired;

	}

	// endregion

	// region 走らせる

	/**
	 * cron の回を取りにいく前に、忙しい台だけ少し待つ（2.7.14）
	 *
	 * <p>
	 * <b>回を取った台は譲らない</b>（取った回をほかの台に譲ると、その回はどの台でも走らない）。そのかわり、
	 * <b>取りにいく前に</b>、いま走らせているバッチがほかの台より多い分だけ待つ。どの台にも同じ回の時刻が
	 * {@code tick_interval} 以内に来るので、空いている台が先に {@link #claimFire} で取る。
	 * 空いている台が取らなければ（止まっている・その回の時刻がまだ来ていないなど）、待ったあとで自分が取るので、<b>回は消えない</b>。
	 * </p>
	 *
	 * @return	取りにいってよい場合 = true（待っている間に止められたら false）
	 */
	boolean waitClaimStagger () {

		Duration wait = claimStagger();

		if (wait.isZero()) {
			return true;
		}

		try {
			Thread.sleep(wait.toMillis());
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}

		return !isCancelOrder();

	}

	/**
	 * 忙しい台が待つ時間
	 *
	 * <p>
	 * 生きているバッチ（{@code batch.alive} 以内に心拍のあるもの）を台ごとに数え、
	 * <b>自分の数から、いちばん少ない台の数を引いた分</b>だけ {@code scheduler.claim_stagger} を掛ける（上限 {@link SchedulerConf#MAX_CLAIM_STAGGER}）。
	 * 1本も走らせていない台は表に出てこないので、自分が1本も走らせていなければ待たない。
	 * 数えられなかったときも待たない（回を遅らせない）。
	 * </p>
	 *
	 * @return	待つ時間
	 */
	Duration claimStagger () {

		Duration step = SchedulerConf.claimStagger();

		if (step.isZero()) {
			return Duration.ZERO;
		}

		try {

			DB db = DBUtil.getMainDB();

			List<Data> rows = db.selectList("""
					SELECT
						scheduler_id
						, COUNT(1) AS cnt
					FROM
						batch_execute_info
					WHERE
						updated_at >= %s
					GROUP BY
						scheduler_id
				""".formatted(db.dialect().intervalFromNow("SECOND", true))
				, BatchConf.alive().toSeconds());

			long mine = 0;
			long least = Long.MAX_VALUE;

			for (Data row : rows) {
				long count = row.getLong("cnt");
				least = Math.min(least, count);
				if (schedulerId.equals(row.getStringOptional("scheduler_id"))) {
					mine = count;
				}
			}

			if (mine == 0 || mine <= least) {
				return Duration.ZERO;
			}

			Duration wait = step.multipliedBy(mine - least);

			return wait.compareTo(SchedulerConf.MAX_CLAIM_STAGGER) > 0 ? SchedulerConf.MAX_CLAIM_STAGGER : wait;

		} catch (RuntimeException ex) {

			Log.error(ex, "スケジューラ: ほかの台の忙しさを数えられませんでした（待たずに取りにいきます）");
			return Duration.ZERO;

		}

	}

	/**
	 * cron のこの回を、この台が走らせてよいか（D-300 / D-301）
	 *
	 * <p>
	 * <b>複数台で動かすと、どの台にも同じ回の時刻が来る。</b>2.5.7 までは「いま走っている数」（同時実行数）だけで止めていたので、
	 * <b>ほかの台より先に終わったバッチは、時刻が少し遅れて来た台（確かめる間隔や時計のずれ）でもう一度走っていた</b>。
	 * </p>
	 *
	 * <p>
	 * <b>1回で走らせる数を、同時実行数（{@code allow_concurrent_execution}）までにする。</b>
	 * {@code batch_master} の {@code last_fired_at}（最後の回）と {@code fire_count}（その回で走らせた数）を
	 * 1本の UPDATE で進め、進められた台だけが走らせる。新しい回なら数え直し、同じ回なら同時実行数に達するまで足す。
	 * 時計が遅れている台は、もう進んだ値より小さい回を書こうとするので取れない。
	 * 同時実行数が 0（上限なし）なら数えない（どの台でも走らせる）。
	 * </p>
	 *
	 * @param className	クラス名
	 * @param fireAt	この回の時刻（エポック秒）
	 * @return	走らせてよい場合 = true
	 */
	boolean claimFire (String className, long fireAt) {

		try {

			DB db = DBUtil.getMainDB();

			int allowCount = db.select(
					"SELECT allow_concurrent_execution FROM batch_master WHERE class_name = ?", className)
				.map(row -> row.getInt("allow_concurrent_execution"))
				.orElse(1);

			if (allowCount <= 0) {
				return true;
			}

			/*
			 * fire_count を先に書く。MySQL は SET を左から順に評価し、右の式で左の新しい値を見るので、
			 * last_fired_at を先に書くと「新しい回か」の判定が変わる（PostgreSQL はどの式も古い値を見る）
			 */
			int updated = db.update("""
					UPDATE batch_master SET
						fire_count = CASE WHEN last_fired_at IS NULL OR last_fired_at < ? THEN 1 ELSE fire_count + 1 END
						, last_fired_at = ?
					WHERE
						class_name = ?
						AND (
							last_fired_at IS NULL
							OR last_fired_at < ?
							OR (last_fired_at = ? AND fire_count < ?)
						)
				"""
				, fireAt
				, fireAt
				, className
				, fireAt
				, fireAt
				, allowCount);

			if (updated == 0) {
				Log.info("スケジューラ: この回はほかの台で同時実行数（%d）まで走らせました: %s / %d".formatted(allowCount, className, fireAt));
			}

			return updated == 1;

		} catch (Exception ex) {

			// 取れたか分からないときは走らせない（走らせて多くなるより、1回抜けるほうが気づける）
			Log.error(ex, "スケジューラ: この回を走らせてよいか確かめられませんでした: %s".formatted(className));
			return false;

		}

	}

	/**
	 * バッチを走らせる（管理画面などから）
	 *
	 * @param className	クラス名
	 * @return	受け付けた場合 = true
	 */
	public boolean runBatch (String className) {

		if (stopping || CURRENT.get() != this) {
			return false;
		}

		if (BatchRegistry.create(className) == null) {
			Log.error("バッチが登録されていません: %s".formatted(className));
			return false;
		}

		runLogged(executeThreads(), className, () -> execute(className, null, true, null));

		return true;

	}

	/**
	 * 履歴と同じ引数でもう一度走らせる
	 *
	 * @param batchId	バッチ履歴ID
	 * @return	受け付けた場合 = true
	 */
	public boolean reRunBatch (long batchId) {

		if (stopping || CURRENT.get() != this) {
			return false;
		}

		Data history = DBUtil.getMainDB().select(
			"SELECT class_name, execute_info FROM batch_history WHERE id = ?", batchId).orElse(null);

		if (history == null) {
			Log.error("バッチ履歴がありません: id=%d".formatted(batchId));
			return false;
		}

		String className = history.getStringOptional("class_name");

		if (BatchRegistry.create(className) == null) {
			Log.error("バッチが登録されていません: %s".formatted(className));
			return false;
		}

		/*
		 * 引数は execute_info の中にある。
		 * 移送元は履歴の行から "args" 列を読もうとしていたが、そんな列は無い。
		 * いつも空の引数でやり直していた。
		 */
		Data executeInfo = history.findData("execute_info").orElseGet(Data::new);

		runLogged(executeThreads(), className, () -> execute(className, null, true, executeInfo));

		return true;

	}

	/**
	 * 走らせる
	 *
	 * @param className		クラス名
	 * @param cron			cron（無ければ null）
	 * @param force			マスタの状態を無視するか
	 * @param executeInfo	やり直しの元になる実行情報（無ければ null）
	 */
	private void execute (String className, String cron, boolean force, Data executeInfo) {

		AbstractBatch batch = BatchRegistry.create(className);

		if (batch == null) {
			Log.error("バッチが登録されていません: %s".formatted(className));
			return;
		}

		BatchArgs args = new BatchArgs();

		args.env(Conf.env());
		args.className(className);
		args.fromScheduler(true);
		args.schedulerId(schedulerId);
		args.cron(cron);
		args.forceExecute(force);

		if (executeInfo != null) {
			args.cliArgs(executeInfo.findData("args").orElseGet(Data::new));
			Data settings = executeInfo.findData("settings").orElseGet(Data::new);
			args.settings(settings.isEmpty() ? null : settings);
		}

		BatchResult result = batch.run(args, this);

		if (result.isSkipped()) {
			Log.info("スケジューラ: バッチを実行しませんでした: %s / %s".formatted(className, result));
		}

	}

	// endregion

	/**
	 * {@inheritDoc}
	 */
	@Override
	public boolean isCancelOrder () {

		return stopping || stopped;

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void doCancel () {

		stopping = true;

	}

	/**
	 * cron つきのバッチ
	 *
	 * @param className	クラス名
	 * @param cron		cron
	 */
	record ScheduledBatch (String className, CronSchedule cron) {}

}
