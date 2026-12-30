package io.jimble.util.conf;

/**
 * 設定の検査で見つかったこと1つ（D-320）
 *
 * <p><b>値は入らない。</b>秘密を書き間違えた場所に書いていても、診断から漏れない。</p>
 *
 * @param kind		種類
 * @param key		キー
 * @param where		書いてある場所（ファイルと行。分からなければ空）
 * @param message	何が起きているか
 * @param fix		直し方
 * @since 3.6.0
 */
public record ConfProblem (Kind kind, String key, String where, String message, String fix) {

	/**
	 * 種類
	 */
	public enum Kind {

		/** 知らないキー（書いても効かない） */
		UNKNOWN(true),

		/** 型が違う */
		TYPE(true),

		/** 単位が無い */
		UNIT(true),

		/** 書ける値ではない */
		VALUE(true),

		/** 昔の書き方（読めるが、直したほうがよい） */
		DEPRECATED(false),

		/** jimble のキーの書き間違いかもしれない、アプリのキー */
		SUSPICIOUS(false),

		/** 定義を渡していないので、確かめていない */
		UNCHECKED(false);

		private final boolean error;

		Kind (boolean error) {

			this.error = error;

		}

		/**
		 * 間違いか（{@code jimble.conf_check = "error"} で起動を止めるもの）
		 *
		 * @return	間違いなら true
		 */
		public boolean isError () {

			return error;

		}

	}

	/**
	 * 1行にする
	 *
	 * @return	文
	 */
	@Override
	public String toString () {

		return "%s: %s%s。%s".formatted(key, message, where.isEmpty() ? "" : "（" + where + "）", fix);

	}

}
