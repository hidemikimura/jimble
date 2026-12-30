package io.jimble.mcp.schema;

/**
 * 宣言に合わないところ1つ
 *
 * <p><b>値そのものは入れない</b>（引数に秘密が入っていることがある。型名と長さまで）。</p>
 *
 * @param path		位置（{@code items[2].count}。全体なら空文字）
 * @param message	期待するものと直し方
 * @since 3.6.0
 */
public record SchemaViolation(String path, String message) {

	/**
	 * 1行にする
	 *
	 * @return	{@code 位置: 内容}
	 */
	@Override
	public String toString () {

		return "%s: %s".formatted(path.isEmpty() ? "(全体)" : path, message);

	}

}
