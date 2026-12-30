package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.check.CodeBase;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.rules.Variables.Place;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 条件の式（{@code Post.id.eq(1).and(...)}）を読む
 *
 * <p>
 * 1度だけ値を入れた変数と、{@code return} だけのメソッドは中まで追う。それでも見えないものは {@link Facts#OPAQUE} にする。
 * </p>
 */
final class Conditions {

	private static final Set<String> COMPARISONS = Set.of("eq", "not", "gt", "lt", "ge", "le", "is_null", "is_not_null", "between"
		, "like", "not_like", "contains", "starts_with", "ends_with", "in", "not_in");

	/* 条件を並べるだけの入れ物 */
	private static final Set<String> LISTS = Set.of("java.util.List", "java.util.Arrays", "java.util.Set");

	private static final Set<String> LIST_FACTORIES = Set.of("of", "asList");

	private static final String JIMBLE = "io.jimble.";

	/* 変数とメソッドを追う深さ（自分を呼ぶメソッドで止まらなくなるのも防ぐ） */
	private static final int MAX_DEPTH = 5;

	private final CodeBase code;

	private final Variables variables;

	Conditions (CodeBase code, Variables variables) {

		this.code = code;
		this.variables = variables;

	}

	/**
	 * AND でつないだものとして読む
	 *
	 * @param file	ファイル
	 * @param paths	条件
	 * @return	分かること
	 */
	Facts all (JavaFile file, List<TreePath> paths) {

		return all(file, paths, 0);

	}

	private Facts all (JavaFile file, List<TreePath> paths, int depth) {

		return paths.stream().map(path -> read(file, path, depth)).reduce(Facts.NONE, Facts::and);

	}

	/**
	 * つないだ条件の1つ
	 *
	 * @param or	前と OR でつなぐか
	 * @param facts	分かること
	 */
	private record Term(boolean or, Facts facts) {
	}

	private Facts read (JavaFile file, TreePath path, int depth) {

		// a.or(b).and(c) は、左から読んだとおり (a OR b) AND c になる（D-223）
		Facts all = null;

		for (Term term : terms(file, path, depth)) {
			all = all == null ? term.facts() : term.or() ? all.or(term.facts()) : all.and(term.facts());
		}

		return all == null ? Facts.NONE : all;

	}

	private List<Term> terms (JavaFile file, TreePath path, int depth) {

		TreePath at = strip(path);

		if (depth > MAX_DEPTH) {
			return List.of(new Term(false, Facts.OPAQUE));
		}
		if (at.getLeaf() instanceof IdentifierTree || at.getLeaf() instanceof MemberSelectTree) {
			return variable(file, at, depth);
		}
		if (!(at.getLeaf() instanceof MethodInvocationTree)) {
			return List.of(new Term(false, leaf(file, at, depth)));
		}
		if (file.types().isStaticCall(at, Jimble.DSL)) {
			return switch (JavaTypes.name(at)) {
				case "allOf" -> group(file, at, false, depth);
				case "anyOf" -> group(file, at, true, depth);
				default -> List.of(new Term(false, Facts.NONE));
			};
		}

		return joined(file, at, depth);

	}

	private List<Term> group (JavaFile file, TreePath call, boolean or, int depth) {

		return Calls.arguments(call).stream()
			// 配列で渡しているものは、何本あるか分からない
			.map(it -> new Term(or, isCondition(file, it) ? read(file, it, depth) : Facts.OPAQUE)).toList();

	}

	private static boolean isCondition (JavaFile file, TreePath path) {

		return file.types().typeIs(path, Jimble.WHERE) == JavaTypes.Verdict.YES;

	}

	/* x.and(y)・x.or(y)・比較・アプリのメソッド */
	private List<Term> joined (JavaFile file, TreePath call, int depth) {

		TreePath receiver = JavaTypes.receiver(call);
		String name = JavaTypes.name(call);

		if (receiver != null && (name.equals("and") || name.equals("or")) && isCondition(file, receiver)) {
			List<Term> terms = new ArrayList<>(terms(file, receiver, depth));
			terms.add(new Term(name.equals("or"), all(file, Calls.arguments(call), depth)));
			return terms;
		}

		ExecutableElement method = file.types().method(call);

		// アプリのメソッドが in などの名前でも、比較とは読まない
		if (receiver != null && COMPARISONS.contains(name) && (method == null || isLibrary(method))) {
			return List.of(new Term(false, comparison(file, call, receiver)));
		}

		CodeBase.Declaration declared = code.isOverridden(file, call) ? null : code.declaration(file, call);
		TreePath returned = declared == null ? null : onlyReturn(declared);

		return returned == null ? List.of(new Term(false, listed(file, call, receiver, depth))) : terms(declared.file(), returned, depth + 1);

	}

	/* 中身が return 1つだけのメソッドの、返す式 */
	private static TreePath onlyReturn (CodeBase.Declaration declared) {

		var statements = declared.method().getBody().getStatements();

		return statements.size() == 1 && statements.get(0) instanceof ReturnTree only && only.getExpression() != null
			? new TreePath(new TreePath(declared.body(), only), only.getExpression()) : null;

	}

	/* List.of(a, b) と、その toArray */
	private Facts listed (JavaFile file, TreePath call, TreePath receiver, int depth) {

		if (receiver == null) {
			return Facts.OPAQUE;
		}
		if (JavaTypes.name(call).equals("toArray")) {
			return read(file, receiver, depth + 1);
		}

		return LIST_FACTORIES.contains(JavaTypes.name(call)) && LISTS.stream().anyMatch(it -> file.types().isClass(receiver, it))
			? all(file, Calls.arguments(call), depth) : Facts.OPAQUE;

	}

	private List<Term> variable (JavaFile file, TreePath path, int depth) {

		Element element = file.types().element(path);
		Place value = element == null ? null : variables.value(element);

		// IWhere の and・or は、変数に入れた条件そのものを書き換える。渡した先でも書き換えられる
		boolean changed = element != null && variables.uses(element).stream().anyMatch(it -> it.path().getLeaf() != path.getLeaf() && mayChange(it));

		return value == null || changed ? List.of(new Term(false, Facts.OPAQUE)) : terms(value.file(), value.path(), depth + 1);

	}

	private static boolean mayChange (Place use) {

		TreePath parent = use.path().getParentPath();

		if (parent.getLeaf() instanceof MemberSelectTree select) {
			return select.getIdentifier().contentEquals("or") || select.getIdentifier().contentEquals("and");
		}
		if (parent.getLeaf() instanceof MethodInvocationTree) {
			ExecutableElement method = use.file().types().method(parent);
			return method == null || !isLibrary(method);
		}

		// 別の変数に入れる・返すなど。比べるだけなら変わらない
		return !(parent.getLeaf() instanceof BinaryTree);

	}

	private Facts leaf (JavaFile file, TreePath path, int depth) {

		Tree tree = path.getLeaf();

		if (tree instanceof ConditionalExpressionTree either) {
			return read(file, new TreePath(path, either.getTrueExpression()), depth).or(read(file, new TreePath(path, either.getFalseExpression()), depth));
		}
		if (tree instanceof NewArrayTree array && array.getInitializers() != null) {
			return all(file, array.getInitializers().stream().map(it -> new TreePath(path, it)).toList(), depth);
		}

		return tree instanceof LiteralTree ? Facts.NONE : Facts.OPAQUE;

	}

	// region 比較

	private Facts comparison (JavaFile file, TreePath call, TreePath left) {

		TypeMirror type = file.types().type(left);

		if (type == null) {
			return Facts.OPAQUE;
		}
		if (!file.types().isA(type, Jimble.COLUMN)) {
			// Dsl.ifNull(Post.tenant_id, 0).eq(1) のように、式の中に列を置いたもの
			return Facts.bound(columnsIn(file, left));
		}

		List<TreePath> arguments = Calls.arguments(call);
		boolean isColumn = arguments.stream().anyMatch(it -> file.types().typeIs(it, Jimble.COLUMN) == JavaTypes.Verdict.YES);
		boolean linkable = isColumn && JavaTypes.name(call).equals("eq");
		String own = column(file, left, 0);
		String other = linkable ? column(file, arguments.get(0), 0) : null;

		// 値ではなく列と比べているもの（not(別の列)・eq(列を含む式)）は、行を絞れているか分からない
		if (other == null && (isColumn && !(linkable && isOfSubQuery(file, arguments.get(0)))
			|| arguments.stream().anyMatch(it -> !columnsIn(file, it).isEmpty()))) {
			return Facts.OPAQUE;
		}
		if (own != null) {
			return other == null ? Facts.bound(Set.of(own)) : Facts.linked(own, other);
		}
		if (isOfSubQuery(file, left)) {
			// 副問い合わせの列。中の表は、中の文で見る
			return other == null ? Facts.NONE : Facts.bound(Set.of(other));
		}

		return Facts.OPAQUE;

	}

	/* 生成コードの列なら、その印 */
	private String column (JavaFile file, TreePath path, int depth) {

		TreePath at = strip(path);
		Element element = at.getLeaf() instanceof IdentifierTree || at.getLeaf() instanceof MemberSelectTree ? file.types().element(at) : null;

		if (element == null || depth > MAX_DEPTH) {
			return null;
		}
		if (element.getKind() == ElementKind.FIELD && element.getEnclosingElement() instanceof TypeElement owner
			&& TableCatalog.isTable(file.types(), owner)) {
			return TableCatalog.node(element);
		}

		Place value = variables.value(element);
		return value == null ? null : column(value.file(), value.path(), depth + 1);

	}

	private static boolean isOfSubQuery (JavaFile file, TreePath column) {

		return strip(column).getLeaf() instanceof MethodInvocationTree
			&& file.types().owner(strip(column), Jimble.SUB_QUERY) == JavaTypes.Verdict.YES;

	}

	private Set<String> columnsIn (JavaFile file, TreePath path) {

		Set<String> found = new HashSet<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitMemberSelect (MemberSelectTree node, Void unused) {

				add();
				return super.visitMemberSelect(node, unused);

			}

			@Override
			public Void visitIdentifier (IdentifierTree node, Void unused) {

				add();
				return null;

			}

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				// 副問い合わせの中の列は、この条件の列ではない
				return file.types().isStaticCall(getCurrentPath(), Jimble.SQL) ? null : super.visitMethodInvocation(node, unused);

			}

			private void add () {

				String column = file.types().typeIs(getCurrentPath(), Jimble.COLUMN) == JavaTypes.Verdict.YES ? column(file, getCurrentPath(), 0) : null;
				if (column != null) {
					found.add(column);
				}

			}

		}.scan(path, null);

		return found;

	}

	// endregion

	/**
	 * 括弧とキャストを外す
	 *
	 * @param path	式
	 * @return	中の式
	 */
	static TreePath strip (TreePath path) {

		ExpressionTree inner = path.getLeaf() instanceof ParenthesizedTree it ? it.getExpression()
			: path.getLeaf() instanceof TypeCastTree cast ? cast.getExpression() : null;

		return inner == null ? path : strip(new TreePath(path, inner));

	}

	/**
	 * jimble か JDK のメソッドか（中で条件を足すことは無い）
	 *
	 * @param method	メソッド
	 * @return	そうなら true
	 */
	static boolean isLibrary (ExecutableElement method) {

		String owner = ((TypeElement) method.getEnclosingElement()).getQualifiedName().toString();
		return owner.startsWith(JIMBLE) || owner.startsWith("java.");

	}

}
