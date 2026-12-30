package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.check.CodeBase;
import io.jimble.gradle.ai.check.CodeBase.Declaration;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;

import javax.lang.model.element.VariableElement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 1件ごとに変わる変数が、SELECT の引数に流れるところを探す
 *
 * <p>
 * 変数に入れ直したもの・組み立ての途中に足したもの・メソッドの引数を追う。
 * 同じモジュールの別のクラスは {@link CodeBase#MAX_HOPS} 段まで。
 * </p>
 */
final class LoopSelects extends TreePathScanner<Void, Void> {

	/* キャッシュから返す selectCached は、1件ずつ引く前提の書き方なので数えない */
	private static final Set<String> SELECTS = Set.of("select", "selectList", "selectOrThrow", "selectListOrThrow", "selectListPerformance"
		, "selectListWithRowCount", "selectListWithRowCountPerformance", "selectListWithFetcher", "countUpTo");

	/* ページ送りと、1件ずつロックを取るもの */
	private static final Set<String> DELIBERATE = Set.of("offset", "paging"
		, "forUpdate", "forUpdateNoWait", "forUpdateSkipLocked", "forShare", "forShareNoWait", "forShareSkipLocked");

	private static final Pattern DELIBERATE_SQL = Pattern.compile("(?i)\\bin\\s*\\(|\\bany\\s*\\(|\\boffset\\b|\\bfor\\s+(?:update|share)\\b");

	private static final List<String> MUTABLE = List.of(Jimble.SQL_BUILDER, "java.util.Collection", "java.util.Map", "java.lang.StringBuilder");

	/**
	 * 見つけたもの
	 *
	 * @param call	ループの中の呼び出し
	 * @param route	SELECT までの経路
	 */
	record Hit(TreePath call, List<String> route) {
	}

	private record Visit(Tree method, Set<String> tainted, int hops) {
	}

	private final CodeBase code;

	private final JavaFile file;

	private final TreePath body;

	private final Set<String> tainted;

	private final int hops;

	/* 調べ終えたメソッドの答え（経路。無ければ空）。互いに呼び合うものを、何度も調べない */
	private final Map<Visit, List<String>> visited;

	private final List<Hit> hits = new ArrayList<>();

	private LoopSelects (CodeBase code, JavaFile file, TreePath body, Set<String> tainted, int hops, Map<Visit, List<String>> visited) {

		this.code = code;
		this.file = file;
		this.body = body;
		this.tainted = new HashSet<>(tainted);
		this.hops = hops;
		this.visited = visited;

	}

	/**
	 * 探す
	 *
	 * @param code		モジュール
	 * @param file		ファイル
	 * @param body		ループの中身か、1件ごとに呼ぶメソッド参照
	 * @param variables	1件ごとに変わる変数
	 * @return	見つけたもの
	 */
	static List<Hit> find (CodeBase code, JavaFile file, TreePath body, Set<String> variables) {

		LoopSelects finder = new LoopSelects(code, file, body, variables, 0, new HashMap<>());

		if (body.getLeaf() instanceof MemberReferenceTree) {
			finder.reference(body);
		} else {
			finder.scan(body, null);
		}

		return finder.hits.stream().filter(it -> !LoopExits.follows(it.call(), body)).toList();

	}

	@Override
	public Void visitClass (ClassTree node, Void unused) {

		return null;

	}

	/* 別のスレッドへ渡した仕事は、1つずつ独立して動く（まとめて引けない） */
	@Override
	public Void visitLambdaExpression (LambdaExpressionTree node, Void unused) {

		return Calls.deferred(getCurrentPath()) ? null : super.visitLambdaExpression(node, unused);

	}

	@Override
	public Void visitVariable (VariableTree node, Void unused) {

		super.visitVariable(node, unused);
		if (node.getInitializer() != null && Calls.uses(node.getInitializer(), tainted)) {
			tainted.add(node.getName().toString());
		}
		return null;

	}

	@Override
	public Void visitAssignment (AssignmentTree node, Void unused) {

		super.visitAssignment(node, unused);
		if (node.getVariable() instanceof IdentifierTree name && Calls.uses(node.getExpression(), tainted)) {
			tainted.add(name.getName().toString());
		}
		return null;

	}

	@Override
	public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

		TreePath call = getCurrentPath();
		super.visitMethodInvocation(node, unused);

		if (node.getArguments().stream().noneMatch(it -> Calls.uses(it, tainted))) {
			return null;
		}

		if (SELECTS.contains(JavaTypes.name(call)) && file.types().isDbCall(call)) {
			TreePath receiver = JavaTypes.receiver(call);
			// DB のほうが1件ごとに変わるなら、まとめて引けない
			if ((receiver == null || !Calls.uses(receiver.getLeaf(), tainted)) && !builtFromLoop(call) && !deliberate(node)) {
				hits.add(new Hit(call, List.of("DB." + JavaTypes.name(call))));
			}
			return null;
		}

		taintReceiver(call);
		follow(call, node);
		return null;

	}

	/* q.where(Post.id.eq(id)) のように、組み立ての途中に足すもの */
	private void taintReceiver (TreePath call) {

		List<TreePath> chain = Calls.chain(call);
		TreePath root = JavaTypes.receiver(chain.get(chain.size() - 1));

		if (call.getParentPath().getLeaf() instanceof ExpressionStatementTree && root != null && root.getLeaf() instanceof IdentifierTree name
			&& MUTABLE.stream().anyMatch(it -> file.types().typeIs(root, it) == Verdict.YES)) {
			tainted.add(name.getName().toString());
		}

	}

	private void follow (TreePath call, MethodInvocationTree node) {

		Declaration found = code.declaration(file, call);
		if (found == null) {
			return;
		}

		List<? extends VariableTree> parameters = found.method().getParameters();
		Set<String> names = new HashSet<>();
		for (int i = 0; i < node.getArguments().size() && !parameters.isEmpty(); i++) {
			if (Calls.uses(node.getArguments().get(i), tainted)) {
				names.add(parameters.get(Math.min(i, parameters.size() - 1)).getName().toString());
			}
		}

		enter(call, found, names);

	}

	/* ids.stream().map(this::find) は、最初の引数に1件ずつ入る */
	private void reference (TreePath reference) {

		if (SELECTS.contains(JavaTypes.name(reference)) && file.types().isDbCall(reference)) {
			hits.add(new Hit(reference, List.of("DB." + JavaTypes.name(reference))));
			return;
		}

		Declaration found = code.declaration(file, reference);
		if (found != null && !found.method().getParameters().isEmpty()) {
			enter(reference, found, Set.of(found.method().getParameters().get(0).getName().toString()));
		}

	}

	private void enter (TreePath call, Declaration found, Set<String> names) {

		int next = found.file() == file ? hops : hops + 1;
		if (names.isEmpty() || next > CodeBase.MAX_HOPS) {
			return;
		}

		Visit visit = new Visit(found.method(), Set.copyOf(names), next);
		if (!visited.containsKey(visit)) {
			// 自分へ戻ってきたら、そこには無いものとして進む
			visited.put(visit, List.of());
			LoopSelects inner = new LoopSelects(code, found.file(), found.body(), names, next, visited);
			inner.scan(found.body(), null);
			if (!inner.hits.isEmpty()) {
				visited.put(visit, inner.hits.get(0).route());
			}
		}

		List<String> rest = visited.get(visit);
		if (!rest.isEmpty()) {
			hits.add(new Hit(call, Stream.concat(Stream.of(found.label()), rest.stream()).toList()));
		}

	}

	/* 表の名前などを SQL の文に埋めているもの。文が1件ごとに違うので、まとめて引けない */
	private boolean builtFromLoop (TreePath select) {

		TreePath sql = Calls.arguments(select).get(0);

		return Calls.uses(sql.getLeaf(), tainted)
			&& (sql.getLeaf() instanceof BinaryTree || file.types().typeIs(sql, "java.lang.String") == Verdict.YES);

	}

	// region わざと1件ずつ・まとめて引いているもの

	private boolean deliberate (MethodInvocationTree select) {

		return select.getArguments().stream().flatMap(it -> Stream.concat(Stream.of((Tree) it), written(it)))
			.anyMatch(it -> new Deliberate().check(it));

	}

	/* 引数が変数なら、このメソッドの中でその変数に入れた式・足した呼び出し */
	private Stream<Tree> written (Tree argument) {

		if (!(argument instanceof IdentifierTree identifier)) {
			return Stream.empty();
		}

		String name = identifier.getName().toString();
		List<Tree> found = new ArrayList<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitVariable (VariableTree node, Void unused) {

				if (node.getName().contentEquals(name) && node.getInitializer() != null) {
					found.add(node.getInitializer());
				}
				return super.visitVariable(node, unused);

			}

			@Override
			public Void visitAssignment (AssignmentTree node, Void unused) {

				if (Calls.isVariable(node.getVariable(), name)) {
					found.add(node.getExpression());
				}
				return super.visitAssignment(node, unused);

			}

			@Override
			public Void visitExpressionStatement (ExpressionStatementTree node, Void unused) {

				List<TreePath> chain = Calls.chain(new TreePath(getCurrentPath(), node.getExpression()));
				TreePath root = chain.isEmpty() ? null : JavaTypes.receiver(chain.get(chain.size() - 1));
				if (root != null && root.getLeaf() instanceof IdentifierTree it && it.getName().contentEquals(name)) {
					found.add(node.getExpression());
				}
				return super.visitExpressionStatement(node, unused);

			}

		}.scan(Transactions.enclosingBody(body), null);

		return found.stream();

	}

	private final class Deliberate extends com.sun.source.util.TreeScanner<Void, Void> {

		private boolean found;

		private boolean check (Tree tree) {

			scan(tree, null);
			return found;

		}

		@Override
		public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

			String name = JavaTypes.lastName(node.getMethodSelect());
			found |= DELIBERATE.contains(name)
				|| name.equals("in") && node.getArguments().stream().anyMatch(it -> Calls.uses(it, tainted));
			return super.visitMethodInvocation(node, unused);

		}

		@Override
		public Void visitLiteral (LiteralTree node, Void unused) {

			sql(node.getValue());
			return null;

		}

		@Override
		public Void visitIdentifier (IdentifierTree node, Void unused) {

			constant(node);
			return null;

		}

		@Override
		public Void visitMemberSelect (MemberSelectTree node, Void unused) {

			constant(node);
			return super.visitMemberSelect(node, unused);

		}

		/* 定数に置いた SQL */
		private void constant (Tree tree) {

			TreePath path = TreePath.getPath(file.unit(), tree);
			if (path != null && file.types().element(path) instanceof VariableElement variable) {
				sql(variable.getConstantValue());
			}

		}

		private void sql (Object value) {

			found |= value instanceof String text && DELIBERATE_SQL.matcher(text).find();

		}

	}

	// endregion

}
