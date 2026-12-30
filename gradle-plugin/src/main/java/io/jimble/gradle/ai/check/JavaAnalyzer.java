package io.jimble.gradle.ai.check;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * JDK 付属のコンパイラで、ソースを構文木と型にする（要件 D-309）
 *
 * <p>
 * <b>クラスファイルは作らない。</b>コンパイルが通らなくても、分かる所までは型が付く。
 * アプリのソースを読める JDK（アプリの toolchain）の上で動かすこと。
 * </p>
 *
 * @param files			ファイル
 * @param unverified	確かめられなかったこと
 */
public record JavaAnalyzer(List<JavaFile> files, List<Unverified> unverified) {

	/* 既定（100 件）で打ち切られると、構文の誤りを数え落とす */
	private static final String MAX_ERRORS = "1000000";

	/* 同じ名前のクラスの2つ目には型が付かない */
	private static final String DUPLICATE_CLASS = "compiler.err.duplicate.class";

	/* モジュールとして読むと、クラスパスの jar がどれも見えなくなる */
	private static final String MODULE_INFO = "module-info.java";

	/**
	 * 読む
	 *
	 * @param sources	ソース
	 * @param input		クラスパスなど
	 * @return	構文木と型
	 */
	public static JavaAnalyzer analyze (List<SourceText> sources, CheckInput input) {

		List<SourceText> targets = sources.stream().filter(it -> !it.path().endsWith(MODULE_INFO)).toList();
		if (targets.isEmpty()) {
			return new JavaAnalyzer(List.of(), List.of());
		}

		JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
		if (compiler == null) {
			return new JavaAnalyzer(List.of(), List.of(new Unverified("", 0, 0
				, "この Java（%s）にはコンパイラが無いので、Java の規則（J1xx・J3xx・J4xx・J6xx・J7xx）を1つも見ていない。JRE ではなく JDK で動かす".formatted(System.getProperty("java.home")))));
		}

		DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

		try (StandardJavaFileManager manager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {

			List<Source> objects = targets.stream().map(Source::new).toList();
			JavacTask task = (JavacTask) compiler.getTask(null, manager, diagnostics, options(input), null, objects);

			List<CompilationUnitTree> units = new ArrayList<>();
			task.parse().forEach(units::add);

			// javac は渡した JavaFileObject を包んで返すので、URI で引き直す
			Map<URI, SourceText> texts = objects.stream().collect(Collectors.toMap(Source::toUri, it -> it.text));
			List<Unverified> unverified = new ArrayList<>(syntaxErrors(diagnostics, texts));

			try {
				task.analyze();
			} catch (IOException | RuntimeException ex) {
				// 途中まで付いた型はそのまま使える。付かなかったぶんは、下で型の分からない呼び出しに数える
				unverified.add(new Unverified("", 0, 0, "コンパイラが途中で止まった（%s）。型の分からない所は名前だけで見た".formatted(ex)));
			}

			unverified.addAll(duplicates(diagnostics, texts));

			JavaTypes types = new JavaTypes(task);
			List<JavaFile> files = new ArrayList<>();
			for (CompilationUnitTree unit : units) {
				JavaFile file = new JavaFile(texts.get(unit.getSourceFile().toUri()), unit, types);
				files.add(file);
				unresolved(file, unverified);
			}

			return new JavaAnalyzer(files, unverified);

		} catch (IOException ex) {
			throw new UncheckedIOException("Java のソースを読めませんでした", ex);
		}

	}

	private static List<String> options (CheckInput input) {

		List<String> options = new ArrayList<>(List.of("-proc:none", "-implicit:none", "-Xlint:none", "-Xmaxerrs", MAX_ERRORS
			, "-classpath", join(input.classpath()), "-sourcepath", join(input.sourcepath())));

		if (input.preview()) {
			options.addAll(List.of("--enable-preview", "--source", String.valueOf(Runtime.version().feature())));
		}

		return options;

	}

	private static String join (List<Path> paths) {

		return paths.stream().filter(Files::exists).map(Path::toString).collect(Collectors.joining(File.pathSeparator));

	}

	private static List<Unverified> syntaxErrors (DiagnosticCollector<JavaFileObject> diagnostics, Map<URI, SourceText> texts) {

		// 1つの誤りから何件も出るので、ファイルごとに最初の1件だけにする
		Map<String, Unverified> first = new LinkedHashMap<>();

		for (Diagnostic<? extends JavaFileObject> it : diagnostics.getDiagnostics()) {
			SourceText source = it.getSource() == null ? null : texts.get(it.getSource().toUri());
			if (it.getKind() == Diagnostic.Kind.ERROR && source != null) {
				first.putIfAbsent(source.name(), new Unverified(source.name(), (int) Math.max(1, it.getLineNumber()), 0
					, "構文の誤りがあり、そのあたりを見ていない（%s）".formatted(it.getMessage(Locale.getDefault()).lines().findFirst().orElse(""))));
			}
		}

		return List.copyOf(first.values());

	}

	private static List<Unverified> duplicates (DiagnosticCollector<JavaFileObject> diagnostics, Map<URI, SourceText> texts) {

		return diagnostics.getDiagnostics().stream()
			.filter(it -> DUPLICATE_CLASS.equals(it.getCode()) && it.getSource() != null && texts.containsKey(it.getSource().toUri()))
			.map(it -> new Unverified(texts.get(it.getSource().toUri()).name(), (int) Math.max(1, it.getLineNumber()), 0
				, "同じ名前のクラスがほかのファイルにもある（こちらは型を付けられないので、名前だけで見た）"))
			.toList();

	}

	private static void unresolved (JavaFile file, List<Unverified> unverified) {

		List<TreePath> calls = file.calls().stream().filter(call -> file.types().method(call) == null).toList();

		if (!calls.isEmpty()) {
			unverified.add(new Unverified(file.source().name(), file.nameLine(calls.get(0)), calls.size()
				, "型の分からない呼び出しが %d 件ある（名前だけで見た）".formatted(calls.size())));
		}

	}

	/** 読み終えているソース（もう1度ディスクを読まない） */
	private static final class Source extends SimpleJavaFileObject {

		private final SourceText text;

		private Source (SourceText text) {

			super(text.path().toUri(), Kind.SOURCE);
			this.text = text;

		}

		@Override
		public CharSequence getCharContent (boolean ignoreEncodingErrors) {

			return text.raw();

		}

	}

}
