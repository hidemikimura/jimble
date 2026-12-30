/**
 * jimbleCheck の中身（要件 D-188 / D-309）
 *
 * <p>
 * Java は<b>構文木と型</b>で見る（{@link io.jimble.gradle.ai.check.JavaRule} を1つずつのクラスにする）。
 * 2.0 で消えた書き方だけは、コンパイルが通らないコードが相手なので正規表現で見る（{@link io.jimble.gradle.ai.check.MigrationRules}）。
 * </p>
 */
package io.jimble.gradle.ai.check;
