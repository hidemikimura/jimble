package io.jimble.gradle.ai.check;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;

import javax.lang.model.element.Element;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Java の1ファイル（構文木・型・位置）
 */
public final class JavaFile {

	private final SourceText source;

	private final CompilationUnitTree unit;

	private final JavaTypes types;

	private final SourcePositions positions;

	private final List<TreePath> calls = new ArrayList<>();

	private final List<TreePath> bodies = new ArrayList<>();

	/* 要素が分かるもの（同じ名前のクラスの2つ目などは、要素が無い） */
	private final Map<Element, TreePath> methods = new HashMap<>();

	private final List<TreePath> declared = new ArrayList<>();

	JavaFile (SourceText source, CompilationUnitTree unit, JavaTypes types) {

		this.source = source;
		this.unit = unit;
		this.types = types;
		this.positions = types.trees().getSourcePositions();

		new Index().scan(unit, null);

	}

	/* 規則がどれも使うもの（呼び出し・メソッド・本体）を、1度の走査で集める */
	private final class Index extends TreePathScanner<Void, Void> {

		@Override
		public Void visitMethodInvocation (MethodInvocationTree node, Void unused) {

			// コンパイラが足したもの（書いていないコンストラクタの super() など）は、ソースに位置が無い
			if (positions.getEndPosition(unit, node) >= 0) {
				calls.add(getCurrentPath());
			}
			return super.visitMethodInvocation(node, unused);

		}

		@Override
		public Void visitMethod (MethodTree node, Void unused) {

			declared.add(getCurrentPath());
			Element element = types.element(getCurrentPath());
			if (element != null) {
				methods.put(element, getCurrentPath());
			}
			if (node.getBody() != null) {
				bodies.add(getCurrentPath());
			}
			return super.visitMethod(node, unused);

		}

		@Override
		public Void visitBlock (BlockTree node, Void unused) {

			if (getCurrentPath().getParentPath().getLeaf() instanceof ClassTree) {
				bodies.add(getCurrentPath());
			}
			return super.visitBlock(node, unused);

		}

		@Override
		public Void visitVariable (VariableTree node, Void unused) {

			if (getCurrentPath().getParentPath().getLeaf() instanceof ClassTree && node.getInitializer() != null) {
				bodies.add(getCurrentPath());
			}
			return super.visitVariable(node, unused);

		}

	}

	/**
	 * 元のファイル
	 *
	 * @return	ファイル
	 */
	public SourceText source () {

		return source;

	}

	/**
	 * 構文木
	 *
	 * @return	構文木
	 */
	public CompilationUnitTree unit () {

		return unit;

	}

	/**
	 * 型
	 *
	 * @return	型
	 */
	public JavaTypes types () {

		return types;

	}

	/**
	 * 呼び出し
	 *
	 * @return	全部（外側が先）
	 */
	public List<TreePath> calls () {

		return calls;

	}

	/**
	 * その名前のメソッドの呼び出し
	 *
	 * @param names	名前
	 * @return	呼び出し
	 */
	public List<TreePath> calls (Set<String> names) {

		return calls.stream().filter(call -> names.contains(JavaTypes.name(call))).toList();

	}

	/**
	 * その型のメソッド（static）の呼び出し
	 *
	 * @param owner	型の名前（パッケージつき）
	 * @param names	メソッドの名前
	 * @return	呼び出し
	 */
	public List<TreePath> staticCalls (String owner, String... names) {

		return calls(Set.of(names)).stream().filter(call -> types.isStaticCall(call, owner)).toList();

	}

	/**
	 * 動く単位（メソッド・初期化ブロック・フィールドの初期値）
	 *
	 * @return	場所
	 */
	public List<TreePath> bodies () {

		return bodies;

	}

	/**
	 * 同じファイルにあるメソッドの呼び出しなら、その宣言
	 *
	 * <p>引数の型が分からずに相手が決まらないときは、名前と引数の数で探す。</p>
	 *
	 * @param call	呼び出し
	 * @return	宣言（無ければ null）
	 */
	public TreePath declaration (TreePath call) {

		Element method = types.method(call);
		if (method != null) {
			return methods.get(method);
		}

		TreePath receiver = JavaTypes.receiver(call);
		if (receiver != null && !receiver.getLeaf().toString().equals("this")) {
			return null;
		}

		String name = JavaTypes.name(call);

		return declared.stream()
			.filter(it -> it.getLeaf() instanceof MethodTree candidate && candidate.getBody() != null && candidate.getName().contentEquals(name)
				&& (!(call.getLeaf() instanceof MethodInvocationTree invocation)
					|| candidate.getParameters().size() == invocation.getArguments().size()))
			.findFirst().orElse(null);

	}

	/* 宣言したメソッド（要素が分かるもの）。クラスをまたいで引くのに使う */
	Map<Element, TreePath> methods () {

		return methods;

	}

	/**
	 * 式の始まりの行
	 *
	 * @param path	場所
	 * @return	行（1 始まり）
	 */
	public int line (TreePath path) {

		return lineAt(start(path.getLeaf()));

	}

	/**
	 * 式の始まりの位置
	 *
	 * @param tree	式
	 * @return	位置（0 始まり）
	 */
	public long start (Tree tree) {

		return positions.getStartPosition(unit, tree);

	}

	/**
	 * メソッドの名前の行
	 *
	 * @param call	呼び出しか、メソッド参照
	 * @return	行（1 始まり）
	 */
	public int nameLine (TreePath call) {

		if (!(call.getLeaf() instanceof MethodInvocationTree invocation)) {
			return line(call);
		}

		Tree select = invocation.getMethodSelect();
		long end = positions.getEndPosition(unit, select);

		return select instanceof MemberSelectTree member && end >= 0 ? lineAt(end - member.getIdentifier().length()) : line(call);

	}

	/**
	 * 式の終わりの位置
	 *
	 * @param tree	式
	 * @return	位置（0 始まり）
	 */
	public long end (Tree tree) {

		return positions.getEndPosition(unit, tree);

	}

	/**
	 * 書いてあるとおりの文
	 *
	 * @param tree	式
	 * @return	文
	 */
	public String text (Tree tree) {

		long from = start(tree);
		long to = positions.getEndPosition(unit, tree);

		return from < 0 || to < from ? tree.toString() : source.raw().substring((int) from, (int) to);

	}

	private int lineAt (long position) {

		return position < 0 ? 1 : (int) unit.getLineMap().getLineNumber(position);

	}

}
