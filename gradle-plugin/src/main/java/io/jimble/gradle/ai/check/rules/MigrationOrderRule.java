package io.jimble.gradle.ai.check.rules;

import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.CallFlow;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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

		List<TreePath> loads = file.staticCalls(Jimble.DB_UTIL, "load");
		List<TreePath> installs = file.staticCalls(Jimble.MIGRATION, "install");
		if (loads.isEmpty() || installs.isEmpty()) {
			return;
		}

		Set<TreePath> late = new LinkedHashSet<>();
		for (TreePath body : file.bodies()) {
			List<TreePath> calls = CallFlow.of(file, body).calls();
			int load = Order.first(calls, loads);
			int install = Order.first(calls, installs);
			if (load >= 0 && install > load) {
				late.add(Order.origin(calls.get(install), installs));
			}
		}

		for (TreePath call : late) {
			report(report, file, call
				, "Migration.install() が DBUtil.load(...) のあとにある。登録した処理はもう走り終わっているので、マイグレーションは黙って流れない"
				, "Migration.install() を DBUtil.load(...) の前に移す（流れるのは load の中）");
		}

	}

}
