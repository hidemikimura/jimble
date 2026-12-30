package io.jimble.docs;

import io.jimble.batch.BatchConfSchema;
import io.jimble.batch.manager.BatchManagerConfSchema;
import io.jimble.mcp.McpConfSchema;
import io.jimble.mq.MqConfSchema;
import io.jimble.util.conf.Conf;
import io.jimble.util.conf.ConfCheck;
import io.jimble.util.conf.ConfProblem;
import io.jimble.util.conf.UtilConfSchema;
import io.jimble.util.conf.ConfKey;
import io.jimble.util.conf.ConfSchema;
import io.jimble.util.conf.ConfType;
import io.jimble.web.server.WebConfSchema;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigException;
import com.typesafe.config.ConfigFactory;
import com.typesafe.config.ConfigObject;
import com.typesafe.config.ConfigValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 設定の定義（{@code *ConfSchema}）が、読むコードとも文書ともずれていないか（R06 / D-320）
 *
 * <p>
 * <b>キーを足して定義に書き忘れると、正しく書いた人の設定を「知らないキー」と言ってしまう。</b>
 * 既定値を片方だけ変えると、一覧と文書が嘘になる。どちらもここで落とす。
 * </p>
 */
class ConfSchemaDriftTest {

	private static final ConfSchema ALL = WebConfSchema.schema()
		.and(MqConfSchema.schema())
		.and(BatchConfSchema.schema())
		.and(BatchManagerConfSchema.schema())
		.and(McpConfSchema.schema());

	private static final List<String> MODULES = List.of("jimble-util", "jimble-db", "jimble-web", "jimble-batch"
		, "jimble-batch-manager", "jimble-mq", "jimble-mcp", "jimble-otel", "jimble-core", "jimble-test");

	/** キーの名前の定数（{@code KEY_XXX = "a.b"}。改行を挟むものも） */
	private static final Pattern CONSTANT = Pattern.compile(
		"static final String (KEY(?:_[A-Z0-9_]+)?)\\s*=\\s*\"([a-z][a-z0-9_]*(?:\\.[a-z0-9_]+)+)\"");

	/** 直に書いてあるキー */
	private static final Pattern INLINE = Pattern.compile(
		"onf\\(?\\)?\\.get(?:String|Int|Long|Boolean|Double|Duration|Bytes|StringListOptional)\\s*\\(\\s*\"([a-z][a-z0-9_.]*\\.[a-z0-9_.]+)\"");

	/** 設定キーではないもの（MQ の実行キー）と、中にキーを持つブロックの名前 */
	private static final Set<String> NOT_CONF = Set.of("scheduler.batch.execute", "scheduler.batch.re_execute", "mq.queues");

	/** 既定値つきで読んでいるところ */
	private static final Pattern READ = Pattern.compile(
		"(?:\\.get(?:String|Int|Long|Boolean|Duration|Bytes)|ConfFlag\\.of)\\s*\\(\\s*((?:[A-Za-z]+\\.)?KEY[A-Z0-9_]*)\\s*,\\s*"
			+ "(\"[^\"]*\"|-?[0-9]+|true|false|[A-Z][A-Z0-9_]+|(?:java\\.time\\.)?Duration\\.(?:ZERO|of[A-Za-z]+\\([0-9]+\\)))\\s*\\)");

	/** 例では見本の値を書いているところ（既定値と比べない） */
	private static final Pattern SAMPLE = Pattern.compile("(db\\.\\*|auth\\.oidc|mq\\.queues)\\..*");

	@Test
	@DisplayName("コードが読むキーは、全部定義にある")
	void everyKeyIsDefined () throws IOException {

		Set<String> defined = ALL.keys().stream().map(ConfKey::path).collect(Collectors.toSet());
		Set<String> missing = new TreeSet<>();
		int found = 0;

		for (Source source : sources()) {
			for (Pattern pattern : List.of(CONSTANT, INLINE)) {
				Matcher matcher = pattern.matcher(source.text());
				while (matcher.find()) {
					String key = matcher.group(matcher.groupCount());
					found++;
					if (!defined.contains(key) && !NOT_CONF.contains(key)) {
						missing.add(key + "（" + source.path().getFileName() + "）");
					}
				}
			}
		}

		assertTrue(found > 150, "キーが少なすぎる（探し方が壊れている）: " + found);
		assertEquals(Set.of(), missing, "*ConfSchema に足してください");

	}

