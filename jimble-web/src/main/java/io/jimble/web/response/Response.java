package io.jimble.web.response;

import io.jimble.web.context.WebContext;
import io.jimble.web.http.RedirectLoopException;
import io.jimble.web.http.ResponseSink;
import io.jimble.web.template.ModelAndView;
import io.jimble.web.template.Templates;
import com.typesafe.config.ConfigValueType;
import io.jimble.util.conf.Conf;
import io.jimble.util.conf.ConfValue;
import io.jimble.util.internal.WarnOnce;
import io.jimble.db.cache.CacheData;
import io.jimble.util.convertor.Configration;
import io.jimble.util.data.TableNest;
import io.jimble.util.io.FileUtil;
import io.jimble.util.data.Data;
import io.jimble.util.data.async.AsyncPrefetch;
import io.jimble.util.data.definition.IColumn;
import io.jimble.util.log.Log;
import io.jimble.web.request.Request;
import io.jimble.web.response.stream.ResponseOutputStream;
import io.jimble.web.sse.SseConf;
import io.jimble.web.sse.SseEvent;
import io.jimble.web.sse.SseStream;

import java.io.*;
import java.nio.charset.Charset;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * レスポンス情報
 */
public final class Response extends Data {

	/* Context */
	private final WebContext context;

	/* リクエスト */
	private final Request request;

	/* 出力口（HTTP サーバー実装を包む） */
	private final ResponseSink sink;

	/**
	 * コンストラクタ
	 *
	 * @param context	Context
	 * @param request	リクエスト
	 * @param sink		出力口
	 */
	public Response (WebContext context, Request request, ResponseSink sink) {

		this.context = context;
		this.request = request;
		this.sink = sink;

	}

	// region レスポンス開始済み判定

	/* レスポンス開始済み判定 */
	private boolean isResponseStarted = false;

	/**
	 * レスポンス内容が組み立てられているか
	 *
	 * <p>
	 * {@code json()} / {@code text()} / {@code modelAndView()} などで<b>内容を積んだ</b>状態。
	 * <b>まだ送信していない。</b>送信済みかどうかは {@link #isSent()} を見ること。
	 * </p>
	 *
	 * @return  内容がある場合 = true
	 */
	public boolean isResponseStarted () {

		return isResponseStarted || sink.isSent();

	}

	/**
	 * 送信済みか
	 *
	 * <p>
	 * <b>実際にバイトが書き出されたかどうか</b>だけを見る。
	 * {@code Dispatcher} と {@code Stage} の「送信済みなら打ち切る」判定はこれを使う。
	 * </p>
	 *
	 * <p>
	 * ここを {@link #isResponseStarted()} と同じにしていたため、
	 * <b>ハンドラが {@code json()} だけを呼んで {@code send()} を呼ばない場合に
	 * 「もう送った」と誤判定して、何も返さないまま終わっていた。</b>
	 * </p>
	 *
	 * @return	送信済みなら true
	 */
	public boolean isSent () {

		return sink.isSent();

	}

	// endregion

	// region IOバッファサイズ

	/* IOバッファサイズ */
	private int ioBufferSize = -1;

	/**
	 * IOバッファサイズを設定する
	 *
	 * @param ioBufferSize  IOバッファサイズ(byte)
	 * @return  Response
	 */
	public Response ioBufferSize (int ioBufferSize) {

		this.ioBufferSize = ioBufferSize;
		return this;

	}

	/**
	 * IOバッファサイズを取得する
	 *
	 * @return  IOバッファサイズ(byte)
	 */
	public int IoBufferSize () {

		return this.ioBufferSize;

	}

	/**
	 * IOバッファサイズを取得する
	 *
	 * @return  IOバッファサイズ(byte)
	 */
	private int getIoBufferSize () {

		if (this.ioBufferSize > 0) {
			return this.ioBufferSize;
		}

		return configuredIoBufferSize();

	}

	/** 設定のキー：IOバッファサイズ */
	static final String KEY_IO_BUFFER_SIZE = "jimble.io.buffer_size";

	/**
	 * IOバッファサイズの既定（64KiB）
	 *
	 * <p>
	 * 2.1.5 までは 256KiB。<b>測って決め直した</b>（D-200）。読む側の BufferedInputStream をやめ、
	 * 写す配列そのものをこの大きさにしたところ、ファイルは 256KiB でも 64KiB でも速さは同じで、
	 * 256KiB は1回に 700KB ほど、64KiB は 150KB ほどメモリを使った。JSON も 64KiB で遅くならなかった。
	 * </p>
	 */
	static final int DEFAULT_IO_BUFFER_SIZE = 64 * 1024;

	/**
	 * 設定の IOバッファサイズ（{@code jimble.io.buffer_size}）
	 *
	 * <p>
	 * <b>単位つきで読む</b>（{@code 256KiB}。ドキュメントの書き方）。
	 * かつては {@code getInt} で読んでいたので、<b>ドキュメントどおり {@code 256KiB} と書くと、
	 * ファイルを送るたびに 500 になっていた</b>。
	 * </p>
	 *
	 * <p>
	 * <b>素の数値もバイトとして受ける</b>（1度だけ警告する）。{@code getInt} で動いていたアプリが、
	 * 上げた日にファイルを送れなくなるのを避けるため。ほかの大きさの設定は素の数値を断る（D-159）。
	 * </p>
	 *
	 * @return	バイト
	 * @throws IllegalStateException	0 以下か、int に収まらない場合
	 */
	static int configuredIoBufferSize () {

		return IO_BUFFER_SIZE.get();

	}

	/* 読み込んだ設定 1 つにつき 1 回だけ解釈して持つ（2.7.5。応答のたびに読んでいた） */
	private static final ConfValue<Integer> IO_BUFFER_SIZE = ConfValue.of(Response::readIoBufferSize);

	/**
	 * IOバッファサイズを設定から読む
	 *
	 * @param conf	設定
	 * @return	バイト
	 * @throws IllegalStateException	0 以下か、int に収まらない場合
	 */
	private static int readIoBufferSize (Conf conf) {

		if (!conf.has(KEY_IO_BUFFER_SIZE)) {
			return DEFAULT_IO_BUFFER_SIZE;
		}

		long bytes;

		if (conf.config().getValue(KEY_IO_BUFFER_SIZE).valueType() == ConfigValueType.NUMBER) {
			bytes = conf.getLong(KEY_IO_BUFFER_SIZE, DEFAULT_IO_BUFFER_SIZE);
			WarnOnce.warn(KEY_IO_BUFFER_SIZE
				, "設定 %s に単位がありません。バイトとして読みます（%d）。%s のように単位を書いてください"
					.formatted(KEY_IO_BUFFER_SIZE, bytes, "64KiB"));
		} else {
			bytes = conf.getBytes(KEY_IO_BUFFER_SIZE, DEFAULT_IO_BUFFER_SIZE);
		}

		if (bytes <= 0 || bytes > Integer.MAX_VALUE) {
			throw new IllegalStateException("設定 %s は 1 バイト以上、2GiB 未満にしてください（例: 64KiB）。いまの値: %d バイト"
				.formatted(KEY_IO_BUFFER_SIZE, bytes));
		}

		return (int) bytes;

	}

