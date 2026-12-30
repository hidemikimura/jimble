package io.jimble.gradle.ai.check;

import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 型で判断し、分からなければ名前で判断する（要件 D-309）
 *
 * <p>
 * 型が分からないのは、クラスパスに無い・生成コードがまだ無い・コンパイルが通らない、のどれか。
 * そのときは<b>正規表現で見ていたころと同じく、名前だけで見る</b>（見落とすより、抑止できる誤検知のほうがよい）。
 * </p>
 */
public final class JavaTypes {

	/** 型からの答え */
	public enum Verdict {

		/** その型である */
		YES,

		/** 別の型である */
		NO,

		/** 型が分からない */
		UNKNOWN

	}

	/* 名前から DB と読める受け手（db・ctx.db()・this.db・tx・userDb など） */
	static final Pattern DB_NAME = Pattern.compile("(?:db|tx|\\w*(?:Db|DB|Tx))");

	private final Trees trees;

	private final Types types;

	private final Elements elements;

	JavaTypes (JavacTask task) {

		this.trees = Trees.instance(task);
		this.types = task.getTypes();
		this.elements = task.getElements();

	}

	Trees trees () {

		return trees;

	}

	/**
	 * 要素（分からなければ null）
	 *
	 * @param path	場所
	 * @return	要素
	 */
	public Element element (TreePath path) {

		return trees.getElement(path);

	}

	/**
	 * クラス（まだ読んでいなければ、クラスパスとソースの置き場から読む）
	 *
	 * @param name	名前（パッケージつき）
	 * @return	クラス（無ければ null）
	 */
	public TypeElement typeElement (String name) {

		return elements.getTypeElement(name);

	}

	/**
	 * クラスのフィールドとメソッド（親のものも）
	 *
	 * @param type	クラス
	 * @return	要素
	 */
	public List<? extends Element> members (TypeElement type) {

		return elements.getAllMembers(type);

	}

	/**
	 * 式の型
	 *
	 * @param path	場所
	 * @return	型（分からなければ null）
	 */
	public TypeMirror type (TreePath path) {

		TypeMirror type = trees.getTypeMirror(path);
		return unknown(type) ? null : type;

	}

	private static boolean unknown (TypeMirror type) {

		return type == null || type.getKind() == TypeKind.ERROR || type.getKind() == TypeKind.OTHER
			|| type.getKind() == TypeKind.NONE || type.getKind() == TypeKind.PACKAGE;

	}

	/**
	 * その型か、その子か
	 *
	 * @param type	型
	 * @param name	型の名前（パッケージつき）
	 * @return	そうなら true
	 */
	public boolean isA (TypeMirror type, String name) {

		if (type instanceof DeclaredType declared
			&& ((TypeElement) declared.asElement()).getQualifiedName().contentEquals(name)) {
			return true;
		}

		if (unknown(type) || type.getKind().isPrimitive() || type.getKind() == TypeKind.VOID
			|| type.getKind() == TypeKind.NULL || type.getKind() == TypeKind.EXECUTABLE) {
			return false;
		}

		return types.directSupertypes(type).stream().anyMatch(parent -> isA(parent, name));

	}

	/**
	 * 式の型がそれか
	 *
	 * @param path	式
	 * @param name	型の名前（パッケージつき）
	 * @return	答え
	 */
	public Verdict typeIs (TreePath path, String name) {

		TypeMirror type = type(path);
		if (type == null) {
			return Verdict.UNKNOWN;
		}

		return isA(type, name) ? Verdict.YES : Verdict.NO;

	}

	/**
	 * 呼び出しの相手が分かったか
	 *
	 * @param call	呼び出し
	 * @return	メソッド（分からなければ null）
	 */
	public ExecutableElement method (TreePath call) {

		Element element = element(select(call));
		return element instanceof ExecutableElement method && !unknown(method.asType())
			&& !unknown(method.getEnclosingElement().asType()) ? method : null;

	}

	/**
	 * その型のメソッドの呼び出しか（受け手が子の型でもよい）
	 *
	 * @param call	呼び出し
	 * @param owner	型の名前（パッケージつき）
	 * @return	答え
	 */
	public Verdict owner (TreePath call, String owner) {

		TreePath receiver = receiver(call);
		ExecutableElement method = method(call);

		if (method != null && isA(method.getEnclosingElement().asType(), owner)) {
			return Verdict.YES;
		}

		Verdict byReceiver = receiver == null ? Verdict.UNKNOWN : typeIs(receiver, owner);
		if (byReceiver == Verdict.UNKNOWN && method != null) {
			return Verdict.NO;
		}

		return byReceiver;

	}

