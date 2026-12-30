package io.jimble.mq;

import io.jimble.core.context.MqContext;
import io.jimble.core.lifecycle.CancelOrderNotify;
import io.jimble.db.DB;
import io.jimble.db.DBSource;
import io.jimble.db.Tx;
import io.jimble.db.DBUtil;
import io.jimble.mq.status.MqExecuteType;
import io.jimble.mq.status.MqStatus;
import io.jimble.core.trace.Span;
import io.jimble.core.trace.SpanKind;
import io.jimble.core.trace.Tracing;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import io.jimble.util.metrics.Metrics;
import io.jimble.util.thread.SleepManager;
import io.jimble.util.thread.VirtualThreadManager;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;

/**
 * DB をキューにした MQ（要件 F-M-01〜08）
 *
 * <pre>
 * MqQueue queue = new MqQueue("mq_main");
 *
 * // 起動時
 * queue.install();
 * MqRegistry.add(SendMailExecutor::new);
 *
 * // バッチとして回す
 * queue.start(cancelOrderNotify);
 * </pre>
 *
 * <p>
 * <b>DB キュー方式だけを実装する</b>（要件 F-M-06）。
 * 差し替えのためのインターフェースは作らない（原則4）。
 * </p>
 *
 * <h2>拾い方</h2>
 * <p>
 * 実行種別（{@link MqExecuteType}）ごとにワーカーを立てる。
 * <b>DB から取るのはキューごとに1本の取り出し役</b>で、{@code SELECT ... FOR UPDATE SKIP LOCKED} で
 * <b>手の空いているワーカーの数だけまとめて取り</b>、その場で渡す（ワーカーは待っている間 DB を触らない）。
 * <b>複数のプロセスが同時に回してもよい。</b>
 * </p>
 *
 * <p>
 * かつては<b>1回の取り出しで1件</b>だった（D-295）。1件ごとにトランザクションを張って DB と5回やり取りするので、
 * 取り出し役1本が上限になり、<b>ワーカーを何本に増やしても秒あたりの件数が増えなかった</b>
 * （手元の Mac で MySQL は約 550 件/秒、PostgreSQL は約 1,200〜1,400 件/秒で頭打ち）。
 * まとめて取るようにして、32 本で MySQL 約 5,000 件/秒・PostgreSQL 約 8,800 件/秒になった（{@code jimble-load/mq-load.sh}）。
 * </p>
 *
 * <p>
 * かつては<b>ワーカーが1本ずつ自分で DB を見ていた</b>。何もしていないときでも、ワーカーの数だけ
 * 定期的に接続を借りるので、DB の応答が数秒遅れると<b>ワーカーの数だけ接続が同時に埋まった</b>。
 * </p>
 *
 * <p>
 * <b>先読みはしない</b>（D-35）。取り出し役が取るのは、<b>待っているワーカーがいるときに、その人数ぶんだけ</b>で、
 * 取った行はすぐに渡す。止めるときに手元に溜まった行が残ることはない。
 * </p>
 *
 * <h2>移送元から直したところ</h2>
 * <ol>
 *   <li><b>Executor が投げた例外を受けていなかった。</b>
 *       ワーカーのループは {@code while (!cancel) { ... executor.execute(db, data) ... }} で、
 *       例外はそのままループの外へ抜ける。
 *       <b>そのワーカースレッドが静かに死に、拾われた行は {@code running} のまま残る。</b>
 *       スレッドが1本ずつ減っていって、最後は何も処理されなくなる</li>
 *   <li><b>リトライが無かった</b>（要件 F-M-04）。{@code error} にした行は
 *       二度と拾われない（拾うのは {@code waiting} だけ）。
 *       リトライ回数・間隔・デッドレターを入れた</li>
 *   <li><b>迷子の行を戻す仕組みが無かった。</b>
 *       プロセスが落ちれば {@code running} のまま永久に残る。
 *       {@link #recoverStale()} で戻す</li>
 *   <li><b>停止時に、先読みしてメモリに持っていた行を戻す SQL が壊れていた</b>
 *       （{@code UPDATE `%s`} の {@code %s} が置換されていなかった）。
 *       <b>止めるたびに、先読み済みの行が {@code queuing} のまま取り残されていた。</b>
 *       先読みそのものをやめた（4章の D-35）</li>
 *   <li>知らないキーの行を {@code error} にして放置していた。
 *       <b>キーが登録されていないなら何度やっても同じ</b>なので、
 *       すぐ {@code dead} にして理由を残す</li>
 * </ol>
 */
public final class MqQueue {

	/** 1回の取り出しで取る件数の上限（スレッド数を大きくしても、IN 句をむやみに長くしない） */
	static final int MAX_CLAIM = 100;

	/* テーブル名 */
	private final String queueName;

	/* 主のデータソースだけに置くか */
	private final boolean mainOnly;

	/* 落ちているデータソースを、しばらくあけてから見直す（取り出し役・迷子の戻し・件数の数えで分け合う） */
	private final DataSourceBackoff backoff;

	/**
	 * コンストラクタ
	 *
	 * @param queueName	テーブル名
	 */
	public MqQueue (String queueName) {

		this(queueName, false);

	}

	private MqQueue (String queueName, boolean mainOnly) {

		this.queueName = queueName;
		this.mainOnly = mainOnly;
		this.backoff = new DataSourceBackoff(queueName);

	}

	/**
	 * 主のデータソースだけに置くキュー
	 *
	 * <p>
	 * スケジューラのキューのように、<b>主の DB の表（batch_master など）と組で動くもの</b>に使う。
	 * {@code db.<名前>.mq} や {@code mq.queues.<キュー名>.data_sources} にかかわらず、主だけに表を作り、主だけから取り出す。
	 * </p>
	 *
	 * @param queueName	テーブル名
	 * @return	キュー
	 * @since 2.7.8
	 */
	public static MqQueue mainOnly (String queueName) {

		return new MqQueue(queueName, true);

	}

	/**
	 * 主のデータソースだけに置くキューか
	 *
	 * @return	主だけの場合 = true
	 * @since 2.7.8
	 */
	public boolean isMainOnly () {

		return mainOnly;

	}

