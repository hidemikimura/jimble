package io.jimble.db.internal.generator;

import io.jimble.db.FrameworkTables;
import io.jimble.util.conf.Conf;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * コード生成の設定
 *
 * <pre>
 * codegen {
 *   # 生成先のパッケージ（既定 "db"）
 *   package = "db"
 *   # 生成対象から外すテーブル（jimble の管理テーブルは指定しなくても外れる）
 *   exclude_tables = ["legacy_import"]
 *   # decimal / numeric を BigDecimal に、null を許す数値と真偽を boxed 型にする（既定 false）
 *   exact_types = true
 * }
 * </pre>
 */
public final class GeneratorConf {

	/** 設定キー：生成先パッケージ */
	public static final String KEY_PACKAGE = "codegen.package";

	/** 設定キー：生成対象から外すテーブル */
	public static final String KEY_EXCLUDE_TABLES = "codegen.exclude_tables";

	/**
	 * 設定キー：正確な型で生成する（D-318）
	 *
	 * @since 3.6.0
	 */
	public static final String KEY_EXACT_TYPES = "codegen.exact_types";

	/** 既定の生成先パッケージ */
	public static final String DEFAULT_PACKAGE = "db";

	private GeneratorConf () {}

	/**
	 * 生成先パッケージ
	 *
	 * @return	パッケージ名
	 */
	public static String packageName () {

		String value = Conf.conf().getString(KEY_PACKAGE, DEFAULT_PACKAGE);

		return value == null || value.isEmpty() ? DEFAULT_PACKAGE : value;

	}

	/**
	 * 正確な型で生成するか（D-318）
	 *
	 * <p>
	 * true なら {@code decimal} / {@code numeric} を {@code BigDecimal} にし、
	 * null を許す数値と真偽のアクセサを {@code Integer} / {@code Long} / {@code Double} / {@code Boolean} にする
	 * （SQL の NULL は null で返る）。既定は false で、3.5 までと同じものを作る。
	 * </p>
	 *
	 * @return	正確な型で生成する場合 = true
	 * @since 3.6.0
	 */
	public static boolean exactTypes () {

		return Conf.conf().getBoolean(KEY_EXACT_TYPES, false);

	}

	/**
	 * 生成対象から外すテーブル
	 *
	 * <p>jimble の管理テーブルに、設定で足したものを合わせて返す。</p>
	 *
	 * @return	テーブル名（小文字）
	 */
	public static Set<String> excludeTables () {

		Set<String> excludes = new LinkedHashSet<>(FrameworkTables.ALL);

		List<String> configured = Conf.conf().getStringListOptional(KEY_EXCLUDE_TABLES);
		for (String table : configured) {
			if (table != null && !table.isEmpty()) {
				excludes.add(table.toLowerCase());
			}
		}

		return excludes;

	}

}
