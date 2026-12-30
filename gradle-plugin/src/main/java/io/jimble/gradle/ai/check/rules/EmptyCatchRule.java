package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.UnionTypeTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.CallFlow;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * J701：SQL の失敗か、確定できなかったことを捨てる空の catch
 *
 * <p>
 * 出すのは、捨てているものが SQL の失敗でありうるときだけ：
 * (1) トランザクションの中で SQL を流しうるもの、(2) try の中でトランザクションを始めているもの、
 * (3) {@code TransactionException} を名指しで捨てているもの。{@code IOException} など、SQL の失敗を受けない型は見ない。
 * </p>
 */
public final class EmptyCatchRule extends JavaRule {

	/* beginTransaction は 1.x の書き方（2.0 には無いので、いつも型が分からない） */
	private static final Set<String> STARTS = Set.of("begin", "transaction", "transactionResult", "beginTransaction");

	private static final String LEGACY_TX = "DBTransaction";

	/* SQL の失敗を受けてしまう、広い型 */
	private static final Set<String> BROAD = Set.of("java.lang.Throwable", "java.lang.Exception", "java.lang.RuntimeException");

	/**
	 * コンストラクタ
	 */
	public EmptyCatchRule () {

		super("J701", Level.WARN, JimbleChecker.DOCS + "transaction.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		List<TreePath> empty = emptyCatches(file);
		if (empty.isEmpty()) {
			return;
		}

		Set<Tree> transactional = transactional(file);

		for (TreePath caught : empty) {
			if (discardsSqlFailure(file, caught, transactional)) {
				report(report, file, caught
					, "空の catch がある。トランザクションの中で SQL の失敗を捨てても tx.commit() は DB_004 で断る。外で TransactionException を捨てると、保存できていないのに成功を返す"
					, "捨てずに投げ直す（非検査なので throws は要らない）。受け止めて続けたいなら、トランザクションの外で受けて新しい Tx でやり直す");
			}
		}

	}

	private static List<TreePath> emptyCatches (JavaFile file) {

		List<TreePath> found = new ArrayList<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitCatch (CatchTree node, Void unused) {

				if (node.getBlock().getStatements().isEmpty()) {
					found.add(getCurrentPath());
				}
				return super.visitCatch(node, unused);

			}

		}.scan(file.unit(), null);

		return found;

	}

	private static boolean discardsSqlFailure (JavaFile file, TreePath caught, Set<Tree> transactional) {

		List<TreePath> types = caughtTypes(caught);

		if (types.stream().anyMatch(type -> file.types().isClass(type, Jimble.TX_EXCEPTION))) {
			return true;
		}
		if (types.stream().noneMatch(type -> catchesSql(file, type))) {
			return false;
		}

		TreePath tryPath = caught.getParentPath();
		TryTree tryTree = (TryTree) tryPath.getLeaf();
		List<TreePath> calls = Stream.concat(tryTree.getResources().stream(), Stream.of(tryTree.getBlock()))
			.flatMap(part -> CallFlow.withReferences(file, new TreePath(tryPath, part)).calls().stream())
			.toList();

		if (tryTree.getResources().stream().anyMatch(it -> isTx(file, new TreePath(tryPath, it)))
			|| calls.stream().anyMatch(call -> startsTransaction(file, call))) {
			return true;
		}

		return insideTransaction(tryPath, transactional) && calls.stream().anyMatch(call -> mayRunSql(file, call));

	}

	private static List<TreePath> caughtTypes (TreePath caught) {

		VariableTree parameter = ((CatchTree) caught.getLeaf()).getParameter();
		TreePath declared = new TreePath(new TreePath(caught, parameter), parameter.getType());

		return declared.getLeaf() instanceof UnionTypeTree union
			? union.getTypeAlternatives().stream().map(it -> new TreePath(declared, it)).toList() : List.of(declared);

	}

	private static boolean catchesSql (JavaFile file, TreePath type) {

		TypeMirror mirror = file.types().type(type);

		// 型が分からなければ、受けるかもしれないものとして見る
		return mirror == null || file.types().isA(mirror, Jimble.SQL_EXCEPTION) || BROAD.contains(mirror.toString());

	}

	// region トランザクションの中か

	/* 中身がトランザクションの中で動くもの（ラムダ・try のブロック・メソッド） */
	private static Set<Tree> transactional (JavaFile file) {

		List<TreePath> starts = new ArrayList<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				TreePath call = getCurrentPath();
				if (startsTransaction(file, call)) {
					List<TreePath> bodies = node.getArguments().stream().filter(LambdaExpressionTree.class::isInstance)
						.map(it -> new TreePath(call, it)).toList();
					starts.addAll(bodies);
					// db.begin() を変数に入れているときは、メソッドのどこまでが中かを決められないので、全体を中とみなす
					if (bodies.isEmpty() && !isResource(call)) {
						starts.add(enclosingBody(call));
					}
				}
				return super.visitMethodInvocation(node, unused);

			}

			@Override
			public Void visitTry (TryTree node, Void unused) {

				if (node.getResources().stream().anyMatch(it -> isTx(file, new TreePath(getCurrentPath(), it)))) {
					starts.add(new TreePath(getCurrentPath(), node.getBlock()));
				}
				return super.visitTry(node, unused);

			}

			@Override
			public Void visitMethod (MethodTree node, Void unused) {

				if (node.getParameters().stream().anyMatch(it -> isTx(file, new TreePath(getCurrentPath(), it)))) {
					starts.add(getCurrentPath());
				}
				return super.visitMethod(node, unused);

			}

		}.scan(file.unit(), null);

		Set<Tree> inside = new HashSet<>();
		for (TreePath start : starts) {
			inside.add(start.getLeaf());
			CallFlow.withReferences(file, start).methods().forEach(it -> inside.add(it.getLeaf()));
		}

		return inside;

	}

	private static boolean insideTransaction (TreePath path, Set<Tree> transactional) {

		for (TreePath at = path; at != null; at = at.getParentPath()) {
			if (transactional.contains(at.getLeaf())) {
				return true;
			}
		}

		return false;

	}

	private static boolean isResource (TreePath call) {

		TreePath variable = call.getParentPath();
		return variable.getLeaf() instanceof VariableTree
			&& variable.getParentPath().getLeaf() instanceof TryTree;

	}

	/* いちばん内側のラムダかメソッド。初期化ブロックとフィールドは、クラスのすぐ下のもの */
	private static TreePath enclosingBody (TreePath path) {

		TreePath at = path;
		while (!(at.getLeaf() instanceof MethodTree || at.getLeaf() instanceof LambdaExpressionTree
			|| at.getParentPath() == null || at.getParentPath().getLeaf() instanceof ClassTree)) {
			at = at.getParentPath();
		}

		return at;

	}

	private static boolean isTx (JavaFile file, TreePath variable) {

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
			|| declared.getInitializer() instanceof MethodInvocationTree && startsTransaction(file, new TreePath(variable, declared.getInitializer()));

	}

	private static boolean startsTransaction (JavaFile file, TreePath call) {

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

	// endregion

	/* JDK のメソッドと jimble の下回りは SQL を流さない。同じファイルのメソッドは、中の呼び出しのほうで見る */
	private static boolean mayRunSql (JavaFile file, TreePath call) {

		if (file.declaration(call) != null) {
			return false;
		}

		ExecutableElement method = file.types().method(call);
		if (method == null) {
			return true;
		}

		String owner = ((TypeElement) method.getEnclosingElement()).getQualifiedName().toString();
		return !owner.startsWith("java.") && !owner.startsWith("javax.") && !owner.startsWith("io.jimble.util.");

	}

}
