package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.regex.Pattern;

/**
 * J101：{@code context.request().getString(...)}
 *
 * <p>2.0 の Request は Data を継がないのでコンパイルが通らない（1.x は通って null / 空を返していた）。</p>
 */
public final class RequestGetRule extends JavaRule {

	private static final Pattern GETTER = Pattern.compile("get[A-Z]\\w*");

	/**
	 * コンストラクタ
	 */
	public RequestGetRule () {

		super("J101", Level.ERROR, JimbleChecker.DOCS + "request-response.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath call : file.calls()) {

			TreePath receiver = JavaTypes.receiver(call);

			// 相手のメソッドが決まるもの（getClass など）は、正しい呼び出し
			if (receiver == null || !GETTER.matcher(JavaTypes.name(call)).matches() || file.types().method(call) != null
				|| !isRequest(file, receiver)) {
				continue;
			}

			String message = "context.request().get〜(...) で読んでいる。2.0 の Request は Data を継承しないのでコンパイルが通らない（1.x はコンパイルが通って、いつも null / 空を返していた）";
			String fix = "送られてきた値は context.request().bodyAll().getString(\"x\")（クエリだけなら bodyQuery()、JSON だけなら bodyJson()）";

			// .request() と get〜 の行が分かれるときは、.request() の行に出す
			if (receiver.getLeaf() instanceof MethodInvocationTree) {
				reportName(report, file, receiver, message, fix);
			} else {
				report(report, file, receiver, message, fix);
			}

		}

	}

	private static boolean isRequest (JavaFile file, TreePath receiver) {

		return switch (file.types().typeIs(receiver, Jimble.REQUEST)) {
			case YES -> true;
			case NO -> false;
			case UNKNOWN -> looksLikeRequest(receiver);
		};

	}

	/* x.request() の形。x.request().request() は Data（リクエスト行など）を返すので違う */
	private static boolean looksLikeRequest (TreePath receiver) {

		if (!(receiver.getLeaf() instanceof MethodInvocationTree) || !JavaTypes.name(receiver).equals("request")) {
			return false;
		}

		TreePath owner = JavaTypes.receiver(receiver);
		return owner != null && !(owner.getLeaf() instanceof MethodInvocationTree && JavaTypes.name(owner).equals("request"));

	}

}
