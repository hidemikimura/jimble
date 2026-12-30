package io.jimble.gradle.ai.check;

import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Level;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.x の書き方で、2.0 で消えたもの・型や意味が変わったもの（J8xx・J9xx。要件 D-192 / D-198）
 *
 * <p>
 * <b>コンパイルが通らないコードが相手</b>なので、型に頼らない。コメントと文字列を空白に潰してから正規表現で見る（要件 D-309 でも残した）。
 * </p>
 */
public final class MigrationRules {

	/*
	 * 規則：番号・形・読み方・直し方。J8xx（1.5 で置き換え先があったもの）と J9xx（2.0 で型や意味が変わったもの）。
	 * 1.5 の jimbleCheck は J9xx を --target=2.0 のときだけ出した（1.5 では正しい書き方でもあったので）。
	 * 2.0 の jimbleCheck はどちらもいつも出す（要件 D-198）。target2 は 1.5 との互換のために残してある。
	 * J809（validate の戻り値を捨てている）は 2.0 で外した——文として書く validate(...) が 2.0 の正しい書き方になった。
	 */
	private record MigrationRule (String id, Pattern pattern, boolean target2, String message, String fix) {}

	private static final String MIGRATE = JimbleChecker.DOCS + "migrate-2.md";

	/*
	 * 呼び出し元（db. / ctx.db(). / this.db. など）。識別子か空の () を . でつないだもので、末尾の . まで。
	 * 引数の中へは入らない——[\w.()]* だと db.insertKey(SQL.insert( の SQL.insert( に当たっていた。
	 */
	private static final String RECEIVER = "(?:\\w+(?:\\s*\\(\\s*\\))?\\s*\\.\\s*)+";

