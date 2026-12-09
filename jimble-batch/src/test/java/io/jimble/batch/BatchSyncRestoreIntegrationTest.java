package io.jimble.batch;

import io.jimble.batch.status.BatchMasterStatus;
import io.jimble.db.DB;
import io.jimble.db.DBUtil;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 古い版の起動で nothing になった行を、登録した版の sync が元の状態へ戻すか
 *
 * <p>
 * 新しい版（バッチ X を登録）→ 古い版（X を登録していない）→ 新しい版、の順に同じ DB で起動すると、
 * 3.1.0 までは X が nothing のまま止まり、バッチ管理の画面からも消えていた。
 * </p>
 *
 * <p><b>開発用 DB が必要</b>（要件 D-16）。</p>
 */
@Tag("db")
class BatchSyncRestoreIntegrationTest {

	/** 古い版にもあるバッチ */
	public static class OldBatch extends AbstractBatch {

		@Override public String batchName () { return "古い版からある"; }
		@Override public void execute (BatchArgs args) { }

	}

	/** 新しい版で足したバッチ */
	public static class NewBatch extends AbstractBatch {

		@Override public String batchName () { return "新しい版で足した"; }
		@Override public void execute (BatchArgs args) { }

	}

	@BeforeAll
	static void loadDataSource () {

		Conf.reload();
		DBUtil.load(Conf.conf().config(), BatchSyncRestoreIntegrationTest.class);

		BatchTables.install(DBUtil.getMainDB());

	}

	@AfterAll
	static void stopDataSource () {

		DBUtil.getMainDB().execute("TRUNCATE TABLE batch_master");
		BatchRegistry.clear();
		DBUtil.stop();

	}

	@BeforeEach
	void clean () {

		DBUtil.getMainDB().execute("TRUNCATE TABLE batch_master");
		BatchRegistry.clear();

	}

	/** 新しい版として起動する */
	private static void startNewVersion () {
		start(List.of(OldBatch::new, NewBatch::new));
	}

	/** 古い版（NewBatch を登録していない）として起動する */
	private static void startOldVersion () {
		start(List.of(OldBatch::new));
	}

	private static void start (List<Supplier<AbstractBatch>> batches) {

		BatchRegistry.clear();
		batches.forEach(BatchRegistry::add);
		BatchRegistry.sync(DBUtil.getMainDB());

	}

	private static Data row (Class<?> batchClass) {

		return DBUtil.getMainDB().select("SELECT * FROM batch_master WHERE class_name = ?", batchClass.getName()).orElseThrow();

	}

	private static String status (Class<?> batchClass) {
		return row(batchClass).getString("status");
	}

	/** バッチ管理の画面と同じ書き方で、有効・無効を切り替える */
	private static void changeOnScreen (Class<?> batchClass, BatchMasterStatus status) {

		DBUtil.getMainDB().update("UPDATE batch_master SET status = ?, status_before_nothing = ? WHERE class_name = ? AND status <> ?"
			, status.name(), status.name(), batchClass.getName(), BatchMasterStatus.nothing.name());

	}

	@Test
	@DisplayName("新しい版 → 古い版 → 新しい版の順に起動すると、最後に enable へ戻る")
	void newOldNew () {

		startNewVersion();
		assertEquals(BatchMasterStatus.enable.name(), status(NewBatch.class));

		startOldVersion();
		assertEquals(BatchMasterStatus.nothing.name(), status(NewBatch.class), "古い版の起動では今までどおり nothing");
		assertEquals(BatchMasterStatus.enable.name(), status(OldBatch.class));

		startNewVersion();
		assertEquals(BatchMasterStatus.enable.name(), status(NewBatch.class), "nothing のまま残った");
		assertEquals(BatchMasterStatus.enable.name(), status(OldBatch.class));

	}

	@Test
	@DisplayName("無効にしていたバッチは、古い版の起動を挟んでも無効のまま戻る")
	void disabledStaysDisabledAcrossOldVersion () {

		startNewVersion();
		changeOnScreen(NewBatch.class, BatchMasterStatus.disable);

		startOldVersion();
		assertEquals(BatchMasterStatus.nothing.name(), status(NewBatch.class));
		assertEquals(BatchMasterStatus.disable.name(), row(NewBatch.class).getString("status_before_nothing"));

		startNewVersion();
		assertEquals(BatchMasterStatus.disable.name(), status(NewBatch.class), "勝手に有効にした");

	}

