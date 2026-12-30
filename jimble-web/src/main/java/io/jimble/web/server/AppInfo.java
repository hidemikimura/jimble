package io.jimble.web.server;

import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;
import io.jimble.util.log.Log;
import io.jimble.web.auth.ApiToken;
import io.jimble.web.auth.Auth;
import io.jimble.web.router.AttributeKey;
import io.jimble.web.router.Route;
import io.jimble.web.router.RouteHooks;
import io.jimble.web.router.RouteInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 組み立て終わったアプリの情報（要件 D-324）
 *
 * <pre>
 * Data info = AppInfo.of(new App());      // テストなど、アプリを自分で作った所で
 * </pre>
 *
 * <p>
 * <b>アプリを作るのは呼ぶ側</b>で、ここからは作らない（コンストラクタに副作用のあるアプリを勝手に動かさないため）。
 * {@code ./gradlew jimbleRun} で動かしているあいだは、起動したサーバーが自分で書き出し、
 * {@code ./gradlew jimbleInfo} の結果に入る。<b>HTTP では出さない。</b>
 * </p>
 *
 * <h2>出さないもの</h2>
 * <p>
 * 属性の値は、真偽・列挙と、jimble の権限の名前（{@code Auth.ROLE} など）だけを出す。
 * ほかは型の名前までで、値は {@code "omitted": true} になる。
 * </p>
 *
 * @since 3.6.0
 */
public final class AppInfo {

	/** システムプロパティ：起動したときに書き出すファイル（{@code jimbleRun} が付ける） */
	public static final String PROPERTY_FILE = "jimble.info_file";

	/** JSON の形の版。項目を消す・意味を変えるときに上げる（足すだけなら上げない） */
	public static final int FORMAT_VERSION = 1;

	/* 文字列でも値を出してよいもの（秘密にならない名前だけ） */
	private static final Set<AttributeKey<?>> NAMES = Set.of(Auth.ROLE, Auth.REALM, ApiToken.SCOPE);

	/* ルートの宣言からは分からないので、読む側に推測させない */
	private static final List<String> NOT_DESCRIBED = List.of("authentication", "input", "output");

	private AppInfo () {
	}

	/**
	 * アプリの情報
	 *
	 * <p><b>ルーターを確定する</b>（{@code Router.seal()}）ので、このあとにルートは足せない。</p>
	 *
	 * @param app	アプリ
	 * @return	{@code {"format", "app", "env", "confFiles", "routes": [...], "notDescribed": [...]}}
	 */
	public static Data of (JimbleApp app) {

		app.router().seal();

		return new Data()
			.putData("format", FORMAT_VERSION)
			.putData("app", app.getClass().getName())
			.putData("env", Conf.env())
			.putData("confFiles", Conf.sources())
			.putData("routes", app.router().routes().stream().map(AppInfo::route).toList())
			.putData("notDescribed", NOT_DESCRIBED);

	}

	private static Data route (RouteInfo info) {

		Route route = info.route();
		RouteHooks hooks = route.hooks();

		return new Data()
			.putData("method", info.method())
			.putData("path", info.path())
			.putData("handler", route.handler() == null
				? "Executor x %d".formatted(route.executorSuppliers().size()) : RouteHooks.nameOf(route.handler()))
			.putData("tags", route.tags())
			.putData("attributes", route.attributeKeys().stream()
				.sorted(Comparator.comparing(AttributeKey::name)).map(key -> attribute(route, key)).toList())
			.putData("before", hooks.before())
			.putData("after", hooks.after())
			.putData("error", hooks.error());

	}

	private static Data attribute (Route route, AttributeKey<?> key) {

		Data result = new Data().putData("name", key.name());
		Object value = route.attribute(key);

		if (value == null) {
			return result.putData("value", null);
		}
		if (value instanceof Boolean || NAMES.contains(key)) {
			return result.putData("value", value);
		}
		if (value instanceof Enum<?> constant) {
			return result.putData("value", constant.name());
		}

		return result.putData("type", value.getClass().getSimpleName()).putData("omitted", true);

	}

	/**
	 * {@link #PROPERTY_FILE} があれば書き出す
	 *
	 * <p>開発の手がかりなので、書けなくても起動は止めない。</p>
	 *
	 * @param app	アプリ
	 * @param port	待ち受けているポート
	 */
	static void publish (JimbleApp app, int port) {

		String file = System.getProperty(PROPERTY_FILE, "");

		if (file.isEmpty()) {
			return;
		}

		try {
			Path path = Path.of(file);
			Files.createDirectories(path.toAbsolutePath().getParent());
			Files.writeString(path, of(app).putData("port", port)
				.putData("startedAt", Instant.now().toString()).getJsonString(), StandardCharsets.UTF_8);
		} catch (IOException | RuntimeException ex) {
			Log.warn("アプリの情報を書けませんでした（%s）: %s".formatted(PROPERTY_FILE, ex));
		}

	}

}
