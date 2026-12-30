package io.jimble.util.conf;

import io.jimble.util.data.Data;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigException;
import com.typesafe.config.ConfigObject;
import com.typesafe.config.ConfigUtil;
import com.typesafe.config.ConfigValue;
import com.typesafe.config.ConfigValueType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 設定の木を定義と照らす（{@link ConfCheck} の中身。D-320）
 *
 * <p>
 * 型は<b>読むときと同じ {@link Conf} の取り出し方</b>で確かめる。
 * 読み方の規則を別に持たないので、「検査は通ったのに読むと落ちる」が起きない。
 * </p>
 */
final class ConfInspector {

	/** typesafe config が、システムプロパティから来た値に付ける出どころの名前 */
	private static final String SYSTEM_PROPERTIES = "system properties";

	/** 単位の無い数（環境変数から来ると、数ではなく文字列になる） */
	private static final Pattern BARE_NUMBER = Pattern.compile("\\s*[+-]?\\d+(\\.\\d+)?\\s*");

	/** 候補を出す、綴りの違いの上限 */
	private static final int MAX_DISTANCE = 2;

	/** これより短い名前は、1文字違いまでしか候補にしない */
	private static final int SHORT_NAME = 5;

	/* 定義の木 */
	private static final class Node {

		private final Map<String, Node> children = new HashMap<>();
		private ConfKey key;
		private boolean old;

	}

	private final Conf conf;
	private final Config config;
	private final Node root = new Node();
	private final List<String> appKeys;
	private final Map<String, String> optional;
	private final List<ConfProblem> problems = new ArrayList<>();
	private final List<Data> effective = new ArrayList<>();

	/**
	 * コンストラクタ
	 *
	 * @param conf		設定
	 * @param schema	定義
	 * @param appKeys	アプリのキー（宣言していなければ null）
	 * @param optional	任意のモジュールの最上位の名前 → 定義のクラス
	 */
	ConfInspector (Conf conf, ConfSchema schema, List<String> appKeys, Map<String, String> optional) {

		this.conf = conf;
		this.config = conf.config();
		this.appKeys = appKeys;
		this.optional = optional;

		schema.keys().forEach(this::register);

	}

	private void register (ConfKey key) {

		Node at = root;
		List<String> segments = key.segments();

		for (String segment : segments.subList(0, segments.size() - 1)) {
			at = at.children.computeIfAbsent(segment, name -> new Node());
		}

		at.children.computeIfAbsent(segments.getLast(), name -> new Node()).key = key;

		for (String name : key.oldNames()) {
			Node node = at.children.computeIfAbsent(name, _ -> new Node());
			node.key = key;
			node.old = true;
		}

	}

	/**
	 * 調べる
	 *
	 * @return	結果
	 */
	ConfReport inspect () {

		config.root().entrySet().stream()
			.sorted(Map.Entry.comparingByKey())
			.forEach(entry -> topLevel(entry.getKey(), entry.getValue()));

		return new ConfReport(problems, effective);

	}

	private void topLevel (String name, ConfigValue value) {

		Node node = root.children.get(name);

		if (node != null) {
			visit(List.of(name), node, value);
			return;
		}

		// java.* や user.* など、JVM のもの
		if (fromSystemProperties(value) || declaredByApp(List.of(name), value)) {
			return;
		}

		if (optional.containsKey(name)) {
			add(ConfProblem.Kind.UNCHECKED, List.of(name), value, "定義を渡していないので、確かめていません"
				, "ConfCheck.enforce に %s.schema() を足してください".formatted(optional.get(name)));
			return;
		}

		String near = nearest(name, root);

		if (appKeys != null) {
			add(ConfProblem.Kind.UNKNOWN, List.of(name), value, "知らないキーです" + suggestion(near)
				, "アプリのキーなら、%s に足してください".formatted(ConfCheck.KEY_APP_KEYS));
			return;
		}

		if (near != null) {
			add(ConfProblem.Kind.SUSPICIOUS, List.of(name), value, "jimble の %s の書き間違いではありませんか".formatted(near)
				, "アプリのキーなら、%s に足すと出なくなります".formatted(ConfCheck.KEY_APP_KEYS));
		}

	}

