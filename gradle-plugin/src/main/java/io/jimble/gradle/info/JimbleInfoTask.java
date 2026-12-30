package io.jimble.gradle.info;

import groovy.json.JsonOutput;
import io.jimble.gradle.ai.AiResources;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.process.ExecOperations;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 開発しているアプリの情報を JSON で出す（要件 D-324）
 *
 * <pre>
 * ./gradlew jimbleInfo     # build/reports/jimble/jimbleInfo.json
 * </pre>
 *
 * <p>
 * <b>アプリを動かさない。</b>{@code main} も {@code App} のコンストラクタも呼ばず、DB にも繋がない。
 * ルートは、{@code jimbleRun} で動いているアプリが自分で書いたものだけを入れる。
 * 分からないものは、分からないと書く（{@code status}）。
 * </p>
 */
@UntrackedTask(because = "起動の様子など、Gradle から見えないものを読む")
public abstract class JimbleInfoTask extends DefaultTask {

	/* JSON の形の版。項目を消す・意味を変えるときに上げる（足すだけなら上げない） */
	private static final int JSON_FORMAT = 1;

	/* jimble-util の中の入口。設定を読むだけで、アプリのクラスには触らない */
	private static final String CONF_MAIN = "io.jimble.util.conf.ConfInfoMain";

	private static final String CONF_CLASS = "io/jimble/util/conf/ConfInfoMain.class";

	/**
	 * コンストラクタ
	 */
	public JimbleInfoTask () {

	}

	/** @return	プロジェクトのパス */
	@Internal
	public abstract Property<String> getProjectPath ();

	/** @return	プロジェクトの場所 */
	@Internal
	public abstract DirectoryProperty getProjectDir ();

	/** @return	{@code build/} */
	@Internal
	public abstract DirectoryProperty getBuildDir ();

	/** @return	Gradle の版 */
	@Internal
	public abstract Property<String> getGradleVersion ();

	/** @return	当てている jimble のプラグイン */
	@Internal
	public abstract ListProperty<String> getPlugins ();

	/** @return	タスクのパス → 確かめること・DB との関わり */
	@Internal
	public abstract MapProperty<String, List<String>> getCommands ();

	/** @return	外部の依存（{@code group:name} → 版） */
	@Internal
	public abstract MapProperty<String, String> getDependencies ();

	/** @return	解決できなかった依存（{@code group:name:version}） */
	@Internal
	public abstract ListProperty<String> getUnresolved ();

	/** @return	直したら、前に確かめた結果が古くなるもの */
	@Internal
	public abstract ListProperty<java.io.File> getWatched ();

	/** @return	テーブルクラスの置き場（{@code io.jimble.db} を当てていなければ無い） */
	@Internal
	public abstract DirectoryProperty getTablesDir ();

	/** @return	{@code check} でも {@code jimbleCheck} を流すか */
	@Internal
	public abstract Property<Boolean> getRunOnCheck ();

	/** @return	環境の名前 */
	@Internal
	public abstract Property<String> getEnv ();

	/** @return	設定ファイルのある所 */
	@Internal
	public abstract ConfigurableFileCollection getResourceDirs ();

	/** @return	外部の jar */
	@Internal
	public abstract ConfigurableFileCollection getClasspath ();

	/** @return	アプリの JDK */
	@Nested
	@Optional
	public abstract Property<JavaLauncher> getJavaLauncher ();

	/** @return	書く先 */
	@OutputFile
	public abstract RegularFileProperty getReport ();

	/** @return	別プロセスを動かす口 */
	@Inject
	protected abstract ExecOperations getExec ();

