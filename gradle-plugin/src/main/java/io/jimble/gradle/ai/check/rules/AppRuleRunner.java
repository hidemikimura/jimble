package io.jimble.gradle.ai.check.rules;

import io.jimble.gradle.ai.check.CheckInput;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Report;
import io.jimble.gradle.ai.check.app.AppRules;
import io.jimble.gradle.ai.check.app.ForbiddenCall;
import io.jimble.gradle.ai.check.app.RequiredColumn;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import java.util.ArrayList;
import java.util.List;

/**
 * アプリの宣言した規則を見る（要件 D-312）
 *
 * <p>
 * <b>宣言の間違いは黙って無視しない。</b>無い列を書いた規則は何も見つけないので、守れているように見えてしまう。
 * </p>
 */
public final class AppRuleRunner {

	private final List<JavaFile> files;

	private final CheckInput input;

	private final Report report;

	private final List<String> errors = new ArrayList<>();

	private AppRuleRunner (List<JavaFile> files, CheckInput input, Report report) {

		this.files = files;
		this.input = input;
		this.report = report;

	}

	/**
	 * 見る
	 *
	 * @param files		Java のファイル
	 * @param input		宣言とソースの置き場
	 * @param report	報告の口
	 * @return	宣言の間違い
	 */
	public static List<String> check (List<JavaFile> files, CheckInput input, Report report) {

		AppRules rules = input.rules();
		if (rules.requiredColumns().isEmpty() && rules.forbiddenCalls().isEmpty()) {
			return List.of();
		}
		if (files.isEmpty()) {
			return List.of("読める Java のソースが無いので、宣言した規則を1つも確かめられない");
		}

		AppRuleRunner runner = new AppRuleRunner(files, input, report);
		runner.requiredColumns(rules.requiredColumns());
		runner.forbiddenCalls(rules.forbiddenCalls());

		return runner.errors;

	}

	private void requiredColumns (List<RequiredColumn> rules) {

		if (rules.isEmpty()) {
			return;
		}

		TableCatalog catalog = TableCatalog.of(files, input.sourcepath());
		List<RequiredColumn> valid = rules.stream().filter(rule -> isValid(rule, catalog)).toList();
		if (valid.isEmpty()) {
			return;
		}

		// 文の組み立ては、どの列でも同じ
		List<Statement> statements = StatementReader.read(files);
		valid.forEach(rule -> new RequiredColumnRule(rule, statements).checkProject(files, List.of(), report));

	}

	private boolean isValid (RequiredColumn rule, TableCatalog catalog) {

		int before = errors.size();
		String id = AppRules.id(rule.name());

		if (catalog.isEmpty()) {
			errors.add("%s: 表のクラス（codegen の生成コード）が1つも見つからないので、列 %s を確かめられない。生成コードを作ってから流すか、DB を使わないモジュールでは宣言しない".formatted(id, rule.column()));
			return false;
		}
		if (!catalog.hasColumn(rule.column())) {
			errors.add("%s: 列 %s を持つ表が無い".formatted(id, rule.column()));
		}

		rule.excludeTables().stream().filter(name -> !catalog.hasTable(name))
			.forEach(name -> errors.add("%s: excludeTables の %s という表が無い".formatted(id, name)));
		packages(id, rule.excludePackages());

		return errors.size() == before;

	}

	private void forbiddenCalls (List<ForbiddenCall> rules) {

		rules.stream().filter(this::isValid).forEach(rule -> {
			ForbiddenCallRule check = new ForbiddenCallRule(rule);
			files.forEach(file -> check.checkFile(file, report));
		});

	}

	private boolean isValid (ForbiddenCall rule) {

		int before = errors.size();
		String id = AppRules.id(rule.name());
		JavaTypes types = files.get(0).types();
		TypeElement type = types.typeElement(rule.className());

		if (type == null) {
			errors.add("%s: %s というクラスが無い".formatted(id, rule.className()));
		} else if (types.members(type).stream().noneMatch(it -> it.getKind() == ElementKind.METHOD && it.getSimpleName().contentEquals(rule.method()))) {
			errors.add("%s: %s に %s というメソッドが無い".formatted(id, rule.className(), rule.method()));
		}

		rule.excludeClasses().stream().filter(name -> types.typeElement(name) == null)
			.forEach(name -> errors.add("%s: excludeClasses の %s というクラスが無い".formatted(id, name)));
		packages(id, rule.excludePackages());

		return errors.size() == before;

	}

	private void packages (String id, List<String> names) {

		names.stream().filter(name -> files.stream().noneMatch(file -> isIn(file, List.of(name))))
			.forEach(name -> errors.add("%s: excludePackages の %s というパッケージが、このモジュールに無い".formatted(id, name)));

	}

	/**
	 * ファイルがそのパッケージ（か、その下）にあるか
	 *
	 * @param file		ファイル
	 * @param packages	パッケージの名前
	 * @return	あれば true
	 */
	static boolean isIn (JavaFile file, List<String> packages) {

		String own = file.unit().getPackageName() == null ? "" : file.unit().getPackageName().toString();

		return packages.stream().anyMatch(name -> own.equals(name) || own.startsWith(name + "."));

	}

}