	/**
	 * このキューを置くデータソース（名前の順）
	 *
	 * <p>
	 * 表を作る・取り出す・迷子を戻す・件数を数えるのは、どれもここで決めたデータソースだけ。
	 * </p>
	 *
	 * <ul>
	 * <li>{@link #mainOnly(String)} のキューは主だけ</li>
	 * <li>それ以外は {@code db.<名前>.mq = true}（既定）のもののうち、{@code mq.queues.<キュー名>.data_sources} を書いていればその中のもの</li>
	 * </ul>
	 *
	 * @return	データソース
	 * @throws MqException	{@code data_sources} に知らない名前がある場合
	 * @since 2.7.8
	 */
	public List<DBSource> dataSources () {

		if (mainOnly) {
			return List.of(DBUtil.getMainDataSource());
		}

		List<String> configured = MqConf.dataSources(queueName);
		List<DBSource> all = DBUtil.getDataSourceList();

		for (String name : configured) {
			if (all.stream().noneMatch(source -> source.name().equals(name))) {
				throw new MqException("mq.queues.%s.data_sources の %s は、データソースにありません（db.<名前>）".formatted(queueName, name));
			}
		}

		return all.stream()
			.filter(source -> isTarget(source, configured))
			.sorted(Comparator.comparing(DBSource::name))
			.toList();

	}

	/**
	 * そのデータソースに、このキューの名前のキューを置くか（積むときの確かめ）
	 *
	 * @param queueName	キュー名
	 * @param source	データソース
	 * @return	置く場合 = true
	 */
	static boolean isTarget (String queueName, DBSource source) {

		return isTarget(source, MqConf.dataSources(queueName));

	}

	private static boolean isTarget (DBSource source, List<String> configured) {

		return source.conf().mq() && (configured.isEmpty() || configured.contains(source.name()));

	}

	/**
	 * テーブル名
	 *
	 * @return	テーブル名
	 */
	public String queueName () {

		return queueName;

	}

	/**
	 * テーブルを作る
	 */
	public void install () {

		for (DBSource source : dataSources()) {
			MqTables.install(DBUtil.getDB(source), queueName);
		}

	}

	// region 起動

	/**
	 * ワーカーを回す（終わるまで待つ）
	 *
	 * @param cancelOrderNotify	中断通知
	 * @throws io.jimble.util.thread.TaskFailedException	ワーカーか取り出し役が、想定外の例外で終わっていた（3.6.0。それまでは正常に戻っていた）
	 */
	public void start (CancelOrderNotify cancelOrderNotify) {

		VirtualThreadManager manager = startNoWait(cancelOrderNotify);

		if (manager != null) {
			// 割り込まれても処理中のものは取り消さずに待ち、終わってから成否を確かめる
			manager.waitThread();
			manager.joinOrThrow(Duration.ZERO);
		}

	}

	/**
	 * ワーカーを回す（待たない）
	 *
	 * @param cancelOrderNotify	中断通知
	 * @return	スレッド管理（登録が無ければ null）
	 */
	public VirtualThreadManager startNoWait (CancelOrderNotify cancelOrderNotify) {

		List<MqExecuteType> types = MqRegistry.executeTypes(queueName);

		if (types.isEmpty()) {
			Log.warn("MQ に Executor が登録されていません: %s".formatted(queueName));
			return null;
		}

		recoverStale();

		VirtualThreadManager manager = new VirtualThreadManager();

		Map<MqExecuteType, Handoff> handoffs = new LinkedHashMap<>();

		// ワーカーの手が空いたら取り出し役を起こす（実行種別をまたいで1つ）
		Semaphore wake = new Semaphore(0);

		for (MqExecuteType type : types) {

			int threadCount = MqConf.threadCount(type);

			Log.info("MQ ワーカーを起動します: %s / %s / %d スレッド"
				.formatted(queueName, type.name(), threadCount));

			Handoff handoff = new Handoff(wake);
			handoffs.put(type, handoff);

			for (int i = 0; i < threadCount; i++) {
				String name = "jimble-mq-%s-%s-%d".formatted(queueName, type.name(), i);
				manager.execute(() -> {
					Thread.currentThread().setName(name);
					worker(handoff, cancelOrderNotify);
				});
			}

		}

		manager.execute(() -> {
			Thread.currentThread().setName(pollerName(queueName));
			poller(handoffs, wake, cancelOrderNotify);
		});

		Duration recoverInterval = MqConf.recoverInterval();

		if (!recoverInterval.isZero() && !recoverInterval.isNegative()) {
			manager.execute(() -> {
				Thread.currentThread().setName("jimble-mq-recover-" + queueName);
				recoverer(recoverInterval, cancelOrderNotify);
			});
		}

		return manager;

	}

