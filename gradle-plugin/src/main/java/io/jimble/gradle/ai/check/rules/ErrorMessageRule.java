package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import javax.lang.model.element.VariableElement;
import java.util.Set;

/**
 * J601：500 番台でも例外のメッセージを返すエラーハンドラ
 *
 * <p>
 * 500 番台の例外のメッセージには、DB の誤り（重複したキーの値など）や内部のパスが入る。
 * ラムダの中で {@code getMessage()} を（ログ以外に）使っていて、500 番台かどうかを比べていなければ出す。メソッド参照は見ない。
 * </p>
 */
public final class ErrorMessageRule extends JavaRule {

	private static final Set<Tree.Kind> COMPARISONS = Set.of(Tree.Kind.LESS_THAN, Tree.Kind.LESS_THAN_EQUAL
		, Tree.Kind.GREATER_THAN, Tree.Kind.GREATER_THAN_EQUAL, Tree.Kind.EQUAL_TO, Tree.Kind.NOT_EQUAL_TO);

	/* status < 500 / status <= 499 / status / 100 == 5 */
	private static final Set<Integer> BOUNDARIES = Set.of(500, 499);

	private static final int CENTURY = 100;

	/**
	 * コンストラクタ
	 */
	public ErrorMessageRule () {

		super("J601", Level.WARN, JimbleChecker.DOCS + "errors.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath call : file.calls(Set.of("error"))) {

			for (ExpressionTree argument : ((MethodInvocationTree) call.getLeaf()).getArguments()) {
				if (argument instanceof LambdaExpressionTree && isErrorHandler(file, call)
					&& leaks(file, new TreePath(call, argument))) {
					reportName(report, file, call
						, "error(...) のハンドラが、500 番台でも例外のメッセージ（getMessage()）を返している。DB の誤りや内部のパスが相手に届く"
						, "500 番台は決まった文言にする：statusCode < 500 ? cause.getMessage() : \"サーバーで問題が起きました\"（中身はログで見る）");
				}
			}

		}

	}

	private static boolean isErrorHandler (JavaFile file, TreePath call) {

		if (!file.types().isRouting(call)) {
			return false;
		}

		// 型が分からないときは、受け手の名前で狭める（logger.error(() -> ...) など）
		TreePath receiver = JavaTypes.receiver(call);
		return receiver == null || file.types().type(receiver) != null || JavaTypes.lastName(receiver.getLeaf()).equals("router");

	}

	private static boolean leaks (JavaFile file, TreePath handler) {

		boolean[] message = new boolean[1];
		boolean[] compared = new boolean[1];

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				if (isLog(file, getCurrentPath())) {
					return null;
				}
				message[0] |= node.getArguments().isEmpty() && JavaTypes.name(getCurrentPath()).equals("getMessage");
				return super.visitMethodInvocation(node, unused);

			}

			@Override
			public Void visitBinary (BinaryTree node, Void unused) {

				compared[0] |= COMPARISONS.contains(node.getKind())
					&& (isBoundary(file, new TreePath(getCurrentPath(), node.getLeftOperand()))
						|| isBoundary(file, new TreePath(getCurrentPath(), node.getRightOperand())));
				return super.visitBinary(node, unused);

			}

			@Override
			public Void visitCase (CaseTree node, Void unused) {

				compared[0] |= node.getExpressions().stream().anyMatch(it -> isBoundary(file, new TreePath(getCurrentPath(), it)));
				return super.visitCase(node, unused);

			}

		}.scan(handler, null);

		return message[0] && !compared[0];

	}

	/* ログに書くだけなら相手には届かない（jimble の Log と、名前が Log / Logger で終わるもの） */
	private static boolean isLog (JavaFile file, TreePath call) {

		TreePath receiver = JavaTypes.receiver(call);

		return receiver != null && (file.types().isClass(receiver, Jimble.LOG)
			|| JavaTypes.lastName(receiver.getLeaf()).matches("(?i)(?:\\w*log|\\w*logger)"));

	}

	private static boolean isBoundary (JavaFile file, TreePath operand) {

		Tree tree = operand.getLeaf();

		if (tree instanceof BinaryTree divide && tree.getKind() == Tree.Kind.DIVIDE) {
			return divide.getRightOperand() instanceof LiteralTree literal && Integer.valueOf(CENTURY).equals(literal.getValue());
		}
		if (tree instanceof LiteralTree literal) {
			return BOUNDARIES.contains(literal.getValue());
		}

		return file.types().element(operand) instanceof VariableElement constant && constant.getConstantValue() != null
			&& BOUNDARIES.contains(constant.getConstantValue());

	}

}
