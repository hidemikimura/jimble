package io.jimble.gradle.ai.check.rules;

import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.CallFlow;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.List;
import java.util.Set;

/**
 * J103：after の中で Cookie やヘッダを足す（応答を送ったあとに走るので届かない）
 *
 * <p>例外になるが、after の中の例外はログに出るだけなので、応答は成功に見える。</p>
 */
public final class AfterWriteRule extends JavaRule {

	private static final Set<String> COOKIE_WRITES = Set.of("put", "putSigned", "putUnsigned", "remove", "clear");

	private static final Set<String> HEADER_WRITES = Set.of("setResponseHeader", "addResponseHeader");

	/**
	 * コンストラクタ
	 */
	public AfterWriteRule () {

		super("J103", Level.WARN, JimbleChecker.DOCS + "routing.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath after : file.calls(Set.of("after"))) {

			if (!file.types().isRouting(after)) {
				continue;
			}

			List<TreePath> calls = Calls.arguments(after).stream()
				.flatMap(it -> CallFlow.withReferences(file, it).calls().stream()).toList();

			// 送ったかを見てから触っているなら、送ったあとには書かない
			if (calls.stream().anyMatch(it -> JavaTypes.name(it).equals("isSent"))) {
				continue;
			}

			calls.stream().filter(it -> writes(file, it)).forEach(it -> reportName(report, file, it
				, "after(...) の中で " + JavaTypes.name(it) + "(...) を呼んでいる。after は応答を送ったあとに走るので、Cookie もヘッダも相手に届かない（例外になるが、ログに出るだけ）"
				, "before(...) かハンドラの中で足す"));

		}

	}

	private static boolean writes (JavaFile file, TreePath call) {

		String name = JavaTypes.name(call);

		return COOKIE_WRITES.contains(name) && isOn(file, call, Jimble.COOKIES, "cookies")
			|| HEADER_WRITES.contains(name) && isOn(file, call, Jimble.RESPONSE, "response");

	}

	private static boolean isOn (JavaFile file, TreePath call, String type, String written) {

		Verdict verdict = file.types().owner(call, type);
		TreePath receiver = JavaTypes.receiver(call);

		return verdict == Verdict.YES
			|| verdict == Verdict.UNKNOWN && receiver != null && JavaTypes.lastName(receiver.getLeaf()).equals(written);

	}

}