	// endregion

	// region フォームデータ

	/*
	 * フォームデータ（要件 F-W-09）。
	 *
	 * <b>ここに入れたものは、応答そのものにも入る。</b>
	 * 前はこのフィールドに溜めるだけで、<b>誰も読んでいなかった</b>——
	 * {@code ValidationExecutor} が検証に落ちたときに入力値をここへ入れているのに、
	 * <b>本文にもテンプレートにも出てこない</b>ので、画面を組み直せなかった。
	 * ドキュメント（errors.md）は最初から「入力値も一緒に返る」と書いてある（D-133）。
	 */
	private Data formData = new Data();

	/**
	 * フォームデータを取得する
	 *
	 * @return  フォームデータ
	 */
	public Data getForm () {

		return this.formData;

	}

	/**
	 * フォームデータを追加する
	 *
	 * @param key   キー
	 * @param value 値
	 * @return  Response
	 */
	public Response putForm (String key, Object value) {

		this.formData.put(key, value);

		// 応答にも載せる。ここを忘れると getForm() でしか読めない値になる
		putData(key, value);

		return this;

	}

	/**
	 * フォームデータを追加する
	 *
	 * @param data  フォームデータ
	 * @return  Response
	 */
	public Response putForm (Data data) {

		if (data == null) {
			return this;
		}

		this.formData.putAll(data);

		for (Map.Entry<String, Object> entry : data.entrySet()) {
			putData(entry.getKey(), entry.getValue());
		}

		return this;

	}

	/**
	 * フォームデータを設定する
	 *
	 * @param formData  フォームデータ
	 * @return  Response
	 */
	public Response setForm (Data formData) {

		this.formData = formData == null ? new Data() : formData;

		for (Map.Entry<String, Object> entry : this.formData.entrySet()) {
			putData(entry.getKey(), entry.getValue());
		}

		return this;

	}

	/**
	 * フォームデータ存在判定
	 *
	 * @return  存在する場合 = true
	 */
	public boolean hasForm () {

		return this.formData != null && !this.formData.isEmpty();

	}

	// endregion


	// region レスポンスコード

	/** Cache-Control ヘッダ名 */
	public static final String HEADER_CACHE_CONTROL = "Cache-Control";

	/** Content-Type */
	public static final String HEADER_CONTENT_TYPE = "Content-Type";

	/** JSON の Content-Type */
	public static final String CONTENT_TYPE_JSON = "application/json; charset=UTF-8";

	/* Cache-Control を自分で設定したか */
	private boolean cacheControlSet = false;

	/* アプリが決めたヘッダの名前（小文字。既定のセキュリティのヘッダで上書きしない。D-213） */
	private final java.util.Set<String> headersSet = new java.util.HashSet<>();

	/* Content-Type を自分で設定したか */
	private boolean contentTypeSet = false;

	/* レスポンスコード */
	private int responseCode = 200;
	/* レスポンスコード設定済み判定 */
	private boolean isSettedResponseCode = false;

	/**
	 * レスポンスコード
	 *
	 * @return  レスポンスコード
	 */
	public int code () {

		return this.responseCode;

	}

	/**
	 * レスポンスコードを設定する
	 *
	 * @param code  レスポンスコード
	 * @return  Response
	 */
	public Response code (int code) {

		this.responseCode = code;
		this.isSettedResponseCode = true;
		return this;

	}

	/**
	 * 本文を持てないステータスか（D-179）
	 *
	 * <p>
	 * <b>204 / 205 / 304 は本文を持てない</b>（RFC 9110）。helidon はこの3つに本文を書こうとすると
	 * 例外を投げるか、黙って 500 に差し替える。
	 * </p>
	 *
	 * <p>
	 * 1xx も本文を持たないが、ハンドラが返す最終応答ではないのでここでは扱わない。
	 * </p>
	 *
	 * @param code	ステータスコード
	 * @return	本文を持てなければ true
	 */
	static boolean isBodilessStatus (int code) {

		return code == 204 || code == 205 || code == 304;

	}

	/**
	 * 本文を持てないステータスなら、本文を付けずに送る（D-179）
	 *
	 * <p>
	 * <b>本文を捨てて、ステータスとヘッダだけを返す。</b>
	 * {@code json(...)} を積んだあとで {@code code(204).send()} と書くと、
	 * これまでは helidon が本文を書けずに<b>500</b> を返していた。
	 * 204 と書いた以上、呼んだ側がほしいのは 204 である。
	 * </p>
	 *
	 * <p>
	 * <b>ただし黙っては捨てない。</b>組み立てた本文が誰にも届かないのは、
	 * たいてい書き間違いである（204 のつもりか、本文を返すつもりか、どちらかが違う）。
	 * 捨てたことをログに出す。<b>中身は出さない</b>——本文には個人情報が入りうる。
	 * </p>
	 *
	 * <p>
	 * Cookie と Cache-Control は呼ぶ前に済ませておくこと（204 でも Set-Cookie は効く。
	 * ログアウトを 204 で返すのはよくある形である）。
	 * </p>
	 *
	 * @param what	捨てる本文の種類（ログ用）。本文が空なら null——捨てるものが無いのでログも出さない
	 * @return	送った = true
	 */
	private boolean sendWithoutBodyIfBodiless (String what) {

		if (!isBodilessStatus(responseCode)) {
			return false;
		}

		if (what != null) {
			Log.warn("ステータス %d は本文を持てないので、%s を捨てて送りました: %s %s"
				.formatted(responseCode, what, request.method(), request.path()));
		}

		sink.status(responseCode);
		sink.send();

		afterResponse();

		return true;

	}

	// endregion

	// region テーブルネスト（要件 F-A-11）

	/* テーブルネストの扱い */
	private TableNest tableNest = TableNest.AS_IS;

	/**
	 * このレスポンスのテーブルネストの扱いを決める（要件 F-A-11）
	 *
	 * <p>
	 * {@code AsyncData} / {@code AsyncList} を<b>テーブル名でネストして返すかどうか</b>。
	 * 既定は {@link TableNest#AS_IS}（{@code setData} が作った形のまま）。
	 * </p>
	 *
	 * <pre>
	 * // 管理画面 API はテーブルネストで返す
	 * before(context -&gt; context.response().tableNest(TableNest.ON));
	 * </pre>
	 *
	 * <p>
	 * <b>同じ {@code AsyncData} を、面ごとに違う形で返すためにある。</b>
	 * 形ごとにクラスを2つ書くと、片方だけ直したときに気づけない。
	 * </p>
	 *
	 * @param tableNest	テーブルネストの扱い
	 * @return	Response
	 */
	public Response tableNest (TableNest tableNest) {

		this.tableNest = tableNest == null ? TableNest.AS_IS : tableNest;
		return this;

	}