	private void visit (List<String> path, Node node, ConfigValue value) {

		if (value.valueType() == ConfigValueType.NULL) {
			return;
		}

		if (node.key != null) {
			checkValue(path, node, value);
			return;
		}

		if (!(value instanceof ConfigObject object)) {
			unknown(path, value, null);
			return;
		}

		object.entrySet().stream()
			.sorted(Map.Entry.comparingByKey())
			.forEach(entry -> child(path, node, entry.getKey(), entry.getValue()));

	}

	private void child (List<String> parent, Node node, String name, ConfigValue value) {

		List<String> path = new ArrayList<>(parent);
		path.add(name);

		Node next = node.children.get(name);

		if (next == null && (value instanceof ConfigObject || leafWildcard(node))) {
			next = node.children.get(ConfKey.ANY_NAME);
		}

		if (next != null) {
			visit(path, next, value);
			return;
		}

		unknown(path, value, nearest(name, node));

	}

	/* 名前を決める段が、そのまま値になっているか */
	private static boolean leafWildcard (Node node) {

		Node any = node.children.get(ConfKey.ANY_NAME);

		return any != null && any.key != null;

	}

	private void unknown (List<String> path, ConfigValue value, String near) {

		if (fromSystemProperties(value) || declaredByApp(path, value)) {
			return;
		}

		add(ConfProblem.Kind.UNKNOWN, path, value, "知らないキーです（書いても効きません）" + suggestion(near)
			, "綴りを直すか、使っていなければ消してください");

	}

	// region 値

	private void checkValue (List<String> path, Node node, ConfigValue value) {

		ConfKey key = node.key;
		String at = ConfigUtil.joinPath(path);

		if (node.old) {
			add(ConfProblem.Kind.DEPRECATED, path, value, "古い書き方です"
				, "%s に直してください".formatted(key.segments().getLast()));
		}

		if (isMissingUnit(key, value)) {
			add(key.bareNumber() ? ConfProblem.Kind.DEPRECATED : ConfProblem.Kind.UNIT, path, value
				, "単位がありません", key.type().label() + " の形で書いてください");
			record(at, key, value, false);
			return;
		}

		if (!isReadable(at, key.type())) {
			add(ConfProblem.Kind.TYPE, path, value, "型が違います（いまは %s）".formatted(typeName(value))
				, key.type().label() + " で書いてください");
			record(at, key, value, false);
			return;
		}

		if (!key.allowed().isEmpty() && !isAllowed(key, conf.getString(at, ""))) {
			add(ConfProblem.Kind.VALUE, path, value, "書ける値ではありません"
				, "%s のどれかを書いてください".formatted(String.join(" / ", key.allowed())));
			record(at, key, value, false);
			return;
		}

		// 大文字小文字を見ない読み方のキーもあるので、止めずに知らせる
		if (!key.allowed().isEmpty() && !key.allowed().contains(conf.getString(at, ""))) {
			add(ConfProblem.Kind.SUSPICIOUS, path, value, "大文字小文字か前後の空白が違います（効かないことがあります）"
				, "%s のどれかを、このとおりに書いてください".formatted(String.join(" / ", key.allowed())));
		}

		record(at, key, value, true);

	}

	private static boolean isMissingUnit (ConfKey key, ConfigValue value) {

		if (key.type() != ConfType.DURATION && key.type() != ConfType.BYTES) {
			return false;
		}

		return value.valueType() == ConfigValueType.NUMBER
			|| (value.unwrapped() instanceof String text && BARE_NUMBER.matcher(text).matches());

	}

	private boolean isReadable (String at, ConfType type) {

		try {

			switch (type) {
				case STRING -> conf.getString(at, "");
				case INTEGER -> conf.getLong(at, 0);
				case BOOLEAN -> conf.getBoolean(at, false);
				case DURATION -> conf.getDuration(at, null);
				case BYTES -> conf.getBytes(at, 0);
				case STRING_LIST -> conf.getStringListOptional(at);
				case STRING_LIST_OR_TEXT -> readListOrText(at);
			}

			return true;

		} catch (ConfigException | IllegalStateException _) {
			// 例外の文には値が入るので、出さない（型が違うことは呼び出し元が言う）
			return false;
		}

	}

