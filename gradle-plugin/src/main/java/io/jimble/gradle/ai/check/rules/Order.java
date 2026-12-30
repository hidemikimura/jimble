package io.jimble.gradle.ai.check.rules;

import com.sun.source.util.TreePath;

import java.util.Collection;
import java.util.List;

/**
 * 呼ばれる順の中の場所（{@link TreePath} は作るたびに別のものになるので、指している木で比べる）
 */
final class Order {

	private Order () {
	}

	/**
	 * 最初に出る場所
	 *
	 * @param calls		呼ばれる順
	 * @param targets	探すもの
	 * @return	場所（無ければ -1）
	 */
	static int first (List<TreePath> calls, Collection<TreePath> targets) {

		for (int i = 0; i < calls.size(); i++) {
			if (contains(targets, calls.get(i))) {
				return i;
			}
		}

		return -1;

	}

	/**
	 * 最後に出る場所
	 *
	 * @param calls		呼ばれる順
	 * @param targets	探すもの
	 * @return	場所（無ければ -1）
	 */
	static int last (List<TreePath> calls, Collection<TreePath> targets) {

		for (int i = calls.size() - 1; i >= 0; i--) {
			if (contains(targets, calls.get(i))) {
				return i;
			}
		}

		return -1;

	}

	/**
	 * 含むか
	 *
	 * @param paths	場所
	 * @param path	探すもの
	 * @return	含めば true
	 */
	static boolean contains (Collection<TreePath> paths, TreePath path) {

		return paths.stream().anyMatch(it -> it.getLeaf() == path.getLeaf());

	}

	/**
	 * 同じ木を指すもの
	 *
	 * @param path	場所
	 * @param paths	元の並び
	 * @return	元の並びのほうの場所
	 */
	static TreePath origin (TreePath path, Collection<TreePath> paths) {

		return paths.stream().filter(it -> it.getLeaf() == path.getLeaf()).findFirst().orElse(path);

	}

}