	/**
	 * テーブルネストの扱い
	 *
	 * @return	テーブルネストの扱い
	 */
	public TableNest tableNest () {

		return this.tableNest;

	}

	// endregion

	// region JSONレスポンス

	/* JSONレスポンス判定 */
	private boolean isResponseJson = false;

	/**
	 * JSONレスポンス判定
	 *
	 * @return  JSONレスポンスの場合 = true
	 */
	public boolean isResponseJson() {

		return this.isResponseJson;

	}

	/**
	 * JSONレスポンスを設定する
	 *
	 * @param data  データ
	 * @return  Response
	 */
	public Response json (Data data) {

		this.isResponseStarted = true;
		claimBody("json");
		this.isResponseJson = true;
		putAllData(data);
		return this;


	}

	/**
	 * JSONレスポンスを追加する
	 *
	 * @param key   キー
	 * @param value 値
	 * @return  Response
	 */
	public Response json (String key, Object value) {

		this.isResponseStarted = true;
		claimBody("json");
		this.isResponseJson = true;
		putData(key, value);
		return this;

	}

	/**
	 * JSONレスポンスを追加する
	 *
	 * @param column	列
	 * @param value		値
	 * @return  Response
	 */
	public Response json (IColumn column, Object value) {

		this.isResponseStarted = true;
		claimBody("json");
		this.isResponseJson = true;
		putData(column, value);
		return this;

	}

	// endregion

	// region JSONLレスポンス

	/* JSONLレスポンス */
	private List<Data> responseJsonL = new ArrayList<>();

	/* JSONLレスポンス */
	private boolean isResponseJsonL = false;

	/**
	 * JSONLレスポンス判定
	 *
	 * @return  JSONLレスポンスの場合 = true
	 */
	public boolean isResponseJsonL() {

		return this.isResponseJsonL;

	}

	/**
	 * JSONLを追加する
	 *
	 * @param json  JSON
	 * @return  Response
	 */
	public Response addJsonL (Data json) {

		claimBody("jsonl");
		this.isResponseJsonL = true;
		this.responseJsonL.add(json);
		return this;

	}

	/**
	 * JSONLを設定する
	 *
	 * @param jsonL JSONL
	 * @return  Response
	 */
	public Response jsonL (List<Data> jsonL) {

		claimBody("jsonl");
		this.isResponseJsonL = true;
		this.responseJsonL = jsonL;
		return this;

	}

	// endregion

	// region 文字列レスポンス

	/* 文字列レスポンス */
	private String responseText = null;

	/**
	 * 文字列レスポンスを設定する
	 *
	 * @param text  文字列
	 * @return  Response
	 */
	public Response text (String text) {

		this.isResponseStarted = true;
		claimBody("text");
		this.responseText = text;
		return this;

	}

	// endregion

	// region ModelAndViewレスポンス

	/* ModelAndViewレスポンス */
	private ModelAndView modelAndViewResponse = null;

	/**
	 * ModelAndViewレスポンス
	 *
	 * @param modelAndView  ModelAndView
	 * @return  Response
	 */
	public Response modelAndView (ModelAndView modelAndView) {

		this.isResponseStarted = true;
		claimBody("view");
		this.modelAndViewResponse = modelAndView;
		return this;

	}

	/**
	 * ModelAndViewレスポンス（モデルはこのレスポンス自身）
	 *
	 * <p>
	 * {@code Response} は {@code Data} なので、そのままモデルになる。
	 * </p>
	 *
	 * <pre>
	 * context.response()
	 *     .put("title", "一覧")
	 *     .view("shop/item/index.jte");
	 * </pre>
	 *
	 * @param view	テンプレート名
	 * @return	Response
	 */
	public Response view (String view) {

		return modelAndView(new ModelAndView(view, this));

	}

	/**
	 * ModelAndViewレスポンス
	 *
	 * @param view	テンプレート名
	 * @param model	モデル
	 * @return	Response
	 */
	public Response view (String view, Data model) {

		return modelAndView(new ModelAndView(view, model));

	}

	// endregion

	// region リダイレクトレスポンス

	/** リダイレクトに使える状態コード（300・304・305・306 は、Location へ移る番号ではない） */
	private static final java.util.Set<Integer> REDIRECT_CODES = java.util.Set.of(301, 302, 303, 307, 308);

	/* リダイレクトレスポンス */
	private String redirectResponse = null;

	/* リダイレクトの状態コード */
	private int redirectCode = 302;

	/**
	 * リダイレクトレスポンスを設定する（302）
	 *
	 * <p>
	 * <b>飛び先がいま処理しているリクエストと同じ URL なら {@link RedirectLoopException} を投げる。</b>
	 * ブラウザはまた同じ URL を取りに来て、同じ処理が同じ飛び先を返す——止めなければ回り続ける。
	 * 例外は他と同じく<b>アプリの {@code error(...)} に 500 で渡る</b>ので、
	 * 画面へ飛ばすか JSON を返すかはそちらで決める。
	 * </p>
	 *
	 * <p>
	 * 見るのは GET / HEAD のときだけ。{@code POST /login} から {@code /login} へ戻すのは
	 * 普通の形（PRG）で、次は GET で来るので回らない。
	 * 見つけられるのは<b>自分自身へ戻る1段のループ</b>だけで、
	 * {@code /a → /b → /a} のように別のリクエストをまたぐものは分からない
	 * （{@code RedirectLoop} 参照）。
	 * </p>
	 *
	 * @param redirectResponse  リダイレクトレスポンス
	 * @return  Response
	 * @throws RedirectLoopException	飛び先がいまのリクエストと同じ URL のとき
	 */
	public Response redirect (String redirectResponse) {

		return redirect(redirectResponse, 302);

	}

