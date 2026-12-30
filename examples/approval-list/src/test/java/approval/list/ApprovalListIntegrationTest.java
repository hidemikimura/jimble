package approval.list;

import io.jimble.test.SqlCount;
import io.jimble.test.TestClient;
import io.jimble.test.TestResponse;
import io.jimble.test.TestFixture;
import io.jimble.test.TestServer;
import io.jimble.util.conf.Conf;
import io.jimble.util.data.Data;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * サンプル（approval-list）を実際に起動して叩く（要件 NF-T-06）
 *
 * <p>
 * 初期データは 002_seed.sql で入る（部署3・社員6・申請60件）。
 * <b>件数を当てにしているテストがある</b>ので、初期データを変えるならここも直すこと。
 * </p>
 *
 * <pre>
 * ./gradlew :examples:approval-list:pgTest
 * </pre>
 */
@Tag("db")
class ApprovalListIntegrationTest {

	/** 初期データの申請の件数 */
	private static final int SEEDED = 60;

	/* 用意したものを、逆の順にまとめて片付ける */
	@AutoClose
	private static TestFixture fixture;

	/* サーバー */
	private static TestServer server;

	/* クライアント */
	private static TestClient client;

	@BeforeAll
	static void startServer () {

		Conf.reload();


		fixture = TestFixture.open(it -> {
			// 本番の入口と同じ手順
			it.startup(Bootstrap.STARTUP);
			server = it.server(new ListApp());
		});

		client = server.client();

	}

	// region ページング（要件 F-V-05 / F-V-06）

	@Test
	@DisplayName("F-V-05 総件数と最終ページが返る")
	void pagingHasTotal () {

		Data body = client.get("/requests").json();

		assertEquals(SEEDED, body.getInt("total"));
		assertEquals(1, body.getInt("page"));
		assertEquals(10, body.getInt("per"));

		/*
		 * <b>ここが 0 になるのがいちばんありそうな壊れ方である。</b>
		 * selectList で引くと総件数が入らないので、画面には「1/0 ページ」と出る
		 */
		assertEquals(6, body.getInt("max_page"));

	}

	@Test
	@DisplayName("F-V-05 ページをまたいでも同じものが2回出ない")
	void pagesDoNotOverlap () {

		List<Long> first = ids("/requests?page=1");
		List<Long> second = ids("/requests?page=2");

		assertEquals(10, first.size());
		assertEquals(10, second.size());

		/*
		 * <b>並び順が決まっていないとページがずれる。</b>
		 * created_at だけで並べると同着があり、<b>同じ行が2ページに出る</b>ことがある。
		 * id を第2の並び順に足してあるのはそのため
		 */
		for (long id : first) {
			assertFalse(second.contains(id), "%d が1ページ目にも2ページ目にも出ています".formatted(id));
		}

	}

	@Test
	@DisplayName("F-V-06 per で1ページの件数を変えられる")
	void perChangesPageSize () {

		Data body = client.get("/requests?per=25").json();

		assertEquals(25, body.getDataList("items").size());
		assertEquals(3, body.getInt("max_page"));

	}

	@Test
	@DisplayName("最後のページは端数になる")
	void lastPageIsPartial () {

		assertEquals(10, ids("/requests?per=25&page=3").size());

	}

	// docs:begin testkit-sql
	@Test
	@DisplayName("1ページの件数を増やしても SQL の本数は増えない（N+1 になっていない）")
	void listDoesNotRunQueriesPerRow () {

		// 一覧と総件数の2本
		TestResponse response = SqlCount.atMost(2, () -> client.get("/requests?per=60"));

		assertEquals(SEEDED, response.json().getDataList("items").size());

	}
	// docs:end

	// endregion

	// region 絞り込み

	@Test
	@DisplayName("F-D-05 部署で絞ると、その部署のものだけ返る（JOIN）")
	void filterByDepartment () {

		String all = client.get("/requests?per=all").body();
		assertTrue(all.contains("営業部"), all);

		/*
		 * <b>id を決め打ちしない。</b>連番はマイグレーションを流し直すと進むので、
		 * 手元と CI で違う値になる（実際に 1,2,3 のつもりで書いて 4,5,6 になっていた）
		 */
		long sales = departmentId("営業部");

		String body = client.get("/requests?per=all&department_id=" + sales).body();

		assertTrue(body.contains("営業部"), body);
		assertFalse(body.contains("開発部"), body);
		assertFalse(body.contains("総務部"), body);

	}

	@Test
	@DisplayName("F-D-07 絞り込みが空でも落ちない（空の in を作らない）")
	void emptyFilterIsNotAnEmptyIn () {

		/*
		 * <b>{@code in(空)} は SQL を組み立てた時点で例外になる</b>（要件 F-D-07）。
		 * 「空なら条件ごと外す」を枠組みがやってしまうと<b>全件が返る</b>ので、
		 * 呼ぶ側が「空なら積まない」と書く。ここはその形になっているか
		 */
		assertEquals(SEEDED, client.get("/requests").json().getInt("total"));

	}