	private static final List<MigrationRule> MIGRATION_RULES = List.of(
		new MigrationRule("J801", Pattern.compile("\\bnew\\s+DBTransaction\\s*\\(|\\bDBTransaction\\s*\\.\\s*transaction\\s*\\("), false
			, "DBTransaction は 2.0 で消えた（1.5.0 で非推奨。検査例外を投げ、commit() が終わらなかった）"
			, "db.transaction(tx -> { ... }) か try (Tx tx = db.begin()) { ...; tx.commit(); } に書き換える（commitEndTransaction() は tx.commit()、commit() は tx.checkpoint()）"),
		new MigrationRule("J802", Pattern.compile("\\.\\s*(?:beginTransaction|commitEndTransaction|rollbackEndTransaction|endTransaction)\\s*\\(\\s*\\)"), false
			, "DB のトランザクション操作（beginTransaction など）は 2.0 で消えた（1.5.0 で非推奨）"
			, "try (Tx tx = db.begin()) { ...; tx.commit(); }（抜けたら巻き戻る）か db.transaction(tx -> { ... })"),
		new MigrationRule("J803", Pattern.compile("\\bRouter\\s+\\w+\\s*=\\s*" + RECEIVER + "path\\s*\\(\\s*\"[^\"]*\"\\s*\\)"), false
			, "Router.path(パス) は 2.0 で消えた（配下のルーターを返すだけで、受け取り忘れると親に登録していた）"
			, "router.path(\"/admin\", admin -> { admin.get(...); }) のブロックで書く"),
		new MigrationRule("J804", Pattern.compile("\\b[A-Z]\\w*\\.[a-z_]\\w*\\.\\s*subtract\\s*\\("), false
			, "列の subtract(...) は 2.0 で消えた（名前と違って割り算（/）を出していた）"
			, "割り算なら divide(...)、引き算なら minus(...)"),
		new MigrationRule("J805", Pattern.compile("\\bDsl\\s*\\.\\s*(?:or|and)\\s*\\("), false
			, "Dsl.or(...) / Dsl.and(...) は 2.0 で消えた（「直前とつなぐ印」で、引数を書き換えていた）"
			, "括弧でまとめる Dsl.anyOf(a, b, ...) / Dsl.allOf(a, b, ...)"),
		new MigrationRule("J806", Pattern.compile("\\bcookies\\s*\\(\\s*\\)\\s*\\.\\s*put\\s*\\(\\s*(?:new\\s+Cookie\\s*\\([^;]*\\)|[\\w.]+)\\s*\\)\\s*;"), false
			, "cookies().put(Cookie) は 2.0 で消えた（署名しなかったので、cookie.secret があると次のリクエストの get が \"\" になっていた）"
			, "署名するなら cookies().putSigned(cookie)、しないなら cookies().putUnsigned(cookie)"),
		new MigrationRule("J807", Pattern.compile("\\.\\s*(?:eq|not)\\s*\\(\\s*null\\s*\\)"), false
			, "eq(null) / not(null) は 2.0 で例外になった（「= NULL」はどの行にも当たらない）"
			, "is_null() / is_not_null() を使う"),
		new MigrationRule("J810", Pattern.compile("\\blong\\s+\\w+\\s*=\\s*(?<receiver>" + RECEIVER + ")insert\\s*\\("), false
			, "insert(...) は 2.0 で値を返さなくなった（1.x は「採番値か件数のどちらか」で、採番列の有無で決まっていた）"
			, "採番値が欲しいなら insertKey(...)（無ければ例外）、件数が欲しいなら execute(...)"),
		new MigrationRule("J901", Pattern.compile("\\bData\\s+\\w+\\s*=\\s*" + RECEIVER + "select(?:Cached)?\\s*\\("), true
			, "select(...) は 2.0 で Optional<Data> を返し、失敗は例外になった（この行はコンパイルが通らない）"
			, "db.select(...).orElseThrow(() -> new HttpException(404, ...)) か .orElse(null)（null は「0件」だけ）"),
		new MigrationRule("J902", Pattern.compile("(?:\\bif\\s*\\(\\s*!\\s*|\\bboolean\\s+\\w+\\s*=\\s*)" + RECEIVER + "execute\\s*\\("), true
			, "execute(...) は 2.0 で件数（int）を返し、失敗は例外になった（この行はコンパイルが通らない）"
			, "失敗は例外で受ける。db.transaction(...) の中なら何も書かなくてよい"),
		new MigrationRule("J903", Pattern.compile("(?<receiver>" + RECEIVER + ")isError\\s*\\(\\s*\\)"), true
			, "isError() は 2.0 で無くなった（DB の失敗は SqlExecuteException）"
			, "db.transaction(...) の中なら確定しないことで守られる。分岐したいのは一意制約くらいなので DuplicateKeyException で受ける"),
		new MigrationRule("J904", Pattern.compile("(?:\\bif\\s*\\(\\s*!\\s*|\\bboolean\\s+\\w+\\s*=\\s*|assert\\w*\\s*\\(\\s*)(?:DBUtil\\s*\\.\\s*load|DBLock\\s*\\.\\s*(?:lock|create))\\s*\\("), true
			, "DBUtil.load / DBLock.lock / DBLock.create は 2.0 で値を返さず、失敗は例外になった"
			, "戻り値の分岐を消し、失敗は例外で受ける（DBLock.lock はトランザクションの中で呼ぶ）"),
		new MigrationRule("J905", Pattern.compile("\\bRedisLock\\s*\\.\\s*tryLock\\s*\\("), true
			, "RedisLock.tryLock(...) は 2.0 で Optional<RedisLockResult> を返す"
			, "取れたかは Optional で見る。lock(...) は取れなければ例外になる"),
		new MigrationRule("J906", Pattern.compile("\\.\\s*(?:selectOrThrow|selectListOrThrow|insertNoReturnKey)\\s*\\("), true
			, "selectOrThrow / selectListOrThrow / insertNoReturnKey は 2.0 で非推奨（select / selectList / insert が同じ意味になった）"
			, "select(...).orElse(null) / selectList(...) / insert(...)（件数が要るなら execute(...)）に置き換える"),
		new MigrationRule("J907", Pattern.compile("\\bsession\\s*\\(\\s*\\)\\s*\\.\\s*data\\s*\\(\\s*\\)\\s*\\.\\s*(?:put|putData|remove|clear|putAll)\\s*\\("), true
			, "session().data() は 2.0 で読み取り専用の写しになった（書き換えると例外。1.x は「変えた」印が付かず保存されなかった）"
			, "context.session().put(キー, 値) / remove(キー) で変える")
	);

	/*
	 * 戻り値が Optional になった呼び出し。2.0 の書き方（.orElse(...) などで受け取る）なら出さない
	 */
	private static final Set<String> OPTIONAL_RESULT = Set.of("J901", "J905");

	private static final Pattern OPTIONAL_USE = Pattern.compile(
		"\\s*\\.\\s*(?:orElse|orElseGet|orElseThrow|isPresent|isEmpty|ifPresent|ifPresentOrElse|map|flatMap|filter|get|stream|or)\\s*\\(");

