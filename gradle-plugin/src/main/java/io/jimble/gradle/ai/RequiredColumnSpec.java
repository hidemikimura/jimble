package io.jimble.gradle.ai;

import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

/**
 * 必須の列の宣言（要件 D-312）
 */
public abstract class RequiredColumnSpec {

	/**
	 * コンストラクタ
	 */
	public RequiredColumnSpec () {

		getLevel().convention(JimbleChecker.Level.ERROR.name());
		getUndecidedLevel().convention(JimbleChecker.Level.WARN.name());

	}

	/**
	 * 列の名前（{@code tenant_id} など）
	 *
	 * @return	列の名前
	 */
	public abstract Property<String> getColumn ();

	/**
	 * 除く表（表の名前か、生成コードのクラスの名前）を足す
	 *
	 * @param names	名前
	 */
	public void excludeTables (String... names) {

		getExcludedTables().addAll(names);

	}

	/**
	 * 除く表（表の名前か、生成コードのクラスの名前）
	 *
	 * @return	名前
	 */
	public abstract ListProperty<String> getExcludedTables ();

	/**
	 * 除くパッケージを足す（下のパッケージも含む）
	 *
	 * @param names	パッケージの名前
	 */
	public void excludePackages (String... names) {

		getExcludedPackages().addAll(names);

	}

	/**
	 * 除くパッケージ
	 *
	 * @return	名前
	 */
	public abstract ListProperty<String> getExcludedPackages ();

	/**
	 * 重さ（{@code "ERROR"}（既定）か {@code "WARN"}）
	 *
	 * @return	重さ
	 */
	public abstract Property<String> getLevel ();

	/**
	 * 確かめられないものの重さ（要件 D-314）
	 *
	 * <p>{@code "WARN"}（既定。出すだけで落とさない）か {@code "ERROR"}（1 件でもあれば落とす）。</p>
	 *
	 * @return	重さ
	 */
	public abstract Property<String> getUndecidedLevel ();

}
