package io.jimble.gradle.ai;

import io.jimble.gradle.ai.check.CheckResult;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;
import org.gradle.tooling.events.FinishEvent;
import org.gradle.tooling.events.OperationCompletionListener;
import org.gradle.tooling.events.OperationResult;
import org.gradle.tooling.events.task.TaskFailureResult;
import org.gradle.tooling.events.task.TaskFinishEvent;
import org.gradle.tooling.events.task.TaskSkippedResult;
import org.gradle.tooling.events.task.TaskSuccessResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * この実行で何を確かめたかを集めて、終わりに書く（要件 D-321）
 *
 * <p>
 * <b>流していないものを「通った」と読ませない</b>ためにある。
 * {@code jimbleCheck} だけ流した結果には、コンパイルもテストも {@code not_run} と出る。
 * </p>
 */
public abstract class VerificationService implements BuildService<VerificationService.Settings>, OperationCompletionListener, AutoCloseable {

	/** 渡すもの */
	public interface Settings extends BuildServiceParameters {

		/** @return	プロジェクトのパス */
		Property<String> getProjectPath ();

		/** @return	書く先 */
		RegularFileProperty getReport ();

		/** @return	コンパイルのタスク */
		ListProperty<String> getCompileTasks ();

		/** @return	テストのタスク */
		ListProperty<String> getTestTasks ();

		/** @return	静的解析のタスク */
		ListProperty<String> getStaticTasks ();

		/** @return	DB と照らすタスク */
		ListProperty<String> getDatabaseTasks ();

		/** @return	DB を書き換えるタスク */
		ListProperty<String> getDatabaseWriteTasks ();

		/** @return	この実行で流すつもりの、このプロジェクトのタスク */
		ListProperty<String> getPlannedTasks ();

		/** @return	通っても合格とはいえないタスク → 理由 */
		MapProperty<String, String> getUnreliableTasks ();

		/** @return	{@code --tests} で絞ったか */
		Property<Boolean> getTestsFiltered ();

	}

	private final Map<String, VerificationReport.TaskOutcome> outcomes = new ConcurrentHashMap<>();

	private volatile CheckResult analyzed;

	/**
	 * コンストラクタ
	 */
	public VerificationService () {

	}

	/**
	 * jimbleCheck の結果を受け取る
	 *
	 * @param result	結果
	 */
	void analyzed (CheckResult result) {

		analyzed = result;

	}

	/** {@inheritDoc} */
	@Override
	public void onFinish (FinishEvent event) {

		if (event instanceof TaskFinishEvent task) {
			outcomes.put(task.getDescriptor().getTaskPath(), outcome(task.getResult()));
		}

	}

	private static VerificationReport.TaskOutcome outcome (OperationResult result) {

		if (result instanceof TaskFailureResult) {
			return VerificationReport.TaskOutcome.failed;
		}
		if (result instanceof TaskSkippedResult skipped) {
			return "NO-SOURCE".equals(skipped.getSkipMessage()) ? VerificationReport.TaskOutcome.no_source : VerificationReport.TaskOutcome.skipped;
		}
		if (result instanceof TaskSuccessResult success) {
			return success.isFromCache() || success.isUpToDate() ? VerificationReport.TaskOutcome.up_to_date : VerificationReport.TaskOutcome.executed;
		}

		// 知らない終わり方を合格にしない
		return VerificationReport.TaskOutcome.skipped;

	}

	/** {@inheritDoc} */
	@Override
	public void close () {

		VerificationReport report = VerificationReport.of(getParameters(), Map.copyOf(outcomes), analyzed);

		// ほかのモジュールだけを流したとき・clean だけのときに、前の結果を消さない
		if (!report.touched(getParameters().getPlannedTasks().get())) {
			return;
		}

		Path file = getParameters().getReport().get().getAsFile().toPath();

		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, report.toJson(), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			throw new UncheckedIOException("jimble: 確かめた範囲を書けませんでした: " + file, ex);
		}

	}

}
