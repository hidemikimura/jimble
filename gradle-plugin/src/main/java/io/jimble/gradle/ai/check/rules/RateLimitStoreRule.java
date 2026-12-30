package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.Set;

/**
 * J404：流量制限の置き場を直に数える
 *
 * <p>置き場を包むクラス（{@code RateLimitStore} の実装）の中は出さない。</p>
 */
public final class RateLimitStoreRule extends JavaRule {

	/**
	 * コンストラクタ
	 */
	public RateLimitStoreRule () {

		super("J404", Level.WARN, JimbleChecker.DOCS + "ratelimit.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath call : file.calls(Set.of("consume"))) {
			if (isStore(file, call) && !insideStore(file, call)) {
				reportName(report, file, call
					, "流量制限の置き場を直に数えている。オフの設定（rate_limit.enabled）・鍵が空のときの扱い・宣言ごとの枠の分け方が抜け、置き場が落ちると例外になる"
					, "RateLimits.tryConsume(...) を使う。ただし tryConsume は、置き場が落ちたときは通す。落ちたときに断りたい所（課金・認証など）は、このままが正しいので // jimble-check:ignore J404 と書く");
			}
		}

	}

	private static boolean isStore (JavaFile file, TreePath call) {

		Verdict verdict = file.types().owner(call, Jimble.RATE_LIMIT_STORE);
		TreePath receiver = JavaTypes.receiver(call);

		return verdict == Verdict.YES || verdict == Verdict.UNKNOWN && receiver != null
			&& Calls.chain(receiver).stream().anyMatch(it -> file.types().isStaticCall(it, Jimble.RATE_LIMITS));

	}

	private static boolean insideStore (JavaFile file, TreePath call) {

		for (TreePath at = call; at != null; at = at.getParentPath()) {
			if (at.getLeaf() instanceof ClassTree && file.types().element(at) != null
				&& file.types().isA(file.types().element(at).asType(), Jimble.RATE_LIMIT_STORE)) {
				return true;
			}
		}

		return false;

	}

}
