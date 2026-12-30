package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.CallFlow;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import javax.lang.model.element.ExecutableElement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * J102：フィルタ（before / after）はあるのに、ルートが1つも無い path のブロック
 *
 * <p>
 * フィルタは<b>書いたブロックのルートにしか付かない</b>（パスには付かない）。
 * 別のブロックで {@code path("/mcp", () -> before(...))} と書いても、MCP のルートには付かず、何にも効かない。
 * </p>
 */
public final class FilterOnlyBlockRule extends JavaRule {

	private static final Set<String> FILTERS = Set.of("before", "after");

	/**
	 * コンストラクタ
	 */
	public FilterOnlyBlockRule () {

		super("J102", Level.WARN, JimbleChecker.DOCS + "routing.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath call : file.calls(Set.of("path"))) {

			for (ExpressionTree argument : ((MethodInvocationTree) call.getLeaf()).getArguments()) {
				if (argument instanceof LambdaExpressionTree && file.types().isRouting(call)
					&& filterOnly(file, new TreePath(call, argument))) {
					reportName(report, file, call
						, "path(...) のブロックに before / after があるのに、ルートが1つも無い。フィルタは書いたブロックのルートにしか付かないので、何にも効かない（同じパスの別のブロックのルートや、McpController のルートにも付かない）"
						, "フィルタを、守りたいルートと同じブロックに書く。MCP なら McpController を継承したクラスの初期化ブロックに before(...) を書く");
				}
			}

		}

	}

	private static boolean filterOnly (JavaFile file, TreePath block) {

		List<TreePath> calls = CallFlow.of(file, block).calls();
		if (calls.stream().anyMatch(call -> mayAddRoutes(file, block, call))) {
			return false;
		}

		List<TreePath> routing = calls.stream()
			.filter(call -> FILTERS.contains(JavaTypes.name(call)) || Jimble.ROUTES.contains(JavaTypes.name(call)))
			.filter(file.types()::isRouting)
			.toList();

		return !routing.isEmpty() && routing.stream().allMatch(call -> FILTERS.contains(JavaTypes.name(call)));

	}

	/* 中を追えない所で、ルートを足しているかもしれないか（ルーターか this を渡す・別のファイルにある親のメソッドを呼ぶ） */
	private static boolean mayAddRoutes (JavaFile file, TreePath block, TreePath call) {

		if (inHandler(block, call) || file.declaration(call) != null) {
			return false;
		}
		if (JavaTypes.receiver(call) == null) {
			ExecutableElement method = file.types().method(call);
			return method == null ? !file.types().isRouting(call) : !method.getEnclosingElement().toString().startsWith("io.jimble.");
		}

		Set<String> routers = new HashSet<>(Set.of("this"));
		((LambdaExpressionTree) block.getLeaf()).getParameters().forEach(it -> routers.add(it.getName().toString()));

		return ((MethodInvocationTree) call.getLeaf()).getArguments().stream().anyMatch(it -> routers.contains(it.toString()));

	}

	/* ブロックの中のさらに内側のラムダ（リクエストのときに動く）の呼び出しか */
	private static boolean inHandler (TreePath block, TreePath call) {

		for (TreePath at = call.getParentPath(); at != null && at.getLeaf() != block.getLeaf(); at = at.getParentPath()) {
			if (at.getLeaf() instanceof LambdaExpressionTree) {
				return true;
			}
			if (at.getLeaf() instanceof MethodTree) {
				return false;
			}
		}

		return false;

	}

}