	/**
	 * 状態コードを選んでリダイレクトレスポンスを設定する
	 *
	 * <table>
	 *   <caption>番号の選び方</caption>
	 *   <tr><th></th><th>次は GET になりうる</th><th>メソッドと本文を保つ</th></tr>
	 *   <tr><td>一時的</td><td>302（303 は必ず GET）</td><td>307</td></tr>
	 *   <tr><td>恒久的</td><td>301</td><td>308</td></tr>
	 * </table>
	 *
	 * <p>
	 * <b>301 / 308 でも、既定の {@code Cache-Control: no-store} が付く</b>（ほかの応答と同じ）ので、
	 * そのままではブラウザは転送を覚えない。覚えさせるなら {@code Cache-Control} を自分で決める。
	 * </p>
	 *
	 * <p>
	 * 自分自身へ戻る転送は {@link #redirect(String)} と同じく止める。
	 * 307 / 308 は POST も POST のまま戻ってくるので、<b>GET / HEAD 以外でも止める</b>。
	 * </p>
	 *
	 * @param redirectResponse	飛び先
	 * @param code				状態コード（301・302・303・307・308）
	 * @return	Response
	 * @throws IllegalArgumentException	ほかの状態コードを渡したとき
	 * @throws RedirectLoopException	飛び先がいまのリクエストと同じ URL のとき
	 */
	public Response redirect (String redirectResponse, int code) {

		if (!REDIRECT_CODES.contains(code)) {
			throw new IllegalArgumentException(
				"リダイレクトに使える状態コードは 301・302・303・307・308 です: " + code);
		}

		if (RedirectLoop.isLoop(request, redirectResponse, code)) {
			throw new RedirectLoopException(redirectResponse, request.url());
		}

		code(code);
		this.isResponseStarted = true;
		claimBody("redirect");
		this.redirectResponse = redirectResponse;
		this.redirectCode = code;
		return this;

	}

	// endregion

	// region ダウンロードFileレスポンス

	/* ダウンロードFileレスポンス */
	private File downloadFileResponse = null;
	/* ダウンロードFile名 */
	private String downloadFileName = null;

	/**
	 * ダウンロードFileレスポンスを設定する
	 *
	 * @param fileResponse  ダウンロードFile
	 * @return  Response
	 */
	public Response download (File fileResponse) {

		this.isResponseStarted = true;
		claimBody("download");
		this.downloadFileResponse = fileResponse;
		return this;

	}

	/**
	 * ダウンロードFileレスポンスを設定する
	 *
	 * @param fileResponse  ダウンロードFile
	 * @param fileName      ダウンロードFile名
	 * @return  Response
	 */
	public Response download (File fileResponse, String fileName) {

		this.isResponseStarted = true;
		claimBody("download");
		this.downloadFileResponse = fileResponse;
		this.downloadFileName = fileName;
		return this;

	}

	// endregion

	// region Fileレスポンス

	/* Fileレスポンス */
	private File fileResponse = null;
	/* Fileコンテンツタイプ */
	private String fileContentType = null;

	/**
	 * Fileレスポンスを設定する
	 *
	 * @param file  File
	 * @return  Response
	 */
	public Response file (File file) {

		this.isResponseStarted = true;
		this.fileResponse = file;
		return this;

	}

	/**
	 * ViewFileレスポンスを設定する
	 *
	 * @param file          File
	 * @param contentType   コンテンツタイプ
	 * @return  Response
	 */
	public Response file (File file, String contentType) {

		this.isResponseStarted = true;
		this.fileResponse = file;
		this.fileContentType = contentType;
		return this;

	}

	// endregion

	// region ストリームレスポンス

	/* ストリームレスポンス */
	private InputStream streamResponse = null;
	/* ストリームコンテンツタイプ */
	private String streamContentType = null;
	/* ストリームコンテンツ長 */
	private long streamContentLength = -1;

	/**
	 * ストリームレスポンスを設定する
	 *
	 * @param streamResponse    ストリーム
	 * @param contentType       コンテンツタイプ
	 * @return  Response
	 */
	public Response stream (InputStream streamResponse, String contentType) {

		this.isResponseStarted = true;
		this.streamResponse = streamResponse;
		if (!(this.streamResponse instanceof BufferedInputStream)) {
			this.streamResponse = new BufferedInputStream(streamResponse);
		}
		this.streamContentType = contentType;
		return this;

	}

	/**
	 * ストリームレスポンスを設定する
	 *
	 * @param streamResponse    ストリーム
	 * @param contentType       コンテンツタイプ
	 * @param contentLength     コンテンツ長
	 * @return  Response
	 */
	public Response stream (InputStream streamResponse, String contentType, long contentLength) {

		this.isResponseStarted = true;
		this.streamResponse = streamResponse;
		if (!(this.streamResponse instanceof BufferedInputStream)) {
			this.streamResponse = new BufferedInputStream(streamResponse);
		}
		this.streamContentType = contentType;
		this.streamContentLength = contentLength;
		return this;

	}

	// endregion

	// region キャッシュレスポンス

	/* キャッシュレスポンス */
	private CacheData cacheResponse = null;

	/**
	 * キャッシュレスポンスを設定する
	 *
	 * @param cacheResponse キャッシュレスポンス
	 * @return  Response
	 */
	public Response cache (CacheData cacheResponse) {

		this.isResponseStarted = true;
		claimBody("cache");
		this.cacheResponse = cacheResponse;
		return this;

	}

	// endregion


	// region レスポンスヘッダ

	/* 積んだ返し方（json / jsonl / text / cache / view / redirect / download） */
	private String bodyKind = null;

	/*
	 * 2種類目の返し方を積んだら例外にする（2.0。要件 D-196）。
	 *
	 * send() は <b>最初の1つだけ</b>を返し、残りを黙って捨てていた——json(...) のあとに redirect(...) すると
	 * 「本文つきの 302、Location なし」になった（1.5 は警告）。同じ種類を重ねるのはよい（json(a).json(b)）。
	 */
	private void claimBody (String kind) {

		if (bodyKind != null && !bodyKind.equals(kind)) {
			throw new IllegalStateException(
				"返し方は1つだけです（もう " + bodyKind + " を積んでいるところに " + kind + " を積もうとしました）。"
					+ "送れるのは1つなので、どちらかにしてください"
					+ io.jimble.util.internal.Docs.see("request-response"));
		}
		bodyKind = kind;

	}

	/**
	 * レスポンスヘッダを設定する
	 *
	 * @param name  名前
	 * @param value 値
	 * @return  Response
	 */
	public Response setResponseHeader (String name, String value) {

		// 送ったあとは届かない。例外にする（2.0。1.x は黙って捨て、1.5 は警告。要件 D-196）
		if (sink.isSent()) {
			throw new IllegalStateException(
				"送ったあとにヘッダ " + name + " は足せません（届きません）。send() より前に書いてください"
					+ io.jimble.util.internal.Docs.see("request-response"));
		}

		if (HEADER_CACHE_CONTROL.equalsIgnoreCase(name)) {
			// 自分で決めた値を送信時に上書きしない
			cacheControlSet = true;
		}

		if (HEADER_CONTENT_TYPE.equalsIgnoreCase(name)) {
			// 同上
			contentTypeSet = true;
		}

		headersSet.add(name.toLowerCase(java.util.Locale.ROOT));

		sink.header(name, value);
		return this;

	}