	@Test
	@DisplayName("disable の行は、sync で disable のまま")
	void disableIsKept () {

		startNewVersion();
		changeOnScreen(OldBatch.class, BatchMasterStatus.disable);

		startNewVersion();

		assertEquals(BatchMasterStatus.disable.name(), status(OldBatch.class));
		assertEquals(BatchMasterStatus.enable.name(), status(NewBatch.class));

	}

	@Test
	@DisplayName("SQL で直接 disable にした行も、sync で disable のまま、戻す先も disable にそろう")
	void disabledBySqlIsKept () {

		startNewVersion();
		DBUtil.getMainDB().update("UPDATE batch_master SET status = ? WHERE class_name = ?"
			, BatchMasterStatus.disable.name(), NewBatch.class.getName());

		startNewVersion();

		Data row = row(NewBatch.class);
		assertEquals(BatchMasterStatus.disable.name(), row.getString("status"));
		assertEquals(BatchMasterStatus.disable.name(), row.getString("status_before_nothing"));

	}

	@Test
	@DisplayName("登録から消えたバッチは、今までどおり nothing になる")
	void disappearedBecomesNothing () {

		startNewVersion();

		start(List.of(OldBatch::new));
		start(List.of(OldBatch::new));

		Data row = row(NewBatch.class);
		assertEquals(BatchMasterStatus.nothing.name(), row.getString("status"));
		assertEquals(BatchMasterStatus.enable.name(), row.getString("status_before_nothing"), "2回目の sync で前の状態を nothing で上書きした");

	}

	@Test
	@DisplayName("列を書かない古い jimble が nothing にしても、画面で無効にしていた行は無効に戻る")
	void restoresAfterOldJimbleMarkedNothing () {

		startNewVersion();
		changeOnScreen(NewBatch.class, BatchMasterStatus.disable);

		// 3.1.0 までの markDisappeared（status_before_nothing に触らない）
		DBUtil.getMainDB().update("UPDATE batch_master SET status = ? WHERE class_name = ?"
			, BatchMasterStatus.nothing.name(), NewBatch.class.getName());

		startNewVersion();

		assertEquals(BatchMasterStatus.disable.name(), status(NewBatch.class));

	}

	@Test
	@DisplayName("前の状態が分からない nothing の行（この版より前に nothing になった行）は enable に戻る")
	void unknownPreviousBecomesEnable () {

		startNewVersion();

		DB db = DBUtil.getMainDB();
		db.update("UPDATE batch_master SET status = ?, status_before_nothing = NULL WHERE class_name = ?"
			, BatchMasterStatus.nothing.name(), NewBatch.class.getName());

		startNewVersion();

		Data row = row(NewBatch.class);
		assertEquals(BatchMasterStatus.enable.name(), row.getString("status"));
		assertEquals(BatchMasterStatus.enable.name(), row.getString("status_before_nothing"));

	}

	@Test
	@DisplayName("新しく入れたバッチの戻す先は enable")
	void insertedRowRecordsEnable () {

		startNewVersion();

		assertEquals(BatchMasterStatus.enable.name(), row(NewBatch.class).getString("status_before_nothing"));

	}

	@Test
	@DisplayName("1つも登録しないで sync しても、前の状態を残して nothing になる")
	void allDisappearedKeepsPrevious () {

		startNewVersion();
		changeOnScreen(OldBatch.class, BatchMasterStatus.disable);

		start(List.of());

		assertEquals(BatchMasterStatus.nothing.name(), status(OldBatch.class));
		assertEquals(BatchMasterStatus.disable.name(), row(OldBatch.class).getString("status_before_nothing"));

		startNewVersion();

		assertEquals(BatchMasterStatus.disable.name(), status(OldBatch.class));
		assertEquals(BatchMasterStatus.enable.name(), status(NewBatch.class));

	}

}