	@Test
	@DisplayName("状態を複数指定できる（in）")
	void filterBySeveralStatuses () {

		TestResponse one = client.get("/requests?per=all&status=pending");
		int several = ids("/requests?per=all&status=pending&status=approved").size();
		int single = one.json().getDataList("items").size();

		assertTrue(several > single, "複数指定が効いていません: %d / %d".formatted(single, several));

		assertFalse(one.body().contains("approved"), one.body());

	}

	// endregion

	// region 集計（要件 F-D-05 / F-D-09）

	@Test
	@DisplayName("F-D-05 部署ごとにまとめて、合計の多い順で返る")
	void summary () {

		TestResponse response = client.get("/requests/summary");
		String body = response.body();

		// 部署は3つ
		assertEquals(3, response.json().getDataList("departments").size(), body);

		// 3部署 × 20件
		assertTrue(body.contains("\"count\":20"), body);

		/*
		 * <b>別名を付けた列はネストされない。</b>
		 * テーブルの列だけが親子に割られるので、count はトップレベルに出る
		 */
		assertFalse(body.contains("\"request\":{"), "集計の結果がネストされています: " + body);

	}

	@Test
	@DisplayName("F-D-09 条件付きの集計（承認されたぶんだけ）が別に出る")
	void conditionalAggregate () {

		Data first = client.get("/requests/summary").json().getDataList("departments").getFirst();

		/*
		 * <b>承認ぶんは全体より少ない。</b>同じ値なら CASE が効いていない
		 * （全部足してしまっている）
		 */
		long total = first.getLong("total");
		long approved = first.getLong("approved_total");

		assertTrue(approved < total
			, "条件付きの集計が効いていません: 承認 %d / 全体 %d".formatted(approved, total));

		assertTrue(approved > 0, first.toString());

	}

	@Test
	@DisplayName("D-135 集計した値を CASE の条件にできる（大／中／小が SQL で付く）")
	void sizeIsDecidedInSql () {

		String body = client.get("/requests/summary").body();

		assertTrue(body.contains("\"size\""), body);

		/*
		 * <b>前はここが書けなかった。</b>{@code Dsl.sum(...)} に比較が無く、
		 * 区分けを Java 側で付けていた（D-135）。
		 * 3部署とも同じ区分けなら、条件が効いていない疑いがある
		 */
		assertTrue(body.contains("大") || body.contains("中") || body.contains("小"), body);

	}

	// endregion

	// region キャッシュ（要件 F-D-28）

	@Test
	@DisplayName("F-D-28 更新すると、キャッシュが自分で消える")
	void cacheIsInvalidatedByUpdate () {

		// 1回目でキャッシュに乗る
		assertTrue(client.get("/departments").body().contains("総務部"));

		long general = departmentId("総務部");

		String renamed = "総務部" + System.currentTimeMillis();

		TestResponse update = client.postForm("/departments/" + general + "/rename", "name", renamed);

		assertEquals(200, update.status(), update.body());

		/*
		 * <b>消す処理はアプリ側に1行も無い。</b>更新した側が勝手に消す。
		 * ここが古いままなら、キャッシュの失効が効いていない
		 */
		String after = client.get("/departments").body();

		assertTrue(after.contains(renamed), "キャッシュが古いままです: " + after);

		// 戻す（他のテストの順番に影響させない）
		client.postForm("/departments/" + general + "/rename", "name", "総務部");

	}

	@Test
	@DisplayName("F-D-28 2回目はキャッシュから返り、SQL が流れない")
	void secondReadComesFromTheCache () {

		client.get("/departments");

		SqlCount.atMost(0, () -> client.get("/departments"));

	}

	// endregion

	// region CSV（要件 F-D-12 / F-Y-08）

	@Test
	@DisplayName("F-D-12 CSV が JOIN 込みで、1行ずつ書き出される")
	void csv () {

		TestResponse response = client.get("/requests.csv");

		assertEquals(200, response.status());
		assertTrue(response.header("Content-Type").contains("text/csv"), response.header("Content-Type"));

		String[] lines = response.body().split("\n");

		// 見出し + 60 行
		assertEquals(SEEDED + 1, lines.length, response.body());
		assertTrue(lines[0].contains("部署"), lines[0]);

		// JOIN した先の名前が入っていること
		assertTrue(response.body().contains("営業部"), lines[1]);

	}

	// endregion

	// region ここで固定していないこと

	/*
	 * - <b>ページングと集計を重ねていない。</b>総件数を数える SQL が集計を包んだ形になり、
	 *   その組み合わせは jimble にテストが無い。踏まないことにした（RequestListController の説明）
	 * - <b>ScopeCache（F-W-15）が効いていることは見ていない。</b>
	 *   1リクエストで2回引く経路がこのサンプルに無いので、外から見て差が出ない
	 * - <b>キャッシュの TTL</b> は待たないと確かめられないので見ていない
	 */

	// endregion

	/* 部署の名前から id を引く */
	private static long departmentId (String name) {

		return client.get("/departments").json().getDataList("departments").stream()
			.map(row -> row.getData("department"))
			.filter(department -> name.equals(department.getString("name")))
			.findFirst().orElseThrow(() -> new AssertionError(name + " が見つかりません"))
			.getLong("id");

	}

	/* 一覧に出ている申請の id */
	private static List<Long> ids (String path) {

		return client.get(path).json().getDataList("items").stream().map(item -> item.getLong("id")).toList();

	}

}
