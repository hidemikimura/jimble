package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * J401：外側の {@code before(Auth::guard)} と、種別（{@code Auth.REALM}）のブロックの中の {@code Remember.restore}
 *
 * <p>
 * アプリ全体の {@code before} は、ブロックの {@code before} より先に走る。
 * <b>外側に guard があり、内側のブロックに restore がある</b>と、覚えていても restore が思い出す前に 401 になる。
 * となりのブロックの guard は、どれだけ浅くても関係ない。
 * </p>
 */
public final class GuardOrderRule extends JavaRule {

	/**
	 * コンストラクタ
	 */
	public GuardOrderRule () {

		super("J401", Level.ERROR, JimbleChecker.DOCS + "auth.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		List<TreePath> filters = file.calls(Set.of("before")).stream().filter(file.types()::isRouting).toList();
		List<TreePath> guards = filters.stream().filter(it -> uses(file, it, Jimble.AUTH, "guard")).toList();
		List<TreePath> restores = filters.stream().filter(it -> uses(file, it, Jimble.REMEMBER, "restore")).toList();

		if (guards.isEmpty() || restores.isEmpty() || !usesRealm(file)) {
			return;
		}

		for (TreePath restore : restores) {

			List<Tree> scopes = scopes(restore);
			List<Tree> outer = scopes.subList(1, scopes.size());

			if (guards.stream().anyMatch(guard -> outer.contains(scopes(guard).get(0))
				&& file.start(guard.getLeaf()) < file.start(restore.getLeaf()))) {
				report(report, file, restore
					, "ブロックの中の Remember.restore より先に、外側の before(Auth::guard) が走る。覚えていても毎回 401 になる"
					, "種別（Auth.REALM）を付けたブロックでは、restore と guard の両方をブロックの中に置く（外側の guard は種別なしのブロックへ移す）");
			}

		}

	}

	/* フィルタの中で、その型のメソッドを使っているか（Auth::guard でも、context -> Auth.guard(context) でも） */
	private static boolean uses (JavaFile file, TreePath filter, String owner, String method) {

		boolean[] found = new boolean[1];

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMemberReference (MemberReferenceTree node, Void unused) {

				found[0] |= node.getName().contentEquals(method)
					&& file.types().isClass(new TreePath(getCurrentPath(), node.getQualifierExpression()), owner);
				return super.visitMemberReference(node, unused);

			}

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				found[0] |= JavaTypes.name(getCurrentPath()).equals(method) && file.types().isStaticCall(getCurrentPath(), owner);
				return super.visitMethodInvocation(node, unused);

			}

		}.scan(filter, null);

		return found[0];

	}

	private static boolean usesRealm (JavaFile file) {

		boolean[] found = new boolean[1];

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMemberSelect (MemberSelectTree node, Void unused) {

				found[0] |= node.getIdentifier().contentEquals("REALM")
					&& file.types().isClass(new TreePath(getCurrentPath(), node.getExpression()), Jimble.AUTH);
				return super.visitMemberSelect(node, unused);

			}

			@Override
			public Void visitIdentifier (IdentifierTree node, Void unused) {

				found[0] |= node.getName().contentEquals("REALM");
				return super.visitIdentifier(node, unused);

			}

		}.scan(file.unit(), null);

		return found[0];

	}

	/* 囲んでいるブロック（内側が先）。初期化ブロックとコンストラクタは、どれもクラスのものとして1つにまとめる */
	private static List<Tree> scopes (TreePath path) {

		List<Tree> scopes = new ArrayList<>();

		for (TreePath at = path.getParentPath(); at != null; at = at.getParentPath()) {
			Tree tree = at.getLeaf();
			boolean initializer = tree instanceof BlockTree && at.getParentPath().getLeaf() instanceof ClassTree;
			boolean method = tree instanceof MethodTree declared && !declared.getName().contentEquals("<init>");
			if (tree instanceof LambdaExpressionTree || method || tree instanceof ClassTree && !scopes.contains(tree)) {
				scopes.add(tree);
			} else if (initializer) {
				scopes.add(at.getParentPath().getLeaf());
			}
		}

		return scopes;

	}

}
