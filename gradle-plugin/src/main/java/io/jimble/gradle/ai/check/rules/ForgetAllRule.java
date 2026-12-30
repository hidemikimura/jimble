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
 * J402：{@code Remember.forgetAll(...)} だけで、ほかの端末のセッションが残る（要件 F-W-33）
 *
 * <p>同じ流れの中（同じファイルのメソッド越しでもよい）で {@code Auth.revoke} / {@code revokeOthers} を呼んでいれば出さない。</p>
 */
public final class ForgetAllRule extends JavaRule {

	/**
	 * コンストラクタ
	 */
	public ForgetAllRule () {

		super("J402", Level.WARN, JimbleChecker.DOCS + "auth.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		List<TreePath> forgets = file.staticCalls(Jimble.REMEMBER, "forgetAll");
		if (forgets.isEmpty()) {
			return;
		}

		List<TreePath> revokes = file.staticCalls(Jimble.AUTH, "revoke", "revokeOthers");
		List<List<TreePath>> revoking = revokes.isEmpty() ? List.of() : file.bodies().stream()
			.map(body -> CallFlow.of(file, body).calls())
			.filter(calls -> Order.first(calls, revokes) >= 0)
			.toList();

		for (TreePath forget : forgets) {
			if (revoking.stream().noneMatch(calls -> Order.contains(calls, forget))) {
				report(report, file, forget
					, "Remember.forgetAll(...) は remember-me の記憶を消すだけで、ほかの端末でいまログインしているセッションはそのまま入れる"
					, "パスワードを変えたあとなら Auth.revokeOthers(context)、管理画面から締め出すなら Auth.revoke(id)（どちらも中で forgetAll を呼ぶ）");
			}
		}

	}

}
