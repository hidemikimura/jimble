package io.jimble.web.spa;

import com.typesafe.config.ConfigFactory;
import io.jimble.util.conf.Conf;
import io.jimble.util.log.Log;
import io.jimble.web.assets.Resources;
import io.jimble.web.context.WebContext;
import io.jimble.web.server.Dispatcher;
import io.jimble.web.server.JimbleApp;
import io.jimble.web.support.Fakes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.event.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 無い静的ファイルを index.html に落とさない（{@code SpaRouter.notFoundUnder}）
 *
 * <p>
 * 落とすと、CDN が JS の URL に HTML を置き、画面が開かなくなる。
 * </p>
 */
class SpaNotFoundUnderTest {

	@BeforeEach
	void clearCache () {

		Resources.clearCache();

	}

	@AfterEach
	void resetConf () {

		Conf.reload();

	}

	private static JimbleApp app (String mount, Consumer<SpaRouter> setup) {

		return new JimbleApp() {
			{
				install(() -> SpaHandler.mount(mount, "test-spa", setup));
			}
		};

	}

	/** ビルドした JS・CSS の場所を指定したアプリ */
	private static JimbleApp guarded () {

		return new JimbleApp() {
			{
				// docs:begin spa-not-found-under
				install(() -> SpaHandler.mount("/app", "test-spa", spa -> spa
					.notFoundUnder("/assets/", "/img/")          // /app/assets/... と /app/img/...
				));
				// docs:end
			}
		};

	}

	private static Fakes.FakeResponseSink request (JimbleApp app, String method, String path) {

		Fakes.FakeResponseSink sink = new Fakes.FakeResponseSink();

		try (WebContext context = new WebContext(new Fakes.FakeRequestSource(method, path), sink)) {
			new Dispatcher(app).dispatch(context);
		}

		return sink;

	}

	private static void assertNotFound (Fakes.FakeResponseSink sink, String path) {

		assertEquals(404, sink.status(), path);
		assertEquals("no-store", sink.headers().get("Cache-Control"), path);
		assertNull(sink.body(), path);

	}

	@ParameterizedTest
	@ValueSource(strings = {
		"/app/assets/index-old999.js", "/app/assets/deep/x.css", "/app/img/none.png", "/app/assets", "/app/assets/"
	})
	@DisplayName("指定した場所に無いファイルは、GET も HEAD も 404 で no-store")
	void missingFileIsNotFound (String path) {

		assertNotFound(request(guarded(), "GET", path), path);
		assertNotFound(request(guarded(), "HEAD", path), path);

	}

	@Test
	@DisplayName("指定しなければ、これまでどおり index.html を返す")
	void withoutPlacesFallsBack () {

		JimbleApp app = app("/app", spa -> {});

		assertEquals(200, request(app, "GET", "/app/assets/index-old999.js").status());
		assertTrue(request(app, "GET", "/app/assets/index-old999.js").body().contains("SPA"));

	}

	@Test
	@DisplayName("指定した場所でも、あるファイルは指定しないときと同じ応答になる")
	void existingFileIsUnchanged () {

		String path = "/app/assets/index-abc123.js";

		Fakes.FakeResponseSink plain = request(app("/app", spa -> {}), "GET", path);
		Fakes.FakeResponseSink guarded = request(guarded(), "GET", path);

		assertEquals(200, guarded.status());
		assertEquals("hashed-asset", guarded.body());
		assertEquals(plain.headers(), guarded.headers());

	}

	@ParameterizedTest
	@ValueSource(strings = {"/app", "/app/items/42", "/app/users/a.b", "/app/assets-list", "/app/items/assets/x.js", "/app/app-old.js"})
	@DisplayName("指定した場所の外は、これまでどおり index.html を返す")
	void outsideFallsBack (String path) {

		assertEquals(200, request(guarded(), "GET", path).status());
		assertTrue(request(guarded(), "GET", path).body().contains("SPA"));

	}