	/**
	 * 呼び出しの閉じ括弧のあとで Optional として受け取っているか
	 *
	 * @param code	文字列の中身を空白にしたソース
	 * @param open	呼び出しの開き括弧の位置
	 * @return	受け取っていれば true
	 */
	static boolean takesOptional (String code, int open) {

		int depth = 0;
		for (int i = open; i < code.length(); i++) {
			char c = code.charAt(i);
			if (c == '(') {
				depth++;
			} else if (c == ')') {
				depth--;
				if (depth == 0) {
					return OPTIONAL_USE.matcher(code).region(i + 1, code.length()).lookingAt();
				}
			}
		}
		return false;

	}

	/*
	 * 受け手が jimble の DB でなければ出さない呼び出し（insert・isError は、アプリのクラスにもよくある名前）
	 */
	private static final Set<String> DB_RECEIVER = Set.of("J810", "J903");

	/* jimble の DB を指す型（1.x の DBTransaction も） */
	private static final Set<String> DB_TYPES = Set.of("DB", "Tx", "DBTransaction");

	/* io.jimble.db の DB を import しているか */
	private static final Pattern DB_IMPORT = Pattern.compile("\\bimport\\s+io\\s*\\.\\s*jimble\\s*\\.\\s*db\\s*\\.\\s*(?:DB|Tx|DBTransaction|\\*)\\s*;");

	/**
	 * 受け手が jimble の DB（Tx）でありうるか
	 *
	 * <ul>
	 *   <li>クラス名（大文字で始まる。{@code ClientRepository.insert(db, ...)}）なら違う——static の呼び出しで、DB のメソッドではない</li>
	 *   <li>変数で、このファイルで型を宣言していれば、その型で決める（{@code McpClient.Result r = ...; r.isError()} は違う）</li>
	 *   <li>型が分からなければ、名前が db / tx などか、io.jimble.db の DB を import しているときだけ出す</li>
	 * </ul>
	 *
	 * @param code		文字列の中身を空白にしたソース
	 * @param receiver	呼び出し元（{@code ctx.db().} など、末尾の . まで）
	 * @param at		呼び出しの位置
	 * @return	DB でありうれば true
	 */
	static boolean mayBeJimbleDb (String code, String receiver, int at) {

		String last = receiver.replaceAll("\\s+", "");
		last = last.substring(0, last.length() - 1);
		boolean isCall = last.endsWith("()");
		if (isCall) {
			last = last.substring(0, last.length() - 2);
		}
		last = last.substring(last.lastIndexOf('.') + 1);

		if (!isCall && Character.isUpperCase(last.charAt(0))) {
			return false;
		}

		if (!isCall) {
			String type = declaredType(code, last, at);
			if (type != null) {
				return DB_TYPES.contains(type.substring(type.lastIndexOf('.') + 1));
			}
		}

		return JavaTypes.DB_NAME.matcher(last).matches() || DB_IMPORT.matcher(code).find();

	}

	/**
	 * 変数の宣言の型（呼び出しより前で、いちばん近いもの。{@code var} や見つからなければ null）
	 *
	 * @param code	文字列の中身を空白にしたソース
	 * @param name	変数の名前
	 * @param at	呼び出しの位置
	 * @return	型（{@code McpClient.Result} など。型の引数は外す）
	 */
	static String declaredType (String code, String name, int at) {

		Matcher m = Pattern.compile("\\b([A-Z][\\w.]*)(?:\\s*<[^;=(){}]*>)?(?:\\s*\\[\\s*\\])*\\s+" + Pattern.quote(name) + "\\s*[=;,):]")
			.matcher(code).region(0, Math.min(at, code.length()));
		String type = null;
		while (m.find()) {
			type = m.group(1);
		}
		return type;

	}

	private static final Pattern OPTIONAL_ASSIGN = Pattern.compile("Optional\\s*<[^;=(){}]*>\\s*\\w+\\s*=\\s*$");

	/**
	 * {@code Optional<...> x = } に入れているか
	 *
	 * @param code	文字列の中身を空白にしたソース
	 * @param start	呼び出しの始まり
	 * @return	入れていれば true
	 */
	static boolean assignedToOptional (String code, int start) {

		int from = Math.max(0, code.lastIndexOf(';', start - 1) + 1);
		from = Math.max(from, code.lastIndexOf('{', start - 1) + 1);
		return OPTIONAL_ASSIGN.matcher(code.substring(from, start)).find();

	}

