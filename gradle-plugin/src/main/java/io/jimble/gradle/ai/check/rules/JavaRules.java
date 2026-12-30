package io.jimble.gradle.ai.check.rules;

import io.jimble.gradle.ai.check.JavaRule;

import java.util.List;

/**
 * Java の規則の一覧。<b>規則を足すときは、クラスを1つ作ってここに並べる</b>（この順に出る）
 */
public final class JavaRules {

	/** 規則 */
	public static final List<JavaRule> ALL = List.of(
		new RequestGetRule(),
		new MigrationOrderRule(),
		new BatchSyncOrderRule(),
		new GuardOrderRule(),
		new ForgetAllRule(),
		new FilterOnlyBlockRule(),
		new LockoutRule(),
		new ErrorMessageRule(),
		new WholeRowRule(),
		new EmptyCatchRule(),
		new BatchTablesRule(),
		new MqTablesRule(),
		new AfterWriteRule(),
		new ExitCodeRule(),
		new RateLimitStoreRule(),
		new UncommittedTxRule(),
		new UnclosedTxRule(),
		new ExternalCallRule(),
		new SelectInLoopRule(),
		new DiscardedResultRule(),
		new UnlinkedExistsRule(),
		new FlatReadRule());

	private JavaRules () {
	}

}
