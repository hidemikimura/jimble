package io.jimble.gradle.ai;

import io.jimble.gradle.ai.check.CheckResult;
import io.jimble.gradle.ai.check.Unverified;
import io.jimble.gradle.ai.check.app.AppRules;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;
import org.gradle.api.tasks.options.Option;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.workers.WorkQueue;
import org.gradle.workers.WorkerExecutor;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * jimble の既知の落とし穴を機械的に見つける（要件 D-188）
 *
 * <pre>
 * ./gradlew jimbleCheck
 * </pre>
 *
 * <p>
 * 見つけたものには<b>直し方と引き先（jimble.io の .md）</b>を付ける。AI が出力だけを見て直せるように。
 * {@code ERROR} が1つでもあればタスクを落とし、{@code WARN} だけなら落とさない。
 * 誤検知は、その行か前の行に {@code // jimble-check:ignore J101} と書けば出なくなる。
 * </p>
 *
 * <p>
 * Java を構文木と型で見るので、<b>アプリの toolchain の JDK で別プロセスを立てる</b>（要件 D-309）。
 * 型が分からなかった所は、見つけたものが無くても必ず出す。同じ内容を JSON にも書く（{@link #getReport()}）。
 * </p>
 */
@UntrackedTask(because = "ソースと設定のほかに .claude/ も読む。すぐ終わるので毎回見る")
public abstract class JimbleCheckTask extends DefaultTask {

	/* 5,000 ファイルで 512MB でも足りた。大きなアプリのために余裕を持たせる */
	private static final String MAX_HEAP = "1g";

	/* 画面に並べる「確かめられなかったこと」。全部は JSON にある */
	private static final int MAX_UNVERIFIED_LINES = 10;

	/**
	 * コンストラクタ
	 */
	public JimbleCheckTask () {

	}

	/**
	 * プロジェクトの根（{@code .claude/} がある所）
	 *
	 * @return	根
	 */
	@Internal
	public abstract DirectoryProperty getRootDir ();

	/**
	 * プロジェクト（{@code src/} と {@code conf/} がある所）
	 *
	 * @return	プロジェクト
	 */
	@Internal
	public abstract DirectoryProperty getProjectDir ();

	/**
	 * プロジェクトのパス（JSON に入れる）
	 *
	 * @return	パス
	 */
	@Internal
	public abstract Property<String> getProjectPath ();

	/**
	 * 型を得るための外部の jar
	 *
	 * @return	クラスパス
	 */
	@Internal
	public abstract ConfigurableFileCollection getClasspath ();

	/**
	 * 型を得るためのソース（隣のモジュールと生成コード）
	 *
	 * @return	置き場
	 */
	@Internal
	public abstract ConfigurableFileCollection getSourcepath ();

	/**
	 * プレビュー機能を使うアプリか（{@code compileJava} の {@code --enable-preview} に合わせる）
	 *
	 * @return	使うなら true
	 */
	@Internal
	public abstract Property<Boolean> getPreview ();

	/**
	 * アプリが宣言した規則（{@code jimbleCheck} のブロック）
	 *
	 * @return	規則
	 */
	@Internal
	public abstract Property<AppRules> getRules ();

	/**
	 * 動かす JDK（アプリの toolchain。無ければデーモンの JDK）
	 *
	 * @return	JDK
	 */
	@Nested
	@Optional
	public abstract Property<JavaLauncher> getJavaLauncher ();

	/**
	 * 機械で読める結果（JSON）
	 *
	 * @return	ファイル
	 */
	@OutputFile
	public abstract RegularFileProperty getReport ();

	/**
	 * 何を確かめたかの控え（{@code verification.json}）
	 *
	 * @return	控え
	 */
	@Internal
	public abstract Property<VerificationService> getVerification ();

	/**
	 * 別プロセス
	 *
	 * @return	Worker
	 */
	@Inject
	protected abstract WorkerExecutor getWorkerExecutor ();

	/**
	 * どの版への移行を見るか（{@code --target=2.0}）
	 *
	 * <p>
	 * 2.0 の jimbleCheck は、2.0 で型や意味が変わった呼び出し（J9xx）を<b>いつも</b>出す（要件 D-198）。
	 * 1.5 で {@code --target=2.0} を付けて流していたスクリプトがそのまま動くよう、受け付けて何もしない。
	 * </p>
	 *
	 * @return	版
	 */
	@Internal
	@Option(option = "target", description = "2.0（既定。1.5 との互換のために受け付ける）")
	public abstract Property<String> getTarget ();

	/**
	 * 見る
	 */
	@TaskAction
	public void check () {

		String target = getTarget().getOrElse("");
		if (!target.isEmpty() && !"2.0".equals(target)) {
			throw new GradleException("jimbleCheck: --target に書けるのは 2.0 だけです: " + target);
		}

		String version = AiResources.version();
		CheckResult result = analyze(version);
		writeReport(result, version);
		getVerification().get().analyzed(result);
		log(result, version);

		failOnDeclarations(result);

		long errors = result.count(JimbleChecker.Level.ERROR);
		int undecided = result.undecidedErrors().size();
		if (undecided > 0) {
			throw new GradleException("jimbleCheck: %s確かめられないものが %d 件あります（上に理由と直し方があります）"
				.formatted(errors > 0 ? "直すものが %d 件、".formatted(errors) : "", undecided));
		}
		if (errors > 0) {
			throw new GradleException("jimbleCheck: 直すものが %d 件あります（上に直し方と引き先があります）".formatted(errors));
		}

	}

	/* 宣言の間違いを見逃すと、守っているつもりで何も見ていないことになる */
	private void failOnDeclarations (CheckResult result) {

		if (!result.declarationErrors().isEmpty()) {
			throw new GradleException("jimbleCheck: build.gradle.kts の jimbleCheck の宣言に間違いがあります%n%s"
				.formatted(result.declarationErrors().stream().map("    - %s"::formatted).collect(Collectors.joining(System.lineSeparator()))));
		}

	}

	private CheckResult analyze (String version) {

		Path file = getTemporaryDir().toPath().resolve("result.bin");

		WorkQueue queue = getWorkerExecutor().processIsolation(spec -> spec.forkOptions(fork -> {
			fork.setMaxHeapSize(MAX_HEAP);
			if (getJavaLauncher().isPresent()) {
				fork.setExecutable(getJavaLauncher().get().getExecutablePath().getAsFile().getPath());
			}
		}));

		queue.submit(JimbleCheckAction.class, parameters -> {
			parameters.getRootDir().set(getRootDir());
			parameters.getProjectDir().set(getProjectDir());
			parameters.getVersion().set(version);
			parameters.getClasspath().from(getClasspath());
			parameters.getSourcepath().from(getSourcepath());
			parameters.getPreview().set(getPreview());
			parameters.getRules().set(getRules());
			parameters.getResult().set(file.toFile());
		});
		queue.await();

		return JimbleCheckAction.read(file);

	}

	private void writeReport (CheckResult result, String version) {

		Path file = getReport().get().getAsFile().toPath();

		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, result.toJson(getProjectPath().get(), version), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			throw new UncheckedIOException("jimbleCheck: 結果を書けませんでした: " + file, ex);
		}

	}

	private void log (CheckResult result, String version) {

		for (JimbleChecker.Finding finding : result.findings()) {
			if (finding.level() == JimbleChecker.Level.ERROR) {
				getLogger().error(finding.format());
			} else {
				getLogger().warn(finding.format());
			}
		}

		logUnverified(result);

		if (result.findings().isEmpty() && result.undecidedErrors().isEmpty()) {
			getLogger().lifecycle("jimbleCheck: 見つかりませんでした（jimble %s の既知の落とし穴）%s".formatted(version
				, result.unverified().isEmpty() ? "" : "。ただし、上のとおり確かめられなかった所がある"));
			return;
		}

		getLogger().lifecycle("jimbleCheck: ERROR %d 件 / WARN %d 件（誤検知はその行か前の行に // %s J101 のように書くと出なくなる）"
			.formatted(result.count(JimbleChecker.Level.ERROR), result.count(JimbleChecker.Level.WARN), JimbleChecker.IGNORE));

	}

	private void logUnverified (CheckResult result) {

		// アプリの規則で分からなかったものは、直し方が違うので規則ごとに分ける
		Map<String, List<Unverified>> byRule = result.unverified().stream().filter(it -> it.level() != JimbleChecker.Level.ERROR)
			.collect(Collectors.groupingBy(Unverified::rule, LinkedHashMap::new, Collectors.toList()));

		byRule.forEach((rule, unverified) -> {
			if (rule.isEmpty()) {
				logUnresolved(result, unverified);
			} else {
				getLogger().warn("[%s 確かめられない] %d 件（条件を同じ文に直接書くと確かめられる。目で確かめたものは // %s %s で消せる）"
					.formatted(rule, unverified.size(), JimbleChecker.IGNORE, rule));
			}
			logLines(unverified);
		});

		// 落とすものは、どの文か分かるように省かず出す
		result.undecidedErrors().forEach(it -> getLogger().error(it.format()));

	}

	private void logUnresolved (CheckResult result, List<Unverified> unverified) {

		getLogger().warn("[確かめられなかったこと] %d 件（型の分からない呼び出しは %d / %d。コンパイルが通るようにするか、生成コードを作ってから流すと減る）"
			.formatted(unverified.size(), result.unresolvedCalls(), result.calls()));

	}

	private void logLines (List<Unverified> unverified) {

		unverified.stream().limit(MAX_UNVERIFIED_LINES).forEach(it -> getLogger().warn("    " + it.format()));

		if (unverified.size() > MAX_UNVERIFIED_LINES) {
			getLogger().warn("    ほか %d 件（全部は %s）".formatted(unverified.size() - MAX_UNVERIFIED_LINES, getReport().get().getAsFile()));
		}

	}

}
