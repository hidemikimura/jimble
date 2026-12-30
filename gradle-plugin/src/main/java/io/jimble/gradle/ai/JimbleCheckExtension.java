package io.jimble.gradle.ai;

import io.jimble.gradle.ai.check.app.AppRules;
import io.jimble.gradle.ai.check.app.ForbiddenCall;
import io.jimble.gradle.ai.check.app.RequiredColumn;
import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;

import javax.inject.Inject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * アプリの決まりを jimbleCheck で見るための宣言（要件 D-312）
 *
 * <pre>
 * jimbleCheck {
 *     requiredColumn("tenant") {
 *         column = "tenant_id"
 *         excludeTables("plan")
 *         excludePackages("demo.admin")
 *     }
 *     forbiddenCall("mail") {
 *         method = "io.jimble.util.mail.Mailer#send"
 *         message = "demo.mail.MailService.send を使う"
 *         excludePackages("demo.mail")
 *     }
 * }
 * </pre>
 *
 * <p>
 * {@code runOnCheck = true} と書くと、{@code ./gradlew check}（と {@code build}）でも流れる（要件 D-321）。
 * 書かなければ、今までどおり {@code jimbleCheck} と言ったときだけ。
 * </p>
 *
 * <p>書き方の間違いは宣言した所で例外にする。列・表・クラスが実在するかは、ソースを読むときに確かめる。</p>
 *
 * <p>名前は規則の番号になる（{@code app:tenant}）。抑止は {@code // jimble-check:ignore app:tenant}。</p>
 */
public abstract class JimbleCheckExtension {

	private final Map<String, RequiredColumn> requiredColumns = new LinkedHashMap<>();

	private final Map<String, ForbiddenCall> forbiddenCalls = new LinkedHashMap<>();

	/**
	 * コンストラクタ
	 */
	public JimbleCheckExtension () {

	}

	/**
	 * {@code check}（と {@code build}）でも流すか
	 *
	 * <p>既定は {@code false}（版を上げただけで既存のビルドを落とさない）。{@code jimble new} の雛形は {@code true}。</p>
	 *
	 * @return	流すなら true
	 * @since 3.6.0
	 */
	public abstract Property<Boolean> getRunOnCheck ();

	/**
	 * 設定の入れ物を作るもの
	 *
	 * @return	ObjectFactory
	 */
	@Inject
	protected abstract ObjectFactory getObjects ();

	/**
	 * 必須の列を宣言する
	 *
	 * @param name		名前（規則の番号になる）
	 * @param action	中身
	 */
	public void requiredColumn (String name, Action<? super RequiredColumnSpec> action) {

		requireNew(name);
		RequiredColumnSpec spec = getObjects().newInstance(RequiredColumnSpec.class);
		action.execute(spec);
		requiredColumns.put(name, toRule(name, spec));

	}

	/**
	 * 禁止する呼び出しを宣言する
	 *
	 * @param name		名前（規則の番号になる）
	 * @param action	中身
	 */
	public void forbiddenCall (String name, Action<? super ForbiddenCallSpec> action) {

		requireNew(name);
		ForbiddenCallSpec spec = getObjects().newInstance(ForbiddenCallSpec.class);
		action.execute(spec);
		forbiddenCalls.put(name, toRule(name, spec));

	}

	private void requireNew (String name) {

		if (!AppRules.isName(name)) {
			throw new GradleException("jimbleCheck: 規則の名前は英字で始め、英数字と _ と - だけにしてください: \"%s\"".formatted(name));
		}
		if (requiredColumns.containsKey(name) || forbiddenCalls.containsKey(name)) {
			throw new GradleException("jimbleCheck: 同じ名前の規則が2つあります: " + name);
		}

	}

	/**
	 * 宣言をまとめる
	 *
	 * @return	規則
	 */
	AppRules toRules () {

		return new AppRules(List.copyOf(requiredColumns.values()), List.copyOf(forbiddenCalls.values()));

	}

	private static RequiredColumn toRule (String name, RequiredColumnSpec spec) {

		return new RequiredColumn(name, required(name, "column", spec.getColumn())
			, texts(name, "excludeTables", spec.getExcludedTables().get())
			, texts(name, "excludePackages", spec.getExcludedPackages().get())
			, level(name, "level", spec.getLevel()), level(name, "undecidedLevel", spec.getUndecidedLevel()));

	}

	private static ForbiddenCall toRule (String name, ForbiddenCallSpec spec) {

		String[] target = required(name, "method", spec.getMethod()).split("#", -1);

		if (target.length != 2 || target[0].isBlank() || target[1].isBlank()) {
			throw invalid(name, "method は \"パッケージ.クラス#メソッド\" の形で書いてください: " + spec.getMethod().get());
		}

		return new ForbiddenCall(name, target[0], target[1], required(name, "message", spec.getMessage())
			, texts(name, "excludeClasses", spec.getExcludedClasses().get())
			, texts(name, "excludePackages", spec.getExcludedPackages().get()), level(name, "level", spec.getLevel()));

	}

	private static String required (String name, String key, Property<String> value) {

		String text = value.getOrElse("");
		if (text.isBlank()) {
			throw invalid(name, key + " を書いてください");
		}

		return text;

	}

	private static List<String> texts (String name, String key, List<String> values) {

		if (values.stream().anyMatch(String::isBlank)) {
			throw invalid(name, key + " に空の文字があります");
		}

		return values;

	}

	private static JimbleChecker.Level level (String name, String key, Property<String> value) {

		String text = value.get().toUpperCase(Locale.ROOT);

		return switch (text) {
			case "ERROR" -> JimbleChecker.Level.ERROR;
			case "WARN" -> JimbleChecker.Level.WARN;
			default -> throw invalid(name, key + " は \"ERROR\" か \"WARN\" です: " + value.get());
		};

	}

	private static GradleException invalid (String name, String message) {

		return new GradleException("jimbleCheck: %s: %s".formatted(AppRules.id(name), message));

	}

}
