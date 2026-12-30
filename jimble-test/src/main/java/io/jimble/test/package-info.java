/**
 * アプリのテストの部品（要件 D-310）
 *
 * <p>
 * <b>{@code testImplementation} で使う。</b>{@code implementation} に足さないこと——
 * {@link io.jimble.test.TestClient#loginAs} のように、パスワード無しでログイン済みにする部品が入っている。
 * </p>
 *
 * <p>
 * <b>preview である。</b>使い方を見て形を直すので、1.0 の互換の約束の外に置いてある。
 * JUnit には依存しない。
 * </p>
 */
package io.jimble.test;
