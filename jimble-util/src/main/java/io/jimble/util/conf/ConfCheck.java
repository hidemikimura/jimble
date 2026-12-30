package io.jimble.util.conf;

import io.jimble.util.internal.Docs;
import io.jimble.util.log.Log;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 設定の書き間違いを見つける（D-320）
 *
 * <p>
 * {@code server.prt = 12345} と書いても、いままでは何も言わずに既定の 9000 で動いていた。
 * 定義（{@link ConfSchema}）と照らして、<b>知らないキー・型違い・単位の書き忘れ</b>を、場所と直し方つきで言う。
 * </p>
 *
 * <pre>
 * // Bootstrap のいちばん上（DB に繋ぐ前）。使うモジュールの定義を自分で渡す
 * ConfCheck.enforce(WebConfSchema.schema(), MqConfSchema.schema(), BatchConfSchema.schema());
 * </pre>
 *
 * <h2>どう動くか（{@code jimble.conf_check}）</h2>
 * <ul>
 *   <li>{@code warn}（既定）— WARN のログを出して続ける</li>
 *   <li>{@code error} — 間違いが1つでもあれば例外にする。<b>新しいアプリの雛形はこちら</b></li>
 *   <li>{@code off} — 何もしない</li>
 * </ul>
 *
 * <p>
 * {@code JimbleServer.start} は、Web・DB・共通の定義で自動で確かめる（同じ設定をもう確かめていれば、くり返さない）。
 * </p>
 *
 * <h2>アプリのキー</h2>
 * <p>
 * jimble の名前（{@code server} など）の外は、アプリのものとして断らない。綴りが近いときだけ WARN にする。
 * {@code jimble.app_keys = ["shop"]} と宣言すると、<b>宣言していない最上位のキーも間違いにする</b>
 * （{@code sever { ... }} も止められる）。
 * </p>
 *
 * @since 3.6.0
 */
public final class ConfCheck {

	/** 設定キー：書き間違いを見つけたときにどうするか（{@code warn} | {@code error} | {@code off}） */
	public static final String KEY_MODE = "jimble.conf_check";

	/** 設定キー：アプリのキー（{@code "shop"} や {@code "server.my_option"}） */
	public static final String KEY_APP_KEYS = "jimble.app_keys";

	/** WARN のログを出して続ける（既定） */
	public static final String MODE_WARN = "warn";

	/** 間違いがあれば例外にする */
	public static final String MODE_ERROR = "error";

	/** 何もしない */
	public static final String MODE_OFF = "off";

	/**
	 * 任意のモジュールの最上位の名前 → 定義のクラス
	 *
	 * <p>
	 * 渡し忘れに気づけるように、名前だけを知っている（クラスは読み込まない）。
	 * </p>
	 */
	private static final Map<String, String> OPTIONAL = Map.of(
		"mq", "io.jimble.mq.MqConfSchema"
		, "batch", "io.jimble.batch.BatchConfSchema"
		, "scheduler", "io.jimble.batch.BatchConfSchema"
		, "batch_manager", "io.jimble.batch.manager.BatchManagerConfSchema"
		, "mcp", "io.jimble.mcp.McpConfSchema");

	/* 使っていれば JimbleServer.start などが自分で渡すもの */
	private static final List<String> STANDARD = List.of("io.jimble.web.server.WebConfSchema", "io.jimble.db.DbConfSchema");

	/* もう確かめた設定と、そのときのモジュール（2度言わない） */
	private static volatile Done done = new Done(null, Set.of());

	private record Done (Conf conf, Set<String> modules) {}

	private ConfCheck () {
	}

	/**
	 * いまの設定を確かめ、{@code jimble.conf_check} のとおりに知らせる
	 *
	 * @param schemas	使うモジュールの定義
	 * @throws IllegalStateException	{@code error} で、間違いがあるとき（全部をまとめて言う）
	 */
	public static void enforce (ConfSchema...schemas) {

		Conf conf = Conf.conf();
		ConfSchema schema = merge(schemas);
		Done last = done;

		if (last.conf() == conf && last.modules().containsAll(schema.modules())) {
			return;
		}

		String mode = mode(conf);

		if (MODE_OFF.equals(mode)) {
			return;
		}

		ConfReport report = inspect(conf, schema);
		List<ConfProblem> errors = report.errors();

		if (MODE_ERROR.equals(mode) && !errors.isEmpty()) {
			throw new IllegalStateException("設定に間違いがあります（%d 件）:\n%s\n%s".formatted(errors.size(), lines(errors), Docs.see("config")));
		}

		if (!report.problems().isEmpty()) {
			Log.warn("設定を確かめてください（%d 件）:\n%s\n%s".formatted(report.problems().size(), lines(report.problems()), Docs.see("config")));
		}

		Set<String> modules = new HashSet<>(schema.modules());

		if (last.conf() == conf) {
			modules.addAll(last.modules());
		}

		done = new Done(conf, Set.copyOf(modules));

	}

	/**
	 * 調べて、結果を返す（ログも例外も出さない）
	 *
	 * @param conf		設定
	 * @param schemas	使うモジュールの定義
	 * @return	結果
	 */
	public static ConfReport inspect (Conf conf, ConfSchema...schemas) {

		Objects.requireNonNull(conf, "conf");

		List<String> appKeys = conf.has(KEY_APP_KEYS) ? conf.getStringListOptional(KEY_APP_KEYS) : null;

		return new ConfInspector(conf, merge(schemas), appKeys, OPTIONAL).inspect();

	}

	/**
	 * jimble の定義のクラスの名前（使っていないモジュールのものも入る）
	 *
	 * @return	名前
	 */
	static List<String> schemaClasses () {

		return Stream.concat(STANDARD.stream(), OPTIONAL.values().stream().distinct().sorted()).toList();

	}

	private static ConfSchema merge (ConfSchema...schemas) {

		return Arrays.stream(schemas).reduce(UtilConfSchema.schema(), ConfSchema::and);

	}

	private static String mode (Conf conf) {

		String value = conf.getString(KEY_MODE, MODE_WARN).trim().toLowerCase(Locale.ROOT);

		if (!Set.of(MODE_WARN, MODE_ERROR, MODE_OFF).contains(value)) {
			throw new IllegalStateException("設定 %s は %s / %s / %s のどれかを書いてください"
				.formatted(KEY_MODE, MODE_WARN, MODE_ERROR, MODE_OFF) + Docs.see("config"));
		}

		return value;

	}

	private static String lines (List<ConfProblem> problems) {

		return problems.stream().map(problem -> "  - " + problem).collect(Collectors.joining("\n"));

	}

}