	private void readListOrText (String at) {

		if (config.getValue(at).valueType() == ConfigValueType.LIST) {
			conf.getStringListOptional(at);
		} else {
			conf.getString(at, "");
		}

	}

	private static boolean isAllowed (ConfKey key, String value) {

		return key.allowed().stream().anyMatch(value.trim()::equalsIgnoreCase);

	}

	/* 書いてある設定として控える。文字列の値は、書ける値が決まっているものだけ出す */
	private void record (String at, ConfKey key, ConfigValue value, boolean valid) {

		Data one = new Data()
			.putData("key", at)
			.putData("where", where(value))
			.putData("valid", valid)
			.putData("secret", key.secret());

		boolean showable = switch (key.type()) {
			case INTEGER, BOOLEAN, DURATION, BYTES -> true;
			case STRING -> !key.allowed().isEmpty();
			case STRING_LIST, STRING_LIST_OR_TEXT -> false;
		};

		if (valid && showable && !key.secret()) {
			one.put("value", conf.getString(at, ""));
		}

		effective.add(one);

	}

	// endregion

	// region 名前

	private boolean declaredByApp (List<String> path, ConfigValue value) {

		if (appKeys == null) {
			return false;
		}

		String at = String.join(".", path);

		if (appKeys.stream().anyMatch(declared -> at.equals(declared) || at.startsWith(declared + "."))) {
			return true;
		}

		// server.extra と宣言していて、まだ上の段（server）を見ているとき
		return value instanceof ConfigObject && path.size() == 1
			&& appKeys.stream().anyMatch(declared -> declared.startsWith(at + "."));

	}

	private static boolean fromSystemProperties (ConfigValue value) {

		if (value instanceof ConfigObject object && !object.isEmpty()) {
			return object.values().stream().allMatch(ConfInspector::fromSystemProperties);
		}

		return value.origin().description().startsWith(SYSTEM_PROPERTIES);

	}

	private static String nearest (String name, Node node) {

		int limit = name.length() < SHORT_NAME ? 1 : MAX_DISTANCE;

		return node.children.entrySet().stream()
			.filter(entry -> !ConfKey.ANY_NAME.equals(entry.getKey()) && !entry.getValue().old)
			.map(Map.Entry::getKey)
			.filter(candidate -> distance(name, candidate) <= limit)
			.min(Comparator.<String>comparingInt(candidate -> distance(name, candidate)).thenComparing(Comparator.naturalOrder()))
			.orElse(null);

	}

	private static String suggestion (String near) {

		return near == null ? "" : "。%s ではありませんか".formatted(near);

	}

	/* 綴りの違い（レーベンシュタイン距離） */
	private static int distance (String left, String right) {

		int[] previous = new int[right.length() + 1];

		for (int j = 0; j < previous.length; j++) {
			previous[j] = j;
		}

		for (int i = 1; i <= left.length(); i++) {

			int[] current = new int[right.length() + 1];
			current[0] = i;

			for (int j = 1; j <= right.length(); j++) {
				int replace = previous[j - 1] + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1);
				current[j] = Math.min(replace, Math.min(previous[j], current[j - 1]) + 1);
			}

			previous = current;

		}

		return previous[right.length()];

	}

	// endregion

	private void add (ConfProblem.Kind kind, List<String> path, ConfigValue value, String message, String fix) {

		problems.add(new ConfProblem(kind, String.join(".", path), where(value), message, fix));

	}

	/* ファイルの名前と行だけ（値もフォルダも出さない） */
	private static String where (ConfigValue value) {

		String name = value.origin().filename() != null ? value.origin().filename()
			: value.origin().resource() != null ? value.origin().resource() : null;

		if (name == null) {
			return "";
		}

		String file = name.substring(name.replace('\\', '/').lastIndexOf('/') + 1);

		return value.origin().lineNumber() > 0 ? file + ":" + value.origin().lineNumber() : file;

	}

	private static String typeName (ConfigValue value) {

		return switch (value.valueType()) {
			case OBJECT -> "ブロック";
			case LIST -> "並び";
			default -> value.valueType().name().toLowerCase(Locale.ROOT);
		};

	}

}
