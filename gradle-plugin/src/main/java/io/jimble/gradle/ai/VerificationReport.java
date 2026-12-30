package io.jimble.gradle.ai;

import io.jimble.gradle.ai.check.CheckResult;
import io.jimble.gradle.ai.check.Outcome;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 1回の実行で確かめた範囲（要件 D-321）
 *
 * @param project		プロジェクトのパス
 * @param steps			段階ごとの結果（compile / test / staticAnalysis / database）
 * @param databaseWrites	この実行で DB を書き換えたタスク
 */
record VerificationReport (String project, List<Step> steps, List<String> databaseWrites) {

	/* JSON の形の版。項目を消す・意味を変えるときに上げる（足すだけなら上げない） */
	private static final int JSON_FORMAT = 1;

	/** タスクの終わり方 */
	enum TaskOutcome {

		/** 動いて通った */
		executed,

		/** 前に通った結果のまま（入力が変わっていない） */
		up_to_date,

		/** 対象のファイルが無い */
		no_source,

		/** 飛ばした */
		skipped,

		/** 落ちた */
		failed,

		/** この実行では流していない */
		not_run;

		private boolean passed () {

			return this == executed || this == up_to_date;

		}

		private boolean missing () {

			return this == skipped || this == not_run;

		}

	}

	/**
	 * 段階
	 *
	 * @param name		名前
	 * @param result	結果
	 * @param tasks		タスクと終わり方
	 * @param note		補足。無ければ空
	 */
	record Step (String name, Outcome result, Map<String, TaskOutcome> tasks, String note) {

	}

	/**
	 * まとめる
	 *
	 * @param settings	どのタスクが何を確かめるか
	 * @param outcomes	終わったタスク
	 * @param analyzed	jimbleCheck の結果。流していなければ null
	 * @return	範囲
	 */
	static VerificationReport of (VerificationService.Settings settings, Map<String, TaskOutcome> outcomes, CheckResult analyzed) {

		return new VerificationReport(settings.getProjectPath().get(), List.of(
			reliable(step("compile", settings.getCompileTasks().get(), outcomes), settings.getUnreliableTasks().get())
			, reliable(test(step("test", settings.getTestTasks().get(), outcomes), settings.getTestsFiltered().get()), settings.getUnreliableTasks().get())
			, analysis(step("staticAnalysis", settings.getStaticTasks().get(), outcomes), analyzed)
			, database(step("database", settings.getDatabaseTasks().get(), outcomes))
		), settings.getDatabaseWriteTasks().get().stream().filter(outcomes::containsKey).toList());

	}

	static Step step (String name, List<String> tasks, Map<String, TaskOutcome> outcomes) {

		Map<String, TaskOutcome> own = tasks.stream().collect(Collectors.toMap(it -> it
			, it -> outcomes.getOrDefault(it, TaskOutcome.not_run), (a, b) -> a, java.util.TreeMap::new));

		return new Step(name, result(own), own, "");

	}

	private static Outcome result (Map<String, TaskOutcome> tasks) {

		if (tasks.isEmpty()) {
			return Outcome.not_configured;
		}
		if (tasks.containsValue(TaskOutcome.failed)) {
			return Outcome.failed;
		}
		if (tasks.values().stream().noneMatch(TaskOutcome::passed)) {
			return Outcome.not_run;
		}

		return tasks.values().stream().anyMatch(TaskOutcome::missing) ? Outcome.incomplete : Outcome.passed;

	}

	private static Step test (Step step, boolean filtered) {

		return filtered && step.result() == Outcome.passed
			? new Step(step.name(), Outcome.incomplete, step.tasks(), "--tests で一部だけを流した") : step;

	}

	/* 落ちても通ったことになるタスク・一部しか流さないタスクを、合格にしない */
	private static Step reliable (Step step, Map<String, String> unreliable) {

		String note = step.tasks().entrySet().stream().filter(it -> it.getValue().passed() && unreliable.containsKey(it.getKey()))
			.map(it -> it.getKey() + ": " + unreliable.get(it.getKey())).collect(Collectors.joining(" / "));

		return note.isEmpty() || step.result() != Outcome.passed ? step : new Step(step.name(), Outcome.incomplete, step.tasks(), note);

	}

	/*
	 * 同じことを確かめる道が2つある。migrate してから比べるか、書かずに両方（適用もれ・生成物）を見るか。
	 * どちらかが通っていれば足りる
	 */
	private static Step database (Step step) {

		if (step.result() != Outcome.incomplete) {
			return step;
		}

		boolean whole = passed(step, "codegenCheck") || passed(step, "migrateAndCodegenCheck")
			|| passed(step, "migrateCheck") && passed(step, "codegenCheckReadOnly");

		return whole ? new Step(step.name(), Outcome.passed, step.tasks(), "") : step;

	}

	private static boolean passed (Step step, String task) {

		return step.tasks().entrySet().stream().anyMatch(it -> it.getKey().endsWith(":" + task) && it.getValue().passed());

	}

	private static Step analysis (Step step, CheckResult analyzed) {

		if (analyzed == null || step.result() == Outcome.failed) {
			return step;
		}

		return new Step(step.name(), analyzed.outcome(), step.tasks()
			, analyzed.outcome() == Outcome.incomplete ? "確かめられなかった所が %d 件ある（jimbleCheck.json の unverified）".formatted(analyzed.unverified().size()) : "");

	}

	/**
	 * どれか1つでも流れたか、流すつもりだったか
	 *
	 * <p>隣のモジュールで先に落ちて何も流れなかったときに、前の合格を残さない。</p>
	 *
	 * @param planned	この実行で流すつもりだったタスク
	 * @return	そうなら true
	 */
	boolean touched (Collection<String> planned) {

		return steps.stream().flatMap(step -> step.tasks().keySet().stream()).anyMatch(planned::contains) || steps.stream().flatMap(step -> step.tasks().values().stream()).anyMatch(it -> it != TaskOutcome.not_run);

	}

	/**
	 * 全体の結果。<b>流していない段階が1つでもあれば {@code passed} にしない</b>
	 *
	 * @return	結果
	 */
	Outcome result () {

		if (steps.stream().anyMatch(step -> step.result() == Outcome.failed)) {
			return Outcome.failed;
		}

		return steps.stream().allMatch(step -> step.result() == Outcome.passed || step.result() == Outcome.not_configured)
			? Outcome.passed : Outcome.incomplete;

	}

	/**
	 * 機械で読める形
	 *
	 * @return	JSON
	 */
	String toJson () {

		return """
			{
			  "format": %d,
			  "project": %s,
			  "result": %s,
			  "steps": {
			%s
			  },
			  "databaseWrites": [%s]
			}
			""".formatted(JSON_FORMAT, CheckResult.quote(project), CheckResult.quote(result().name())
			, steps.stream().map(VerificationReport::stepJson).collect(Collectors.joining(",\n"))
			, databaseWrites.stream().map(CheckResult::quote).collect(Collectors.joining(", ")));

	}

	private static String stepJson (Step step) {

		return "    %s: { \"result\": %s, \"tasks\": { %s }%s }".formatted(CheckResult.quote(step.name()), CheckResult.quote(step.result().name())
			, step.tasks().entrySet().stream().map(it -> CheckResult.quote(it.getKey()) + ": " + CheckResult.quote(it.getValue().name()))
				.collect(Collectors.joining(", "))
			, step.note().isEmpty() ? "" : ", \"note\": " + CheckResult.quote(step.note()));

	}

}
