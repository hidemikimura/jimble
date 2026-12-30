package io.jimble.test;

import io.jimble.db.DB;
import io.jimble.db.dialect.PostgreSqlDialect;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * テスト用の DB の後始末
 *
 * <pre>{@code
 * TestDb.named("app_test", db).truncate("request_item", "request");
 * }</pre>
 *
 * <p>
 * <b>テスト用でない DB に当てない守りがある。</b>環境が本番かステージングなら断る。
 * DB の名前は必ず書き、<b>接続先に聞いた名前</b>と1文字でも違えば断る（設定の URL は、環境変数で差し替わるので当てにしない）。
 * 表を空にするたびに、両方を確かめ直す。
 * </p>
 */
public final class TestDb {

	private final String databaseName;

	private final DB db;

	private TestDb (String databaseName, DB db) {

		this.databaseName = databaseName;
		this.db = db;

	}

	/**
	 * 空にしてよい DB を名前で決める
	 *
	 * @param databaseName	テスト用の DB の名前（MySQL ならスキーマの名前）。接続先と完全に一致すること
	 * @param db			接続
	 * @return	後始末の部品
	 * @throws IllegalStateException  環境が本番かステージングのとき。接続先の名前が違うとき
	 */
	public static TestDb named (String databaseName, DB db) {

		if (databaseName == null || databaseName.isBlank()) {
			throw new IllegalArgumentException("テスト用の DB の名前を書いてください" + TestEnv.SEE);
		}

		TestDb testDb = new TestDb(databaseName, Objects.requireNonNull(db, "db"));
		testDb.requireTestDatabase();

		return testDb;

	}

	/**
	 * 表を空にする（連番も最初に戻す）
	 *
	 * <p>
	 * PostgreSQL では1文で空にするので、渡した表どうしの外部キーは気にしなくてよい。
	 * MySQL は、外部キーで参照されている表の {@code TRUNCATE} を断る。その表は自分で {@code DELETE} すること。
	 * <b>渡していない表まで空にすること（{@code CASCADE}）はしない。</b>
	 * </p>
	 *
	 * @param tables	表の名前（1つ以上）
	 * @throws IllegalStateException  環境が本番かステージングのとき。接続先の名前が違うとき
	 */
	public void truncate (String...tables) {

		if (tables.length == 0) {
			throw new IllegalArgumentException("空にする表を1つ以上書いてください");
		}

		requireTestDatabase();

		List<String> names = Arrays.stream(tables).map(db.dialect()::identifier).toList();

		if (isPostgreSql()) {
			db.execute("TRUNCATE TABLE " + names.stream().collect(Collectors.joining(", ")) + " RESTART IDENTITY");
			return;
		}

		names.forEach(name -> db.execute("TRUNCATE TABLE " + name));

	}

	private void requireTestDatabase () {

		TestEnv.refuseSharedData("表を空にするの");

		String actual = db.select(isPostgreSql() ? "SELECT current_database() AS name" : "SELECT DATABASE() AS name")
			.map(row -> row.getString("name")).orElse("");

		if (!databaseName.equals(actual)) {
			throw new IllegalStateException("繋いでいる DB は %s です。%s ではないので、表を空にするのを断りました%s"
				.formatted(actual, databaseName, TestEnv.SEE));
		}

	}

	private boolean isPostgreSql () {

		return db.dialect() instanceof PostgreSqlDialect;

	}

}
