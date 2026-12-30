package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.Set;

/**
 * J706：捨てると意味が無い結果を捨てている
 *
 * <p>{@code db.select(...)} を捨てるものは出さない（行のロックや、繋がるかの確認で正しいことがある）。
 * {@code RedisLock.tryLock} は J905 が出す。</p>
 */
public final class DiscardedResultRule extends JavaRule {

	private static final Set<String> BUILDERS = Set.of("select", "insert", "update", "delete", "template");

	/**
	 * コンストラクタ
	 */
	public DiscardedResultRule () {

		super("J706", Level.WARN, JimbleChecker.DOCS + "db.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath call : file.calls()) {

			if (!(call.getParentPath().getLeaf() instanceof ExpressionStatementTree)) {
				continue;
			}

			String name = JavaTypes.name(call);

			if (!Calls.builder(file, call, BUILDERS).isEmpty()) {
				add(report, file, call, "SQL を組み立てただけで、実行していない。何も起きず、例外も出ない"
					, "db.update(...) / db.insert(...) / db.selectList(...) などに渡す", "db.md");
			} else if (name.equals("tryConsume") && file.types().isStaticCall(call, Jimble.RATE_LIMITS)) {
				add(report, file, call, "RateLimits.tryConsume(...) の結果を捨てている。数えるだけで、上限を超えても止まらない"
					, "if (!RateLimits.tryConsume(...).allowed()) { ... } で分ける。429 を返すだけでよいなら、ルートに RateLimit.KEY の属性を付ける", "ratelimit.md");
			} else if (name.equals("attempt") && file.types().isStaticCall(call, Jimble.LOCKOUT)) {
				add(report, file, call, "Lockout.attempt(...) の結果を捨てている。数えるだけで、何回でも試せる"
					, "long wait = Lockout.attempt(key) で受け、0 より大きければ 429 などで断る", "auth.md");
			} else if (name.equals("errors") && file.types().owner(call, Jimble.VALIDATION_RULES) == JavaTypes.Verdict.YES) {
				add(report, file, call, "検査の errors(...) の結果を捨てている。errors は例外を投げないので、誤りがあっても先へ進む"
					, "422 で返してよいなら rules.validate(db, input) にする。自分で返すなら、結果が空かを見る", "validation.md");
			}

		}

	}

	private void add (Report report, JavaFile file, TreePath call, String message, String fix, String page) {

		report.add(id(), level(), file.source(), file.line(call), message, fix, JimbleChecker.DOCS + page);

	}

}
