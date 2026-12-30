package io.jimble.util.conf;

import com.typesafe.config.ConfigException;
import io.jimble.util.data.Data;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 設定を読んで、検査の結果を JSON に書く（要件 D-324。Gradle の {@code jimbleInfo} が別プロセスで動かす）
 *
 * <p>
 * <b>アプリのクラスには触らない。</b>設定ファイルを読むだけで、{@code main} も {@code Bootstrap} も動かさず、DB にも繋がない。
 * 文字列の値は書かない（{@link ConfReport}）。
 * </p>
 */
final class ConfInfoMain {

	/** 読めた */
	static final String STATUS_OK = "ok";

	/** 書き方の間違いなどで読めなかった */
	static final String STATUS_UNREADABLE = "unreadable";

	private ConfInfoMain () {
	}

	/**
	 * 入口
	 *
	 * @param args	書く先
	 * @throws IOException	書けなかったとき
	 */
	public static void main (String[] args) throws IOException {

		Files.writeString(Path.of(args[0]), collect().getJsonString(), StandardCharsets.UTF_8);

	}

	/**
	 * 集める
	 *
	 * @return	設定の情報
	 */
	static Data collect () {

		Data result = new Data().putData("env", Conf.env());

		try {

			Conf conf = Conf.conf();
			List<String> modules = new ArrayList<>();
			List<ConfSchema> schemas = new ArrayList<>();

			for (String className : ConfCheck.schemaClasses()) {
				ConfSchema schema = load(className);
				if (schema != null) {
					schemas.add(schema);
					modules.add(className);
				}
			}

			return result
				.putData("status", STATUS_OK)
				.putData("files", Conf.sources())
				.putData("missingFromEnvFile", Conf.missingFromEnvFile())
				.putData("schemas", modules)
				.putData("check", ConfCheck.inspect(conf, schemas.toArray(ConfSchema[]::new)).toData());

		} catch (ConfigException | ExceptionInInitializerError ex) {
			return unreadable(result, ex);
		}

	}

	/* 例外の文には設定の中身が入りうるので、種類と場所だけを出す */
	private static Data unreadable (Data result, Throwable thrown) {

		Throwable cause = thrown instanceof ExceptionInInitializerError && thrown.getCause() != null ? thrown.getCause() : thrown;
		String where = cause instanceof ConfigException config && config.origin() != null ? config.origin().description() : "";

		return result
			.putData("status", STATUS_UNREADABLE)
			.putData("reason", cause.getClass().getSimpleName())
			.putData("where", where);

	}

	/* 名前は jimble の中で決まっているもの（ConfCheck）だけ。クラスパスは走査しない */
	private static ConfSchema load (String className) {

		try {
			return (ConfSchema) Class.forName(className).getMethod("schema").invoke(null);
		} catch (ClassNotFoundException ex) {
			// そのモジュールを使っていない
			return null;
		} catch (ReflectiveOperationException ex) {
			throw new IllegalStateException("設定の定義を読めませんでした: " + className, ex);
		}

	}

}
