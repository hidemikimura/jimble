package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 式と呼び出しの見方（規則どうしで使い回すもの）
 */
final class Calls {

	/* 「あとで動かすもの」を溜めるメソッドと、別のスレッドへ渡すメソッド（List<Runnable> の add、確定したあとに動かす口、Executor など） */
	private static final Pattern DEFERS = Pattern.compile("add|addLast|offer|(?:after|on)\\w*Commit\\w*"
		+ "|execute|submit|fork|schedule\\w*|\\w+Async|startVirtualThread");

	private Calls () {
	}

	/**
	 * その場で動く呼び出し（メソッド参照も）。あとで動くラムダと、中で宣言したクラスの中は数えない
	 *
	 * @param from	始まり
	 * @return	呼び出し
	 */
	static List<TreePath> immediate (TreePath from) {

		List<TreePath> found = new ArrayList<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				found.add(getCurrentPath());
				return super.visitMethodInvocation(node, unused);

			}

			@Override
			public Void visitMemberReference (MemberReferenceTree node, Void unused) {

				if (runsHere(node)) {
					found.add(getCurrentPath());
				}
				return super.visitMemberReference(node, unused);

			}

			@Override
			public Void visitLambdaExpression (LambdaExpressionTree node, Void unused) {

				return runsHere(node) ? super.visitLambdaExpression(node, unused) : null;

			}

			@Override
			public Void visitClass (ClassTree node, Void unused) {

				return null;

			}

			/* メソッドに渡したラムダは、そこで動くものとみなす。変数に入れる・返す・溜めるものは、あとで動く */
			private boolean runsHere (Tree node) {

				return node == from.getLeaf() || getCurrentPath().getParentPath().getLeaf() instanceof MethodInvocationTree
					&& !deferred(getCurrentPath());

			}

		}.scan(from, null);

		return found;

	}

	/**
	 * あとで動かすために渡したラムダ（かメソッド参照）か
	 *
	 * @param lambda	ラムダ
	 * @return	そうなら true
	 */
	static boolean deferred (TreePath lambda) {

		TreePath parent = lambda.getParentPath();
		return parent.getLeaf() instanceof MethodInvocationTree && DEFERS.matcher(JavaTypes.name(parent)).matches();

	}

	/**
	 * つないだ呼び出し
	 *
	 * @param path	いちばん後ろの呼び出し
	 * @return	後ろから順
	 */
	static List<TreePath> chain (TreePath path) {

		List<TreePath> found = new ArrayList<>();
		for (TreePath at = path; at != null && at.getLeaf() instanceof MethodInvocationTree; at = JavaTypes.receiver(at)) {
			found.add(at);
		}

		return found;

	}

	/**
	 * その場で {@code SQL.xxx(...)} から組み立てているか
	 *
	 * @param file	ファイル
	 * @param path	式
	 * @param names	入口のメソッド（{@code select} など）
	 * @return	つないだ呼び出し（違えば空）
	 */
	static List<TreePath> builder (JavaFile file, TreePath path, Set<String> names) {

		List<TreePath> chain = chain(path);
		if (chain.isEmpty()) {
			return List.of();
		}

		TreePath first = chain.get(chain.size() - 1);
		return names.contains(JavaTypes.name(first)) && file.types().isStaticCall(first, Jimble.SQL) ? chain : List.of();

	}

	/**
	 * 引数
	 *
	 * @param call	呼び出し
	 * @return	引数の場所
	 */
	static List<TreePath> arguments (TreePath call) {

		return call.getLeaf() instanceof MethodInvocationTree invocation
			? invocation.getArguments().stream().map(it -> new TreePath(call, it)).toList() : List.of();

	}

	/**
	 * その名前の変数を使っているか
	 *
	 * @param tree	式
	 * @param names	名前
	 * @return	使っていれば true
	 */
	static boolean uses (Tree tree, Set<String> names) {

		return Boolean.TRUE.equals(new TreeScanner<Boolean, Void>() {

			@Override
			public Boolean visitIdentifier (IdentifierTree node, Void unused) {

				return names.contains(node.getName().toString());

			}

			@Override
			public Boolean reduce (Boolean a, Boolean b) {

				return Boolean.TRUE.equals(a) || Boolean.TRUE.equals(b);

			}

		}.scan(tree, null));

	}

	/**
	 * 中に書いてある文字
	 *
	 * @param tree	式
	 * @return	文字
	 */
	static List<String> strings (Tree tree) {

		List<String> found = new ArrayList<>();

		new TreeScanner<Void, Void>() {

			@Override
			public Void visitLiteral (LiteralTree node, Void unused) {

				if (node.getValue() instanceof String text) {
					found.add(text);
				}
				return null;

			}

		}.scan(tree, null);

		return found;

	}

	/**
	 * 式がその名前の変数そのものか
	 *
	 * @param tree	式
	 * @param name	名前
	 * @return	そうなら true
	 */
	static boolean isVariable (ExpressionTree tree, String name) {

		return tree instanceof IdentifierTree identifier && identifier.getName().contentEquals(name);

	}

}
