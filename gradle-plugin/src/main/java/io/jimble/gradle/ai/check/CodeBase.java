package io.jimble.gradle.ai.check;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.TreePath;

import javax.lang.model.element.Element;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * モジュールのソース全部。クラスをまたいで、呼び出しの相手の宣言を引く（要件 D-311）
 *
 * <p>
 * 引けるのは、<b>型が分かり、同じモジュールにソースがあるもの</b>だけ。
 * インターフェースの先（どの実装か）と、隣のモジュールは引けない。
 * </p>
 */
public final class CodeBase {

	/** 別のクラスへ移ってよい回数（それより先は、呼ぶ側から見て直しようが無いことが多い） */
	public static final int MAX_HOPS = 2;

	private final Map<Element, Declaration> methods = new HashMap<>();

	/**
	 * コンストラクタ
	 *
	 * @param files	ファイル
	 */
	public CodeBase (List<JavaFile> files) {

		for (JavaFile file : files) {
			file.methods().forEach((element, path) -> methods.put(element, new Declaration(file, path)));
		}

	}

	/**
	 * 呼び出しの相手の宣言
	 *
	 * @param file	呼び出しのあるファイル
	 * @param call	呼び出しか、メソッド参照
	 * @return	宣言（無ければ null）
	 */
	public Declaration declaration (JavaFile file, TreePath call) {

		Element method = file.types().method(call);
		TreePath same = method == null ? file.declaration(call) : null;
		Declaration found = method != null ? methods.get(method) : same == null ? null : new Declaration(file, same);

		return found == null || found.method().getBody() == null ? null : found;

	}

	/**
	 * メソッドの宣言
	 *
	 * @param file	ファイル
	 * @param path	場所
	 */
	public record Declaration(JavaFile file, TreePath path) {

		/**
		 * メソッド
		 *
		 * @return	メソッド
		 */
		public MethodTree method () {

			return (MethodTree) path.getLeaf();

		}

		/**
		 * 中身
		 *
		 * @return	中身の場所
		 */
		public TreePath body () {

			return new TreePath(path, method().getBody());

		}

		/**
		 * 文に出す名前（{@code Notice.order}）
		 *
		 * @return	名前
		 */
		public String label () {

			String owner = path.getParentPath().getLeaf() instanceof ClassTree type ? type.getSimpleName().toString() : "";
			return owner.isEmpty() ? method().getName().toString() : owner + "." + method().getName();

		}

	}

}