	private MigrationRules () {
	}

	/**
	 * 2.0 への移行で書き換える呼び出しを見る
	 *
	 * @param source	ファイル
	 * @param target2	J9xx も出すか
	 * @return	見つけたもの
	 */
	public static Report check (SourceText source, boolean target2) {

		Report report = new Report();
		String raw = source.raw();
		String code = blank(raw);
		boolean usesDbTransaction = code.contains("DBTransaction");

		for (MigrationRule rule : MIGRATION_RULES) {
			if (rule.target2() && !target2) {
				continue;
			}
			// DBTransaction のファイルは J801 で出す（同じメソッド名が J802 にも当たる）
			if ("J802".equals(rule.id()) && usesDbTransaction) {
				continue;
			}
			// blank() は文字列の中身を空白にするが、引用符は残す——"/admin" は "      " として当たる
			Matcher m = rule.pattern().matcher(code);
			while (m.find()) {
				// 2.0 の正しい書き方（Optional を受け取っている）は出さない
				if (OPTIONAL_RESULT.contains(rule.id())
					&& (takesOptional(code, m.end() - 1) || assignedToOptional(code, m.start()))) {
					continue;
				}
				// アプリのクラスの insert / isError（受け手が jimble の DB でない）は出さない
				if (DB_RECEIVER.contains(rule.id()) && !mayBeJimbleDb(code, m.group("receiver"), m.start("receiver"))) {
					continue;
				}
				report.add(rule.id(), Level.WARN, source, lineOf(code, m.start()), rule.message(), rule.fix(), MIGRATE);
			}
		}

		// J808: 文字列 "now()"（コメントの中は除く）。2.0 はただの文字列として入る
		int from = 0;
		while (true) {
			int at = raw.indexOf("\"now()\"", from);
			if (at < 0) {
				break;
			}
			if (at < code.length() && code.charAt(at) == '"') {
				report.add("J808", Level.WARN, source, lineOf(code, at)
					, "文字列 \"now()\" は 2.0 で set(Data) / value(Data) に入れてもただの文字列になった（1.x は SQL の NOW() に変えていた）"
					, "現在時刻は Dsl.now() を値に入れる。平らな行なら setRow(Data) / valueRow(Data)（変換しない）"
					, MIGRATE);
			}
			from = at + 1;
		}

		return report;

	}

	/**
	 * コメントと文字列を空白に潰す（改行は残す）
	 *
	 * @param source	ソース
	 * @return	潰したもの
	 */
	public static String blank (String source) {

		StringBuilder out = new StringBuilder(source.length());
		int i = 0;

		while (i < source.length()) {

			char c = source.charAt(i);

			if (source.startsWith("//", i)) {
				while (i < source.length() && source.charAt(i) != '\n') {
					out.append(' ');
					i++;
				}
			} else if (source.startsWith("/*", i)) {
				int end = source.indexOf("*/", i + 2);
				end = end < 0 ? source.length() : end + 2;
				blankRange(source, i, end, out);
				i = end;
			} else if (source.startsWith("\"\"\"", i)) {
				int end = source.indexOf("\"\"\"", i + 3);
				end = end < 0 ? source.length() : end + 3;
				out.append('"');
				blankRange(source, i + 1, end - 1, out);
				out.append('"');
				i = end;
			} else if (c == '"' || c == '\'') {
				int end = i + 1;
				while (end < source.length() && source.charAt(end) != c && source.charAt(end) != '\n') {
					end += source.charAt(end) == '\\' ? 2 : 1;
				}
				end = Math.min(end + 1, source.length());
				out.append(c);
				blankRange(source, i + 1, end - 1, out);
				out.append(c);
				i = end;
			} else {
				out.append(c);
				i++;
			}

		}

		return out.toString();

	}

	/**
	 * 範囲を空白にする（改行は残す）
	 */
	private static void blankRange (String source, int from, int to, StringBuilder out) {

		for (int j = from; j < to && j < source.length(); j++) {
			out.append(source.charAt(j) == '\n' ? '\n' : ' ');
		}

	}

	/**
	 * 位置の行（1 始まり）
	 */
	private static int lineOf (String text, int index) {

		int line = 1;

		for (int i = 0; i < index && i < text.length(); i++) {
			if (text.charAt(i) == '\n') {
				line++;
			}
		}

		return line;

	}

}
