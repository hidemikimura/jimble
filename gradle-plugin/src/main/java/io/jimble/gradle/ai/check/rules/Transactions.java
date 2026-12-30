package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * トランザクションの始まりと範囲
 */
final class Transactions {

	/* beginTransaction は 1.x の書き方（2.0 には無いので、いつも型が分からない） */
	private static final Set<String> STARTS = Set.of("begin", "transaction", "transactionResult", "beginTransaction");

	private static final Set<String> ENDS = Set.of("commit", "rollback", "close");

	private static final String LEGACY_TX = "DBTransaction";

	private Transactions () {
	}

	/**
	 * トランザクションの範囲
	 *
	 * @param body	中身（ラムダ・メソッド参照・try のブロック・メソッド）
	 * @param from	始まりの位置（これより前は外）
	 * @param tx	Tx の変数の名前（無ければ空）
	 */
	record Region(TreePath body, long from, String tx) {

		/**
		 * この呼び出しのときに、まだ終わっていないか
		 *
		 * @param file	ファイル
		 * @param call	範囲の中の呼び出し
		 * @param calls	範囲の中の呼び出しの全部
		 * @return	終わっていなければ true
		 */
		boolean open (JavaFile file, TreePath call, List<TreePath> calls) {

			long at = file.start(call.getLeaf());
			List<TreePath> ends = calls.stream().filter(this::ends).toList();

			return at >= from && ends.stream()
				.noneMatch(end -> file.end(end.getLeaf()) <= at && within(call, reach(end, ends)));

		}

		private boolean ends (TreePath call) {

			TreePath receiver = JavaTypes.receiver(call);
			return !tx.isEmpty() && ENDS.contains(JavaTypes.name(call)) && receiver != null && receiver.getLeaf().toString().equals(tx);

		}

		/* 終わりが効く範囲。分岐の中のものは、その分岐の中でだけ効く */
		private static Tree reach (TreePath end, List<TreePath> ends) {

			TreePath at = end;
			while (at.getParentPath() != null && passes(at, ends)) {
				at = at.getParentPath();
			}

			return at.getLeaf();

		}

		/* ここを抜けたあとにも効くか。try と finally の中のものと、if と else の両方で終わるものは効く */
		private static boolean passes (TreePath at, List<TreePath> ends) {

			Tree parent = at.getParentPath().getLeaf();

			if (parent instanceof IfTree branch && at.getLeaf() != branch.getCondition()) {
				Tree other = at.getLeaf() == branch.getThenStatement() ? branch.getElseStatement() : branch.getThenStatement();
				return other != null && ends.stream().anyMatch(it -> within(it, other));
			}

			return !(at.getLeaf() instanceof BlockTree)
				|| parent instanceof TryTree tried && (tried.getBlock() == at.getLeaf() || tried.getFinallyBlock() == at.getLeaf());

		}

		private static boolean within (TreePath path, Tree tree) {

			for (TreePath at = path; at != null; at = at.getParentPath()) {
				if (at.getLeaf() == tree) {
					return true;
				}
			}

			return false;

		}

	}

	/**
	 * ファイルの中の範囲
	 *
	 * @param file	ファイル
	 * @return	範囲
	 */
	static List<Region> regions (JavaFile file) {

		List<Region> found = new ArrayList<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				TreePath call = getCurrentPath();
				if (starts(file, call)) {
					List<? extends ExpressionTree> bodies = node.getArguments().stream()
						.filter(it -> it instanceof LambdaExpressionTree || it instanceof MemberReferenceTree).toList();
					bodies.forEach(it -> found.add(new Region(new TreePath(call, it), 0
						, it instanceof LambdaExpressionTree lambda && !lambda.getParameters().isEmpty() ? lambda.getParameters().get(0).getName().toString() : "")));
					if (bodies.isEmpty() && !isResource(call)) {
						found.add(new Region(scope(call), file.end(node), variable(call)));
					}
				}
				return super.visitMethodInvocation(node, unused);

			}

			@Override
			public Void visitTry (TryTree node, Void unused) {

				node.getResources().stream().filter(it -> isTx(file, new TreePath(getCurrentPath(), it))).findFirst()
					.ifPresent(it -> found.add(new Region(new TreePath(getCurrentPath(), node.getBlock()), 0, ((VariableTree) it).getName().toString())));
				return super.visitTry(node, unused);

			}

		}.scan(file.unit(), null);

		return found;

	}

	/* Tx の変数が生きている範囲（変数を宣言していなければ、メソッドかラムダの全体） */
	private static TreePath scope (TreePath call) {

		TreePath declared = call.getParentPath();
		return declared.getLeaf() instanceof VariableTree && declared.getParentPath().getLeaf() instanceof BlockTree
			? declared.getParentPath() : enclosingBody(call);

	}

	/**
	 * トランザクションを始める呼び出しか
	 *
	 * @param file	ファイル
	 * @param call	呼び出し
	 * @return	そうなら true
	 */
	static boolean starts (JavaFile file, TreePath call) {

		String name = JavaTypes.name(call);
		if (!STARTS.contains(name)) {
			return false;
		}
		if (file.types().isDbCall(call)) {
			return true;
		}

		boolean unknown = file.types().method(call) == null && file.types().owner(call, Jimble.DB) == Verdict.UNKNOWN;
		boolean lambda = call.getLeaf() instanceof MethodInvocationTree invocation && invocation.getArguments().stream().anyMatch(LambdaExpressionTree.class::isInstance);

		return unknown && (name.equals("beginTransaction") || lambda);

	}

	/**
	 * Tx の変数か
	 *
	 * @param file		ファイル
	 * @param variable	変数の宣言（ほかのものなら false）
	 * @return	そうなら true
	 */
	static boolean isTx (JavaFile file, TreePath variable) {

		if (!(variable.getLeaf() instanceof VariableTree declared)) {
			return false;
		}

		Verdict verdict = file.types().typeIs(variable, Jimble.TX);
		String written = String.valueOf(declared.getType());

		if (verdict != Verdict.UNKNOWN) {
			return verdict == Verdict.YES;
		}

		// var なら、入れているものを見る
		return written.equals(LEGACY_TX) || written.equals("Tx")
			|| declared.getInitializer() instanceof MethodInvocationTree && starts(file, new TreePath(variable, declared.getInitializer()));

	}

	/**
	 * try-with-resources の宣言に書いてあるか
	 *
	 * @param call	呼び出し
	 * @return	そうなら true
	 */
	static boolean isResource (TreePath call) {

		TreePath variable = call.getParentPath();
		return variable.getLeaf() instanceof VariableTree
			&& variable.getParentPath().getLeaf() instanceof TryTree;

	}

	/**
	 * いちばん内側のラムダかメソッド。初期化ブロックとフィールドは、クラスのすぐ下のもの
	 *
	 * @param path	場所
	 * @return	本体
	 */
	static TreePath enclosingBody (TreePath path) {

		TreePath at = path;
		while (!(at.getLeaf() instanceof MethodTree || at.getLeaf() instanceof LambdaExpressionTree
			|| at.getParentPath() == null || at.getParentPath().getLeaf() instanceof ClassTree)) {
			at = at.getParentPath();
		}

		return at;

	}

	/**
	 * 結果を入れている変数の名前
	 *
	 * @param call	呼び出し
	 * @return	名前（入れていなければ空）
	 */
	static String variable (TreePath call) {

		Tree parent = call.getParentPath().getLeaf();
		if (parent instanceof VariableTree declared) {
			return declared.getName().toString();
		}

		return parent instanceof AssignmentTree assigned ? JavaTypes.lastName(assigned.getVariable()) : "";

	}

}
