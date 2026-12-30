package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * J305：バッチの終了コードを isExecuted() で決める（失敗しても 0 で終わる）
 *
 * <p>
 * 同じメソッドで {@code completed} / {@code error} / {@code canceled} のどれかを見ていれば、失敗を分けているものとして出さない。
 * </p>
 *
 * <p>
 * {@code isSuccess()} / {@code exitCode(...)} は、<b>終了コードの式か、終わり方を分ける if の条件で使っているとき</b>だけ、
 * 失敗を分けているものとみなす（ログに出しているだけなら、これまでどおり出す）。
 * </p>
 */
public final class ExitCodeRule extends JavaRule {

	private static final Set<String> RESULTS = Set.of("completed", "error", "canceled");

	/* 失敗を分けられるメソッド（3.6.0） */
	private static final Set<String> JUDGES = Set.of("isSuccess", "exitCode");

	private static final Set<String> EXIT = Set.of("System.exit", "java.lang.System.exit", "exit");

	private static final String RESULT_TYPE = "BatchResult";

	private static final Integer SUCCESS = 0;

	/**
	 * コンストラクタ
	 */
	public ExitCodeRule () {

		super("J305", Level.ERROR, JimbleChecker.DOCS + "batch.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		Set<Tree> executed = resultCalls(file, Set.of("isExecuted"));
		if (executed.isEmpty()) {
			return;
		}

		Set<Tree> judged = resultCalls(file, JUDGES);

		for (TreePath exit : file.staticCalls("java.lang.System", "exit")) {

			Method method = Method.of(exit, executed, judged);

			if (!method.tellsFailure && !method.judges(exit) && (Calls.arguments(exit).stream().anyMatch(it -> method.decides(it.getLeaf())) || method.succeedsIfExecuted(exit))) {
				report(report, file, exit
					, "終了コードを isExecuted() で決めている。isExecuted() は「本体が走ったか」で、例外で終わった error も中断した canceled も true なので、失敗しても 0 で終わり、cron や監視が気づかない"
					, "System.exit(result.exitCode(ExitCodePolicy.completed_only)) にする（3.5 までは result == BatchResult.completed ? 0 : 1）");
			}

		}

	}

	/* BatchResult への呼び出し */
	private static Set<Tree> resultCalls (JavaFile file, Set<String> names) {

		Set<Tree> calls = Collections.newSetFromMap(new IdentityHashMap<>());
		file.calls(names).stream()
			.filter(it -> file.types().owner(it, Jimble.BATCH_RESULT) != Verdict.NO).forEach(it -> calls.add(it.getLeaf()));
		return calls;

	}

	/* System.exit のあるメソッド */
	private static final class Method extends TreeScanner<Void, Void> {

		private final Set<Tree> executed;

		private final Set<Tree> judged;

		/* 終わり方を分けている if の条件 */
		private final List<Tree> conditions = new ArrayList<>();

		/* 1度だけ入れた変数と、入れた式 */
		private final Map<String, Tree> values = new HashMap<>();

		private final Set<String> reassigned = new HashSet<>();

		private boolean tellsFailure;

		private Method (Set<Tree> executed, Set<Tree> judged) {

			this.executed = executed;
			this.judged = judged;

		}

		private static Method of (TreePath exit, Set<Tree> executed, Set<Tree> judged) {

			TreePath at = exit;
			while (!(at.getLeaf() instanceof MethodTree) && at.getParentPath() != null) {
				at = at.getParentPath();
			}

			Method method = new Method(executed, judged);
			method.scan(at.getLeaf(), null);
			return method;

		}

		/* 式か、式の中の変数に入れた式に、isExecuted() があるか */
		private boolean decides (Tree tree) {

			return reaches(tree, executed);

		}

		/* 終了コードの式か条件で、isSuccess() / exitCode(...) を見ているか */
		private boolean judges (TreePath exit) {

			return Calls.arguments(exit).stream().anyMatch(it -> reaches(it.getLeaf(), judged))
				|| conditions.stream().anyMatch(it -> reaches(it, judged));

		}

		private boolean reaches (Tree tree, Set<Tree> calls) {

			return contains(tree, calls) || values.entrySet().stream()
				.anyMatch(it -> !reassigned.contains(it.getKey()) && contains(it.getValue(), calls) && Calls.uses(tree, Set.of(it.getKey())));

		}

		/* if (result.isExecuted()) { System.exit(0); } */
		private boolean succeedsIfExecuted (TreePath exit) {

			if (Calls.arguments(exit).stream().noneMatch(it -> it.getLeaf() instanceof LiteralTree code && SUCCESS.equals(code.getValue()))) {
				return false;
			}

			for (TreePath at = exit; at.getParentPath() != null; at = at.getParentPath()) {
				if (at.getParentPath().getLeaf() instanceof IfTree branch && branch.getThenStatement() == at.getLeaf()) {
					Tree condition = ((ParenthesizedTree) branch.getCondition()).getExpression();
					return executed.contains(condition) || condition instanceof IdentifierTree && decides(condition);
				}
			}

			return false;

		}

		private static boolean contains (Tree tree, Set<Tree> calls) {

			boolean[] found = {false};

			new TreeScanner<Void, Void>() {

				@Override
				public Void scan (Tree node, Void unused) {

					found[0] |= node != null && calls.contains(node);
					return super.scan(node, unused);

				}

			}.scan(tree, null);

			return found[0];

		}

		@Override
		public Void visitIf (IfTree node, Void unused) {

			if (branches(node.getThenStatement()) || branches(node.getElseStatement())) {
				conditions.add(node.getCondition());
			}
			return super.visitIf(node, unused);

		}

		/* 終わる・抜ける・値を入れ替えるか（ログを出すだけの if は、終了コードを分けていない） */
		private static boolean branches (Tree tree) {

			boolean[] found = {false};

			new TreeScanner<Void, Void>() {

				@Override
				public Void scan (Tree node, Void unused) {

					found[0] |= node instanceof ReturnTree || node instanceof ThrowTree || node instanceof AssignmentTree
						|| node instanceof MethodInvocationTree call && EXIT.contains(call.getMethodSelect().toString());
					return super.scan(node, unused);

				}

			}.scan(tree, null);

			return found[0];

		}

		@Override
		public Void visitVariable (VariableTree node, Void unused) {

			if (node.getInitializer() != null) {
				values.put(node.getName().toString(), node.getInitializer());
			}
			return super.visitVariable(node, unused);

		}

		@Override
		public Void visitAssignment (AssignmentTree node, Void unused) {

			reassigned.add(node.getVariable().toString());
			return super.visitAssignment(node, unused);

		}

		@Override
		public Void visitMemberSelect (MemberSelectTree node, Void unused) {

			tellsFailure |= RESULTS.contains(node.getIdentifier().toString()) && node.getExpression().toString().endsWith(RESULT_TYPE);
			return super.visitMemberSelect(node, unused);

		}

		/* switch の case と、static import */
		@Override
		public Void visitIdentifier (IdentifierTree node, Void unused) {

			tellsFailure |= RESULTS.contains(node.getName().toString());
			return null;

		}

	}

}
