package io.jimble.gradle.ai.check.rules;

import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;
import io.jimble.gradle.ai.check.SourceText;

import java.util.List;

/**
 * J302：{@code BatchRegistry.sync} はあるのに、{@code BatchTables.install} がどこにも無い
 */
public final class BatchTablesRule extends JavaRule {

	/**
	 * コンストラクタ
	 */
	public BatchTablesRule () {

		super("J302", Level.ERROR, JimbleChecker.DOCS + "batch.md");

	}

	@Override
	public void checkProject (List<JavaFile> files, List<SourceText> conf, Report report) {

		if (files.stream().anyMatch(file -> !file.staticCalls(Jimble.BATCH_TABLES, "install").isEmpty())) {
			return;
		}

		for (JavaFile file : files) {
			List<TreePath> syncs = file.staticCalls(Jimble.BATCH_REGISTRY, "sync");
			if (!syncs.isEmpty()) {
				report(report, file, syncs.get(0)
					, "BatchTables.install(db) をどこでも呼んでいない。バッチのテーブルはマイグレーションでは作らないので無いままになり、sync() はエラーログを出すだけで落ちない"
					, "DBUtil.load(...) のあと、BatchRegistry.sync(...) の前に BatchTables.install(DBUtil.getMainDB()) を呼ぶ");
				return;
			}
		}

	}

}
