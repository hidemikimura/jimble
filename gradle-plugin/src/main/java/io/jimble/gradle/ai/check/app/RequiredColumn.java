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
 */
public record RequiredColumn(String name, String column, List<String> excludeTables, List<String> excludePackages, Level level) implements Serializable {

	/**
	 * コンストラクタ
	 */
	public RequiredColumn {

		excludeTables = List.copyOf(excludeTables);
		excludePackages = List.copyOf(excludePackages);

	}

}
