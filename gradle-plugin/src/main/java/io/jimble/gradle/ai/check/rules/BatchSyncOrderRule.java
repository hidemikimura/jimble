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
 * J303：{@code BatchRegistry.sync(...)} が {@code BatchRegistry.add(...)} より前
 */
public final class BatchSyncOrderRule extends JavaRule {

	/**
	 * コンストラクタ
	 */
	public BatchSyncOrderRule () {

		super("J303", Level.ERROR, JimbleChecker.DOCS + "batch.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		List<TreePath> syncs = file.staticCalls(Jimble.BATCH_REGISTRY, "sync");
		List<TreePath> adds = file.staticCalls(Jimble.BATCH_REGISTRY, "add");
		if (syncs.isEmpty() || adds.isEmpty()) {
			return;
		}

		Set<TreePath> early = new LinkedHashSet<>();
		for (TreePath body : file.bodies()) {
			List<TreePath> calls = CallFlow.of(file, body).calls();
			int sync = Order.first(calls, syncs);
			if (sync >= 0 && Order.last(calls, adds) > sync) {
				early.add(Order.origin(calls.get(sync), syncs));
			}
		}

		for (TreePath call : early) {
			report(report, file, call
				, "BatchRegistry.sync(...) が BatchRegistry.add(...) より前にある。登録の無い状態で同期すると、全部のバッチが nothing になり、スケジューラが何も回さない"
				, "BatchRegistry.sync(...) を、add(...) を全部済ませたあとに移す");
		}

	}

}
