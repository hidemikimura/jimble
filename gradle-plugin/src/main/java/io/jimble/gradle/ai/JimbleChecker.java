package io.jimble.gradle.ai;

import io.jimble.gradle.ai.check.CheckInput;
import io.jimble.gradle.ai.check.CheckResult;
import io.jimble.gradle.ai.check.ConfRules;
import io.jimble.gradle.ai.check.JavaAnalyzer;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.MigrationRules;
import io.jimble.gradle.ai.check.Report;
import io.jimble.gradle.ai.check.SourceText;
import io.jimble.gradle.ai.check.Unverified;
import io.jimble.gradle.ai.check.rules.AppRuleRunner;
import io.jimble.gradle.ai.check.rules.JavaRules;

import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * jimble の既知の落とし穴を、ソースと設定から機械的に見つける（要件 D-188 / D-309）
 *
 * <h2>何を見るか</h2>
 * <p>
 * <b>動かしても黙って間違える</b>ものだけを見る。起動時に落ちて直し方を言うもの
 * （単位の無い時間など。要件 D-159）は、動かせば分かるので見ない。
 * どれも実際にアプリ側の AI が踏んだもの、または skill に「落とし穴」として書いてあるものである。
 * </p>
 *
 * <h2>読み方</h2>
 * <p>
 * Java は JDK 付属のコンパイラで<b>構文木と型</b>にして見る（{@link JavaRules}。外部の構文解析器は足さない）。
 * 型が分からない所は名前で見て、<b>分からなかったことを結果に入れる</b>（{@link CheckResult#unverified()}）。
 * 2.0 で消えた書き方（J8xx・J9xx）は、コンパイルが通らないコードが相手なので正規表現で見る（{@link MigrationRules}）。
 * 誤検知は抑止できる：行末か前の行に {@code jimble-check:ignore J101} と書けば、その行のその規則は出さない。
 * </p>
 */
public final class JimbleChecker {

	/** 抑止の印 */
	public static final String IGNORE = "jimble-check:ignore";

	/** 引き先の頭 */
	public static final String DOCS = "https://jimble.io/ja/";

	/**
	 * 重さ
	 */
	public enum Level {

		/** 直す（タスクを落とす） */
		ERROR,

		/** 見る（落とさない） */
		WARN

	}

	/**
	 * 見つけたもの
	 *
	 * @param rule		規則（{@code J101} の形）
	 * @param level		重さ
	 * @param file		ファイル（根からの相対パス）。ファイルに依らないものは空文字
	 * @param line		行（1 始まり）。行に依らないものは 0
	 * @param message	何が起きるか
	 * @param fix		直し方
	 * @param url		引き先（jimble.io の .md）
	 */
	public record Finding(String rule, Level level, String file, int line, String message, String fix, String url) implements Serializable {

		/**
		 * 1件ぶんの文
		 *
		 * @return	文
		 */
		public String format () {

			String where = file.isEmpty() ? "" : line > 0 ? " %s:%d".formatted(file, line) : " " + file;

			return "[%s %s]%s  %s%n    直し方: %s%n    詳しく: %s".formatted(rule, level, where, message, fix, url);

		}

	}

	private JimbleChecker () {
	}

	/**
	 * 見る（クラスパスなし。型は分からないので、名前だけで見る）
	 *
	 * @param rootDir		プロジェクトの根（{@code .claude/} がある所）
	 * @param projectDir	プロジェクト（{@code src/} と {@code conf/} がある所）
	 * @param version		使っている jimble の版（プラグインの版）
	 * @return	見つけたもの
	 */
	public static List<Finding> check (Path rootDir, Path projectDir, String version) {

		return check(rootDir, projectDir, version, true);

	}

	/**
	 * 見る（クラスパスなし。2.0 への移行も見るか選べる）
	 *
	 * @param rootDir		ルートプロジェクトのディレクトリ（skill の置き場）
	 * @param projectDir	見るプロジェクトのディレクトリ
	 * @param version		いまの jimble の版
	 * @param target2		{@code --target=2.0}：2.0 で型や意味が変わる呼び出し（J9xx）も出す
	 * @return	見つけたもの
	 */
	public static List<Finding> check (Path rootDir, Path projectDir, String version, boolean target2) {

		return run(new CheckInput(rootDir, projectDir, version, List.of(), List.of(), false), target2).findings();

	}

	/**
	 * 見る
	 *
	 * @param input	見るもの
	 * @return	見つけたものと、確かめられなかったこと
	 */
	public static CheckResult run (CheckInput input) {

		// 2.0 では J9xx もいつも出す（要件 D-198）
		return run(input, true);

	}

	private static CheckResult run (CheckInput input, boolean target2) {

		Path project = input.projectDir();
		List<SourceText> java = SourceText.read(project, project.resolve("src"), ".java");
		List<SourceText> conf = Stream.of("conf", "src/main/resources")
			.flatMap(dir -> SourceText.read(project, project.resolve(dir), ".conf").stream()).toList();

		JavaAnalyzer analyzed = JavaAnalyzer.analyze(java, input);
		Map<SourceText, JavaFile> trees = analyzed.files().stream()
			.collect(Collectors.toMap(JavaFile::source, Function.identity(), (a, b) -> a, IdentityHashMap::new));
		Report report = new Report();

		// 正規表現はファイルごとに独立なので並べて走らせる（構文木は javac の中身を共有するので、1本で見る）
		List<Report> migration = java.parallelStream().map(source -> MigrationRules.check(source, target2)).toList();

		for (int i = 0; i < java.size(); i++) {
			JavaFile file = trees.get(java.get(i));
			if (file != null) {
				JavaRules.ALL.forEach(rule -> rule.checkFile(file, report));
			}
			report.addAll(migration.get(i));
		}

		for (JavaRule rule : JavaRules.ALL) {
			rule.checkProject(analyzed.files(), conf, report);
		}

		ConfRules.check(conf, report);
		List<String> declarationErrors = AppRuleRunner.check(analyzed.files(), input, report);
		checkSkills(input.rootDir(), input.version(), report);

		List<Unverified> unverified = Stream.concat(analyzed.unverified().stream(), report.unverified().stream()).toList();

		return new CheckResult(report.findings(), unverified, declarationErrors, analyzed.files().size()
			, analyzed.files().stream().mapToInt(file -> file.calls().size()).sum());

	}

	/**
	 * skill が使っている版のものか
	 *
	 * @param rootDir	プロジェクトの根
	 * @param version	使っている jimble の版
	 * @param report	報告の口
	 */
	private static void checkSkills (Path rootDir, String version, Report report) {

		if (!Files.isDirectory(rootDir.resolve(".claude/skills/jimble"))
			&& !Files.exists(rootDir.resolve(".claude").resolve(SkillsInstaller.RECORD))) {
			return;
		}

		String recorded = SkillsInstaller.recordedVersion(rootDir);

		if (!recorded.equals(version)) {
			report.add(new Finding("J501", Level.WARN, ".claude/skills/", 0
				, recorded.isEmpty()
					? "jimble の skill がどの版のものか分からない（控えを書くようになる前に置いたもの）。使っている jimble は %s".formatted(version)
					: "jimble の skill が %s のもの。使っている jimble は %s".formatted(recorded, version)
				, "./gradlew jimbleSkills で揃える（手で直した skill は上書きしない）"
				, DOCS + "gradle.md"));
		}

		for (SkillsInstaller.Problem problem : SkillsInstaller.problems(rootDir)) {
			report.add(new Finding("J502", Level.WARN, ".claude/skills/" + problem.path(), 0
				, problem.message()
				, "./gradlew jimbleSkills で欠落を補う。編集済みなら差分を確認し、アプリの決まりを AGENTS.md へ移してから jimbleSkills --overwrite で揃える"
				, DOCS + "gradle.md"));
		}

	}

}