	/**
	 * クラスのメソッド（static）の呼び出しか。型が分からなければ、クラスの名前と import で決める
	 *
	 * @param call	呼び出し
	 * @param owner	型の名前（パッケージつき）
	 * @return	そうなら true
	 */
	public boolean isStaticCall (TreePath call, String owner) {

		Verdict verdict = owner(call, owner);
		if (verdict != Verdict.UNKNOWN) {
			return verdict == Verdict.YES;
		}

		TreePath receiver = receiver(call);
		return receiver == null ? importedStatic(call, owner, name(call)) : namesClass(receiver, owner);

	}

	/**
	 * クラスを指す式か（{@code Auth::guard} や {@code Auth.REALM} の左）
	 *
	 * @param path	式
	 * @param name	型の名前（パッケージつき）
	 * @return	そうなら true
	 */
	public boolean isClass (TreePath path, String name) {

		Verdict verdict = typeIs(path, name);
		return verdict == Verdict.UNKNOWN ? namesClass(path, name) : verdict == Verdict.YES;

	}

	/* 書いてある名前がその型を指すか。同じ名前の別のクラスを import していれば違う */
	private static boolean namesClass (TreePath path, String name) {

		String written = path.getLeaf().toString();
		if (written.equals(name)) {
			return true;
		}

		String simple = simple(name);
		if (!written.equals(simple)) {
			return false;
		}

		return path.getCompilationUnit().getImports().stream().filter(it -> !it.isStatic())
			.map(it -> it.getQualifiedIdentifier().toString())
			.filter(it -> it.endsWith("." + simple))
			.allMatch(name::equals);

	}

	private static boolean importedStatic (TreePath path, String owner, String member) {

		return path.getCompilationUnit().getImports().stream().filter(ImportTree::isStatic)
			.map(it -> it.getQualifiedIdentifier().toString())
			.anyMatch(it -> it.equals(owner + ".*") || it.equals(owner + "." + member));

	}

	/**
	 * ルーター（コントローラ）のメソッドの呼び出しか。型が分からなければ、受け手がクラス名でなければそうとみなす
	 *
	 * @param call	呼び出し
	 * @return	そうなら true
	 */
	public boolean isRouting (TreePath call) {

		Verdict controller = owner(call, Jimble.CONTROLLER);
		Verdict router = owner(call, Jimble.ROUTER);
		if (controller == Verdict.YES || router == Verdict.YES) {
			return true;
		}

		TreePath receiver = receiver(call);
		return controller == Verdict.UNKNOWN && router == Verdict.UNKNOWN
			&& (receiver == null || !Character.isUpperCase(lastName(receiver.getLeaf()).charAt(0)));

	}

	/**
	 * jimble の DB か Tx のメソッドの呼び出しか。型が分からなければ、受け手の名前で決める
	 *
	 * @param call	呼び出し
	 * @return	そうなら true
	 */
	public boolean isDbCall (TreePath call) {

		Verdict db = owner(call, Jimble.DB);
		Verdict tx = owner(call, Jimble.TX);
		if (db == Verdict.YES || tx == Verdict.YES) {
			return true;
		}

		TreePath receiver = receiver(call);
		return db == Verdict.UNKNOWN && tx == Verdict.UNKNOWN
			&& receiver != null && DB_NAME.matcher(lastName(receiver.getLeaf())).matches();

	}

	/**
	 * 呼び出しのメソッドの名前
	 *
	 * @param call	呼び出しか、メソッド参照（{@code this::save}）
	 * @return	名前
	 */
	public static String name (TreePath call) {

		return call.getLeaf() instanceof MemberReferenceTree reference ? reference.getName().toString()
			: lastName(((MethodInvocationTree) call.getLeaf()).getMethodSelect());

	}

	/**
	 * 呼び出しの受け手（{@code a.b()} の {@code a}）
	 *
	 * @param call	呼び出し
	 * @return	受け手（{@code b()} とだけ書いてあれば null）
	 */
	public static TreePath receiver (TreePath call) {

		if (call.getLeaf() instanceof MemberReferenceTree reference) {
			return new TreePath(call, reference.getQualifierExpression());
		}

		TreePath select = select(call);
		return select.getLeaf() instanceof MemberSelectTree member ? new TreePath(select, member.getExpression()) : null;

	}

	private static TreePath select (TreePath call) {

		return call.getLeaf() instanceof MethodInvocationTree invocation ? new TreePath(call, invocation.getMethodSelect()) : call;

	}

	/**
	 * 式のいちばん後ろの名前（{@code ctx.db()} なら db）
	 *
	 * @param tree	式
	 * @return	名前（名前の無い式は {@code "?"}）
	 */
	public static String lastName (com.sun.source.tree.Tree tree) {

		if (tree instanceof IdentifierTree identifier) {
			return identifier.getName().toString();
		}
		if (tree instanceof MemberSelectTree member) {
			return member.getIdentifier().toString();
		}
		if (tree instanceof MethodInvocationTree call) {
			ExpressionTree select = call.getMethodSelect();
			return lastName(select);
		}

		return "?";

	}

	static String simple (String name) {

		return name.substring(name.lastIndexOf('.') + 1);

	}

}
