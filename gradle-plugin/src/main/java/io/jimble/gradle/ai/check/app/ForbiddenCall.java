package io.jimble.gradle.ai.check.app;

import io.jimble.gradle.ai.JimbleChecker.Level;

import java.io.Serializable;
import java.util.List;

/**
 * 禁止する呼び出し（要件 D-312）
 *
 * @param name				宣言の名前
 * @param className			クラスの名前（パッケージつき）
 * @param method			メソッドの名前（同じ名前のものは、引数が違っても全部）
 * @param message			代わりに何を使うか
 * @param excludeClasses	除くクラス（中で宣言したクラスも含む）
 * @param excludePackages	除くパッケージ（下も含む）
 * @param level				重さ
 */
public record ForbiddenCall(String name, String className, String method, String message, List<String> excludeClasses, List<String> excludePackages, Level level)
	implements Serializable {

	/**
	 * コンストラクタ
	 */
	public ForbiddenCall {

		excludeClasses = List.copyOf(excludeClasses);
		excludePackages = List.copyOf(excludePackages);

	}

}
