package io.jimble.util.conf;

import io.jimble.util.data.Data;

import java.util.List;
import java.util.Locale;

/**
 * 設定の検査の結果（D-320）
 *
 * @param problems	見つかったこと
 * @param effective	書いてある設定の一覧（キー・場所・型。<b>文字列の値は出さない</b>）
 * @since 3.6.0
 */
public record ConfReport (List<ConfProblem> problems, List<Data> effective) {

	/**
	 * コンストラクタ
	 *
	 * @param problems	見つかったこと
	 * @param effective	書いてある設定の一覧
	 */
	public ConfReport {

		problems = List.copyOf(problems);
		effective = List.copyOf(effective);

	}

	/**
	 * 間違い（起動を止める対象）
	 *
	 * @return	間違い
	 */
	public List<ConfProblem> errors () {

		return problems.stream().filter(problem -> problem.kind().isError()).toList();

	}

	/**
	 * 間違いではないが、知らせること
	 *
	 * @return	知らせること
	 */
	public List<ConfProblem> warnings () {

		return problems.stream().filter(problem -> !problem.kind().isError()).toList();

	}

	/**
	 * 機械が読む形にする
	 *
	 * @return	{@code {"ok", "problems": [...], "effective": [...]}}
	 */
	public Data toData () {

		return new Data()
			.putData("ok", errors().isEmpty())
			.putData("problems", problems.stream().map(problem -> new Data()
				.putData("kind", problem.kind().name().toLowerCase(Locale.ROOT))
				.putData("error", problem.kind().isError())
				.putData("key", problem.key())
				.putData("where", problem.where())
				.putData("message", problem.message())
				.putData("fix", problem.fix())).toList())
			.putData("effective", effective);

	}

}