	/**
	 * レスポンスヘッダを足す（同じ名前があっても上書きしない）
	 *
	 * <p>
	 * {@code Set-Cookie} のように、<b>同じ名前を何行も送るヘッダ</b>に使う。
	 * {@link #setResponseHeader(String, String)} は上書きなので、2つ目を書くと1つ目が消える。
	 * </p>
	 *
	 * @param name	ヘッダ名
	 * @param value	値
	 * @return	Response
	 * @throws IllegalStateException	送ったあとに呼んだ場合
	 */
	public Response addResponseHeader (String name, String value) {

		if (sink.isSent()) {
			throw new IllegalStateException(
				"送ったあとにヘッダ " + name + " は足せません（届きません）。send() より前に書いてください"
					+ io.jimble.util.internal.Docs.see("request-response"));
		}

		if (HEADER_CACHE_CONTROL.equalsIgnoreCase(name)) {
			cacheControlSet = true;
		}

		if (HEADER_CONTENT_TYPE.equalsIgnoreCase(name)) {
			contentTypeSet = true;
		}

		headersSet.add(name.toLowerCase(java.util.Locale.ROOT));

		sink.addHeader(name, value);
		return this;

	}

	/**
	 * 既定の Cache-Control を設定する
	 *
	 * <p>
	 * <b>動的レスポンスは {@code no-store}</b>（要件 F-X-07）。
	 * ただし静的配信のように<b>自分で Cache-Control を設定した場合は上書きしない。</b>
	 * </p>
	 *
	 * <p>
	 * 移送元（と移送直後の jimble）は送信のたびに無条件で {@code no-store} を書いていた。
	 * <b>静的ファイルにも no-store が付き、ブラウザキャッシュが効かなかった。</b>
	 * </p>
	 */
	private void applyDefaultCacheControl () {

		applyDefaultSecurityHeaders();

		if (cacheControlSet) {
			return;
		}

		sink.header(HEADER_CACHE_CONTROL, "no-store");

	}

	/**
	 * 既定のセキュリティのヘッダを付ける（D-213。{@link SecurityHeadersConf}）
	 *
	 * <p>アプリが同じ名前のヘッダを決めていれば上書きしない。</p>
	 */
	private void applyDefaultSecurityHeaders () {

		if (!SecurityHeadersConf.enabled()) {
			return;
		}

		defaultHeader("X-Content-Type-Options", SecurityHeadersConf.contentTypeOptions());
		defaultHeader("X-Frame-Options", SecurityHeadersConf.frameOptions());
		defaultHeader("Referrer-Policy", SecurityHeadersConf.referrerPolicy());

		String hsts = SecurityHeadersConf.hsts();

		// http で受けた応答の HSTS はブラウザが無視する。https のときだけ付ける
		// プロキシの後ろでも出す（trust_proxy なら X-Forwarded-Proto を見る。D-292）
		if (hsts != null && request.isSecure()) {
			defaultHeader("Strict-Transport-Security", hsts);
		}

	}

	/**
	 * アプリが決めていなければ付ける
	 */
	private void defaultHeader (String name, String value) {

		if (value == null || value.isEmpty() || headersSet.contains(name.toLowerCase(java.util.Locale.ROOT))) {
			return;
		}

		sink.header(name, value);

	}

	// endregion


	// region 出力ストリームを取得する

	/**
	 * 出力ストリームを取得する
	 *
	 * <p>
	 * <b>ここを呼んだ時点でステータスとヘッダが確定する</b>（D-181）。
	 * {@code code(...)} の状態コード、{@code cookies()} に積んだ Cookie、既定の Cache-Control（no-store。
	 * 自分で決めていれば上書きしない）を、ほかの送り方と同じくここで付ける。
	 * あとから {@code code(...)} やヘッダを変えても届かない。
	 * </p>
	 *
	 * <p>
	 * 1.2.0 までは何も付けずに書き始めていたので、<b>状態コードはいつも 200</b> になり、
	 * Cookie も届かなかった（{@link #sse()} もここを通るので、SSE の前に積んだ Cookie も届かなかった）。
	 * </p>
	 *
	 * <p>
	 * <b>書いたものは flush するまで出ていかない</b>（helidon が溜める）。
	 * 届いたそばから返したいときは、書くたびに {@code flush()} する。
	 * </p>
	 *
	 * <p>
	 * 本文を持てない状態コード（204 / 205 / 304）なら、ステータスとヘッダだけを送り、
	 * 書かれたものは捨てて WARN を出す（D-179 と同じ扱い。中身は出さない）。
	 * </p>
	 *
	 * @return  出力ストリーム
	 */
	public OutputStream outputStream () {

		isResponseStarted = true;

		if (!sink.isSent()) {

			flushCookies();
			applyDefaultCacheControl();

			if (sendWithoutBodyIfBodiless(null)) {
				return new DiscardingOutputStream(responseCode, request.method(), request.path());
			}

			sink.status(responseCode);

		}

		return new ResponseOutputStream(this, sink.outputStream());

	}

	/**
	 * 本文を持てない応答に書かれたものを捨てる出力（D-181）
	 *
	 * <p>最初に書かれたときに1回だけ WARN を出す。中身は出さない——本文には個人情報が入りうる。</p>
	 */
	private static final class DiscardingOutputStream extends OutputStream {

		private final int code;
		private final String method;
		private final String path;
		private boolean warned;

		DiscardingOutputStream (int code, String method, String path) {
			this.code = code;
			this.method = method;
			this.path = path;
		}

		@Override
		public void write (int b) {
			warnOnce();
		}

		@Override
		public void write (byte[] b, int off, int len) {
			if (len > 0) {
				warnOnce();
			}
		}

		private void warnOnce () {
			if (!warned) {
				warned = true;
				Log.warn("ステータス %d は本文を持てないので、outputStream() に書かれたものを捨てました: %s %s"
					.formatted(code, method, path));
			}
		}

	}

	// endregion


	// region SSE（要件 F-W-21）

	/**
	 * サーバーから送り続ける口を開く（要件 F-W-21）
	 *
	 * <pre>
	 * try (SseStream sse = context.response().sse()) {
	 *     sse.send("tick", new Data().putData("n", 1));
	 * }
	 * </pre>
	 *
	 * <p>
	 * <b>ここを呼んだ時点でヘッダが確定する。</b>あとから変えられない。
	 * 中身の型・キャッシュ・バッファ抑止をここで入れる。
	 * </p>
	 *
	 * <p>
	 * <b>DB 接続を握ったまま張らないこと。</b>
	 * 1本のストリームは1つの実行単位（要件 F-C-01）なので、
	 * 繋ぎっぱなしのぶんだけ接続プールを食う（{@link SseStream} 参照）。
	 * </p>
	 *
	 * @return	送る口
	 */
	public SseStream sse () {

		return sse(SseConf.maxDuration(), SseConf.maxEvents());

	}

