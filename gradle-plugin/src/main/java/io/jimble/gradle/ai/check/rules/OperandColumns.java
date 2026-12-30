package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * 比べている式の中にある列（要件 D-314）
 *
 * <p>
 * {@code eq(Object)} は、列や {@code Dsl} の式を渡したときだけ列との比較になり、ほかはただの値になる。
 * <b>値を返すメソッドの引数や受け手にある列</b>（{@code row.getLong(Post.id)} の {@code Post.id}）は、読む場所を指しているだけなので数えない。
 * </p>
 */
final class OperandColumns {

	/* SQL の式になる型。これを渡さなければ、比べているのは値 */
	private static final List<String> EXPRESSIONS = List.of(
		Jimble.COLUMN, Jimble.I_COLUMN, Jimble.SELECT_ITEM, Jimble.DSL_ITEM, Jimble.WHERE, Jimble.SQL_BUILDER);

	private final JavaFile file;

	private final Function<TreePath, String> column;

	/**
	 * コンストラクタ
	 *
	 * @param file		ファイル
	 * @param column	式が指す列の印（列でなければ null）
	 */
	OperandColumns (JavaFile file, Function<TreePath, String> column) {

		this.file = file;
		this.column = column;

	}

	/**
	 * 探す
	 *
	 * @param path	式
	 * @return	列の印
	 */
	Set<String> in (TreePath path) {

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

				TreePath call = getCurrentPath();

				if (file.types().isStaticCall(call, Jimble.SQL)) {
					return null;
				}
				if (file.types().typeIs(call, Jimble.SQL_BUILDER) == JavaTypes.Verdict.YES) {
					found.addAll(outerColumns(call));
					return null;
				}

				return isValue(call) ? null : super.visitMethodInvocation(node, unused);

			}

			private void add () {

				String name = file.types().typeIs(getCurrentPath(), Jimble.COLUMN) == JavaTypes.Verdict.YES ? column.apply(getCurrentPath()) : null;
				if (name != null) {
					found.add(name);
				}

			}

		}.scan(path, null);

		return found;

	}

	/* 副問い合わせの中の列のうち、中の表のものではない列（外の文と結んでいる） */
	private Set<String> outerColumns (TreePath select) {

		Set<TypeElement> tables = tablesIn(select);
		Set<String> found = new HashSet<>();

		// SQL.select(...) に並べた列は、条件ではない
		Calls.chain(select).stream().filter(call -> !file.types().isStaticCall(call, Jimble.SQL)).flatMap(call -> Calls.arguments(call).stream()).forEach(argument -> found.addAll(in(argument)));
		found.removeIf(name -> tables.stream().anyMatch(table -> Statement.owns(table, name)));

		return found;

	}

	private Set<TypeElement> tablesIn (TreePath select) {

		Set<TypeElement> found = new HashSet<>();

		new TreePathScanner<Void, Void>() {

			@Override
			public Void visitIdentifier (IdentifierTree node, Void unused) {

				// Post.id の Post は、クラスの名前で、読んでいる表ではない
				if (file.types().element(getCurrentPath()) instanceof VariableElement) {
					add();
				}
				return null;

			}

			@Override
			public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

				add();
				return super.visitMethodInvocation(node, unused);

			}

			private void add () {

				if (file.types().type(getCurrentPath()) instanceof DeclaredType type && type.asElement() instanceof TypeElement table
					&& TableCatalog.isTable(file.types(), table)) {
					found.add(table);
				}

			}

		}.scan(select, null);

		return found;

	}

	/* 戻り値が SQL の式ではありえない呼び出しか */
	private boolean isValue (TreePath call) {

		ExecutableElement method = file.types().method(call);

		// 渡した列をそのまま返しうるのは、入れ物や Objects などの JDK のメソッド。行（Data）が返すのは、いつも値
		boolean isObjectOpen = method == null
			|| Conditions.isLibrary(method) && file.types().owner(call, Jimble.DATA) != JavaTypes.Verdict.YES;

		return !mayBeExpression(file.types().type(call), isObjectOpen);

	}

	private boolean mayBeExpression (TypeMirror type, boolean isObjectOpen) {

		if (type == null || EXPRESSIONS.stream().anyMatch(it -> file.types().isA(type, it))) {
			return true;
		}
		if (type instanceof ArrayType array) {
			return mayBeExpression(array.getComponentType(), isObjectOpen);
		}
		if (type instanceof WildcardType wildcard) {
			return wildcard.getExtendsBound() == null ? isObjectOpen : mayBeExpression(wildcard.getExtendsBound(), isObjectOpen);
		}
		if (type instanceof TypeVariable variable) {
			return mayBeExpression(variable.getUpperBound(), isObjectOpen);
		}
		if (!(type instanceof DeclaredType declared)) {
			return !type.getKind().isPrimitive() && isObjectOpen;
		}

		Element element = declared.asElement();
		boolean isObject = element instanceof TypeElement named && named.getQualifiedName().contentEquals(Object.class.getName());
		boolean isRaw = declared.getTypeArguments().isEmpty() && element instanceof TypeElement generic && !generic.getTypeParameters().isEmpty();

		return isObject || isRaw ? isObjectOpen : declared.getTypeArguments().stream().anyMatch(it -> mayBeExpression(it, isObjectOpen));

	}

}
