package io.jimble.gradle.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 更新を保留した skill が、後日の jimbleCheck でも見つかることを確かめる */
class SkillsFreshnessTest {

	private static final String SKILL = "jimble/SKILL.md";

	private static byte[] bytes (String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

	private static void install (Path root, String text, String version, boolean overwrite) {
		SkillsInstaller.install(root, Map.of(SKILL, bytes(text)), version, bytes("agents"), bytes("claude"), overwrite);
	}

	private static List<JimbleChecker.Finding> check (Path root, String version) {
		return JimbleChecker.check(root, root, version);
	}

	@Test
	void editedSkillStillWarnsAfterUpdatingTheRecordedVersion (@TempDir Path root) throws IOException {
		install(root, "v1", "1.0.0", false);
		Path file = root.resolve(".claude/skills/" + SKILL);
		Files.writeString(file, "v1 + app rules");
		install(root, "v2", "2.0.0", false);

		assertEquals("2.0.0", SkillsInstaller.recordedVersion(root));
		for (int i = 0; i < 2; i++) {
			List<JimbleChecker.Finding> findings = check(root, "2.0.0");
			assertEquals(List.of("J502"), findings.stream().map(JimbleChecker.Finding::rule).toList());
			assertEquals(".claude/skills/" + SKILL, findings.get(0).file());
			assertEquals(JimbleChecker.Level.WARN, findings.get(0).level());
			assertEquals("v1 + app rules", Files.readString(file), "検査も通常の更新も編集を上書きしない");
		}

		install(root, "v3", "3.0.0", false);
		assertEquals("J502", check(root, "3.0.0").get(0).rule());
		install(root, "v3", "3.0.0", true);
		assertTrue(check(root, "3.0.0").isEmpty());
		assertEquals("v3", Files.readString(file));
	}

	@Test
	void detectsMissingEntryEvenWhenTheSkillDirectoryIsGone (@TempDir Path root) throws IOException {
		install(root, "v1", "1.0.0", false);
		Files.delete(root.resolve(".claude/skills/" + SKILL));
		Files.delete(root.resolve(".claude/skills/jimble"));
		assertEquals("J502", check(root, "1.0.0").get(0).rule());
		install(root, "v1", "1.0.0", false);
		assertTrue(check(root, "1.0.0").isEmpty());
	}

	@Test
	void unknownAndRetiredSkillsContinueToWarn (@TempDir Path root) throws IOException {
		Path file = root.resolve(".claude/skills/" + SKILL);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "unrecorded app changes");
		install(root, "v2", "2.0.0", false);
		assertTrue(check(root, "2.0.0").get(0).message().contains("控えが無く"));

		// 配置元不明のまま廃止された場合も、勝手に消さず継続して知らせる
		for (int i = 0; i < 2; i++) {
			SkillsInstaller.install(root, Map.of(), "3.0.0", bytes("agents"), bytes("claude"), false);
			assertTrue(check(root, "3.0.0").get(0).message().contains("廃止"));
			assertEquals("unrecorded app changes", Files.readString(file));
		}
		SkillsInstaller.install(root, Map.of(), "3.0.0", bytes("agents"), bytes("claude"), true);
		assertFalse(Files.exists(file));
		assertTrue(check(root, "3.0.0").isEmpty());
	}

	@Test
	void legacyRecordsAndUnmanagedSkills (@TempDir Path root) throws IOException {
		Path dir = root.resolve(".claude/skills/jimble");
		Files.createDirectories(dir);
		Files.writeString(dir.resolve("SKILL.md"), "edited");
		Files.writeString(root.resolve(".claude/" + SkillsInstaller.RECORD), "version=1.0.0\nskills/" + SKILL + "="
			+ SkillsInstaller.sha256(bytes("original")) + "\nskills/../../outside/SKILL.md=ignored\n");
		Path own = root.resolve(".claude/skills/app/SKILL.md");
		Files.createDirectories(own.getParent());
		Files.writeString(own, "app-owned");
		assertEquals(1, check(root, "1.0.0").size(), "控えの無い独自 skill と範囲外のパスは検査しない");
		Files.writeString(dir.resolve("SKILL.md"), "original");
		assertTrue(check(root, "1.0.0").isEmpty());
	}

	@Test
	void manualReconciliationAndUnchangedSkillsAreAccepted (@TempDir Path root) throws IOException {
		install(root, "v1", "1.0.0", false);
		assertTrue(check(root, "1.0.0").isEmpty());
		Files.writeString(root.resolve(".claude/skills/" + SKILL), "edited");
		install(root, "v2", "2.0.0", false);
		Files.writeString(root.resolve(".claude/skills/" + SKILL), "v2");
		assertTrue(check(root, "2.0.0").isEmpty(), "全体の版だけでなく実際の内容で解消を判断する");
	}

	@Test
	void codexEntryUsesTheCommonSkillsAndPreservesExistingInstructions (@TempDir Path root) throws IOException {
		byte[] guide = AiResources.codex();
		SkillsInstaller.Report report = SkillsInstaller.install(root, Map.of(SKILL, bytes("v1")), "1.0.0"
			, bytes("agents"), bytes("claude"), guide, false);
		assertTrue(report.created().contains(SkillsInstaller.CODEX_ENTRY));
		Path entry = root.resolve(SkillsInstaller.CODEX_ENTRY);
		String text = Files.readString(entry);
		assertTrue(text.startsWith("---\nname: jimble-guide\n"));
		assertTrue(text.contains(".claude/skills/jimble/SKILL.md"));
		assertEquals(text, Files.readString(Path.of("..").resolve(SkillsInstaller.CODEX_ENTRY)), "本体の入口と配布する入口は同じ");
		Files.writeString(entry, "project guide");
		SkillsInstaller.install(root, Map.of(SKILL, bytes("v2")), "2.0.0"
			, bytes("new agents"), bytes("new claude"), guide, true);
		assertEquals("project guide", Files.readString(entry));
		assertEquals("agents", Files.readString(root.resolve("AGENTS.md")));
	}
}