	/**
	 * サーバーから送り続ける口を開く（要件 F-W-21）
	 *
	 * @param maxDuration	張っていられる上限。null か 0 以下なら無制限
	 * @param maxEvents		送れる件数の上限。0 以下なら無制限
	 * @return	送る口
	 */
	public SseStream sse (Duration maxDuration, long maxEvents) {

		code(200);

		setResponseHeader("Content-Type", SseStream.CONTENT_TYPE);

		// 途中で溜め込まれると SSE の意味が無くなる
		setResponseHeader(HEADER_CACHE_CONTROL, "no-store");
		setResponseHeader("X-Accel-Buffering", "no");

		SseStream stream = new SseStream(outputStream(), maxDuration, maxEvents);

		/*
		 * 繋ぎ直すまでの時間を最初に伝える。
		 * 上限で切ったあと、クライアントはこの時間のあとに勝手に戻ってくる。
		 */
		long retry = SseConf.retry().toMillis();
		if (retry > 0) {
			// 件数には数えない。中身が無いので
			stream.sendWithoutCounting(new SseEvent(null, null, null, retry, null));
		}

		return stream;

	}

	// endregion

	/**
	 * 溜めた Cookie を書き出す
	 *
	 * <p>
	 * <b>送信のどの経路を通っても、ヘッダを書く直前にここを通る。</b>
	 * 2回目以降は何もしない（{@link io.jimble.web.cookie.Cookies#flush}）。
	 * </p>
	 */
	private void flushCookies () {

		context.flushCookies(sink);

	}

	/**
	 * レスポンス後処理
	 */
	public void afterResponse () {

		// レスポンス後処理（M4 でセッション保存などが入る）

	}

	// region 既定のエラー応答（要件 F-C-17 / D-11）

	/** 既定のエラー応答の入れ物の名前 */
	public static final String ERROR_KEY = "error";

	/**
	 * 本文が1つでも組み立てられているか
	 *
	 * <p>ハンドラが本文を1つでも用意していれば true。</p>
	 *
	 * <p>
	 * <b>{@code isEmpty()} という名前にしないこと（D-173）。</b>
	 * {@code Response} は {@link Data}（→ {@code LinkedHashMap}）を継いでいるので、
	 * その名前は {@code Map#isEmpty()} を<b>意図せず上書きする</b>。
	 * 上書きすると {@link Data#summary()} が早期 return して、
	 * <b>{@code put(...)} で積んだ中身がログから丸ごと消える</b>——
	 * 「本文がまだ無い」と「マップが空」は別のことである。
	 * </p>
	 *
	 * @return	本文があれば true
	 */
	public boolean hasBody () {

		return isResponseJson
			|| isResponseJsonL
			|| responseText != null
			|| modelAndViewResponse != null
			|| redirectResponse != null
			|| downloadFileResponse != null
			|| fileResponse != null
			|| streamResponse != null
			|| cacheResponse != null;

	}

	/**
	 * 既定のエラー応答を用意する（要件 F-C-17 / D-11）
	 *
	 * <p>
	 * <b>アプリが何も返さなかったときだけ入る。</b>
	 * {@code error(...)} で本文を組み立てていれば、そちらがそのまま出る。
	 * </p>
	 *
	 * <p>
	 * <b>中身は決め打ちである。</b>例外のメッセージも、スタックトレースも、
	 * SQL も入れない（要件 NF-S-06）。ここに原因を書くと、
	 * <b>本番かどうかの判断を1か所忘れただけで外に漏れる</b>。
	 * 原因はログに残っている（{@code Dispatcher} が 500 番台を出している）。
	 * </p>
	 *
	 * <p>
	 * JSON を名指しされていれば JSON、そうでなければ短いテキストを返す。
	 * <b>{@code *&#47;*}（何でもいい）はテキストにする</b>——
	 * 「何でもいい」相手に構造を返しても読み手が居ない。
	 * </p>
	 *
	 * @param statusCode	ステータスコード
	 * @param reason		短い理由（{@code "Not Found"} のような、内部情報を含まない語）
	 */
	public void errorBody (int statusCode, String reason) {

		if (hasBody()) {
			return;
		}

		if (request.acceptJson()) {

			Data error = new Data();
			error.put("status", statusCode);
			error.put("message", reason);

			json(ERROR_KEY, error);

			return;

		}

		/*
		 * ここでは送らずに<b>組み立てるだけ</b>にする。
		 * 送ってしまうと、この経路だけ {@code Stage} を通らない形になり、
		 * 「送信済みなら打ち切る」の判定が2か所に増える（要件 F-C-13）。
		 */
		setResponseHeader(HEADER_CONTENT_TYPE, "text/plain; charset=UTF-8");

		text("%d %s".formatted(statusCode, reason));

	}

	// endregion


	// region レスポンス送信

