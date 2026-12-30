package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Report;

import javax.lang.model.element.TypeElement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * J708：ビルダーの結果を、列の名前の文字で読む（結果は表の名前で入れ子なので、黙って null になる）
 *
 * <p>
 * <b>その名前の列が、引いている表に確かにあるとき</b>だけ出す（別名・集計・自分で足したキーを巻き込まない）。
 * 生成コードが無くて表の列が分からないとき、組み立てを変数で渡しているときは出さない。
 * </p>
 */
public final class FlatReadRule extends JavaRule {

	private static final Set<String> SELECTS = Set.of("select", "selectCached", "selectOrThrow", "selectList", "selectListCached", "selectListOrThrow", "selectListPerformance");

	/* 行（か行の並び）のまま先へ進むもの */
	private static final Set<String> KEEPS = Set.of("orElse", "orElseThrow", "orElseGet", "get", "getFirst", "getLast", "stream", "filter", "peek", "sorted", "limit", "skip", "findFirst", "findAny");

	private static final Set<String> TABLES = Set.of("from", "inner", "left");

	/* 値を1つ取り出すもの（getData・getDataList は表の名前で引くので正しい） */
	private static final Pattern READS = Pattern.compile("get(?:(?!Data)[A-Z]\\w*)?");

	/**
	 * コンストラクタ
	 */
	public FlatReadRule () {

		super("J708", Level.WARN, JimbleChecker.DOCS + "db.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		for (TreePath call : file.calls(SELECTS)) {

			List<TreePath> arguments = Calls.arguments(call);
			List<TreePath> chain = arguments.isEmpty() || !file.types().isDbCall(call) ? List.of() : Calls.builder(file, arguments.get(0), Set.of("select"));

			if (!chain.isEmpty()) {
				Set<String> columns = columns(file, chain);
				Calls.strings(arguments.get(0).getLeaf()).forEach(columns::remove);
				new Rows(file, report, columns, Collections.newSetFromMap(new IdentityHashMap<>())).follow(call);
			}

		}

	}

	/* 引いている表の列の名前。表の形が分からなければ空 */
	private static Set<String> columns (JavaFile file, List<TreePath> chain) {

		Set<String> found = new HashSet<>();

		chain.stream().filter(it -> TABLES.contains(JavaTypes.name(it))).flatMap(it -> Calls.arguments(it).stream())
			.flatMap(it -> Calls.chain(it).stream()).filter(it -> JavaTypes.name(it).equals("instance")).map(JavaTypes::receiver)
			.filter(it -> it != null && file.types().element(it) instanceof TypeElement)
			.flatMap(it -> file.types().element(it).getEnclosedElements().stream()).filter(it -> it.getKind().isField())
			.forEach(it -> found.add(it.getSimpleName().toString()));

		return found;

	}

	/* 行の行き先をたどる */
	private final class Rows {

		private final JavaFile file;

		private final Report report;

		private final Set<String> columns;

		/* たどった変数の宣言（入れ合っている変数を、回り続けない） */
		private final Set<Tree> visited;

		private Rows (JavaFile file, Report report, Set<String> columns, Set<Tree> visited) {

			this.file = file;
			this.report = report;
			this.columns = columns;
			this.visited = visited;

		}

		private void follow (TreePath value) {

			TreePath parent = value.getParentPath();

			if (parent.getLeaf() instanceof MemberSelectTree && parent.getParentPath().getLeaf() instanceof MethodInvocationTree) {
				called(parent.getParentPath());
			} else if (parent.getLeaf() instanceof VariableTree variable) {
				variable(variable, parent.getParentPath());
			} else if (parent.getLeaf() instanceof EnhancedForLoopTree loop && loop.getExpression() == value.getLeaf()) {
				variable(loop.getVariable(), new TreePath(parent, loop.getStatement()));
			}

		}

		private void called (TreePath call) {

			String name = JavaTypes.name(call);
			List<TreePath> arguments = Calls.arguments(call);

			if (READS.matcher(name).matches() && !arguments.isEmpty() && arguments.get(0).getLeaf() instanceof LiteralTree literal
				&& literal.getValue() instanceof String key) {
				if (columns.contains(key)) {
					reportName(report, file, call
						, "ビルダーで引いた行を %s(\"%s\") で読んでいる。結果は表の名前で入れ子なので、このキーは無く、黙って null（数は 0、真偽は false）になる".formatted(name, key)
						, "列で読む（row.%s(Post.%s) の形）。1つの表だけなら、先に row.getData(Post.instance()) で平らにしてから読む".formatted(name, key));
				}
				return;
			}

			for (TreePath argument : arguments) {
				if (argument.getLeaf() instanceof LambdaExpressionTree lambda && lambda.getParameters().size() == 1) {
					variable(lambda.getParameters().get(0), new TreePath(argument, lambda.getBody()));
				}
			}

			if (KEEPS.contains(name)) {
				follow(call);
			}

		}

		/* フィールドに入れたものは、どこで入れ直すか分からないので追わない */
		private void variable (VariableTree declared, TreePath scope) {

			if (scope.getLeaf() instanceof ClassTree || !visited.add(declared)) {
				return;
			}

			Usages usages = new Usages(declared.getName().toString());
			usages.scan(scope, null);

			if (!usages.replaced) {
				Set<String> left = new HashSet<>(columns);
				left.removeAll(usages.added);
				Rows rows = new Rows(file, report, left, visited);
				usages.found.forEach(rows::follow);
			}

		}

	}

	/* 変数を使っている所。入れ直し・まとめて足すものがあれば、中身が変わっている */
	private static final class Usages extends TreePathScanner<Void, Void> {

		private final String name;

		private final List<TreePath> found = new ArrayList<>();

		private final Set<String> added = new HashSet<>();

		private boolean replaced;

		private Usages (String name) {

			this.name = name;

		}

		@Override
		public Void visitAssignment (AssignmentTree node, Void unused) {

			replaced |= Calls.isVariable(node.getVariable(), name);
			return super.visitAssignment(node, unused);

		}

		@Override
		public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

			TreePath receiver = JavaTypes.receiver(getCurrentPath());
			String method = JavaTypes.name(getCurrentPath());

			if (receiver != null && receiver.getLeaf() instanceof IdentifierTree it && it.getName().contentEquals(name) && method.startsWith("put")) {
				replaced |= method.equals("putAll");
				for (Tree argument : node.getArguments()) {
					added.addAll(Calls.strings(argument));
				}
			}
			return super.visitMethodInvocation(node, unused);

		}

		@Override
		public Void visitIdentifier (IdentifierTree node, Void unused) {

			if (node.getName().contentEquals(name)) {
				found.add(getCurrentPath());
			}
			return null;

		}

	}

}
