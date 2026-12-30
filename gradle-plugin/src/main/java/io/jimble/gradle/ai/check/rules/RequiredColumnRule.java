package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.MethodInvocationTree;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.Report;
import io.jimble.gradle.ai.check.SourceText;
import io.jimble.gradle.ai.check.app.AppRules;
import io.jimble.gradle.ai.check.app.RequiredColumn;
import io.jimble.gradle.ai.check.rules.Statement.Answer;
import io.jimble.gradle.ai.check.rules.Statement.Event;
import io.jimble.gradle.ai.check.rules.Variables.Place;

import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * アプリが決めた必須の列（要件 D-312）
 *
 * <p>
 * 列を持つ表ごとに、その列の条件があるかを見る。<b>違反と分かったものと、確かめられないものを分ける。</b>
 * テストのソースは見ない（わざとテナントをまたいで確かめることが多い）。
 * </p>
 */
final class RequiredColumnRule extends JavaRule {

	private final RequiredColumn rule;

	private final List<Statement> statements;

	RequiredColumnRule (RequiredColumn rule, List<Statement> statements) {

		super(AppRules.id(rule.name()), rule.level(), JimbleChecker.DOCS + "gradle.md");
		this.rule = rule;
		this.statements = statements;

	}

	@Override
	public void checkProject (List<JavaFile> files, List<SourceText> conf, Report report) {

		// 1つの表を何か所かで使っていれば、いちばん重い答えを1度だけ出す
		Map<List<Object>, Found> worst = new LinkedHashMap<>();

		statements.stream().flatMap(this::findings)
			.filter(it -> it.answer() != Answer.RESTRICTED)
			.sorted(Comparator.comparing((Found it) -> it.file().source().name()).thenComparingInt(Found::line))
			.forEach(it -> worst.merge(List.of(it.file().source().name(), it.line(), it.key()), it
				, (a, b) -> a.answer().compareTo(b.answer()) >= 0 ? a : b));

		worst.values().forEach(it -> add(report, it));

	}

	/**
	 * 見つけたもの
	 *
	 * @param file		ファイル
	 * @param line		行
	 * @param key		どの表か（同じ表を何度も出さないため）
	 * @param table		表（分からなければ null）
	 * @param answer	答え
	 */
	private record Found(JavaFile file, int line, Object key, TypeElement table, Answer answer) {
	}

	private Stream<Found> findings (Statement statement) {

		Stream<Found> tables = statement.uses().stream().filter(use -> isTarget(use.at().file()))
			.flatMap(use -> statement.tables(use).stream().map(table -> found(statement, table, use)));
		Place clear = statement.blindClear();

		return clear == null || !isTarget(clear.file()) ? tables
			: Stream.concat(tables, Stream.of(new Found(clear.file(), clear.file().nameLine(clear.path()), clear.path().getLeaf(), null, Answer.CLEARED)));

	}

	/* 除くかどうかは、組み立てた所ではなく、使っている所で決める */
	private boolean isTarget (JavaFile file) {

		return !isTest(file) && !AppRuleRunner.isIn(file, rule.excludePackages());

	}

	private Found found (Statement statement, Event table, Event use) {

		Place place = statement.place(table, use);
		int line = place.path().getLeaf() instanceof MethodInvocationTree && place != table.at()
			? place.file().nameLine(place.path()) : place.file().line(place.path());

		return new Found(place.file(), line, table.at().path().getLeaf(), table.table(), answer(statement, table, use));

	}

	private Answer answer (Statement statement, Event table, Event use) {

		TypeElement type = table.table();

		if (type == null) {
			return Answer.OPAQUE;
		}
		if (rule.excludeTables().stream().anyMatch(name -> TableCatalog.isNamed(type, name))) {
			return Answer.RESTRICTED;
		}

		String column = TableCatalog.column(table.at().file().types(), type, rule.column());

		// アプリが作った表の親（abstract）は、どの表か決まっていない
		return column != null ? statement.answer(table, use, column)
			: type.getModifiers().contains(Modifier.ABSTRACT) ? Answer.OPAQUE : Answer.RESTRICTED;

	}

	private void add (Report report, Found found) {

		SourceText source = found.file().source();
		TypeElement table = found.table();

		if (table == null && found.answer() == Answer.CLEARED) {
			unverified(report, found, "受け取ったビルダーの条件を clearWhere で消していて、%s の条件が残るか分からない".formatted(rule.column())
				, "ビルダーを組み立てた所で clearWhere を呼び、そのあとの where に %s の比較を直接書く".formatted(rule.column()));
			return;
		}
		if (table == null || TableCatalog.column(found.file().types(), table, rule.column()) == null) {
			unverified(report, found, "表が変数やメソッドで渡されていて、%s を持つ表か分からない".formatted(rule.column())
				, "表を生成コードのクラス（Post.instance() の形）で同じ文に直接書き、%s を持つ表なら where にその比較も書く".formatted(rule.column()));
			return;
		}

		String name = table.getSimpleName().toString();

		if (found.answer() == Answer.MISSING) {
			report.add(id(), level(), source, found.line()
				, "%s に %s の条件が無い（この列は、WHERE か結合の条件に必ず書く決まり）".formatted(name, rule.column())
				, "%s.%s の比較を、実行する前の where に足す。結合なら、条件のある表の同じ列と on で結んでもよい。OR の片方だけでは絞れない".formatted(name, rule.column())
				, url());
			return;
		}

		unverified(report, found, "%s に %s の条件があるか分からない（%s）".formatted(name, rule.column(), reason(found.answer()))
			, "%s に、%s.%s の比較を直接書く".formatted(place(found.answer()), name, rule.column()));

	}

	private void unverified (Report report, Found found, String reason, String fix) {

		report.unverified(id(), rule.undecidedLevel(), found.file().source(), found.line(), reason
			, "%s。目で確かめたものは、その行か前の行に // %s %s と書く".formatted(fix, JimbleChecker.IGNORE, id()));

	}

	private static String place (Answer answer) {

		return switch (answer) {
			case CLEARED -> "clearWhere のあとの where";
			case CONDITIONAL -> "分岐の外の where";
			default -> "同じ文の where";
		};

	}

	private static String reason (Answer answer) {

		return switch (answer) {
			case CLEARED -> "clearWhere で条件を消している";
			case CONDITIONAL -> "条件が分岐の中にあり、いつも付くとは限らない";
			case OPEN -> "ビルダーをほかで組み立てているか、ほかへ渡している";
			default -> "条件を変数やメソッドで組み立てていて、中が見えない";
		};

	}

}