	/**
	 * レスポンス送信
	 *
	 * <p>
	 * <b>戻り値は自分自身である（D-173）。</b>引数ありの {@code send(...)} 13 個が
	 * すべて {@code Response} を返すのに、ここだけ {@code Object} の {@code null} を返していた——
	 * <b>引数無しのときだけ連鎖が切れる</b>形だった。戻り値の型はメソッド記述子の一部なので、
	 * <b>1.0 のあとは 2.0 まで直せない</b>。
	 * </p>
	 *
	 * @return  自分自身
	 */
	public Response send () {

		if (sink.isSent()) {
			return this;
		}


		flushCookies();
		applyDefaultCacheControl();
		sink.status(responseCode);

		prefetch();

		// JSONレスポンス
		if (isResponseJson) {
			send(this);
			return this;
		}

		// JSONLレスポンス
		if (isResponseJsonL) {
			send(responseJsonL);
			return this;
		}

		// 文字列レスポンス
		if (responseText != null) {
			send(responseText);
			return this;
		}

		// キャッシュレスポンス
		if (cacheResponse != null) {
			String contentType = cacheResponse.contentType();
			if (cacheResponse.hasContentFile()) {
				if (contentType == null) {
					contentType = FileUtil.getFileContentType(cacheResponse.contentFile());
				}
				send(cacheResponse.contentFile(), contentType, "gzip");
			} else if (cacheResponse.hasContentString()) {
				if (contentType == null) {
					send(cacheResponse.contentString());
				} else {
					send(cacheResponse.contentString(), contentType);
				}
			} else {
				send(500);
			}
			return this;
		}

		// ModelAndViewレスポンス
		if (modelAndViewResponse != null) {
			// 捨てるだけのテンプレートを描かない（描いて落ちると、204 のはずが 500 になる）
			if (sendWithoutBodyIfBodiless("テンプレート")) {
				return this;
			}
			/*
			 * JSON を求められたらデータだけ返す（移送元と同じ）。<b>既定では返さない</b>（D-210）。
			 * データはテンプレートに渡したもの全部なので、テンプレートが出していない列まで読めた。
			 * 返すときは Vary: Accept を付ける（付けないと、共有キャッシュが JSON を HTML の代わりに配る）
			 */
			if (io.jimble.web.template.TemplateConf.jsonFallback() && request.acceptJson()) {
				setResponseHeader("Vary", "Accept");
				send(this);
				return this;
			}
			sendView(modelAndViewResponse);
			return this;
		}

		// リダイレクトレスポンス
		if (redirectResponse != null) {
			flushCookies();
			// あとから code(...) で変えられていても、ログには実際に返した番号を出す
			this.responseCode = redirectCode;
			if (redirectCode == 302) {
				// アプリが作った ResponseSink が redirect(url) だけを実装していても、これまでどおり呼ぶ
				sink.redirect(redirectResponse);
			} else {
				sink.redirect(redirectResponse, redirectCode);
			}
			afterResponse();
			return this;
		}

		// ダウンロードFileレスポンス
		if (downloadFileResponse != null) {
			if (sendWithoutBodyIfBodiless("ダウンロード")) {
				return this;
			}
			try {
				flushCookies();
				sink.sendFile(downloadFileResponse.toPath(), downloadFileName);
				afterResponse();
				return this;
			} catch (Exception ex) {
				Log.error(ex, request, this);
				this.responseCode = 500;
				sink.status(500); sink.send();
				afterResponse();
				return this;
			}
		}

		// ファイルレスポンス
		if (fileResponse != null) {
			if (fileContentType == null) {
				fileContentType = FileUtil.getFileContentType(fileResponse);
			}
			send(fileResponse, fileContentType);
			return this;
		}

		// ストリームレスポンス
		if (streamResponse != null) {
			send(streamResponse, streamContentType, streamContentLength);
			return this;
		}

		// レスポンスなし
		if (isSettedResponseCode && isBodilessStatus(responseCode)) {
			/*
			 * <b>何も積んでいないのに、Accept: application/json だけで 500 になっていた。</b>
			 * 下の分岐は「JSON を求められたら、何も無くても {} を返す」なので、
			 * fetch() のように Accept を付けてくる相手に code(204).send() を返すと
			 * 204 に {} を書こうとして落ちる。アプリは何も積んでいないので、捨てたログも出さない。
			 */
			sendWithoutBodyIfBodiless(null);
		} else if (request.acceptJson()) {
			// JSONレスポンスを要求されている場合はデータを返す
			send(this);
		} else if (isSettedResponseCode) {
			// レスポンスコードありの場合はレスポンスコードを返す
			sink.status(responseCode); sink.send();
			afterResponse();
		} else {
			// 何もない場合はNO_CONTENTを返す
			this.responseCode = 204;
			sink.status(204); sink.send();
			afterResponse();
		}
		return this;

	}

	/**
	 * テンプレートを描画して返す
	 *
	 * <p>
	 * <b>いったん文字列に組み立ててから送る。</b>
	 * ストリームで書きながら描画すると速いが、
	 * 途中でテンプレートが落ちたときには<b>もうヘッダも本文も出てしまっていて、
	 * 500 を返せない。</b>HTML1ページ分の大きさなら組み立ててからで困らない。
	 * 大きなものを流したい場合は {@code Templates.render(name, model, writer)} を使う。
	 * </p>
	 *
	 * @param modelAndView	テンプレートとモデル
	 */
	private void sendView (ModelAndView modelAndView) {

		String html;

		try {

			html = Templates.render(modelAndView.view(), modelAndView.model());

		} catch (Exception ex) {

			Log.error(ex, request, this);
			this.responseCode = 500;
			sink.status(500); sink.send();
			afterResponse();
			return;

		}

		send(html, Templates.responseContentType(), StandardCharsets.UTF_8);

	}

	/**
	 * 遅延読み込みの枝をまとめて埋める（要件 F-A-06）
	 *
	 * <p>
	 * <b>既定では何もしない。</b>{@code async.prefetch.on_response = true} に
	 * したときだけ走る。原則5（隠れた I/O を作らない）に照らすと、
	 * 黙って走らせるものではない。入れたとたんに挙動が変わることもない。
	 * </p>
	 *
	 * <p>
	 * 走らせても<b>出力は変わらない</b>（要件 F-A-08）。変わるのは
	 * 「1件ずつ引いていたものが IN 句1本になる」ところだけである。
	 * 明示的に走らせたいときは {@code AsyncPrefetch.run(data)} を直接呼ぶ。
	 * </p>
	 */
	private void prefetch () {

		if (!AsyncPrefetch.isOnResponse()) {
			return;
		}

		/* putData で入れたものは自分自身にぶら下がっている */
		AsyncPrefetch.run(this);

		if (isResponseJsonL) {
			AsyncPrefetch.run(responseJsonL);
		}

	}

	/**
	 * レスポンス送信
	 *
	 * @param code    ステータスコード
	 * @return  Response
	 */
	public Response send (int code) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();
		this.responseCode = code;
		this.isSettedResponseCode = true;
		sink.status(code);
		sink.send();

