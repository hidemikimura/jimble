package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * J702：書いているのに確定しない Tx（閉じるときに黙って巻き戻る）
 *
 * <p>
 * {@code tx} をほかへ渡していれば、そこで確定しているかもしれないので出さない。
 * 数えるのは<b>{@code begin()} したのと同じ DB</b> への書き込みだけ（別の DB は、自分で確定する）。
 * テストのソースは見ない（わざと巻き戻して後始末にする書き方がある）。
 * </p>
 */
public final class UncommittedTxRule extends JavaRule {

	private static final Set<String> WRITES = Set.of("insert", "insertKey", "insertNoReturnKey", "update", "delete", "execute", "executeBatch", "insertBatch");

	/* execute で流しても、保存するものが無い文 */
	private static final Pattern SAVES_NOTHING = Pattern.compile("(?i)\\s*(?:set|select|lock|show|analyze|explain)\\b");

	/* Tx に聞くだけのメソッド */
	private static final Set<String> ASKS = Set.of("isJoined", "isFinished", "close");

	/**
	 * コンストラクタ
	 */
	public UncommittedTxRule () {

		super("J702", Level.ERROR, JimbleChecker.DOCS + "transaction.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		if (isTest(file)) {
			return;
		}

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitTry (TryTree node, Void unused) {

				TreePath path = getCurrentPath();
				node.getResources().stream().map(it -> declared(new TreePath(path, it)))
					.filter(it -> it != null && Transactions.isTx(file, it) && neverEnds(file, it, new TreePath(path, node.getBlock())))
					.forEach(it -> report(report, file, it
						, "トランザクションの中で書いているのに、commit() がどこにも無い。try を抜けるときに黙って巻き戻り、何も保存されない"
						, "最後に tx.commit() を書く。わざと巻き戻すなら tx.rollback() と書く"));
				return super.visitTry(node, unused);

			}

		}.scan(file.unit(), null);

	}

	/* 資源の宣言。try (tx) なら、同じメソッドにある tx の宣言（無ければ null） */
	private static TreePath declared (TreePath resource) {

		if (!(resource.getLeaf() instanceof IdentifierTree identifier)) {
			return resource;
		}

		TreePath[] found = {null};

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitVariable (VariableTree node, Void unused) {

				if (node.getName().equals(identifier.getName())) {
					found[0] = getCurrentPath();
				}
				return super.visitVariable(node, unused);

			}

		}.scan(Transactions.enclosingBody(resource), null);

		return found[0];

	}

	private static boolean neverEnds (JavaFile file, TreePath declared, TreePath block) {

		VariableTree tx = (VariableTree) declared.getLeaf();
		String db = tx.getInitializer() instanceof MethodInvocationTree
			&& Transactions.starts(file, new TreePath(declared, tx.getInitializer())) ? receiver(new TreePath(declared, tx.getInitializer())) : "";

		// どの DB か分からなければ、その DB に書いているとは言えない
		return !db.isEmpty() && !usedElsewhere(declared.getParentPath(), tx.getName().toString()) && writes(file, block, db, new HashSet<>());

	}

	/* tx を、聞くだけのメソッド以外で使っているか（commit / checkpoint / rollback・引数・変数に入れる） */
	private static boolean usedElsewhere (TreePath scope, String tx) {

		boolean[] used = {false};

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitIdentifier (IdentifierTree node, Void unused) {

				Tree parent = getCurrentPath().getParentPath().getLeaf();
				if (node.getName().contentEquals(tx) && !(parent instanceof TryTree)) {
					used[0] |= !(parent instanceof MemberSelectTree member && ASKS.contains(member.getIdentifier().toString()));
				}
				return null;

			}

		}.scan(scope, null);

		return used[0];

	}

	private record Visit(Tree method, String db) {
	}

	/* その DB に書いているか（同じファイルのメソッドの中も見る） */
	private static boolean writes (JavaFile file, TreePath body, String db, Set<Visit> visited) {

		for (TreePath call : Calls.immediate(body)) {

			if (saves(file, call, db)) {
				return true;
			}

			TreePath method = file.declaration(call);
			String inside = method == null ? "" : renamed(call, (MethodTree) method.getLeaf(), db);
			if (!inside.isEmpty() && visited.add(new Visit(method.getLeaf(), inside)) && writes(file, method, inside, visited)) {
				return true;
			}

		}

		return false;

	}

	private static boolean saves (JavaFile file, TreePath call, String db) {

		String name = JavaTypes.name(call);

		if (name.equals("put") && file.types().owner(call, Jimble.MQ_EXECUTOR) == Verdict.YES) {
			return Calls.arguments(call).stream().anyMatch(it -> written(it.getLeaf()).equals(db));
		}

		return WRITES.contains(name) && file.types().isDbCall(call) && receiver(call).equals(db)
			&& !(name.equals("execute") && Calls.arguments(call).stream().limit(1)
				.flatMap(it -> Calls.strings(it.getLeaf()).stream().limit(1)).anyMatch(it -> SAVES_NOTHING.matcher(it).lookingAt()));

	}

	/* 呼んだメソッドの中での、その DB の名前。別の DB が同じ名前の引数に入るなら空 */
	private static String renamed (TreePath call, MethodTree method, String db) {

		List<TreePath> arguments = Calls.arguments(call);
		List<? extends VariableTree> parameters = method.getParameters();

		for (int i = 0; i < Math.min(arguments.size(), parameters.size()); i++) {
			if (written(arguments.get(i).getLeaf()).equals(db)) {
				return parameters.get(i).getName().toString();
			}
		}

		return parameters.stream().anyMatch(it -> it.getName().contentEquals(db)) ? "" : db;

	}

	private static String receiver (TreePath call) {

		TreePath receiver = JavaTypes.receiver(call);
		return receiver == null ? "" : written(receiver.getLeaf());

	}

	/* this.db と db は同じもの */
	private static String written (Tree tree) {

		return tree.toString().replaceFirst("^this\\.", "");

	}

}
