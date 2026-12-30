package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.rules.Variables.Place;

import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * ビルダーで組んだ SELECT・UPDATE・DELETE の1つ
 *
 * <p>
 * 起きたこと（表を足す・条件を付ける・実行する）を順に持ち、<b>実行した所ごとに、そこまでに付いた条件だけで</b>答える。
 * 文のどこかに条件があるだけでは、条件を付ける前に実行しているものを見落とす。
 * </p>
 */
final class Statement {

	/** 条件が付いているかの答え（下ほど重い） */
	enum Answer {

		/** 付いている */
		RESTRICTED,

		/** ビルダーをほかへ渡している */
		OPEN,

		/** 中の見えない条件がある */
		OPAQUE,

		/** 分岐の中にある */
		CONDITIONAL,

		/** {@code clearWhere} で消している */
		CLEARED,

		/** 付いていない */
		MISSING

	}

	/** 起きたことの種類 */
	enum Kind {

		/** 表を足した */
		TABLE,

		/** 条件を付けた（{@code where}） */
		WHERE,

		/** 結合の条件を付けた */
		ON,

		/** {@code where} の条件を消した */
		CLEAR,

		/** 中の見えない所へ渡した（条件を足しているかもしれない） */
		OPEN,

		/** 実行した・返した */
		USE

	}

	/**
	 * 起きたこと
	 *
	 * @param kind		種類
	 * @param created	組み立てた式の中か（変数を使っている所より先に起きる）
	 * @param at		場所
	 * @param guards	囲んでいる分岐とメソッド
	 * @param table		足した表（分からない表・ほかの種類は null）
	 * @param facts		付けた条件（ほかの種類は null）
	 */
	record Event(Kind kind, boolean created, Place at, Set<Tree> guards, TypeElement table, Facts facts) {

		private long position () {

			return at.file().end(at.path().getLeaf());

		}

		/* 別のファイルの順は分からない。そこで付けた条件は、囲んでいるメソッドが違うので数えない */
		private boolean isBefore (Event other) {

			if (created != other.created) {
				return created;
			}

			return at.file() != other.at.file() || position() <= other.position();

		}

	}

	private final Statement parent;

	/* 写した所（copy() の呼び出し。写しでなければ null） */
	private final Event copiedAt;

	private final List<Event> events = new ArrayList<>();

	/* 最後に結合した表の列か（ON が付く相手）。LEFT でなければ、どの列も */
	private Predicate<String> joined;

	private boolean copied;

	Statement () {

		this(null, null, column -> true);

	}

	private Statement (Statement parent, Event copiedAt, Predicate<String> joined) {

		this.parent = parent;
		this.copiedAt = copiedAt;
		this.joined = joined;

	}

	/**
	 * {@code copy()} の先。そこまでに起きたことを引き継ぐ
	 *
	 * @param at	写した所
	 * @return	写し
	 */
	Statement copy (Event at) {

		copied = true;
		return new Statement(this, at, joined);

	}

	void add (Event event) {

		events.add(event.kind() != Kind.ON ? event
			: new Event(Kind.ON, event.created(), event.at(), event.guards(), null, event.facts().only(joined)));

	}

	void join (Predicate<String> left) {

		joined = left;

	}

	/** ここで足した表（足した順。分からない表は null） */
	List<TypeElement> added () {

		return events.stream().filter(it -> it.kind() == Kind.TABLE).map(Event::table).toList();

	}

	/* 写しの元で起きたことを先に、あとは起きた順 */
	private List<Event> all () {

		Stream<Event> inherited = parent == null ? Stream.empty() : parent.all().stream().filter(it -> it.kind() != Kind.USE && it.isBefore(copiedAt));
		Stream<Event> own = events.stream().sorted(Comparator.comparing((Event it) -> !it.created())
			.thenComparing(it -> it.at().file().source().name()).thenComparingLong(Event::position));

		return Stream.concat(inherited, own).toList();

	}