	/**
	 * 書く
	 */
	@TaskAction
	public void write () {

		Map<String, Object> info = new LinkedHashMap<>();
		info.put("format", JSON_FORMAT);
		info.put("project", getProjectPath().get());
		info.put("generatedAt", Instant.now().toString());
		info.put("build", build());
		info.put("dependencies", new TreeMap<>(getDependencies().getOrElse(Map.of())));
		info.put("unresolvedDependencies", getUnresolved().getOrElse(List.of()));
		info.put("conf", conf());
		info.put("generated", new GeneratedInfo(projectDir()).describe(buildDir(), getPlugins().get(), tablesDir()));
		info.put("verification", new VerificationInfo(getWatched().get().stream().map(java.io.File::toPath).toList(), buildDir()).describe(getRunOnCheck().get()));
		info.put("commands", getCommands().get().entrySet().stream().map(it -> Map.of(
			"command", "./gradlew " + it.getKey(), "verifies", it.getValue().get(0), "database", it.getValue().get(1))).toList());
		info.put("app", new AppState(buildDir()).describe());

		Path file = getReport().get().getAsFile().toPath();

		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, JsonOutput.prettyPrint(JsonOutput.toJson(info)), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			throw new UncheckedIOException("jimbleInfo: 書けませんでした: " + file, ex);
		}

		getLogger().lifecycle("jimbleInfo: " + file);

	}

	private Path projectDir () {

		return getProjectDir().get().getAsFile().toPath();

	}

	private Path buildDir () {

		return getBuildDir().get().getAsFile().toPath();

	}

	private Path tablesDir () {

		return getTablesDir().isPresent() ? getTablesDir().get().getAsFile().toPath() : null;

	}

	private Map<String, Object> build () {

		Map<String, Object> build = new LinkedHashMap<>();
		build.put("jimblePlugin", AiResources.version());
		build.put("plugins", getPlugins().get());
		build.put("gradle", getGradleVersion().get());
		build.put("java", getJavaLauncher().isPresent() ? getJavaLauncher().get().getMetadata().getLanguageVersion().asInt() : null);

		return build;

	}

	/* 設定は、アプリの版の jimble-util に読ませる（読み方を2つ持たない） */
	private Object conf () {

		if (!getJavaLauncher().isPresent() || !hasConfInfo()) {
			if (!getUnresolved().getOrElse(List.of()).isEmpty()) {
				return JsonFiles.status("unknown", "解決できない依存があるので、設定を調べられませんでした（unresolvedDependencies）");
			}
			return JsonFiles.status("not_available", "依存関係に、設定を調べられる版の jimble-util（3.6.0 以降の jar）がありません");
		}

		Path file = getTemporaryDir().toPath().resolve("conf.json");

		try {
			Files.deleteIfExists(file);
		} catch (IOException ex) {
			throw new UncheckedIOException("jimbleInfo: 前の結果を消せませんでした: " + file, ex);
		}

		var result = getExec().javaexec(spec -> {
			spec.setExecutable(getJavaLauncher().get().getExecutablePath().getAsFile().getPath());
			spec.classpath(getResourceDirs(), getClasspath());
			spec.getMainClass().set(CONF_MAIN);
			spec.args(file.toString());
			spec.systemProperty("jimble.env", getEnv().get());
			// 設定の中身が入りうるので、例外の文をログに出さない
			spec.setStandardOutput(java.io.OutputStream.nullOutputStream());
			spec.setErrorOutput(java.io.OutputStream.nullOutputStream());
			spec.setIgnoreExitValue(true);
		});

		Object conf = JsonFiles.read(file);

		return result.getExitValue() == 0 && conf != null ? conf
			: JsonFiles.status("unreadable", "設定を読めませんでした（終了コード %d）。アプリを起動すると理由が出ます".formatted(result.getExitValue()));

	}

	private boolean hasConfInfo () {

		return getClasspath().getFiles().stream().filter(java.io.File::isFile).anyMatch(jar -> {
			try (var zip = new java.util.zip.ZipFile(jar)) {
				return zip.getEntry(CONF_CLASS) != null;
			} catch (IOException ex) {
				return false;
			}
		});

	}

}
