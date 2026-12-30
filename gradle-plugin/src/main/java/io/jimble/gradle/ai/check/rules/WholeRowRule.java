package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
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

import javax.lang.model.element.Element;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * J602：リクエストを、許す列を並べずに apply / setRow / valueRow へ渡す
 *
 * <p>
 * 列を並べない形は、どの列名でも受け付ける。リクエストをそのまま渡すと、画面に出していない列を当てられたり
 * （{@code password_hash|starts_with}）、{@code role} を足されたりする。
 * 変数に入れたもの・詰め替えたもの・{@code getData(...)} で取り出したものも、リクエストのままとみなす。
 * {@code getString(...)} などで1つずつ取り出して組んだ行は、列を選んでいるので出さない。
 * </p>
 */
public final class WholeRowRule extends JavaRule {

	private static final Set<String> WHOLE_ROW = Set.of("apply", "setRow", "valueRow");

	/* 行（か、行の入れ物）でありうる型。ほかの型は、値を1つ取り出したもの */
	private static final List<String> ROW_LIKE = List.of("java.util.Map", "java.lang.Iterable", "java.util.Optional", "java.util.stream.BaseStream");

	/* 行のまま返す読み取り（ほかの get〜 は値を1つ取り出す） */
	private static final Pattern SINGLE_VALUE = Pattern.compile("get(?!Data$|OrDefault$)[A-Z]\\w*");

	/**
	 * コンストラクタ
	 */
	public WholeRowRule () {

		super("J602", Level.WARN, JimbleChecker.DOCS + "sql.md");

	}

	@Override
	public void checkFile (JavaFile file, Report report) {

		Map<Object, List<TreePath>> values = null;

		for (TreePath call : file.calls(WHOLE_ROW)) {

			List<? extends ExpressionTree> arguments = ((MethodInvocationTree) call.getLeaf()).getArguments();

			// 引数が2つ以上なら、許す列を並べている
			if (arguments.size() != 1 || file.types().owner(call, Jimble.SQL_BUILDER) == Verdict.NO) {
				continue;
			}

			values = values == null ? assigned(file) : values;

			if (new Origin(file, values).isRequest(new TreePath(call, arguments.get(0)))) {
				String name = JavaTypes.name(call);
				reportName(report, file, call
					, "リクエストの値を、許す列を並べずに %s(...) へ渡している。どの列名でも受け付けるので、画面に出していない列を当てられたり（password_hash|starts_with）、role などを足されたりする".formatted(name)
					, "許す列を並べる：%s(%s, Table.col1, Table.col2)（ほかの列が来たら SqlBuildException）".formatted(name, file.text(arguments.get(0))));
			}

		}

	}

	/* 変数ごとの、入れている値 */
	private static Map<Object, List<TreePath>> assigned (JavaFile file) {

		Map<Object, List<TreePath>> values = new HashMap<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitVariable (VariableTree node, Void unused) {

				if (node.getInitializer() != null) {
					put(getCurrentPath(), node.getInitializer());
				}
				return super.visitVariable(node, unused);

			}

			@Override
			public Void visitAssignment (AssignmentTree node, Void unused) {

				put(new TreePath(getCurrentPath(), node.getVariable()), node.getExpression());
				return super.visitAssignment(node, unused);

			}

			private void put (TreePath variable, ExpressionTree value) {

				values.computeIfAbsent(key(file, variable), key -> new ArrayList<>()).add(new TreePath(getCurrentPath(), value));

			}

		}.scan(file.unit(), null);

		return values;

	}

	/* 変数を見分ける鍵。要素が分からなければ、囲んでいるメソッドと名前で見分ける */
	private static Object key (JavaFile file, TreePath variable) {

		Element element = file.types().element(variable);
		if (element != null) {
			return element;
		}

		TreePath at = variable;
		while (at.getParentPath() != null && !(at.getLeaf() instanceof MethodTree)) {
			at = at.getParentPath();
		}

		String name = variable.getLeaf() instanceof VariableTree declared ? declared.getName().toString() : JavaTypes.lastName(variable.getLeaf());
		return List.of(System.identityHashCode(at.getLeaf()), name);

	}

	/** 値の出どころをたどる */
	private static final class Origin {

		private final JavaFile file;

		private final Map<Object, List<TreePath>> values;

		private final Set<Object> seen = new HashSet<>();

		private Origin (JavaFile file, Map<Object, List<TreePath>> values) {

			this.file = file;
			this.values = values;

		}

		private boolean isRequest (TreePath path) {

			Tree tree = path.getLeaf();

			if (tree instanceof ParenthesizedTree inner) {
				return isRequest(new TreePath(path, inner.getExpression()));
			}
			if (tree instanceof TypeCastTree cast) {
				return isRequest(new TreePath(path, cast.getExpression()));
			}
			if (tree instanceof ConditionalExpressionTree either) {
				return isRequest(new TreePath(path, either.getTrueExpression())) || isRequest(new TreePath(path, either.getFalseExpression()));
			}
			if (tree instanceof IdentifierTree) {
				Object variable = key(file, path);
				return seen.add(variable)
					&& values.getOrDefault(variable, List.of()).stream().anyMatch(this::isRequest);
			}
			if (tree instanceof NewClassTree created) {
				return anyRequest(path, created.getArguments());
			}

			return tree instanceof MethodInvocationTree call && fromCall(path, call);

		}

		private boolean fromCall (TreePath path, MethodInvocationTree call) {

			TreePath receiver = JavaTypes.receiver(path);

			if (receiver != null && JavaTypes.name(path).startsWith("body") && isRequestObject(receiver)) {
				return true;
			}
			if (isSingleValue(path)) {
				return false;
			}

			return receiver != null && isRequest(receiver) || anyRequest(path, call.getArguments());

		}

		private boolean anyRequest (TreePath parent, List<? extends ExpressionTree> arguments) {

			return arguments.stream().anyMatch(it -> isRequest(new TreePath(parent, it)));

		}

		private boolean isRequestObject (TreePath receiver) {

			Verdict verdict = file.types().typeIs(receiver, Jimble.REQUEST);
			return verdict == Verdict.YES || verdict == Verdict.UNKNOWN && JavaTypes.lastName(receiver.getLeaf()).equals("request");

		}

		/* 文字列や数を1つ取り出しているか */
		private boolean isSingleValue (TreePath call) {

			TypeMirror type = file.types().type(call);
			if (type == null || type.toString().equals("java.lang.Object")) {
				return SINGLE_VALUE.matcher(JavaTypes.name(call)).matches();
			}

			return ROW_LIKE.stream().noneMatch(row -> file.types().isA(type, row));

		}

	}

}
