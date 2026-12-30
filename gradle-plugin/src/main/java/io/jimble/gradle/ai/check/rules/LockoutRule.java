package io.jimble.gradle.ai.check.rules;

import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.CallFlow;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.List;

/**
 * J403：読んでから数えるロックアウト（同時に送られると素通りする）
 *
 * <p>{@code waitSeconds} と {@code fail} は別のメソッドに分かれていてもよい。{@code attempt} を同じ流れで呼んでいるものは数えない。</p>
 */
public final class LockoutRule extends JavaRule {

	/**
	 * コンストラクタ
	 */
	public LockoutRule () {

		super("J403", Level.WARN, JimbleChecker.DOCS + "auth.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		List<TreePath> waits = file.staticCalls(Jimble.LOCKOUT, "waitSeconds");
		List<TreePath> fails = file.staticCalls(Jimble.LOCKOUT, "fail");
		if (waits.isEmpty() || fails.isEmpty()) {
			return;
		}

		List<TreePath> attempts = file.staticCalls(Jimble.LOCKOUT, "attempt");
		List<TreePath> counted = attempts.isEmpty() ? List.of() : file.bodies().stream()
			.map(body -> CallFlow.of(file, body).calls())
			.filter(calls -> Order.first(calls, attempts) >= 0)
			.flatMap(List::stream).toList();

		List<TreePath> openWaits = waits.stream().filter(it -> !Order.contains(counted, it)).toList();
		boolean openFail = fails.stream().anyMatch(it -> !Order.contains(counted, it));

		if (!openWaits.isEmpty() && openFail) {
			report(report, file, openWaits.get(0)
				, "Lockout.waitSeconds(...) で待ち時間を読んでから、Lockout.fail(...) で数えている。待ち時間が開いた瞬間に同時に送られると、どれも「待たなくてよい」を読み、何回でも試せる"
				, "試す前に long wait = Lockout.attempt(key) で数える（0 なら試してよい。0 より大きければ 429 などで断る）。成功したら Lockout.clear(key)");
		}

	}

}
