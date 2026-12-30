package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.CodeBase;
import io.jimble.gradle.ai.check.CodeBase.Declaration;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;
import io.jimble.gradle.ai.check.SourceText;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * J704：トランザクションの中の外部通信（巻き戻せない・相手が遅いとロックと接続を握り続ける）
 *
 * <p>
 * 同じモジュールの別のクラスも {@link CodeBase#MAX_HOPS} 段までたどり、<b>トランザクションの側の行</b>に、経路をつけて出す。
 * 確定したあと・あとで動くラムダ・MQ に積むだけのもの・テストのソースは出さない。
 * </p>
 */
public final class ExternalCallRule extends JavaRule {

	/* 外へ出す呼び出し */
	private static final List<Target> TARGETS = List.of(
		new Target("java.net.http.HttpClient", Set.of("send", "sendAsync")),
		new Target("java.net.URL", Set.of("openConnection", "openStream")),
		new Target("okhttp3.Call", Set.of("execute", "enqueue")),
		new Target("org.apache.hc.client5.http.classic.HttpClient", Set.of("execute")),
		new Target("org.apache.http.client.HttpClient", Set.of("execute")),
		new Target("jakarta.mail.Transport", Set.of("send", "sendMessage")),
		new Target("javax.mail.Transport", Set.of("send", "sendMessage")),
		new Target(Jimble.MAILER, Set.of("send")),
		new Target(Jimble.MAIL_TRANSPORT, Set.of("send")));

	/* 型が分からないときに、HTTP クライアントと読める受け手 */
	private static final Pattern CLIENT_NAME = Pattern.compile("(?i)\\w*httpclient");

	private record Target(String owner, Set<String> names) {

		private String label (String name) {

			return owner.substring(owner.lastIndexOf('.') + 1) + "." + name;

		}

	}

	/**
	 * コンストラクタ
	 */
	public ExternalCallRule () {

		super("J704", Level.WARN, JimbleChecker.DOCS + "transaction.md");

	}

	@Override
	public void checkProject (List<JavaFile> files, List<SourceText> conf, Report report) {

		CodeBase code = new CodeBase(files);

		for (JavaFile file : files.stream().filter(it -> !isTest(it)).toList()) {

			// 入れ子のトランザクションでは、同じ呼び出しを2度見る
			Set<Tree> reported = Collections.newSetFromMap(new IdentityHashMap<>());

			for (Transactions.Region region : Transactions.regions(file)) {
				List<TreePath> calls = Calls.immediate(region.body());
				for (TreePath call : calls) {
					if (reported.contains(call.getLeaf()) || !region.open(file, call, calls)) {
						continue;
					}
					List<String> route = route(code, file, call, 0, new HashMap<>());
					if (!route.isEmpty()) {
						reported.add(call.getLeaf());
						reportName(report, file, call
							, "トランザクションの中で外部と通信している（%s）。巻き戻しても送ったものは戻らず、相手が遅いあいだ、ロックと接続を握り続ける".formatted(String.join(" → ", route))
							, "確定したあとに送る。確実に送りたいなら、中では MQ に put() だけして、送信は Executor の execute() でやる");
					}
				}
			}

		}

	}

	/* 外部通信までの経路（無ければ空） */
	private static List<String> route (CodeBase code, JavaFile file, TreePath call, int hops, Map<Tree, Integer> seen) {

		String external = external(file, call);
		if (!external.isEmpty()) {
			return List.of(external);
		}

		Declaration found = code.declaration(file, call);
		if (found == null) {
			return List.of();
		}

		int next = found.file() == file ? hops : hops + 1;
		Integer before = seen.get(found.method());
		if (next > CodeBase.MAX_HOPS || before != null && before <= next) {
			return List.of();
		}
		seen.put(found.method(), next);

		for (TreePath inner : Calls.immediate(found.body())) {
			List<String> rest = route(code, found.file(), inner, next, seen);
			if (!rest.isEmpty()) {
				List<String> route = new ArrayList<>(List.of(found.label()));
				route.addAll(rest);
				return route;
			}
		}

		return List.of();

	}

	private static String external (JavaFile file, TreePath call) {

		String name = JavaTypes.name(call);

		for (Target target : TARGETS) {
			if (target.names().contains(name) && isOn(file, call, target) && !isResource(call)) {
				return target.label(name);
			}
		}

		return "";

	}

	/* クラスパスの中を読むだけ（getResource("/x").openStream()） */
	private static boolean isResource (TreePath call) {

		return Calls.chain(call).stream().anyMatch(it -> JavaTypes.name(it).equals("getResource"));

	}

	private static boolean isOn (JavaFile file, TreePath call, Target target) {

		Verdict verdict = file.types().owner(call, target.owner());
		if (verdict != Verdict.UNKNOWN) {
			return verdict == Verdict.YES;
		}

		TreePath receiver = JavaTypes.receiver(call);

		return receiver != null && (file.types().isStaticCall(call, target.owner())
			|| target.label("").equals("HttpClient.") && CLIENT_NAME.matcher(JavaTypes.lastName(receiver.getLeaf())).matches());

	}

}
