package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.check.CodeBase;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.JavaTypes.Verdict;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.rules.Statement.Event;
import io.jimble.gradle.ai.check.rules.Statement.Kind;
import io.jimble.gradle.ai.check.rules.Variables.Place;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * ソースから、ビルダーで組んだ文を読む
 *
 * <p>変数に入れたビルダーは、その変数を使っている所（あとから足した条件）まで見る。</p>
 */
final class StatementReader {

	private static final Set<String> FACTORIES = Set.of("select", "update", "delete");

	/* 引数で受けたビルダーに、表を足す・条件を消すもの */
	private static final Set<String> CHANGES = Set.of("from", "inner", "left", "clearWhere");

	/* 表をそのまま返すもの（インデックスのヒント） */
	private static final Set<String> HINTS = Set.of("forceIndex", "useIndex", "ignoreIndex");

	private final Conditions conditions;

	private final Variables variables;

	private final List<Statement> statements = new ArrayList<>();

	/* もう読んだ呼び出し */
	private final Set<Tree> read = Collections.newSetFromMap(new IdentityHashMap<>());

	private StatementReader (List<JavaFile> files) {

		this.variables = new Variables(files);
		this.conditions = new Conditions(new CodeBase(files), variables);

	}

	/**
	 * 読む
	 *
	 * @param files	ファイル
	 * @return	文
	 */
	static List<Statement> read (List<JavaFile> files) {

		StatementReader reader = new StatementReader(files);

		for (JavaFile file : files) {
			reader.roots(file).forEach(root -> reader.start(file, root));
		}
		files.forEach(reader::received);

		return reader.statements;

	}

	/* SQL.select(...) と new SelectBuilder(...) */
	private List<TreePath> roots (JavaFile file) {

		List<TreePath> roots = new ArrayList<>(file.staticCalls(Jimble.SQL, FACTORIES.toArray(new String[0])));

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitNewClass (NewClassTree node, Void unused) {

				TypeMirror type = file.types().type(getCurrentPath());
				if (type != null && file.types().isA(type, Jimble.SQL_BUILDER) && !file.types().isA(type, Jimble.INSERT_BUILDER)) {
					roots.add(getCurrentPath());
				}
				return super.visitNewClass(node, unused);

			}

		}.scan(file.unit(), null);