		if (code >= 400) {
//			Log.error("Response code: " + code);
		}

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param is    入力ストリーム
	 * @return  Response
	 */
	public Response send (InputStream is) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless("ストリーム")) {
			return this;
		}

		sink.status(responseCode);
		sink.send(is);

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param   is          入力ストリーム
	 * @param   contentType コンテンツタイプ
	 * @return  Response
	 */
	public Response send (InputStream is, String contentType) {

		return send(is, contentType, -1);

	}

	/**
	 * レスポンス送信
	 *
	 * @param   is              入力ストリーム
	 * @param   contentType     コンテンツタイプ
	 * @param   contentLength   コンテンツ長
	 * @return  Response
	 */
	public Response send (InputStream is, String contentType, long contentLength) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		/*
		 * 送っていたら閉じていたもの（下の try-with-resources）なので、捨てるときも閉じる。
		 * <b>送る前に閉じる</b>——送ってから閉じると、応答を受け取った側が
		 * まだ開いているファイルを見ることになる。
		 */
		if (isBodilessStatus(responseCode)) {
			try { is.close(); } catch (IOException ignore) { /* 捨てるだけなので構わない */ }
		}

		if (sendWithoutBodyIfBodiless("ストリーム")) {
			return this;
		}

		sink.status(responseCode);
		sink.header(HEADER_CONTENT_TYPE, contentType);
		if (contentLength > 0) {
			sink.header("Content-Length", contentLength);
		}
		/*
		 * 読む側には BufferedInputStream を挟まない（D-200）。写す配列そのものを io.buffer_size の大きさにする。
		 * 挟むと、同じ大きさの配列をもう1つ取って、中身を1度余計に写すだけになる。
		 */
		try (is) {
			sink.send(is, -1L, getIoBufferSize());
		} catch (Exception ex) {
			Log.error(ex, request, this);
			this.responseCode = 500;
			sink.status(500); sink.send();
		}

		afterResponse();

		return this;

	}

	/**
	 * Content-Type に文字コードを足す
	 *
	 * <p>
	 * <b>文字コードを指定して本文を書いたのに、Content-Type に載せていなかった。</b>
	 * 受け取る側は文字コードを推測することになり、
	 * {@code text/plain} や CSV では文字化けする（HTML は {@code <meta>} で助かることが多い）。
	 * </p>
	 *
	 * @param contentType	コンテンツタイプ
	 * @param charset		文字コード
	 * @return	{@code charset} つきのコンテンツタイプ
	 */
	static String withCharset (String contentType, Charset charset) {

		if (contentType == null || contentType.isEmpty() || charset == null) {
			return contentType;
		}

		if (contentType.toLowerCase().contains("charset=")) {
			return contentType;
		}

		return contentType + "; charset=" + charset.name();

	}

	/**
	 * レスポンス送信
	 *
	 * @param text  文字列
	 * @return  Response
	 */
	public Response send (String text) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless(text == null || text.isEmpty() ? null : "文字列")) {
			return this;
		}

		sink.status(responseCode);
		sink.send(text);

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param text          文字列
	 * @param contentType   コンテンツタイプ
	 * @return  Response
	 */
	public Response send (String text, String contentType) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless(text == null || text.isEmpty() ? null : "文字列")) {
			return this;
		}

		sink.status(responseCode);
		sink.header(HEADER_CONTENT_TYPE, contentType);
		sink.send(text);

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param text      文字列
	 * @param charset   文字コード
	 * @return  Response
	 */
	public Response send (String text, Charset charset) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless(text == null || text.isEmpty() ? null : "文字列")) {
			return this;
		}

		sink.status(responseCode);
		sink.send(text, charset);

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param text          文字列
	 * @param contentType   コンテンツタイプ
	 * @param charset       文字コード
	 * @return  Response
	 */
	public Response send (String text, String contentType, Charset charset) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless(text == null || text.isEmpty() ? null : "文字列")) {
			return this;
		}

		sink.status(responseCode);
		sink.header("Content-Type", withCharset(contentType, charset));
		sink.send(text, charset);

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param json  JSONデータ
	 * @return  Response
	 */
	public Response send (Data json) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless("JSON")) {
			return this;
		}

		sink.status(responseCode);

		/*
		 * JSON を返すなら Content-Type も JSON にする。
		 *
		 * ブラウザの fetch().json() は Content-Type を見ないので気づきにくいが、
		 * <b>付いていないと困る相手がいる</b>（curl | jq、プロキシ、
		 * Accept で振り分ける中継、他言語のクライアント）。
		 * JSONL 側は最初から付けていた。付け忘れである。
		 */
		if (!contentTypeSet) {
			sink.header(HEADER_CONTENT_TYPE, CONTENT_TYPE_JSON);
		}

		try (
			OutputStream bos = new GrowingBufferedOutputStream(sink::outputStream, sink::send, getIoBufferSize())
		) {
			Configration configration = new Configration();
			configration.isAutoClose(true);
			configration.tableNest(tableNest);
			json.outputJsonString(bos, configration);
		} catch (Exception ex) {
			Log.error(ex, request, this);
			this.responseCode = 500;
			sink.status(500); sink.send();
		}

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param jsonL JSONL
	 * @return  Response
	 */
	public Response send (List<Data> jsonL) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless(jsonL == null || jsonL.isEmpty() ? null : "JSONL")) {
			return this;
		}

		sink.status(responseCode);

		if (!contentTypeSet) {
			sink.header(HEADER_CONTENT_TYPE, "application/jsonl");
		}

		byte[] ln = "\n".getBytes(StandardCharsets.UTF_8);
		try (
			OutputStream bos = new GrowingBufferedOutputStream(sink::outputStream, sink::send, getIoBufferSize())
		) {
			boolean isFirst = true;
			for (Data json : jsonL) {
				if (isFirst) {
					isFirst = false;
				} else {
					bos.write(ln);
				}

				/*
				 * 1行ごとに作る。
				 * Configration は循環参照の記録を持っていて、
				 * <b>使い回すと2行目以降で組み立てが変わりうる</b>。
				 */
				Configration configration = new Configration();
				configration.isAutoClose(false);
				configration.tableNest(tableNest);

				json.outputJsonString(bos, configration);
			}
		} catch (Exception ex) {
			Log.error(ex, request, this);
			this.responseCode = 500;
			sink.status(500); sink.send();
		}

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param file          ファイル
	 * @param contentType   コンテンツタイプ
	 * @return  Response
	 */
	public Response send (File file, String contentType) {

		return send(file, contentType, null);

	}

	/**
	 * レスポンス送信
	 *
	 * @param file              ファイル
	 * @param contentType       コンテンツタイプ
	 * @param contentEncoding   コンテンツエンコーディング
	 * @return  Response
	 */
	public Response send (File file, String contentType, String contentEncoding) {

		if (sink.isSent()) {
			return this;
		}

		/*
		 * 書き始める前に確かめる（要件 D-190）。1.4 までは、無いファイルでも
		 * <b>Content-Length: 0 と状態コードを先に送り、開けなかった例外を握りつぶしていた</b>——
		 * 200 の空の応答になり、ログにも何も出なかった。
		 */
		if (file == null || !file.isFile() || !file.canRead()) {
			throw new io.jimble.web.http.HttpException(404,
				"送るファイルがありません（または読めません）: " + (file == null ? "null" : file.getPath()));
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless("ファイル")) {
			return this;
		}

		sink.status(responseCode);
		sink.header(HEADER_CONTENT_TYPE, contentType);
		if (contentEncoding != null) {
			sink.header("Content-Encoding", contentEncoding);
		}
		sink.header("Content-Length", file.length());
		// 読む側に BufferedInputStream を挟まないのは、ストリームを送るときと同じ（D-200）
		try (
			FileInputStream fis = new FileInputStream(file)
		) {
			sink.send(fis, -1L, getIoBufferSize());
		} catch (Exception ex) {
			// 書き始めたあとなので状態コードは変えられない。せめてログに出す
			Log.error("ファイルの送信に失敗しました: " + file.getPath(), ex);
		}

		afterResponse();

		return this;

	}

	/**
	 * レスポンス送信
	 *
	 * @param buff  バイト配列
	 * @return  Response
	 */
	public Response send (byte[] buff) {

		if (sink.isSent()) {
			return this;
		}

		flushCookies();
		applyDefaultCacheControl();

		if (sendWithoutBodyIfBodiless(buff == null || buff.length == 0 ? null : "バイト列")) {
			return this;
		}

		sink.status(responseCode);
		sink.header("Content-Length", buff.length);
		sink.send(buff);

		afterResponse();

		return this;

	}

	// endregion

}