	/** 使っている所。写して使うだけのひな形なら空 */
	List<Event> uses () {

		List<Event> all = all();
		List<Event> found = new ArrayList<>(all.stream().filter(it -> it.kind() == Kind.USE).toList());
		Event last = all.isEmpty() ? null : all.get(all.size() - 1);

		// 渡した先が最後なら、そこで実行しているかもしれない。どこでも使っていなければ、組み終わった形を見る
		if (last != null && last.kind() != Kind.USE && (last.kind() == Kind.OPEN || found.isEmpty() && !copied)) {
			found.add(last);
		}

		return found;

	}

	/**
	 * その所までに足した表
	 *
	 * @param use	使っている所
	 * @return	表
	 */
	List<Event> tables (Event use) {

		return until(use).stream().filter(it -> it.kind() == Kind.TABLE).toList();

	}

	/**
	 * 指摘を出す場所。同じファイルの表ならその行、別のファイルや写しの元から来た表なら、使っている所
	 *
	 * @param table	表
	 * @param use	使っている所
	 * @return	場所
	 */
	Place place (Event table, Event use) {

		if (parent != null && !events.contains(table)) {
			return copiedAt.at();
		}

		return table.at().file() == use.at().file() ? table.at() : use.at();

	}

	/** 表の分からないビルダー（引数で受けたものなど）の条件を消している所（無ければ null） */
	Place blindClear () {

		List<Event> all = all();

		return all.stream().anyMatch(it -> it.kind() == Kind.TABLE) ? null
			: all.stream().filter(it -> it.kind() == Kind.CLEAR).map(Event::at).findFirst().orElse(null);

	}

	private List<Event> until (Event use) {

		List<Event> all = all();
		return all.subList(0, all.indexOf(use) + 1);

	}

	/**
	 * その所で使うとき、表の列に条件が付いているか
	 *
	 * @param table		表
	 * @param use		使っている所
	 * @param column	列の印
	 * @return	答え
	 */
	Answer answer (Event table, Event use, String column) {

		List<Event> before = until(use);
		int cleared = before.stream().filter(it -> it.kind() == Kind.CLEAR).mapToInt(before::indexOf).max().orElse(-1);
		List<Event> conditions = before.stream()
			.filter(it -> it.kind() == Kind.ON || it.kind() == Kind.WHERE && before.indexOf(it) > cleared).toList();
		Predicate<String> inside = name -> before.stream().anyMatch(it -> it.kind() == Kind.TABLE && (it.table() == null || owns(it.table(), name)));

		// 表を足した分岐か、使っている所の分岐の中で付けた条件は、必ず付いている
		if (facts(conditions.stream().filter(it -> it.guards().stream().allMatch(guard -> table.guards().contains(guard) || use.guards().contains(guard))))
			.restricts(column, inside)) {
			return Answer.RESTRICTED;
		}
		if (cleared >= 0) {
			return Answer.CLEARED;
		}

		Facts all = facts(conditions.stream());
		if (all.restricts(column, inside)) {
			return Answer.CONDITIONAL;
		}

		return all.mayRestrict(column, inside) ? Answer.OPAQUE : before.stream().anyMatch(it -> it.kind() == Kind.OPEN) ? Answer.OPEN : Answer.MISSING;

	}

	private static Facts facts (Stream<Event> conditions) {

		return conditions.map(Event::facts).reduce(Facts.NONE, Facts::and);

	}

	/**
	 * その表の列か（生成コードを継承した表なら、親の列も）
	 *
	 * @param table		表
	 * @param column	列の印
	 * @return	そうなら true
	 */
	static boolean owns (TypeElement table, String column) {

		if (column.substring(0, column.lastIndexOf('.')).contentEquals(table.getQualifiedName())) {
			return true;
		}

		return table.getSuperclass() instanceof DeclaredType parent && parent.asElement() instanceof TypeElement type && owns(type, column);

	}

}