		return roots;

	}

	private void start (JavaFile file, TreePath root) {

		Statement statement = new Statement();
		statements.add(statement);

		boolean hasTable = root.getLeaf() instanceof NewClassTree ? file.types().typeIs(root, Jimble.SELECT_BUILDER) != Verdict.YES
			: !JavaTypes.name(root).equals("select");

		if (hasTable) {
			arguments(root).stream().limit(1).forEach(table -> from(statement, new Place(file, table), false, true));
		}

		absorb(statement, new Place(file, root), true, new HashSet<>());

	}

	private static List<TreePath> arguments (TreePath path) {

		return path.getLeaf() instanceof NewClassTree created ? created.getArguments().stream().map(it -> new TreePath(path, it)).toList()
			: Calls.arguments(path);

	}

	/* 引数などで受けたビルダーに、表を足している所。組み立てた側の条件は見えない */
	private void received (JavaFile file) {

		for (TreePath call : file.calls(CHANGES)) {

			if (read.contains(call.getLeaf()) || file.types().owner(call, Jimble.SELECT_BUILDER) != Verdict.YES) {
				continue;
			}

			List<TreePath> chain = Calls.chain(call);
			TreePath first = chain.get(chain.size() - 1);
			TreePath receiver = JavaTypes.receiver(first);

			Statement statement = new Statement();
			statement.add(event(Kind.OPEN, true, new Place(file, receiver == null ? first : receiver), null));
			statements.add(statement);

			// base(t).inner(...) は base(t) の先から。ビルダーを継承したクラスの from(...) は、それも読む
			if (receiver == null && first.getLeaf() == call.getLeaf()) {
				read.add(call.getLeaf());
				apply(statement, new Place(file, call), true);
			}
			absorb(statement, new Place(file, receiver == null ? first : receiver), true, new HashSet<>());

		}

	}

	private static Event event (Kind kind, boolean created, Place at, Facts facts) {

		return new Event(kind, created, at, guards(at.path()), null, facts);

	}

	// region つないだ呼び出し

	/* from につないだ呼び出しを読み、できたビルダーの行き先も追う */
	private void absorb (Statement statement, Place from, boolean created, Set<Element> seen) {

		Statement target = statement;
		TreePath at = from.path();

		for (TreePath call = next(at); call != null; call = next(at)) {

			Place place = new Place(from.file(), call);
			read.add(call.getLeaf());
			at = call;

			if (JavaTypes.name(call).equals("copy")) {
				target = target.copy(event(Kind.OPEN, created, place, null));
				statements.add(target);
			} else {
				apply(target, place, created);
			}

		}

		destination(target, new Place(from.file(), at), created, seen);

	}

	/* その式を受け手にした呼び出し */
	private static TreePath next (TreePath at) {

		TreePath parent = at.getParentPath();
		if (parent != null && isWrapper(parent.getLeaf())) {
			return next(parent);
		}

		return parent != null && parent.getLeaf() instanceof MemberSelectTree
			&& parent.getParentPath().getLeaf() instanceof MethodInvocationTree call && call.getMethodSelect() == parent.getLeaf()
			? parent.getParentPath() : null;

	}

	private static boolean isWrapper (Tree tree) {

		return tree instanceof ParenthesizedTree || tree instanceof TypeCastTree;

	}

	private void apply (Statement statement, Place call, boolean created) {

		JavaFile file = call.file();
		List<TreePath> arguments = Calls.arguments(call.path());

		switch (JavaTypes.name(call.path())) {
			case "from", "inner" -> arguments.forEach(table -> from(statement, new Place(file, table), false, created));
			case "left" -> arguments.forEach(table -> from(statement, new Place(file, table), true, created));
			case "on" -> statement.add(event(Kind.ON, created, call, conditions.all(file, arguments)));
			case "where" -> statement.add(event(Kind.WHERE, created, call, conditions.all(file, arguments)));
			case "apply" -> statement.add(event(Kind.WHERE, created, call, Facts.OPAQUE));
			case "clearWhere" -> statement.add(event(Kind.CLEAR, created, call, null));
			default -> { }
		}

	}

	/* 表を足す。このあとの ON は、LEFT なら足した表（入れ子なら、その中の表のどれか）の行だけを減らす */
	private void from (Statement statement, Place place, boolean left, boolean created) {

		int before = statement.added().size();
		tables(statement, place, created);
		List<TypeElement> added = statement.added();

		statement.join(column -> !left || added.subList(before, added.size()).stream().anyMatch(it -> it != null && Statement.owns(it, column)));

	}

	private void tables (Statement statement, Place place, boolean created) {

		JavaFile file = place.file();
		TreePath at = Conditions.strip(place.path());
		TypeMirror type = file.types().type(at);

		if (type != null && file.types().isA(type, Jimble.SUB_QUERY)) {
			return;
		}
		if (type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement table && TableCatalog.isTable(file.types(), table)) {
			statement.add(new Event(Kind.TABLE, created, new Place(file, at), guards(at), table, null));
			return;
		}

		TreePath receiver = at.getLeaf() instanceof MethodInvocationTree ? JavaTypes.receiver(at) : null;
		String name = receiver == null ? "" : JavaTypes.name(at);

		if (HINTS.contains(name)) {
			tables(statement, new Place(file, receiver), created);
		} else if (name.equals("inner") || name.equals("left")) {
			tables(statement, new Place(file, receiver), created);
			Calls.arguments(at).forEach(table -> from(statement, new Place(file, table), name.equals("left"), created));
		} else if (name.equals("on")) {
			tables(statement, new Place(file, receiver), created);
			statement.add(event(Kind.ON, created, new Place(file, at), conditions.all(file, Calls.arguments(at))));
		} else {
			statement.add(event(Kind.TABLE, created, new Place(file, at), null));
		}

	}

	// endregion

	// region 行き先

	private void destination (Statement statement, Place value, boolean created, Set<Element> seen) {

		JavaFile file = value.file();
		TreePath parent = value.path().getParentPath();
		Tree tree = parent.getLeaf();

		if (isWrapper(tree) || tree instanceof ConditionalExpressionTree) {
			destination(statement, new Place(file, parent), created, seen);
		} else if (tree instanceof VariableTree) {
			assigned(statement, value, file.types().element(parent), created, seen);
		} else if (tree instanceof AssignmentTree assignment) {
			assigned(statement, value, file.types().element(new TreePath(parent, assignment.getVariable())), created, seen);
		} else if (tree instanceof MethodInvocationTree || tree instanceof NewClassTree) {
			statement.add(event(isLibrary(file, parent) ? Kind.USE : Kind.OPEN, created, value, null));
		} else if (!(tree instanceof ExpressionStatementTree || tree instanceof BinaryTree)) {
			handedOver(statement, value, created);
		}

	}

	/* 返す・フィールドに入れるなど。受け取った側が条件を足すかもしれない */
	private static void handedOver (Statement statement, Place value, boolean created) {

		statement.add(event(Kind.OPEN, created, value, null));
		statement.add(event(Kind.USE, created, value, null));

	}

	/* 変数に入れたら、その変数を使っている所を順に読む */
	private void assigned (Statement statement, Place value, Element variable, boolean created, Set<Element> seen) {

		if (variable == null || !isFollowed(variable)) {
			handedOver(statement, value, created);
			return;
		}
		if (!seen.add(variable)) {
			return;
		}

		boolean isLocal = variable.getKind() == ElementKind.LOCAL_VARIABLE;

		for (Place use : variables.uses(variable)) {
			if (!isLocal || start(use) > start(value) && !isReplaced(variable, value, use)) {
				absorb(statement, use, false, seen);
			}
		}

	}

	private static long start (Place place) {

		return place.file().start(place.path().getLeaf());

	}

	/* 使う前に、必ず別のビルダーを入れ直しているか */
	private boolean isReplaced (Element variable, Place value, Place use) {

		return variables.values(variable).stream()
			.filter(it -> start(it) > start(value) && it.file().end(it.path().getLeaf()) < start(use))
			.filter(it -> !variable.equals(it.file().types().element(bottom(it.path()))))
			.anyMatch(it -> guards(use.path()).containsAll(guards(it.path())));

	}

	/* つないだ呼び出しの、いちばん始めの式 */
	private static TreePath bottom (TreePath path) {

		TreePath at = Conditions.strip(path);
		TreePath receiver = at.getLeaf() instanceof MethodInvocationTree ? JavaTypes.receiver(at) : null;

		return receiver == null ? at : bottom(receiver);

	}

	private static boolean isFollowed (Element variable) {

		return variable.getKind() == ElementKind.LOCAL_VARIABLE
			|| variable.getKind() == ElementKind.FIELD && variable.getModifiers().contains(Modifier.FINAL);

	}

	private static boolean isLibrary (JavaFile file, TreePath call) {

		Element method = call.getLeaf() instanceof NewClassTree ? file.types().element(call) : file.types().method(call);
		return method instanceof ExecutableElement known && Conditions.isLibrary(known);

	}

	// endregion

	/* その式を囲んでいる分岐・繰り返し・ラムダと、メソッド（フィールドのビルダーに付けた条件は、ほかのメソッドでは付いていない） */
	private static Set<Tree> guards (TreePath path) {

		Set<Tree> found = Collections.newSetFromMap(new IdentityHashMap<>());

		for (TreePath at = path; at.getParentPath() != null && !(at.getLeaf() instanceof ClassTree); at = at.getParentPath()) {
			if (at.getLeaf() instanceof MethodTree method) {
				if (!method.getName().contentEquals("<init>")) {
					found.add(method);
				}
				break;
			}
			if (isGuard(at.getParentPath().getLeaf(), at.getLeaf())) {
				found.add(at.getLeaf());
			}
		}

		return found;

	}

	private static boolean isGuard (Tree parent, Tree child) {

		if (parent instanceof IfTree branch) {
			return child != branch.getCondition();
		}
		if (parent instanceof ConditionalExpressionTree either) {
			return child != either.getCondition();
		}

		return parent instanceof EnhancedForLoopTree each && child == each.getStatement()
			|| parent instanceof ForLoopTree loop && child == loop.getStatement()
			|| parent instanceof DoWhileLoopTree loop && child == loop.getStatement()
			|| parent instanceof TryTree attempt && child == attempt.getBlock() && !attempt.getCatches().isEmpty()
			|| parent instanceof WhileLoopTree loop && child == loop.getStatement()
			|| parent instanceof LambdaExpressionTree || parent instanceof CatchTree || parent instanceof CaseTree;

	}

}
