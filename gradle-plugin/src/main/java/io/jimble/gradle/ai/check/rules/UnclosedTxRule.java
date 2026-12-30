package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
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

import java.util.List;
import java.util.Set;

/**
 * J703：try-with-resources で受けていない begin()（途中の return や例外で、閉じないまま残る）
 *
 * <p>自分で閉じているもの（{@code catch} の中の巻き戻しも）・返すもの・ほかへ渡すもの・フィールドに持つものは出さない。</p>
 */
public final class UnclosedTxRule extends JavaRule {

	/**
	 * コンストラクタ
	 */
	public UnclosedTxRule () {

		super("J703", Level.WARN, JimbleChecker.DOCS + "transaction.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath call : file.calls(Set.of("begin"))) {
			if (file.types().isDbCall(call) && file.types().owner(call, Jimble.TX) != Verdict.YES && leaks(call)) {
				reportName(report, file, call
					, "db.begin() を try-with-resources で受けていない。途中の return や例外で閉じないまま抜け、リクエストが終わるまで接続とロックを握る（書いた分は巻き戻る）"
					, "try (Tx tx = db.begin()) { ... tx.commit(); } で囲むか、db.transaction(tx -> { ... }) にする");
			}
		}

	}

	private static boolean leaks (TreePath call) {

		Tree parent = call.getParentPath().getLeaf();

		if (parent instanceof ExpressionStatementTree) {
			return true;
		}

		// 変数のほかに入れる・返す・渡すものは、受け取った側が閉じる
		return parent instanceof VariableTree variable && call.getParentPath().getParentPath().getLeaf() instanceof BlockTree
			&& !handled(Transactions.enclosingBody(call).getLeaf(), variable.getName().toString());

	}

	/* finally か catch で終わらせる・あとの try で受ける・返す・渡す・入れ直す */
	private static boolean handled (Tree body, String name) {

		boolean[] found = {false};

		new TreeScanner<Void, Void>() {

			@Override
			public Void visitTry (TryTree node, Void unused) {

				found[0] |= node.getResources().stream().anyMatch(it -> it instanceof IdentifierTree id && Calls.isVariable(id, name))
					|| node.getFinallyBlock() != null && ends(node.getFinallyBlock(), name)
					|| node.getCatches().stream().anyMatch(it -> ends(it.getBlock(), name));
				return super.visitTry(node, unused);

			}

			@Override
			public Void visitReturn (ReturnTree node, Void unused) {

				found[0] |= node.getExpression() != null && Calls.isVariable(node.getExpression(), name);
				return super.visitReturn(node, unused);

			}

			@Override
			public Void visitAssignment (AssignmentTree node, Void unused) {

				found[0] |= Calls.isVariable(node.getExpression(), name);
				return super.visitAssignment(node, unused);

			}

			@Override
			public Void visitNewClass (NewClassTree node, Void unused) {

				found[0] |= passed(node.getArguments(), name);
				return super.visitNewClass(node, unused);

			}

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				found[0] |= passed(node.getArguments(), name);
				return super.visitMethodInvocation(node, unused);

			}

		}.scan(body, null);

		return found[0];

	}

	private static boolean passed (List<? extends ExpressionTree> arguments, String name) {

		return arguments.stream().anyMatch(it -> Calls.isVariable(it, name));

	}

	/* tx.close() か tx.rollback() */
	private static boolean ends (Tree block, String name) {

		boolean[] found = {false};

		new TreeScanner<Void, Void>() {

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				String called = node.getMethodSelect().toString();
				found[0] |= called.equals(name + ".close") || called.equals(name + ".rollback");
				return super.visitMethodInvocation(node, unused);

			}

		}.scan(block, null);

		return found[0];

	}

}
