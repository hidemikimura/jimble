package io.jimble.gradle.ai;

import io.jimble.gradle.ai.VerificationReport.TaskOutcome;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DB を確かめたといえる組み合わせ（要件 D-321・D-322）
 */
class VerificationReportTest {

	private static void assertDatabase (String result, Map<String, TaskOutcome> outcomes) {

		VerificationService.Settings settings = ProjectBuilder.builder().build().getObjects().newInstance(VerificationService.Settings.class);
		settings.getProjectPath().set(":");
		settings.getDatabaseTasks().set(List.of(":migrateCheck", ":codegenCheckReadOnly", ":migrateAndCodegenCheck", ":codegenCheck"));
		settings.getTestsFiltered().set(false);

		String json = VerificationReport.of(settings, outcomes, null).toJson();
		assertTrue(json.contains("\"database\": { \"result\": \"" + result + "\""), json);

	}

	@Test
	@DisplayName("書かずに両方を見るか、migrate してから比べるか、どちらかで足りる。片方だけ・落ちたものは合格ではない")
	void database () {

		assertDatabase("passed", Map.of(":migrateCheck", TaskOutcome.executed, ":codegenCheckReadOnly", TaskOutcome.executed));
		assertDatabase("passed", Map.of(":codegenCheck", TaskOutcome.executed));
		assertDatabase("passed", Map.of(":migrateAndCodegenCheck", TaskOutcome.executed));
		assertDatabase("incomplete", Map.of(":migrateCheck", TaskOutcome.executed));
		assertDatabase("incomplete", Map.of(":codegenCheckReadOnly", TaskOutcome.executed));
		assertDatabase("failed", Map.of(":codegenCheck", TaskOutcome.executed, ":migrateCheck", TaskOutcome.failed));
		assertDatabase("not_run", Map.of());

	}

}
