package io.jimble.gradle.ai;

import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

/**
 * 禁止する呼び出しの宣言（要件 D-312）
 */
public abstract class ForbiddenCallSpec {

	/**
	 * コンストラクタ
	 */
	public ForbiddenCallSpec () {

		getLevel().convention(JimbleChecker.Level.ERROR.name());

	}

	/**
	 * 禁止するメソッド（{@code パッケージ.クラス#メソッド}）
	 *
	 * @return	禁止するメソッド
	 */
	public abstract Property<String> getMethod ();

	/**
	 * 代わりに何を使うか
	 *
	 * @return	代わりに何を使うか
	 */
	public abstract Property<String> getMessage ();

	/**
	 * 除くクラス（パッケージつき）を足す
	 *
	 * @param names	名前
	 */
	public void excludeClasses (String... names) {

		getExcludedClasses().addAll(names);

	}

	/**
	 * 除くクラス（パッケージつき）
	 *
	 * @return	名前
	 */
	public abstract ListProperty<String> getExcludedClasses ();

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

}
