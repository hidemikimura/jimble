package io.jimble.gradle.ai.check.rules;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 条件から分かること。<b>OR をまたいで残るのは、どの枝にもあるものだけ</b>（片方の枝だけでは絞れていない）
 *
 * @param bound		値と比べている列
 * @param links		{@code =} で結んだ列
 * @param unclear	列や列を含む式と比べていて、絞れているか分からない列
 * @param opaque	中の見えない条件があるか
 */
record Facts(Set<String> bound, Set<Link> links, Set<String> unclear, boolean opaque) {

	/** 何も分からない（条件としては読めた） */
	static final Facts NONE = new Facts(Set.of(), Set.of(), Set.of(), false);

	/** 中が見えない */
	static final Facts OPAQUE = new Facts(Set.of(), Set.of(), Set.of(), true);

	/**
	 * {@code from} が絞れていれば {@code to} も絞れる
	 *
	 * @param from	列
	 * @param to	列
	 */
	record Link(String from, String to) {
	}

	static Facts bound (Set<String> columns) {

		return new Facts(Set.copyOf(columns), Set.of(), Set.of(), false);

	}

	static Facts unclear (Set<String> columns) {

		return new Facts(Set.of(), Set.of(), Set.copyOf(columns), false);

	}

	static Facts linked (String a, String b) {

		return a.equals(b) ? NONE : new Facts(Set.of(), Set.of(new Link(a, b), new Link(b, a)), Set.of(), false);

	}

	Facts and (Facts other) {

		return new Facts(union(bound, other.bound), union(links, other.links), union(unclear, other.unclear), opaque || other.opaque);

	}

	Facts or (Facts other) {

		Set<String> both = bound.stream().filter(other.bound::contains).collect(Collectors.toSet());
		Set<Link> linked = links.stream().filter(other.links::contains).collect(Collectors.toSet());

		// もう片方の枝が絞っていない列は、分からないのではなく絞れていない
		Set<String> maybe = Stream.concat(unclear.stream().filter(other::mayBind), other.unclear.stream().filter(this::mayBind)).collect(Collectors.toSet());

		// どちらかの枝が、読めたうえで何も絞っていなければ、もう片方の中身が何でも絞れていない
		return new Facts(both, linked, maybe, (opaque || other.opaque) && mayBind() && other.mayBind());

	}

	private boolean mayBind () {

		return opaque || !bound.isEmpty() || !links.isEmpty() || !unclear.isEmpty();

	}

	private boolean mayBind (String column) {

		return opaque || bound.contains(column) || unclear.contains(column) || links.stream().anyMatch(it -> it.to().equals(column));

	}

	/**
	 * LEFT JOIN の ON：減るのは結合した表の行だけなので、その表の列に限る
	 *
	 * @param joined	結合した表の列か
	 * @return	限ったもの
	 */
	Facts only (Predicate<String> joined) {

		return new Facts(bound.stream().filter(joined).collect(Collectors.toSet())
			, links.stream().filter(it -> joined.test(it.to())).collect(Collectors.toSet())
			, unclear.stream().filter(joined).collect(Collectors.toSet()), opaque);

	}

	/**
	 * その列が絞れているか
	 *
	 * @param column	列
	 * @param inside	この文の表の列か（外の文の列と結んでいれば、外で絞る）
	 * @return	絞れていれば true
	 */
	boolean restricts (String column, Predicate<String> inside) {

		Set<String> reached = new HashSet<>(bound);
		links.stream().map(Link::from).filter(inside.negate()).forEach(reached::add);

		boolean grown = true;
		while (grown) {
			grown = reached.addAll(links.stream().filter(it -> reached.contains(it.from())).map(Link::to).toList());
		}

		return reached.contains(column);

	}

	/**
	 * 分からない列が絞れているとしたら、その列も絞れているか
	 *
	 * @param column	列
	 * @param inside	この文の表の列か
	 * @return	そうなら true
	 */
	boolean mayRestrict (String column, Predicate<String> inside) {

		return opaque || new Facts(union(bound, unclear), links, Set.of(), false).restricts(column, inside);

	}

	private static <T> Set<T> union (Set<T> a, Set<T> b) {

		return Stream.concat(a.stream(), b.stream()).collect(Collectors.toSet());

	}

}
