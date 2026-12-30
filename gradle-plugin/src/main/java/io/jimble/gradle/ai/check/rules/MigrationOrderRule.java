package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.CallFlow;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * J301：{@code Migration.install()} が {@code DBUtil.load(...)} のあと
 */
public final class MigrationOrderRule extends JavaRule {

	/**
	 * コンストラクタ
	 */
	public MigrationOrderRule () {

		super("J301", Level.ERROR, JimbleChecker.DOCS + "codegen.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		if (file.staticCalls(Jimble.DB_UTIL, "load").isEmpty()) {
			return;
		}

		// 同じ場所を2度言わない（別の本体からもたどり着く）
		Map<Tree, TreePath> late = new LinkedHashMap<>();
		for (TreePath body : file.bodies()) {
			// 起動の手順（Startup）には Migration::install と書くので、メソッド参照も見る
			List<TreePath> calls = CallFlow.withReferences(file, body).calls();
			int load = first(file, calls, Jimble.DB_UTIL, "load");
			int install = first(file, calls, Jimble.MIGRATION, "install");
			if (load >= 0 && install > load) {
				late.putIfAbsent(calls.get(install).getLeaf(), calls.get(install));
			}
		}

		for (TreePath call : late.values()) {
			report(report, file, call
				, "Migration.install() が DBUtil.load(...) のあとにある。登録した処理はもう走り終わっているので、マイグレーションは黙って流れない"
				, "Migration.install() を DBUtil.load(...) の前に移す（流れるのは load の中）");
		}

	}

	private static int first (JavaFile file, List<TreePath> calls, String owner, String name) {

		for (int i = 0; i < calls.size(); i++) {
			if (JavaTypes.name(calls.get(i)).equals(name) && file.types().isStaticCall(calls.get(i), owner)) {
				return i;
			}
		}

		return -1;

	}

}
