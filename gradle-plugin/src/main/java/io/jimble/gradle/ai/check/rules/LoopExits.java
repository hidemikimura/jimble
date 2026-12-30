package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreePath;

import java.util.List;

/**
 * 呼んだあとに、必ずループを抜けるか（当たりを1つ見つけて終わるもの。1度しか引かない）
 */
final class LoopExits {

	private static final List<Class<? extends Tree>> BREAKABLE = List.of(SwitchTree.class, SwitchExpressionTree.class
		, ForLoopTree.class, EnhancedForLoopTree.class, WhileLoopTree.class, DoWhileLoopTree.class);

	private LoopExits () {
	}

	/**
	 * 必ず抜けるか
	 *
	 * @param call	呼び出し
	 * @param body	ループの中身
	 * @return	抜けるなら true
	 */
	static boolean follows (TreePath call, TreePath body) {

		// ラムダの return は、次の1件へ進むだけ
		if (body.getParentPath().getLeaf() instanceof LambdaExpressionTree) {
			return false;
		}

		boolean breaks = false;

		for (TreePath at = call; at != null; at = at.getParentPath()) {

			Tree node = at.getLeaf();

			if (node instanceof LambdaExpressionTree) {
				return false;
			}
			if (node instanceof ReturnTree || node instanceof ThrowTree) {
				return true;
			}
			if (BREAKABLE.stream().anyMatch(it -> it.isInstance(node))) {
				// break で抜けるのは、いちばん内側のものだけ
				breaks = false;
			}
			if (node instanceof BlockTree block && !block.getStatements().isEmpty()) {
				StatementTree last = block.getStatements().get(block.getStatements().size() - 1);
				if (last instanceof ReturnTree || last instanceof ThrowTree) {
					return true;
				}
				breaks |= last instanceof BreakTree;
			}
			if (node == body.getLeaf()) {
				return breaks;
			}

		}

		return false;

	}

}