	@Test
	@DisplayName("コードの既定値と、定義の既定値が同じ")
	void defaultsMatchCode () throws Exception {

		Map<String, ConfKey> keys = byPath();
		List<String> wrong = new ArrayList<>();
		int compared = 0;

		for (Source source : sources()) {

			Matcher matcher = READ.matcher(source.text());

			while (matcher.find()) {

				Object key = constant(source, matcher.group(1));
				ConfKey defined = key == null ? null : keys.get(key.toString());

				// 並びは、文字列として読むときの既定（""）と比べようがない
				if (defined == null || defined.defaultText() == null || defined.type() == ConfType.STRING_LIST_OR_TEXT) {
					continue;
				}

				Object actual = evaluate(source, matcher.group(2));

				if (actual == null) {
					continue;
				}

				compared++;

				if (!normalized(defined, defined.defaultText()).equals(normalized(defined, actual))) {
					wrong.add("%s: 定義は %s、コードは %s".formatted(key, defined.defaultText(), actual));
				}

			}

		}

		assertTrue(compared > 100, "比べた数が少なすぎる（探し方が壊れている）: " + compared);
		assertEquals(List.of(), wrong);

	}

	@Test
	@DisplayName("渡していないモジュールのキーは「知らない」ではなく「確かめていない」と言う（定義に最上位の名前を足したら ConfCheck にも足す）")
	void unpassedModulesAreUnchecked () {

		Set<String> tops = ALL.keys().stream().map(key -> key.path().substring(0, key.path().indexOf('.'))).collect(Collectors.toCollection(TreeSet::new));
		String hocon = "jimble.app_keys = []\n" + tops.stream().filter(top -> !top.equals("jimble")).map(top -> top + ".some_key = 1\n").collect(Collectors.joining());
		Conf before = Conf.conf();

		try {
			Conf.replace(ConfigFactory.parseString(hocon));
			Set<String> common = UtilConfSchema.schema().keys().stream().map(key -> key.path().substring(0, key.path().indexOf('.'))).collect(Collectors.toSet());
			List<String> unknown = ConfCheck.inspect(Conf.conf()).problems().stream()
				.filter(problem -> problem.kind() == ConfProblem.Kind.UNKNOWN && !common.contains(problem.key().split("\\.")[0]))
				.map(ConfProblem::toString).toList();
			assertEquals(List.of(), unknown);
		} finally {
			Conf.replace(before.config());
		}

	}

	@Test
	@DisplayName("文書の一覧（日英）と、定義のキーと既定値が同じ")
	void docsMatchSchema () throws IOException {

		for (String language : List.of("ja", "en")) {

			String doc = Files.readString(root().resolve("docs/site/" + language + "/config.md"), StandardCharsets.UTF_8);
			String list = Pattern.compile("```conf\\n(server \\{.*?)```", Pattern.DOTALL).matcher(doc).results()
				.map(result -> result.group(1)).findFirst().orElseThrow();

			Map<String, ConfigValue> written = new TreeMap<>();
			walk(List.of(), ConfigFactory.parseString(list).root(), written);

			Map<String, ConfKey> keys = byPath();
			Set<String> unknown = new TreeSet<>(written.keySet());
			unknown.removeAll(keys.keySet());
			assertEquals(Set.of(), unknown, language + ": 文書にあって、定義に無い");

			Set<String> missing = keys.keySet().stream()
				// read / subs の中は、同じキーがもう一度書けるだけ（文書では1か所で説明している）。省略できるものはコメントで載せている
				.filter(key -> !key.matches("db\\.\\*\\.(read|subs)\\..*") && !key.startsWith("auth.oidc."))
				.filter(key -> !written.containsKey(key) && !list.contains("# " + key.substring(key.lastIndexOf('.') + 1)))
				.collect(Collectors.toCollection(TreeSet::new));
			assertEquals(Set.of(), missing, language + ": 定義にあって、文書に無い");

			List<String> wrong = new ArrayList<>();

			written.forEach((path, value) -> {
				ConfKey key = keys.get(path);
				String text = text(value);
				boolean sample = SAMPLE.matcher(path).matches() && (key.type() == ConfType.STRING || key.type() == ConfType.STRING_LIST || path.endsWith(".main"));
				if (key.defaultText() != null && text != null && !sample
					&& !normalized(key, key.defaultText()).equals(normalized(key, text))) {
					wrong.add("%s: 定義は %s、文書は %s".formatted(path, key.defaultText(), text));
				}
			});

			assertEquals(List.of(), wrong, language);

		}

	}

