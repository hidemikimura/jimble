package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.check.JavaFile;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 変数とフィールドに入れている値と、使っている場所（モジュールの中）
 */
final class Variables {

	private final Map<Element, List<Place>> values = new HashMap<>();

	private final Map<Element, List<Place>> uses = new HashMap<>();

	/**
	 * 場所
	 *
	 * @param file	ファイル
	 * @param path	式
	 */
	record Place(JavaFile file, TreePath path) {
	}

	Variables (List<JavaFile> files) {

		files.forEach(file -> new Index(file).scan(file.unit(), null));

	}

	private final class Index extends TreePathScanner<Void, Void> {

		private final JavaFile file;

		private Index (JavaFile file) {

			this.file = file;

		}

		@Override
		public Void visitVariable (VariableTree node, Void unused) {

			if (node.getInitializer() != null) {
				value(getCurrentPath(), node.getInitializer());
			}
			return super.visitVariable(node, unused);

		}

		@Override
		public Void visitAssignment (AssignmentTree node, Void unused) {

			value(new TreePath(getCurrentPath(), node.getVariable()), node.getExpression());
			return super.visitAssignment(node, unused);

		}

		@Override
		public Void visitIdentifier (IdentifierTree node, Void unused) {

			use();
			return super.visitIdentifier(node, unused);

		}

		@Override
		public Void visitMemberSelect (MemberSelectTree node, Void unused) {

			use();
			return super.visitMemberSelect(node, unused);

		}

		private void value (TreePath variable, ExpressionTree value) {

			put(values, file.types().element(variable), new TreePath(getCurrentPath(), value));

		}

		private void use () {

			if (!(getCurrentPath().getParentPath().getLeaf() instanceof AssignmentTree parent && parent.getVariable() == getCurrentPath().getLeaf())) {
				put(uses, file.types().element(getCurrentPath()), getCurrentPath());
			}

		}

		private void put (Map<Element, List<Place>> to, Element element, TreePath path) {

			if (element instanceof VariableElement) {
				to.computeIfAbsent(element, key -> new ArrayList<>()).add(new Place(file, path));
			}

		}

	}

	/**
	 * 1度だけ入れている値
	 *
	 * @param variable	変数
	 * @return	値（入れ直しているもの・引数などは null）
	 */
	Place value (Element variable) {

		// 引数は呼ぶ側が入れる。final でないフィールドは、どこで入れ直すか分からない
		if (variable.getKind() == ElementKind.PARAMETER || variable.getKind() == ElementKind.FIELD && !variable.getModifiers().contains(Modifier.FINAL)) {
			return null;
		}

		List<Place> found = values.getOrDefault(variable, List.of());
		return found.size() == 1 ? found.get(0) : null;

	}

	/**
	 * 入れている値の全部
	 *
	 * @param variable	変数
	 * @return	書いてある順
	 */
	List<Place> values (Element variable) {

		return values.getOrDefault(variable, List.of());

	}

	/**
	 * 使っている場所
	 *
	 * @param variable	変数
	 * @return	書いてある順（入れる先としての左辺は含まない）
	 */
	List<Place> uses (Element variable) {

		return uses.getOrDefault(variable, List.of());

	}

}
