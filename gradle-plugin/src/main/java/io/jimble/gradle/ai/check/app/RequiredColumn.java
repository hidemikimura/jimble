package io.jimble.gradle.ai.check.app;

import io.jimble.gradle.ai.JimbleChecker.Level;

import java.io.Serializable;
import java.util.List;

/**
 * 必須の列：この列を持つ表の SELECT・UPDATE・DELETE には、この列の条件が要る（要件 D-312）
 *
 * @param name				宣言の名前
 * @param column			列の名前
 * @param excludeTables		除く表（表の名前か、生成コードのクラスの名前）
 * @param excludePackages	除くパッケージ（下も含む）
 * @param level				重さ
 * @param undecidedLevel	確かめられないものの重さ（ERROR なら落とす。要件 D-314）
 */
public record RequiredColumn(String name, String column, List<String> excludeTables, List<String> excludePackages, Level level, Level undecidedLevel)
	implements Serializable {

	/**
	 * コンストラクタ
	 */
	public RequiredColumn {

		excludeTables = List.copyOf(excludeTables);
		excludePackages = List.copyOf(excludePackages);

	}

	/**
	 * 確かめられないものは、出すだけで落とさない
	 *
	 * @param name				宣言の名前
	 * @param column			列の名前
	 * @param excludeTables		除く表
	 * @param excludePackages	除くパッケージ
	 * @param level				重さ
	 */
	public RequiredColumn (String name, String column, List<String> excludeTables, List<String> excludePackages, Level level) {

		this(name, column, excludeTables, excludePackages, level, Level.WARN);

	}

}