	@Test
	@DisplayName("雛形と例の設定に、書き間違いが無い")
	void shippedFilesAreClean () throws IOException {

		List<Path> files = new ArrayList<>(List.of(root().resolve("jimble-cli/src/main/resources/io/jimble/cli/skeleton/application.conf.txt")));

		try (Stream<Path> examples = Files.walk(root().resolve("examples"), 3)) {
			files.addAll(examples.filter(path -> path.toString().matches(".*/conf/application[^/]*\\.conf")).toList());
		}

		assertTrue(files.size() > 10, files::toString);

		for (Path file : files) {
			Config config = ConfigFactory.parseFile(file.toFile()).resolve();
			assertEquals(List.of(), ConfCheck.inspect(new Conf(config), ALL).problems(), file::toString);
		}

	}

	// region 読む

	private record Source (Path path, String text) {

		String className () {
			String name = path.toString().replace('\\', '/');
			return name.substring(name.indexOf("src/main/java/") + "src/main/java/".length(), name.length() - ".java".length()).replace('/', '.');
		}

	}

	private static List<Source> sources () throws IOException {

		List<Source> result = new ArrayList<>();

		for (String module : MODULES) {
			try (Stream<Path> files = Files.walk(root().resolve(module).resolve("src/main/java"))) {
				for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
					// Javadoc の中の例は見ない
					result.add(new Source(file, Files.readString(file, StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "")));
				}
			}
		}

		return result;

	}

	private static Map<String, ConfKey> byPath () {
		return ALL.keys().stream().collect(Collectors.toMap(ConfKey::path, Function.identity(), (a, _) -> a, TreeMap::new));
	}

	/* 定数の値（自分のクラス、または「クラス.定数」） */
	private static Object constant (Source source, String name) throws ReflectiveOperationException {

		String owner = source.className();
		String field = name;
		int dot = name.indexOf('.');

		if (dot > 0) {
			String simple = name.substring(0, dot);
			field = name.substring(dot + 1);
			Matcher imported = Pattern.compile("import ([a-z.]+\\." + simple + ");").matcher(source.text());
			owner = imported.find() ? imported.group(1) : owner.substring(0, owner.lastIndexOf('.') + 1) + simple;
		}

		try {
			Field found = Class.forName(owner).getDeclaredField(field);
			found.setAccessible(true);
			return found.get(null);
		} catch (NoSuchFieldException _) {
			return null;
		}

	}

	private static Object evaluate (Source source, String expression) throws ReflectiveOperationException {

		if (expression.startsWith("\"")) {
			return expression.substring(1, expression.length() - 1);
		}

		Matcher duration = Pattern.compile("Duration\\.(ZERO|of([A-Za-z]+)\\(([0-9]+)\\))").matcher(expression);

		if (duration.find()) {
			return "ZERO".equals(duration.group(1)) ? Duration.ZERO
				: Duration.class.getMethod("of" + duration.group(2), long.class).invoke(null, Long.parseLong(duration.group(3)));
		}

		return expression.matches("[A-Z].*") ? constant(source, expression) : expression;

	}

	private static Object normalized (ConfKey key, Object value) {

		if (value instanceof Duration) {
			return value;
		}

		Config one = ConfigFactory.parseMap(Map.of("x", value.toString()));

		return switch (key.type()) {
			case DURATION -> one.getDuration("x");
			case BYTES -> one.getBytes("x");
			default -> value.toString();
		};

	}

	private static void walk (List<String> path, ConfigObject object, Map<String, ConfigValue> found) {

		object.forEach((name, value) -> {

			String parent = String.join(".", path);
			boolean named = value instanceof ConfigObject && Set.of("db", "auth.oidc", "mq.queues", "db.*.subs").contains(parent);
			List<String> next = Stream.concat(path.stream(), Stream.of(named ? "*" : name)).toList();

			if (value instanceof ConfigObject child) {
				walk(next, child, found);
			} else {
				found.put(String.join(".", next), value);
			}

		});

	}

	/* 書いてある値（${?ENV} は解決できないので null） */
	private static String text (ConfigValue value) {

		try {
			Object plain = value.unwrapped();
			return plain == null ? null : plain.toString();
		} catch (ConfigException.NotResolved _) {
			return null;
		}

	}

	private static Path root () {

		Path at = Path.of("").toAbsolutePath();

		while (!Files.exists(at.resolve("settings.gradle.kts"))) {
			at = at.getParent();
		}

		return at;

	}

	// endregion

}
