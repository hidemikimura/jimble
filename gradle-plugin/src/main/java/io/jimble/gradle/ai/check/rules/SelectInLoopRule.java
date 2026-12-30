package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.CodeBase;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Report;
import io.jimble.gradle.ai.check.SourceText;

import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * J705：ループの1件ごとの SELECT（N+1）
 *
 * <p>
 * <b>ループの変数が SELECT の引数に流れているときだけ</b>出す（{@link LoopSelects}）。
 * まとめて読む分割（変数がリスト・{@code in(...)} に渡している）、ページ送り、DB を順に回すもの、
 * 行のロックを1件ずつ取るもの、{@code while}、テストのソースは出さない。
 * </p>
 */
public final class SelectInLoopRule extends JavaRule {

	private static final Set<String> ITERATES = Set.of("forEach", "forEachOrdered", "map", "mapToInt", "mapToLong", "mapToDouble", "mapToObj"
		, "flatMap", "filter", "peek", "anyMatch", "allMatch", "noneMatch", "removeIf", "replaceAll");

	private static final List<String> ITERABLES = List.of("java.lang.Iterable", "java.util.Map", "java.util.stream.BaseStream");

	/**
	 * コンストラクタ
	 */
	public SelectInLoopRule () {

		super("J705", Level.WARN, JimbleChecker.DOCS + "sql.md");

	}

	@Override
	public void checkProject (List<JavaFile> files, List<SourceText> conf, Report report) {

		CodeBase code = new CodeBase(files);

		for (JavaFile file : files.stream().filter(it -> !isTest(it)).toList()) {

			// 入れ子のループでは、同じ呼び出しを2度見る
			Set<Tree> reported = Collections.newSetFromMap(new IdentityHashMap<>());

			for (Loop loop : loops(file)) {
				for (LoopSelects.Hit hit : LoopSelects.find(code, file, loop.body(), loop.variables())) {
					if (reported.add(hit.call().getLeaf())) {
						reportName(report, file, hit.call()
							, "ループの1件ごとに SELECT している（%s）。件数と同じ数の SQL が流れ、データが増えてから遅くなる".formatted(String.join(" → ", hit.route()))
							, "ループの前に ID を集めて Post.id.in(ids) で1度に引き、Map に詰めて使う（空の一覧は in に渡せないので、先に分ける）。必ず数件と分かっているなら // jimble-check:ignore J705 と書く");
					}
				}
			}

		}

	}

	/* ループの中身と、1件ごとに変わる変数。メソッド参照なら変数は空 */
	private record Loop(TreePath body, Set<String> variables) {
	}

	private static List<Loop> loops (JavaFile file) {

		List<Loop> found = new ArrayList<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitEnhancedForLoop (EnhancedForLoopTree node, Void unused) {

				if (!isGroup(file, new TreePath(getCurrentPath(), node.getVariable()))) {
					found.add(new Loop(new TreePath(getCurrentPath(), node.getStatement()), Set.of(node.getVariable().getName().toString())));
				}
				return super.visitEnhancedForLoop(node, unused);

			}

			@Override
			public Void visitForLoop (ForLoopTree node, Void unused) {

				Set<String> counters = counters(node);
				if (!counters.isEmpty()) {
					found.add(new Loop(new TreePath(getCurrentPath(), node.getStatement()), counters));
				}
				return super.visitForLoop(node, unused);

			}

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				if (iterates(file, getCurrentPath())) {
					for (TreePath argument : Calls.arguments(getCurrentPath())) {
						if (argument.getLeaf() instanceof MemberReferenceTree) {
							found.add(new Loop(argument, Set.of()));
						} else if (argument.getLeaf() instanceof LambdaExpressionTree lambda) {
							Set<String> names = new LinkedHashSet<>();
							lambda.getParameters().stream().filter(it -> !isGroup(file, new TreePath(argument, it)))
								.forEach(it -> names.add(it.getName().toString()));
							if (!names.isEmpty()) {
								found.add(new Loop(new TreePath(argument, lambda.getBody()), names));
							}
						}
					}
				}
				return super.visitMethodInvocation(node, unused);

			}

		}.scan(file.unit(), null);

		return found;

	}

	/* i++ で進む変数だけ（i += 100 の分割や、最後の ID で進むキーセットは、1件ごとではない） */
	private static Set<String> counters (ForLoopTree loop) {

		Set<String> found = new LinkedHashSet<>();
		loop.getUpdate().stream().map(ExpressionStatementTree::getExpression)
			.filter(it -> it instanceof UnaryTree unary && unary.getExpression() instanceof IdentifierTree)
			.forEach(it -> found.add(((UnaryTree) it).getExpression().toString()));

		return found;

	}

	/* 1件ではなく、まとまり（分割した ID の一覧など）か */
	private static boolean isGroup (JavaFile file, TreePath variable) {

		TypeMirror type = file.types().type(variable);
		if (type == null) {
			String written = String.valueOf(((VariableTree) variable.getLeaf()).getType());
			return written.matches("(?:List|Set|Collection)\\b.*");
		}

		return type.getKind() == TypeKind.ARRAY || file.types().isA(type, "java.lang.Iterable");

	}

	/* 一覧か Stream を回すものか（Optional の map は回さない） */
	private static boolean iterates (JavaFile file, TreePath call) {

		TreePath receiver = JavaTypes.receiver(call);
		String name = JavaTypes.name(call);
		if (receiver == null || !ITERATES.contains(name)) {
			return false;
		}

		List<Verdict> verdicts = ITERABLES.stream().map(it -> file.types().typeIs(receiver, it)).toList();
		if (!verdicts.contains(Verdict.UNKNOWN)) {
			return verdicts.contains(Verdict.YES);
		}

		return name.startsWith("forEach") || Calls.chain(receiver).stream().anyMatch(it -> JavaTypes.name(it).equals("stream"));

	}

}
