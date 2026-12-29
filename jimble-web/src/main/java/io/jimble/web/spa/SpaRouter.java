package io.jimble.web.spa;

import io.jimble.web.assets.AssetPath;
import io.jimble.web.context.WebContext;
import io.jimble.web.router.AttributeKey;
import io.jimble.web.router.Handler;
import io.jimble.web.router.HttpMethods;
import io.jimble.web.router.RouteMatch;
import io.jimble.web.router.Router;
import io.jimble.web.router.RouterConf;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * SPA のパス定義（要件 F-W-17 / D-75）
 *
 * <p>
 * SPA は<b>どのパスでも同じ index.html を返す</b>のが基本だが、
 * クローラや OGP のためにパスごとに中身を差し替えたいことがある。
 * その差し替え先をここで宣言する。
 * </p>
 *
 * <pre>
 * install(() -&gt; SpaHandler.mount("/app", "app", spa -&gt; spa
 *     .route("/app/items/{id}", (context, html) -&gt; withTitle(context, html))
 * ));
 * </pre>
 *
 * <h2>マッチは本体と同じルートツリーでやる</h2>
 * <p>
 * <b>{@link Router} をそのまま使う。</b>ここだけ別の仕組み（正規表現）で
 * マッチさせていたので、次の点が本体と食い違っていた。
 * </p>
 *
 * <ol>
 *   <li><b>優先順位。</b>正規表現版は<b>登録順に最初に当たったもの</b>だった。
 *       ツリーは 固定セグメント &gt; パスパラメータ &gt; ワイルドカード の順で、
 *       {@code /app/items/new} と {@code /app/items/{id}} を両方書いたときに
 *       <b>書いた順に関係なく</b>具体的なほうが勝つ</li>
 *   <li><b>後戻り。</b>正規表現版は1本ずつ試すだけだった。
 *       ツリーは枝を戻って別の候補を試す（要件 T-4）</li>
 *   <li><b>パーセントエンコード。</b>正規表現版は<b>デコード済みのパス</b>を見ていたので、
 *       {@code %2F} を含む値がセグメントの区切りに化けて当たらなかった。
 *       ツリーは生のパスをセグメントに割ってからデコードする</li>
 *   <li><b>重複。</b>正規表現版は同じパスを2回書いても<b>黙って先勝ち</b>だった。
 *       ツリーは登録時に落とす（要件 F-R-13）</li>
 *   <li><b>ワイルドカード。</b>{@code /app/docs/*} が書けるようになった</li>
 * </ol>
 *
 * <p>
 * <b>本体のルート表とは別のインスタンスを持つ</b>（要件 F-W-20）。
 * SPA のパスが起動時のルート一覧に混ざったり、
 * API のルートと重複判定でぶつかったりしないようにするためである。
 * </p>
 */
public final class SpaRouter {

	/* 書き換え先を載せる属性 */
	private static final AttributeKey<SpaRoute> ROUTE = new AttributeKey<>("spa.route", null);

	/*
	 * ツリーに載せるためのダミー。
	 * SPA のパスは「当たったかどうか」しか見ないので、処理は呼ばれない。
	 */
	private static final Handler NEVER_CALLED = context -> {
		throw new IllegalStateException("SPA のルートは HTTP からは呼ばれません");
	};

	/* ルートツリー（本体と同じもの。SPA 用に別のインスタンス） */
	private final Router router = new Router();

	/* 登録したもの（登録順。一覧用） */
	private final List<SpaRoute> routes = new ArrayList<>();

	/* 無いファイルを 404 にする場所（入口からの相対。前後の「/」は無し） */
	private final List<String> notFoundPlaces = new ArrayList<>();

	/**
	 * パスを登録する
	 *
	 * @param path		パス（{@code /items/{id}} 形式。末尾の {@code /*} も書ける）
	 * @param rewriter	書き換え処理
	 * @return	自身
	 */
	public SpaRouter route (String path, SpaRewriter rewriter) {

		Objects.requireNonNull(path, "path");
		Objects.requireNonNull(rewriter, "rewriter");

		SpaRoute route = new SpaRoute(path, rewriter);

		router.get(path, NEVER_CALLED).attribute(ROUTE, route);
		routes.add(route);

		return this;

	}

	/**
	 * 指定した場所の下にファイルが無ければ、index.html ではなく 404 を返す
	 *
	 * <p>
	 * <b>CDN の後ろに置くときは、ビルドした JS・CSS の場所を指定する。</b>
	 * 指定しないと、無い {@code /assets/index-abc123.js} にも index.html が 200 で返る。
	 * 新旧の版が同時に動くリリースの間に、新しいハッシュのファイルが古いサーバーに届くと、
	 * CDN が JS の URL に HTML を置き、画面が開かなくなる。
	 * </p>
	 *
	 * <pre>
	 * install(() -&gt; SpaHandler.mount("/app", "app", spa -&gt; spa
	 *     .notFoundUnder("/assets/", "/img/")          // /app/assets/... と /app/img/...
	 * ));
	 * </pre>
	 *
	 * <ul>
	 *   <li><b>場所は SPA の入口からの相対で書く</b>（{@link #route} は入口も含めたパスなので、書き方が違う）</li>
	 *   <li>前後の「/」は有っても無くても同じ。セグメントの単位で見るので、{@code /assets-list} は当たらない</li>
	 *   <li>その場所自身（{@code /app/assets}）も 404 になる</li>
	 *   <li>404 には {@code Cache-Control: no-store} を付ける</li>
	 *   <li>ファイルがあれば、これまでと同じ応答になる</li>
	 *   <li>{@link #route} の書き換えより先に判定する</li>
	 * </ul>
	 *
	 * @param places	場所（例 {@code "/assets/"}）
	 * @return	自身
	 * @throws IllegalArgumentException	空・「/」（SPA 全体が 404 になる）や、パスの形として効かないものを渡したとき
	 */
	public SpaRouter notFoundUnder (String... places) {

		for (String place : places) {

			Objects.requireNonNull(place, "place");

			String path = AssetPath.normalizeBase(place);

			// リクエストのパスはデコードしてから比べる。% や {id} を書いても当たらないので、ここで落とす
			if (path.isBlank() || !AssetPath.isSafe(path) || path.matches(".*[%*{}].*")) {
				throw new IllegalArgumentException(
					"404 にする場所は、SPA の入口からの相対のディレクトリを書いてください（例 \"/assets/\"）: " + place);
			}

			notFoundPlaces.add(path);

		}

		return this;

	}

	/**
	 * 無いファイルを 404 にする場所が指定されているか
	 *
	 * @return	指定されている場合 = true
	 */
	boolean hasNotFoundPlaces () {

		return !notFoundPlaces.isEmpty();

	}

	/**
	 * 入口も含めて書いたように見える場所
	 *
	 * <p>{@link #route} は入口も含めて書くので、間違えやすい。間違えると黙って効かない。</p>
	 *
	 * @param mountPath	SPA の入口（例 {@code /app}。ルートなら空）
	 * @return	場所（登録順）
	 */
	List<String> placesWrittenWithMount (String mountPath) {

		String mount = AssetPath.normalizeBase(mountPath);

		return mount.isEmpty()
			? List.of()
			: notFoundPlaces.stream().filter(place -> (place + "/").startsWith(mount + "/")).toList();

	}

	/**
	 * 無いファイルを 404 にする場所の下か
	 *
	 * @param path	入口からの相対のパス（デコードして、安全だと確かめたもの。先頭の「/」は無し）
	 * @return	下（その場所自身も含む）の場合 = true
	 */
	boolean isUnderNotFoundPlace (String path) {

		// ルートの大文字小文字を見ない設定なら、場所も同じにする
		boolean ignoreCase = RouterConf.ignoreCase();

		for (String place : notFoundPlaces) {

			boolean atBoundary = path.length() == place.length()
				|| path.length() > place.length() && path.charAt(place.length()) == '/';

			if (atBoundary && path.regionMatches(ignoreCase, 0, place, 0, place.length())) {
				return true;
			}

		}

		return false;

	}

	/**
	 * 登録されたルート
	 *
	 * @return	ルート（登録順）
	 */
	public List<SpaRoute> routes () {

		return List.copyOf(routes);

	}

	/**
	 * マッチするルートを探す
	 *
	 * <p>見つかったらパスパラメータをリクエストに載せる。</p>
	 *
	 * @param context		コンテキスト
	 * @param requestRawPath	リクエストの<b>生の</b>パス（パーセントエンコードされたまま）
	 * @return	ルート（無ければ null）
	 */
	public SpaRoute match (WebContext context, String requestRawPath) {

		/*
		 * SPA は GET / HEAD でしか来ないので、メソッドでは分けない。
		 * ツリーには GET として載せてある。
		 */
		RouteMatch match = router.match(HttpMethods.GET, requestRawPath == null ? "" : requestRawPath);

		if (!match.matched()) {
			return null;
		}

		context.request().bodyPath().putAll(match.variables().values());

		return match.route().attribute(ROUTE);

	}

}
