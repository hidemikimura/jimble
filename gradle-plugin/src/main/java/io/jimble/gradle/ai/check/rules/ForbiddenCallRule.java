package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Report;
import io.jimble.gradle.ai.check.app.AppRules;
import io.jimble.gradle.ai.check.app.ForbiddenCall;

import javax.lang.model.element.TypeElement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * アプリが禁止した呼び出し（要件 D-312）。メソッド参照も見る。クラス自身の中とテストのソースは見ない
 */
final class ForbiddenCallRule extends JavaRule {

	private final ForbiddenCall rule;

	/* 除くクラス（禁止したメソッドのあるクラス自身も） */
	private final List<String> excluded;

	ForbiddenCallRule (ForbiddenCall rule) {

		super(AppRules.id(rule.name()), rule.level(), JimbleChecker.DOCS + "gradle.md");
		this.rule = rule;
		this.excluded = Stream.concat(rule.excludeClasses().stream(), Stream.of(rule.className())).toList();

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		if (isTest(file) || AppRuleRunner.isIn(file, rule.excludePackages())) {
			return;
		}

		String simple = rule.className().substring(rule.className().lastIndexOf('.') + 1);

		for (TreePath call : candidates(file)) {

			Verdict verdict = JavaTypes.name(call).equals(rule.method()) ? file.types().owner(call, rule.className()) : Verdict.NO;

			if (verdict == Verdict.NO || inExcludedClass(file, call)) {
				continue;
			}
			if (verdict == Verdict.UNKNOWN) {
				report.unverified(id(), file.source(), file.nameLine(call), "%s(...) の相手の型が分からない（%s なら禁止した呼び出し）".formatted(rule.method(), simple));
				continue;
			}

			reportName(report, file, call, "%s.%s は、このアプリでは直接呼ばない決まり".formatted(simple, rule.method()), rule.message());

		}

	}

	private static List<TreePath> candidates (JavaFile file) {

		List<TreePath> found = new ArrayList<>(file.calls());

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMemberReference (MemberReferenceTree node, Void unused) {

				found.add(getCurrentPath());
				return super.visitMemberReference(node, unused);

			}

		}.scan(file.unit(), null);

		return found;

	}

	private boolean inExcludedClass (JavaFile file, TreePath call) {

		for (TreePath at = call; at != null; at = at.getParentPath()) {
			if (at.getLeaf() instanceof ClassTree && file.types().element(at) instanceof TypeElement type
				&& excluded.contains(type.getQualifiedName().toString())) {
				return true;
			}
		}

		return false;

	}

}