	/**
	 * 処理中のまま残った行を、回している間も周期的に戻す（{@code mq.recover_interval}。2.7.8）
	 *
	 * <p>
	 * かつて {@link #recoverStale()} を呼ぶのは、キューを起動するときの1回だけだった。
	 * プロセスが落ちて {@code mq.stale} より早く立ち上がり直すと、そのときの行はまだ古くなっておらず戻らない。
	 * 何台かで回していれば、ほかの台はもう起動済みなので戻さない。<b>次にキューを起動し直すまで、誰も処理しなかった。</b>
	 * </p>
	 *
	 * <p>
	 * 何台かが同時に呼んでも、1行ずつ拾ったときと同じ状態のときだけ書き換えるので、二重には数えない。
	 * 戻せなかったときはログを出して続ける（次の周でまた試す）。
	 * </p>
	 *
	 * @param interval			間隔
	 * @param cancelOrderNotify	中断通知
	 */
	private void recoverer (Duration interval, CancelOrderNotify cancelOrderNotify) {

		long next = System.currentTimeMillis() + interval.toMillis();

		while (!cancelOrderNotify.isCancelOrder()) {

			long wait = next - System.currentTimeMillis();

			if (wait > 0) {
				// 止められたらすぐ抜けられるよう、短く刻んで眠る
				try {
					Thread.sleep(Math.min(wait, RECOVER_CHECK.toMillis()));
				} catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					return;
				}
				continue;
			}

			next = System.currentTimeMillis() + interval.toMillis();

			try {
				recoverStale();
			} catch (RuntimeException ex) {
				Log.error(ex, "MQ の迷子を戻せませんでした（次の周でまた試します）: %s".formatted(queueName));
			}

		}

	}

	/** 戻す処理が、止められたかを確かめる間隔 */
	private static final Duration RECOVER_CHECK = Duration.ofMillis(200);

	/**
	 * 取り出し役のスレッドの名前
	 *
	 * @param queueName	キューの名前
	 * @return	名前
	 */
	static String pollerName (String queueName) {

		return "jimble-mq-poll-" + queueName;

	}

	/**
	 * 複数のキューをまとめて回す
	 *
	 * <p>
	 * 1つが回らなくても、ほかは中断されるまで回し続ける。回らなかったものはその場でログに出し、
	 * 全部終わってから例外にする（3.6.0。それまでは正常に戻っていた）。
	 * </p>
	 *
	 * @param cancelOrderNotify	中断通知
	 * @param queues			キュー
	 * @throws io.jimble.util.thread.TaskFailedException	回らなかったキューがあった
	 */
	public static void startAll (CancelOrderNotify cancelOrderNotify, MqQueue...queues) {

		if (queues == null || queues.length == 0) {
			return;
		}

		VirtualThreadManager manager = new VirtualThreadManager();

		for (MqQueue queue : queues) {
			manager.execute(() -> {
				try {
					queue.start(cancelOrderNotify);
				} catch (RuntimeException | Error ex) {
					Log.error(ex, "MQ を回せませんでした: %s".formatted(queue.queueName()));
					throw ex;
				}
			});
		}

		manager.waitThread();
		manager.joinOrThrow(Duration.ZERO);

	}

	// endregion

	// region 迷子の行を戻す

	/**
	 * 落ちたプロセスが残した行を {@code waiting} に戻す
	 *
	 * <p>
	 * <b>移送元にはこれが無かった。</b>処理中にプロセスが落ちると
	 * {@code running} のまま永久に残り、誰も拾わない。
	 * </p>
	 *
	 * <p>
	 * 戻した行は<b>もう一度</b>処理される。要件 F-M-05（二重処理されうる前提）の出どころの1つ。
	 * </p>

	 * <p>
	 * 戻すのも1回のリトライと数える。{@link MqExecutor#maxRetry()} を使い切った行は、戻さずに {@code dead} にする。
	 * </p>
	 *
	 * <p>
	 * <b>落ちているデータソースは飛ばし、ほかのデータソースを戻す</b>（2.7.9。ログに出す）。
	 * それまでは例外を投げたので、キューを起動するときに 1 つ落ちていると、キューが起動しなかった。
	 * </p>
	 *
	 * @return	戻した件数（{@code dead} にしたものは数えない）
	 */
	public int recoverStale () {

		int total = 0;

		for (DBSource source : dataSources()) {

			long now = System.currentTimeMillis();

			// 落ちているデータソースは飛ばし、ほかのデータソースを戻す（2.7.9）
			if (!backoff.isAvailable(source.name(), now)) {
				continue;
			}

			try {
				total += recoverStale(source);
				backoff.succeeded(source.name());
			} catch (RuntimeException ex) {
				backoff.failed(source.name(), now, "迷子の戻し", ex);
			}

		}

		return total;

	}

	/**
	 * 1 つのデータソースの迷子を戻す
	 *
	 * @param source	データソース
	 * @return	戻した件数（{@code dead} にしたものは数えない）
	 */
	private int recoverStale (DBSource source) {

		DB db = DBUtil.getDB(source);

		String table = db.dialect().identifier(queueName);
		String stale = db.dialect().intervalFromNow("SECOND", true);
		long staleSeconds = MqConf.stale().toSeconds();

		/*
		 * <b>戻すたびに retry_count を数え、上限を超えたら dead にする</b>（D-250）。
		 * かつては数えずに waiting へ戻すだけだったので、<b>処理するたびにプロセスを落とす行</b>
		 * （メモリを使い切らせる大きな data など）は、戻されては落とし、を際限なく繰り返した。
		 * 1行ずつ、拾ったときと同じ状態（running・同じ retry_count・古いまま）のときだけ書き換えるので、
		 * 何台かで同時に呼んでも二重には数えない
		 */
		List<Data> rows = db.selectList("""
				SELECT
					id, mq_key, retry_count
				FROM
					%s
				WHERE
					status = ?
					AND updated_at < %s
			""".formatted(table, stale)
			, MqStatus.running.name()
			, staleSeconds);

		int count = 0;

		for (Data row : rows) {

			long id = row.getLong("id");
			int retryCount = row.getInt("retry_count");
			MqExecutor executor = MqRegistry.create(queueName, row.getStringOptional("mq_key"));
			int maxRetry = executor == null ? 0 : executor.maxRetry();
			boolean dead = retryCount >= maxRetry;

			int updated = db.update("""
					UPDATE %s SET
						status = ?
						, retry_count = ?
						, log_info = ?
						, updated_at = NOW()
					WHERE
						id = ?
						AND status = ?
						AND retry_count = ?
						AND updated_at < %s
				""".formatted(table, stale)
				, dead ? MqStatus.dead.name() : MqStatus.waiting.name()
				, dead ? retryCount : retryCount + 1
				, new Data().putData("reason", "running のまま止まっていました（処理中にプロセスが落ちた）")
				, id
				, MqStatus.running.name()
				, retryCount
				, staleSeconds);

			if (updated == 0) {
				continue;
			}

			if (dead) {
				Log.error("MQ の迷子をあきらめました: %s / id=%d / %d 回目".formatted(queueName, id, retryCount + 1));
			} else {
				count++;
			}

		}

		if (count > 0) {
			Log.warn("MQ の迷子を戻しました: %s / %d 件".formatted(queueName, count));
			MqHints.mark(queueName, source.name());
		}

		return count;

	}

	/**
	 * まだ処理されていない件数（要件 NF-O-04）
	 *
	 * <p>
	 * <b>呼ぶたびに SQL を1本打つ。</b>だから jimble は<b>これを勝手にメトリクスへ登録しない</b>——
	 * {@code Metrics.snapshot()} が DB を触ると、<b>DB が詰まっているときに限ってメトリクスも取れなくなる</b>。
	 * いちばん見たいときに見えないのでは意味がない（原則5）。
	 * </p>
	 *
	 * <p>
	 * 滞留数を見たいなら、<b>アプリが承知のうえで登録する</b>：
	 * </p>
	 *
	 * <pre>{@code
	 * Metrics.gauge("mq.notice.pending", () -> noticeQueue.pendingCount());
	 * }</pre>
	 *
	 * <p>
	 * SQL を打ちたくないなら、{@code mq.<キュー名>.received} と
	 * {@code mq.<キュー名>.completed} の差でおおよそは分かる（こちらは常に数えている）。
	 * </p>
	 *
	 * <p>
	 * <b>落ちているデータソースは数えずに飛ばす</b>（2.7.9。ログに出す）。それまでは例外を投げたので、
	 * 1 つ落ちただけで、ほかのデータソースの分も含めて滞留数が取れなくなった。
	 * </p>
	 *
	 * @return	待っている件数（落ちているデータソースの分は入らない）
	 */
	public long pendingCount () {

		long total = 0;

		for (DBSource source : dataSources()) {

			long now = System.currentTimeMillis();

			/*
			 * 落ちているデータソースは数えずに飛ばし、ほかのデータソースの分を返す（2.7.9）。
			 * 1 つ落ちただけで滞留数のメトリクスが取れなくなると、いちばん見たいときに見えない。
			 * 落ちていることはログ（と DBUtil.healthCheckAll()）で分かる
			 */
			if (!backoff.isAvailable(source.name(), now)) {
				continue;
			}

			try (DB db = DBUtil.getDB(source)) {
				total += db.select("SELECT count(*) AS pending FROM %s WHERE status = ?"
					.formatted(db.dialect().identifier(queueName))
					, MqStatus.waiting.name()).map(row -> row.getLong("pending")).orElse(0L);
				backoff.succeeded(source.name());
			} catch (RuntimeException ex) {
				backoff.failed(source.name(), now, "件数の数え", ex);
			}

		}

		return total;

	}

	// endregion

	// region ワーカー

	/**
	 * 取り出し役から、手の空いたワーカーへ渡す口（実行種別ごとに1つ）
	 *
	 * <p>
	 * <b>{@code idle} の許可 = 待っているワーカーの数。</b>ワーカーは待つ前に1つ足し、取り出し役は取る前にあるだけ引く。
	 * 引けた数までしか DB から取らないので、<b>待っている人がいないのに取ることはない</b>（先読みしない）。
	 * 取れなかった分は許可を戻す。
	 * </p>
	 */
	private static final class Handoff {

		/* 待っているワーカーの数 */
		final Semaphore idle = new Semaphore(0);

		/* 渡すところ（溜めない） */
		final SynchronousQueue<Claimed> queue = new SynchronousQueue<>();

		/* 取り出し役を起こす（全種別で共有） */
		final Semaphore wake;

		Handoff (Semaphore wake) {
			this.wake = wake;
		}

		/**
		 * 待っているワーカーの数だけ許可を引く（上限 {@link MqQueue#MAX_CLAIM}）
		 *
		 * @return	引いた数
		 */
		int acquireIdle () {

			int count = idle.drainPermits();

			if (count > MAX_CLAIM) {
				idle.release(count - MAX_CLAIM);
				return MAX_CLAIM;
			}

			return count;

		}

	}

	/**
	 * 取った1件
	 *
	 * @param db	取った DB
	 * @param row	行
	 */
	private record Claimed (DB db, Data row) {}

	/**
	 * 取り出し役のループ（キューごとに1本）
	 *
	 * @param handoffs			実行種別ごとの渡す口
	 * @param wake				ワーカーの手が空いたら許可が増えるもの
	 * @param cancelOrderNotify	中断通知
	 */
	private void poller (Map<MqExecuteType, Handoff> handoffs, Semaphore wake, CancelOrderNotify cancelOrderNotify) {

		SleepManager sleepManager = new SleepManager(MqConf.pollMin().toMillis(), MqConf.pollMax().toMillis());

		// 直前に行を取ったデータソース（次の周は、この次から見始める）
		String lastClaimed = null;

		// 仕事のある印（mq.hint）。off ならこれまでどおり毎周すべてを見る
		Targets targets = new Targets(queueName, MqConf.hint());

		if (targets.hint != MqConf.Hint.off) {
			MqHints.register(queueName, wake);
		}

		try {

			while (!cancelOrderNotify.isCancelOrder()) {
				try {

					// ここから先で手が空いた分だけ、次の起こしになる
					wake.drainPermits();

					boolean found = false;
					boolean anyIdle = false;

					/*
					 * このキューを置いたデータソースだけを見る（db.<名前>.mq・mq.queues.<キュー名>.data_sources）。
					 *
					 * <b>直前に行を取ったデータソースの次から見る</b>（2.7.8）。
					 * かつては毎周同じ順に見て、手の空いたワーカーの数を使い切ったら抜けていたので、
					 * 前のデータソースに行が溜まり続けると、<b>後ろのデータソースの行は、前が空になるまで取り出されなかった</b>。
					 * 周の数でずらすのでは足りない。ワーカーが手を空けるたびに「取る周」と「全員が処理中の周」が交互に来るので、
					 * 取る周がいつも同じデータソースから始まる。データソースが1つなら、これまでと同じ。
					 *
					 * mq.hint を使うときは、印の付いたもの・まだ残っていそうなもの・sweep_interval ごとの全部、だけを見る（Targets）
					 */
					List<DBSource> sources = startAfter(targets.next(dataSources(), System.currentTimeMillis()), lastClaimed);

					for (Map.Entry<MqExecuteType, Handoff> entry : handoffs.entrySet()) {

						Handoff handoff = entry.getValue();

						for (DBSource source : sources) {

							long now = System.currentTimeMillis();

							// 落ちているデータソースは、見直す時刻まで飛ばす（ほかのデータソースを待たせない。2.7.9）
							if (!backoff.isAvailable(source.name(), now)) {
								continue;
							}

							// 待っているワーカーがいなければ、DB を見にいかない
							int want = handoff.acquireIdle();

							if (want == 0) {
								break;
							}

							anyIdle = true;

							List<Data> rows;

							try {
								rows = claim(DBUtil.getDB(source), entry.getKey(), want);
								backoff.succeeded(source.name());
							} catch (RuntimeException ex) {
								/*
								 * <b>そのデータソースだけを飛ばし、取り出し役は続ける</b>（2.7.9）。
								 * required = true のデータソースでも、取り出し役を終わらせない（ほかの DB の行が止まる）
								 */
								handoff.idle.release(want);
								backoff.failed(source.name(), now, "取り出し", ex);
								continue;
							}

							if (rows.size() < want) {
								handoff.idle.release(want - rows.size());
							}

							// 欲しいだけ取れたなら、まだ残っているかもしれない（印が無くても次の周も見る）
							targets.claimed(source.name(), rows.size() >= want);

							if (rows.isEmpty()) {
								continue;
							}

							found = true;
							lastClaimed = source.name();

							/*
							 * <b>必ず渡し切る。</b>許可を引いた数だけ、待っているワーカーがいる。
							 * 取った行を捨てると running のまま残る（stale で戻るまで誰も処理しない）。
							 *
							 * <b>{@link DB} は1件ごとに作り直す。</b>DB は握っている接続をフィールドに持つので、
							 * 1つを何本ものワーカーで使うと接続を取り合い、プールへ戻らなくなる（D-295）
							 */
							for (Data row : rows) {
								putUninterruptibly(handoff.queue, new Claimed(DBUtil.getDB(source), row));
							}

						}

					}

					if (found) {
						// 取れた。続けて見る（取れる限り、待たずに回す）
						sleepManager.reset();
					} else if (!anyIdle) {
						/*
						 * 全員が処理中。DB は見ずに、<b>誰かの手が空くまで待つ</b>（D-295）。
						 * かつては poll_min（10ms）だけ眠っていたので、眠り始めた直後に手が空いたワーカーは
						 * 最大 10ms 何もせずに待たされた。数 ms で終わる処理を少ないスレッドで回すと、
						 * 処理しているより待っている時間のほうが長かった（2本・5ms の処理で約 130 件/秒。起こすようにして約 240 件/秒）
						 */
						sleepManager.sleepMax(wake);
					} else {
						/*
						 * 手は空いているが、キューが空。だんだん間隔を伸ばす。
						 * <b>ほかの種別のワーカーの手が空いたら、そこで起きる</b>（その種別にはまだ溜まっているかもしれない）
						 */
						sleepManager.sleep(wake);
					}

				} catch (RuntimeException ex) {

					/*
					 * <b>周で思いがけない失敗があっても、取り出し役は終わらせない</b>（2.7.9）。
					 * 終わると、プロセスを起動し直すまで、このキューは全部のデータソースで取り出されない
					 */
					Log.error(ex, "MQ の取り出し役で失敗しました。少し待って続けます: %s".formatted(queueName));
					sleepManager.sleepMax(wake);

				}

			}

		} finally {
			if (targets.hint != MqConf.Hint.off) {
				MqHints.unregister(queueName, wake);
			}
		}

	}

	/**
	 * ワーカーのループ
	 *
	 * @param handoff			渡す口
	 * @param cancelOrderNotify	中断通知
	 */
	private void worker (Handoff handoff, CancelOrderNotify cancelOrderNotify) {

		// 1件処理し終えたら、次に待つときに取り出し役を起こす
		boolean worked = false;

		while (true) {

			Claimed claimed = await(handoff, worked);

			worked = false;

			if (claimed == null) {

				if (cancelOrderNotify.isCancelOrder()) {
					return;
				}

				continue;

			}

			/*
			 * ここで受け切る。移送元は受けていなかったので、
			 * Executor が投げた例外でワーカースレッドが静かに死んでいた。
			 */
			try {
				handle(claimed.db(), claimed.row(), cancelOrderNotify);
			} catch (Throwable ex) {
				Log.error(ex, "MQ の処理で想定外の例外: %s / id=%d".formatted(queueName, claimed.row().getLong("id")));
				failOrLeave(claimed, ex);
			}

			worked = true;

		}

	}

	/**
	 * 失敗を行に書く。書けなくても、ワーカーは終わらせない（D-317）
	 *
	 * <p>
	 * 処理が DB の都合で落ちたときは、失敗を書く UPDATE も落ちやすい。その例外が外へ抜けると
	 * <b>ワーカーが1本ずつ黙って減り</b>、起動し直すまで戻らなかった。行は {@code running} のまま残るので、
	 * {@code mq.stale} のあとに戻る。
	 * </p>
	 *
	 * @param claimed	処理していたもの
	 * @param cause		処理の失敗
	 */
	private void failOrLeave (Claimed claimed, Throwable cause) {

		try {
			fail(claimed.db(), claimed.row(), cause);
		} catch (RuntimeException ex) {
			Log.error(ex, "MQ の失敗を書けませんでした（mq.stale のあとに戻します）: %s / id=%d"
				.formatted(queueName, claimed.row().getLong("id")));
		}

	}

	/**
	 * 1件渡されるのを待つ
	 *
	 * <p>
	 * 待つ前に許可を1つ足す。しばらく来なければ許可を引いて抜ける（中断を見るため）。
	 * <b>引けなかったら、取り出し役がいま取りにいっている</b>——渡されるか、許可が戻されるまで待ち直す。
	 * ここで諦めて抜けると、取り出し役が渡そうとした行を誰も受け取らない。
	 * </p>
	 *
	 * <p>
	 * <b>処理し終えて戻ってきたときだけ、取り出し役を起こす</b>（D-295）。許可を足したあとで起こすので、
	 * 起きた取り出し役からは、この1人が必ず見える。
	 * 何も来ずに待ち直すときは起こさない（キューが空のときに、取り出し役の間隔を縮めてしまう）。
	 * </p>
	 *
	 * @param handoff		渡す口
	 * @param wakePoller	取り出し役を起こす場合 = true
	 * @return	渡された1件（しばらく来なければ null）
	 */
	private static Claimed await (Handoff handoff, boolean wakePoller) {

		handoff.idle.release();

		if (wakePoller) {
			handoff.wake.release();
		}

		while (true) {

			try {

				Claimed claimed = handoff.queue.poll(200, TimeUnit.MILLISECONDS);

				if (claimed != null) {
					return claimed;
				}

			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}

			if (handoff.idle.tryAcquire()) {
				return null;
			}

		}

	}

	/**
	 * 割り込まれても渡し切る
	 *
	 * @param queue		渡すところ
	 * @param claimed	渡すもの
	 */
	private static void putUninterruptibly (SynchronousQueue<Claimed> queue, Claimed claimed) {

		boolean interrupted = false;

		while (true) {
			try {
				queue.put(claimed);
				break;
			} catch (InterruptedException ex) {
				interrupted = true;
			}
		}

		if (interrupted) {
			Thread.currentThread().interrupt();
		}

	}

	/**
	 * その周に見に行くデータソースを決める（取り出し役ごとに1つ）
	 *
	 * <p>
	 * {@code mq.hint} が off か、データソースが1つなら、毎周すべて（これまでどおり）。
	 * そうでなければ、次のものだけを見る。
	 * </p>
	 *
	 * <ul>
	 * <li>印の付いたデータソース（印を見てから {@link MqHints#WATCH} の間）</li>
	 * <li>直前の周で、欲しいだけ取れたデータソース（まだ残っているかもしれない）</li>
	 * <li>{@code mq.sweep_interval} ごとの周は、すべて（印の無い行を拾う）</li>
	 * </ul>
	 */
	static final class Targets {

		/* キュー名 */
		private final String queueName;

		/* 印の置き場 */
		final MqConf.Hint hint;

		/* 次にすべてを回る時刻 */
		private long nextSweep = 0;

		/* 次に Redis の印を読む時刻（毎周は読まない） */
		private long nextRemote = 0;

		/* まだ残っているかもしれないデータソース */
		private final Set<String> busy = new HashSet<>();

		/* 印の付いたデータソース → 見続ける時刻 */
		private final Map<String, Long> watching = new HashMap<>();

		Targets (String queueName, MqConf.Hint hint) {

			this.queueName = queueName;
			this.hint = hint;

		}

		/**
		 * その周に見に行くデータソース
		 *
		 * @param all	このキューを置いたデータソース（名前の順）
		 * @param now	いま（ミリ秒）
		 * @return	見に行くデータソース（名前の順）
		 */
		List<DBSource> next (List<DBSource> all, long now) {

			if (hint == MqConf.Hint.off || all.size() <= 1) {
				return all;
			}

			boolean remote = hint == MqConf.Hint.redis && now >= nextRemote;
			if (remote) {
				nextRemote = now + MqConf.pollMin().toMillis();
			}

			for (String name : MqHints.take(queueName, now, remote)) {
				watching.put(name, now + MqHints.WATCH.toMillis());
			}
			watching.values().removeIf(until -> until < now);

			if (now >= nextSweep) {
				nextSweep = now + MqConf.sweepInterval().toMillis();
				return all;
			}

			List<DBSource> targets = new ArrayList<>();
			for (DBSource source : all) {
				if (busy.contains(source.name()) || watching.containsKey(source.name())) {
					targets.add(source);
				}
			}

			return targets;

		}

		/**
		 * 取った結果を覚える
		 *
		 * @param name	データソース名
		 * @param full	欲しいだけ取れた場合 = true
		 */
		void claimed (String name, boolean full) {

			if (full) {
				busy.add(name);
			} else {
				busy.remove(name);
			}

		}

	}

	/**
	 * 直前に行を取ったデータソースの次から始める並び
	 *
	 * <p>
	 * 1 回に 1 つのデータソースから取る数には上限を設けない。設けると、ほかが空のときに、
	 * 行の溜まったデータソースから手の空いたワーカーの数だけ取れず、次の周まで待つ分だけ遅くなる。
	 * 次から見始めれば、溜まったデータソースがあっても、ほかのデータソースは「データソースの数」回の取り出しの内に見られる。
	 * </p>
	 *
	 * @param sources		データソース（名前の順）
	 * @param lastClaimed	直前に行を取ったデータソースの名前（無ければ null）
	 * @return	その次から始めて一回りする並び（見つからなければそのまま）
	 */
	static List<DBSource> startAfter (List<DBSource> sources, String lastClaimed) {

		int size = sources.size();

		if (size <= 1 || lastClaimed == null) {
			return sources;
		}

		int start = 0;
		for (int i = 0; i < size; i++) {
			if (sources.get(i).name().equals(lastClaimed)) {
				start = (i + 1) % size;
				break;
			}
		}

		if (start == 0) {
			return sources;
		}

		List<DBSource> rotated = new ArrayList<>(size);
		rotated.addAll(sources.subList(start, size));
		rotated.addAll(sources.subList(0, start));

		return rotated;

	}

	/**
	 * まとめて取る
	 *
	 * @param db	DB
	 * @param type	実行種別
	 * @param limit	取る件数の上限（待っているワーカーの数）
	 * @return	行（無ければ空）
	 * @throws RuntimeException	取れなかった場合（つながらない・表が無いなど。取り出し役がデータソースごとに受け止める）
	 */
	private List<Data> claim (DB db, MqExecuteType type, int limit) {

		try (Tx tx = db.begin()) {

			/*
			 * <b>「予定なし」と「予定が来たもの」を別々に引いて、id の小さいほうから取る</b>（D-280）。
			 *
			 * 2.5.1 までは scheduled_at IS NULL OR scheduled_at &lt;= NOW() を1本で引いて id で並べていた。
			 * OR があると索引の順に読めないので、溜まった分を並べ替えるか、主キーを頭から読み飛ばすかになり、
			 * <b>1件取るたびに溜まった件数ぶん読んでいた</b>（ほかの種別が 10 万件・この種別が 10 万件溜まった表で 1 本 47ms。
			 * 分けると 0.1ms ほど）。
			 *
			 * 並べ方は製品で変える。MySQL は IS NULL のあとの id の順を索引から読めるが、
			 * PostgreSQL は「主キーを読めばすぐ見つかる」と見積もって外すので、索引の列の順そのままで並べさせる。
			 */
			boolean postgres = db.dialect() instanceof io.jimble.db.dialect.PostgreSqlDialect;
			String table = db.dialect().identifier(queueName);

			List<Data> immediate = db.selectList("""
					SELECT * FROM %s
					WHERE execute_type = ? AND status = ? AND scheduled_at IS NULL
					ORDER BY %s
					LIMIT %d FOR UPDATE SKIP LOCKED
				""".formatted(table, postgres ? "execute_type, status, scheduled_at, id" : "id", limit)
				, type.name()
				, MqStatus.waiting.name());

			/*
			 * <b>いまの時刻は DB の NOW() ではなく、この JVM の時刻を渡す</b>（D-281）。
			 * scheduled_at は put が JVM の時刻で書くので、DB の NOW() と比べると、
			 * JVM と DB の時間帯が違うとき（JST の JVM と UTC の DB など）<b>時差のぶん遅れて拾っていた</b>
			 */
			List<Data> due = db.selectList("""
					SELECT * FROM %s
					WHERE execute_type = ? AND status = ? AND scheduled_at <= ?
					ORDER BY %s
					LIMIT %d FOR UPDATE SKIP LOCKED
				""".formatted(table, postgres ? "execute_type, status, scheduled_at, id" : "scheduled_at, id", limit)
				, type.name()
				, MqStatus.waiting.name()
				, new java.util.Date());

			// 両方から、先に積まれたほうを limit 件（取らなかった行のロックは、すぐ下のコミットで外れる）
			List<Data> rows = new ArrayList<>(immediate.size() + due.size());
			rows.addAll(immediate);
			rows.addAll(due);
			rows.sort(Comparator.comparingLong(row -> row.getLong("id")));

			if (rows.isEmpty()) {
				// 何も取らずに抜ける（close で巻き戻る）
				return List.of();
			}

			List<Data> claimed = List.copyOf(rows.subList(0, Math.min(limit, rows.size())));

			List<Object> params = new ArrayList<>(claimed.size() + 1);
			params.add(MqStatus.running.name());
			claimed.forEach(row -> params.add(row.getLong("id")));

			db.update("UPDATE %s SET status = ?, updated_at = NOW() WHERE id IN (%s)"
					.formatted(table, String.join(", ", java.util.Collections.nCopies(claimed.size(), "?")))
				, params.toArray());

			tx.commit();

			return claimed;

		}

	}

	/**
	 * 1件処理する
	 *
	 * @param db				DB
	 * @param row				行
	 * @param cancelOrderNotify	中断通知
	 */
	private void handle (DB db, Data row, CancelOrderNotify cancelOrderNotify) {

		long id = row.getLong("id");
		int retryCount = row.getInt("retry_count");
		String key = row.getStringOptional("mq_key");

		MqExecutor executor = MqRegistry.create(queueName, key);

		if (executor == null) {

			/*
			 * キーが登録されていない。何度やっても同じなのでリトライしない。
			 * 移送元は error にして放置していた。
			 */
			Log.error("MQ のキーが登録されていません: %s / %s / id=%d".formatted(queueName, key, id));

			updateStatus(db, row, MqStatus.dead
				, new Data().putData("reason", "MQ のキーが登録されていません: " + key));

			return;

		}

		executor.bind(cancelOrderNotify, row);

		Metrics.count("mq.%s.received".formatted(queueName));

		// 長くかかる処理は、終わるまで running の印を延ばす（mq.stale で戻されない）
		MqHeartbeats.Target heartbeat = executor.keepAlive() ? new MqHeartbeats.Target(db.getDBName(), queueName) : null;

		/*
		 * 積んだところに繋ぐ（要件 NF-O-05）。
		 *
		 * <b>いまのスパンの子にはしない。</b>この処理を回しているのはワーカーのループで、
		 * 積んだのは別のリクエストである。行に書いてある traceparent を親にすることで、
		 * <b>「その注文を登録したリクエスト」から「何分もあとにメールを送った処理」まで</b>が
		 * 1本のトレースになる。
		 */
		Span span = Tracing.enabled()
			? Tracing.start("mq %s".formatted(queueName), SpanKind.consumer, row.getString("traceparent"), 0)
			: Span.NOOP;

		span.attribute("messaging.destination.name", queueName);
		span.attribute("messaging.operation.name", key);
		span.attribute("messaging.message.id", id);
		span.attribute("messaging.message.retry_count", retryCount);

		// 外す finally の直前で足す（間で投げると、延ばし続けてしまう）
		if (heartbeat != null) {
			MqHeartbeats.add(heartbeat, id);
		}

		// メッセージ1件ごとに Context を作る（要件 F-M-01）
		try (MqContext context = new MqContext(queueName, id, retryCount + 1)) {

			context.run(() -> {

				MqStatus status;

				try {

					status = executor.execute(db, row);

				} catch (Throwable ex) {

					Log.error(ex, "MQ の処理が失敗しました: %s / %s / id=%d".formatted(queueName, key, id));
					span.error(ex);
					fail(db, row, ex);
					return;

				}

				finish(db, row, executor, normalize(status));

			});

			// 1件にかかった時間（要件 NF-O-04）
			Metrics.record("mq.%s".formatted(queueName), context.elapsed().toNanos());

		} finally {
			if (heartbeat != null) {
				MqHeartbeats.remove(heartbeat, id);
			}
			span.close();
		}

	}

	/**
	 * 返ってきたステータスを整える
	 *
	 * @param status	ステータス
	 * @return	整えたもの
	 */
	private static MqStatus normalize (MqStatus status) {

		if (status == null || status == MqStatus.running) {
			// 「処理中のまま返す」は結果になっていない（移送元と同じ扱い）
			return MqStatus.error;
		}

		return status;

	}

	/**
	 * 結果を反映する
	 *
	 * @param db		DB
	 * @param row		行
	 * @param executor	Executor
	 * @param status	ステータス
	 */
	private void finish (DB db, Data row, MqExecutor executor, MqStatus status) {

		long id = row.getLong("id");

		// どう終わったかを数える（要件 NF-O-04）
		Metrics.count("mq.%s.%s".formatted(queueName, status.name()));

		if (status == MqStatus.completed) {
			int deleted = db.delete("DELETE FROM %s WHERE id = ? AND status = ? AND retry_count = ?".formatted(db.dialect().identifier(queueName))
				, id, MqStatus.running.name(), row.getInt("retry_count"));
			warnIfReclaimed(deleted, id);
			return;
		}

		if (status == MqStatus.error) {
			retryOrDie(db, row, executor, null);
			return;
		}

		updateStatus(db, row, status, null);

	}

	/**
	 * 例外で終わった
	 *
	 * @param db	DB
	 * @param row	行
	 * @param ex	例外
	 */
	private void fail (DB db, Data row, Throwable ex) {

		MqExecutor executor = MqRegistry.create(queueName, row.getStringOptional("mq_key"));

		retryOrDie(db, row, executor, ex);

	}

	/**
	 * リトライするか諦めるか（要件 F-M-04）
	 *
	 * @param db		DB
	 * @param row		行
	 * @param executor	Executor（分からなければ null）
	 * @param ex		例外（無ければ null）
	 */
	private void retryOrDie (DB db, Data row, MqExecutor executor, Throwable ex) {

		long id = row.getLong("id");
		int retryCount = row.getInt("retry_count");
		int maxRetry = executor == null ? 0 : executor.maxRetry();

		Data logInfo = logInfo(row, ex);

		if (retryCount >= maxRetry) {

			Log.error("MQ をあきらめました: %s / id=%d / %d 回目".formatted(queueName, id, retryCount + 1));

			updateStatus(db, row, MqStatus.dead, logInfo);

			return;

		}

		int nextRetry = retryCount + 1;
		Duration wait = MqConf.backoff(nextRetry);
		long waitSeconds = wait.toSeconds();

		Log.warn("MQ をやり直します: %s / id=%d / %d 回目 / %d 秒後"
			.formatted(queueName, id, nextRetry, waitSeconds));

		// 次にやる時刻も JVM の時刻で書く（取り出しと同じ時計で比べる。D-281）
		int updated = db.update("""
				UPDATE %s SET
					status = ?
					, retry_count = ?
					, scheduled_at = ?
					, log_info = ?
					, updated_at = NOW()
				WHERE
					id = ?
					AND status = ?
					AND retry_count = ?
			""".formatted(db.dialect().identifier(queueName))
			, MqStatus.waiting.name()
			, nextRetry
			, retryAt(System.currentTimeMillis(), wait)
			, logInfo
			, id
			, MqStatus.running.name()
			, retryCount);

		if (warnIfReclaimed(updated, id)) {
			return;
		}

		// やり直す時刻に、このデータソースを見に来るように（このプロセスの中の印）
		MqHints.markAt(queueName, db.getDBName(), System.currentTimeMillis() + wait.toMillis());

	}

	/**
	 * 次にやり直す時刻
	 *
	 * <p>
	 * <b>秒に切り上げる。</b>DB に渡す時刻はミリ秒が切り捨てられる（{@link DB} が秒にそろえて渡す）ので、
	 * そのまま書くと、取り出しで比べるいまの時刻（これも秒に切り捨て）と合わせて<b>最大 1 秒早くやり直していた</b>
	 * （retry_backoff = 1s なら、間がほとんど空かないこともあった）
	 * </p>
	 *
	 * @param nowMillis	いまの時刻（ミリ秒）
	 * @param wait		待ち
	 * @return	次にやり直す時刻（秒ちょうど）
	 */
	static java.util.Date retryAt (long nowMillis, Duration wait) {

		long at = nowMillis + wait.toMillis();

		return new java.util.Date(Math.ceilDiv(at, 1000L) * 1000L);

	}

	/**
	 * 状態を書き換える（取ったときのまま running の行だけ）
	 *
	 * <p>
	 * <b>取ったときの状態（{@code running} と {@code retry_count}）を条件にする</b>（2.7.8）。
	 * かつては {@code WHERE id = ?} だけだったので、{@code mq.stale} より長くかかった処理が戻されて別のワーカーに取り直されると、
	 * <b>あとから終わった古い処理が、新しい処理の状態を上書きしていた</b>。
	 * </p>
	 *
	 * @param db		DB
	 * @param row		取った行
	 * @param status	ステータス
	 * @param logInfo	ログ情報（無ければ null）
	 */
	private void updateStatus (DB db, Data row, MqStatus status, Data logInfo) {

		long id = row.getLong("id");
		int retryCount = row.getInt("retry_count");
		String table = db.dialect().identifier(queueName);

		int updated = logInfo == null
			? db.update("UPDATE %s SET status = ?, updated_at = NOW() WHERE id = ? AND status = ? AND retry_count = ?".formatted(table)
				, status.name(), id, MqStatus.running.name(), retryCount)
			: db.update("UPDATE %s SET status = ?, log_info = ?, updated_at = NOW() WHERE id = ? AND status = ? AND retry_count = ?".formatted(table)
				, status.name(), logInfo, id, MqStatus.running.name(), retryCount);

		warnIfReclaimed(updated, id);

	}

	/**
	 * 書き換えられなかったら、取り直されていたと言う
	 *
	 * @param updated	書き換えた行の数
	 * @param id		ID
	 * @return	取り直されていた場合 = true
	 */
	private boolean warnIfReclaimed (int updated, long id) {

		if (updated > 0) {
			return false;
		}

		Log.warn(("MQ の行が、処理している間に取り直されていたので、結果を書きません: %s / id=%d"
			+ "（処理が mq.stale より長くかかっています。mq.stale を一番長い処理より長くしてください）").formatted(queueName, id));

		return true;

	}

	/**
	 * ログ情報を組み立てる
	 *
	 * @param row	行
	 * @param ex	例外（無ければ null）
	 * @return	ログ情報
	 */
	private static Data logInfo (Data row, Throwable ex) {

		Data logInfo = row.findData("log_info").orElseGet(Data::new);

		if (ex == null) {
			return logInfo.isEmpty() ? new Data().putData("last_error", "処理が error を返しました") : logInfo;
		}

		StringWriter stackTrace = new StringWriter();
		ex.printStackTrace(new PrintWriter(stackTrace));

		return new Data()
			.putData("class", ex.getClass().getName())
			.putData("message", String.valueOf(ex.getMessage()))
			.putData("stack_trace", stackTrace.toString());

	}

	// endregion

}
