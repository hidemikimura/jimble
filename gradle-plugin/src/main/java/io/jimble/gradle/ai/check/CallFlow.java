package io.jimble.gradle.ai.check;

import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 呼ばれる順に並べた呼び出し
 *
 * <p>
 * 引数と受け手を先に、呼び出しをあとに並べる。<b>同じファイルのメソッド</b>なら、その中も続けて並べる（1つのメソッドは1度だけ）。
 * 分岐は両方とも書いてある順に並ぶ。ファイルの外へは追わない。
 * </p>
 *
 * @param calls		呼び出し
 * @param methods	通ったメソッド（同じファイルのもの）
 */
public record CallFlow(List<TreePath> calls, Set<TreePath> methods) {

	/**
	 * たどる（メソッド参照は追わない。{@code get("/x", this::show)} のように、その場では動かないものが多い）
	 *
	 * @param file	ファイル
	 * @param from	始まり（メソッド・ラムダ・ブロックなど）
	 * @return	呼び出し
	 */
	public static CallFlow of (JavaFile file, TreePath from) {

		return trace(file, from, false);

	}

	/**
	 * メソッド参照（{@code rows.forEach(this::save)}）も、そこで呼ぶものとしてたどる
	 *
	 * @param file	ファイル
	 * @param from	始まり
	 * @return	呼び出しとメソッド参照
	 */
	public static CallFlow withReferences (JavaFile file, TreePath from) {

		return trace(file, from, true);

	}

	private static CallFlow trace (JavaFile file, TreePath from, boolean references) {

		List<TreePath> calls = new ArrayList<>();
		Set<TreePath> methods = new LinkedHashSet<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				TreePath call = getCurrentPath();
				super.visitMethodInvocation(node, unused);
				follow(call);
				return null;

			}

			@Override
			public Void visitMemberReference (MemberReferenceTree node, Void unused) {

				TreePath reference = getCurrentPath();
				super.visitMemberReference(node, unused);
				if (references) {
					follow(reference);
				}
				return null;

			}

			private void follow (TreePath call) {

				calls.add(call);

				TreePath declaration = file.declaration(call);
				if (declaration != null && declaration.getLeaf() != from.getLeaf() && methods.add(declaration)) {
					scan(declaration, null);
				}

			}

		}.scan(from, null);

		return new CallFlow(calls, methods);

	}

}
