package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

/**
 * J707：外の表と結びついていない exists（1件でもあれば、外の行が全部当たる）
 *
 * <p>条件を変数やメソッドで渡していて中が見えないものと、別名を付けた表は出さない。</p>
 */
public final class UnlinkedExistsRule extends JavaRule {

	private static final Set<String> TABLES = Set.of("from", "inner", "left");

	/* 表をそのまま返すもの（インデックスのヒント） */
	private static final Set<String> HINTS = Set.of("forceIndex", "useIndex", "ignoreIndex");

	private static final String JIMBLE_DB = "io.jimble.db.";

	/**
	 * コンストラクタ
	 */
	public UnlinkedExistsRule () {

		super("J707", Level.WARN, JimbleChecker.DOCS + "sql.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath call : file.staticCalls(Jimble.DSL, "exists", "notExists")) {

			List<TreePath> arguments = Calls.arguments(call);
			List<TreePath> chain = arguments.size() == 1 ? Calls.builder(file, arguments.get(0), Set.of("select")) : List.of();

			if (!chain.isEmpty() && unlinked(file, arguments.get(0), chain)) {
				reportName(report, file, call
					, "Dsl." + JavaTypes.name(call) + " の副問い合わせに、外の表との結びつきが無い。中に1件でもあれば、外の行が全部同じ答えになる（例外は出ない）"
					, "中の where に、外の表の列との比較を足す（Comment.post_id.eq(Post.id) の形）");
			}

		}

	}

	private static boolean unlinked (JavaFile file, TreePath select, List<TreePath> chain) {

		Set<String> tables = tables(chain);

		return !tables.isEmpty() && new Links(file, tables).none(select);

	}

	/* 中の表のクラスの名前。{@code Comment.instance()} の形でないものがあれば空 */
	private static Set<String> tables (List<TreePath> chain) {

		Set<String> found = new HashSet<>();

		for (TreePath call : chain) {
			if (!TABLES.contains(JavaTypes.name(call))) {
				continue;
			}
			for (TreePath table : Calls.arguments(call)) {
				List<TreePath> inner = Calls.chain(table).stream().dropWhile(it -> HINTS.contains(JavaTypes.name(it))).toList();
				TreePath owner = inner.size() == 1 && JavaTypes.name(inner.get(0)).equals("instance") ? JavaTypes.receiver(inner.get(0)) : null;
				if (owner == null) {
					return Set.of();
				}
				found.add(JavaTypes.lastName(owner.getLeaf()));
			}
		}

		return found;

	}

	/* 外の列か、中の見えないものを探す */
	private static final class Links extends TreePathScanner<Void, Void> {

		private final JavaFile file;

		private final Set<String> tables;

		private boolean found;

		private Links (JavaFile file, Set<String> tables) {

			this.file = file;
			this.tables = tables;

		}

		private boolean none (TreePath select) {

			scan(select, null);
			return !found;

		}

		@Override
		public Void visitMemberSelect (MemberSelectTree node, Void unused) {

			boolean select = getCurrentPath().getParentPath().getLeaf() instanceof MethodInvocationTree parent && parent.getMethodSelect() == node;
			TypeMirror type = select ? null : file.types().type(getCurrentPath());

			if (!select && (type == null || isSql(type)) && !tables.contains(JavaTypes.lastName(node.getExpression()))) {
				found = true;
			}
			return super.visitMemberSelect(node, unused);

		}

		@Override
		public Void visitIdentifier (IdentifierTree node, Void unused) {

			Element element = file.types().element(getCurrentPath());
			TypeMirror type = file.types().type(getCurrentPath());

			if (element instanceof VariableElement && (type == null || isSql(type))) {
				found = true;
			}
			return null;

		}

		@Override
		public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

			ExecutableElement method = file.types().method(getCurrentPath());

			// アプリのメソッドが返す条件や列は、中が見えない
			if (method == null ? JavaTypes.receiver(getCurrentPath()) == null
				: isSql(method.getReturnType()) && !instance(method) && !owner(method).startsWith(JIMBLE_DB)) {
				found = true;
			}
			return super.visitMethodInvocation(node, unused);

		}

		@Override
		public Void visitNewClass (NewClassTree node, Void unused) {

			TypeMirror type = file.types().type(getCurrentPath());
			found |= type == null || isSql(type);
			return super.visitNewClass(node, unused);

		}

		private static boolean instance (ExecutableElement method) {

			return method.getSimpleName().contentEquals("instance");

		}

		private static String owner (ExecutableElement method) {

			return ((TypeElement) method.getEnclosingElement()).getQualifiedName().toString();

		}

		private boolean isSql (TypeMirror type) {

			return type.toString().startsWith(JIMBLE_DB) || file.types().isA(type, Jimble.COLUMN)
				|| file.types().isA(type, Jimble.WHERE) || file.types().isA(type, Jimble.DATA);

		}

	}

}