	@ParameterizedTest
	@ValueSource(strings = {
		"/app//assets/old.js", "//app/assets//old.js", "/app/assets/old.js/", "/app/assets/old.js%2F"
		, "/app/assets%2Fold.js", "/app/assets%2fold.js", "/app/%2Fassets/old.js", "/app/%2F%2Fassets%2Fold.js"
		, "/app/assets%2F%2Fold.js", "/app/%61ssets/old.js"
		, "/app/items/../assets/old.js", "/app/items/%2e%2e/assets/old.js", "/app/items%2F..%2Fassets%2Fold.js"
		, "/app/assets/../old.js", "/app/assets/%2E%2E/old.js", "/app/./assets/old.js", "/app/%2e/assets/old.js"
		, "/app/assets%5Cold.js", "/app/assets/old.js%00", "/app/assets/%2e%2e%2fassets/old.js"
	})
	@DisplayName("綴りを変えても、判定を抜けて index.html が返らない")
	void spellingsDoNotEscape (String path) {

		assertNotFound(request(guarded(), "GET", path), path);

	}

	@Test
	@DisplayName("router.ignore_case なら、場所の大文字小文字も見ない")
	void followsIgnoreCase () {

		assertEquals(200, request(guarded(), "GET", "/app/ASSETS/old.js").status());

		Conf.replace(ConfigFactory.parseString("router.ignore_case = true").withFallback(Conf.conf().config()));

		assertNotFound(request(guarded(), "GET", "/APP/ASSETS/old.js"), "/APP/ASSETS/old.js");

	}

	@Test
	@DisplayName("index.html を書き換えるルートより先に判定する（書いた順によらない）")
	void beforeRewrite () {

		JimbleApp app = app("/app", spa -> spa
			.route("/app/*", (context, html) -> "rewritten")
			.notFoundUnder("/assets/"));

		assertNotFound(request(app, "GET", "/app/assets/old.js"), "/app/assets/old.js");
		assertEquals("rewritten", request(app, "GET", "/app/items/1").body());

	}

	@Test
	@DisplayName("ルート（/）に置いたときも効く")
	void mountedAtRoot () {

		JimbleApp app = app("/", spa -> spa.notFoundUnder("assets"));

		assertNotFound(request(app, "GET", "/assets/old.js"), "/assets/old.js");
		assertEquals("hashed-asset", request(app, "GET", "/assets/index-abc123.js").body());
		assertEquals(200, request(app, "GET", "/items").status());

	}

	@Test
	@DisplayName("前のフィルタが Cache-Control を決めていても、404 は no-store")
	void overridesCacheControl () {

		JimbleApp app = new JimbleApp() {
			{
				before(context -> context.response().setResponseHeader("Cache-Control", "public,max-age=60"));
				install(() -> SpaHandler.mount("/app", "test-spa", spa -> spa.notFoundUnder("/assets/")));
			}
		};

		assertNotFound(request(app, "GET", "/app/assets/old.js"), "/app/assets/old.js");
		assertNotFound(request(app, "GET", "/app/assets/../old.js"), "/app/assets/../old.js");

	}

	@ParameterizedTest
	@ValueSource(strings = {"", "/", "//", " ", "/a/../b", "/a//b", "/assets/*", "/{dir}/", "/a%2Fb", "a\\b"})
	@DisplayName("効かない・SPA 全体を止める書き方は、組み立てのときに落とす")
	void rejectsBadPlaces (String place) {

		assertThrows(IllegalArgumentException.class, () -> new SpaRouter().notFoundUnder(place));

	}

	@Test
	@DisplayName("入口も含めて書いた場所は効かないので、組み立てのときに WARN で知らせる")
	void warnsWhenMountIsIncluded () {

		List<String> warnings = new ArrayList<>();
		Log.sink((loggerName, level, message, data, throwable) -> {
			if (level == Level.WARN) {
				warnings.add(message);
			}
		});

		try {

			SpaHandler.mount("/app", "test-spa", spa -> spa.notFoundUnder("/assets/", "/application/"));
			SpaHandler.mount("/", "test-spa", spa -> spa.notFoundUnder("/app/assets/"));
			assertEquals(List.of(), warnings);

			SpaHandler.mount("/app", "test-spa", spa -> spa.notFoundUnder("/app/assets/"));
			assertEquals(1, warnings.size());
			assertTrue(warnings.getFirst().contains("/app/app/assets/"), warnings.getFirst());

		} finally {
			Log.resetSink();
		}

	}

	@Test
	@DisplayName("null は組み立てのときに落とす")
	void rejectsNull () {

		assertThrows(NullPointerException.class, () -> new SpaRouter().notFoundUnder((String) null));

	}

}
