---
title: DB を使う
summary: データソースの設定、DB 製品の選び方、テーブル定義の生成、select の結果の形
section: データベース
order: 1
---

# DB を使う

## 設定する

`application.conf` にデータソースを書きます。

```conf
db {
	blog_example {
		main     = true
		driver   = "org.mariadb.jdbc.Driver"
		url      = "jdbc:mariadb://127.0.0.1:3306/blog_example?useUnicode=true&characterEncoding=UTF-8"
		url      = ${?DB_URL}
		username = "blog"
		username = ${?DB_USER}
		password = ""
		password = ${?DB_PASSWORD}

		maximum_pool_size      = 10
		connection_pool_type = "hikari"
	}
}

codegen {
	package     = "db"
	exact_types = true   # decimal を BigDecimal、null を許す数値を Long などに（3.6.0 から。既定 false）
}
```

**秘密はファイルに書かないでください。** `${?ENV_NAME}` の形にしておくと、
環境変数があればそちらが勝ちます。無ければ前の行の値が残ります。

ドライバは `jimble-db` が MySQL / MariaDB と PostgreSQL の両方を持っているので、
ふつうは足す必要はありません。

## 接続の暗号化（TLS）

**2.6.0 から、MySQL / MariaDB のドライバ（MariaDB Connector/J 4.0）は既定で TLS を使い、サーバーの証明書を確かめます**（`sslMode=verify-full`）。
2.5 までのドライバ（3.5）は、何も書かなければ**暗号化せずに**繋いでいました。

証明書を確かめられないと、**起動時に繋がらずに落ちます。**Docker の `mysql:8.4` のような自己署名の証明書の MySQL では、こう出ます。

```
Cannot use authentication plugin caching_sha2_password with a Self signed certificates.
Either set sslMode=trust, use password with a MitM-Proof authentication plugin or provide server certificate to client
```

MariaDB 11.4 以降のサーバーは、自己署名の証明書でも書き足さずに確かめられます（手元の `mariadb:11.4` は何も書かずに繋がりました）。

`url` に `sslMode` を書いて決めます。

| 書き方 | 使うところ |
| --- | --- |
| 書かない（`verify-full`） | 証明書が JDK の信頼する CA で署名されているとき。MariaDB 11.4 以降のサーバー |
| `sslMode=verify-full&serverSslCert=/path/to/ca.pem` | **本番。**サーバーの CA 証明書を渡す（Amazon RDS / Aurora なら AWS が配っている CA 証明書） |
| `sslMode=trust` | 暗号化はするが、証明書を確かめない。盗み見は防ぐが、なりすましは防がない |
| `sslMode=disable` | 暗号化しない。**手元の DB だけ** |

手元だけ暗号化しないなら、ローカル用の設定に書きます。

```conf
# application.local.conf
include "application.conf"

db {
	blog_example {
		url = "jdbc:mariadb://127.0.0.1:3306/blog_example?sslMode=disable"
	}
}
```

> [!NOTE]
> 古い書き方の `useSSL=false` も `sslMode=disable` と同じに扱われます（jimble のテストの設定はこちらです）。

## DB 製品を選ぶ

`product` に製品を書くと、**SQL ビルダーがその製品用の SQL を出します。**

```conf
db {
	blog_example {
		main     = true
		product  = "postgresql"
		driver   = "org.postgresql.Driver"
		url      = "jdbc:postgresql://127.0.0.1:5432/blog_example"
		username = "blog"
		password = "blog"
		password = ${?DB_PASSWORD}
	}
}
```

> [!TRAP]
> **`${?ENV}` の行だけを書かないでください。**環境変数が無いときに<b>キーごと消えます</b>
> （上の書き方は「まず既定値、あれば環境変数で上書き」の2行組です）。
> パスワードが消えたまま PostgreSQL に繋ぐと、返ってくるのは
> `The server requested SCRAM-based authentication, but no password was provided.` で、
> <b>設定の話に見えません。</b>

## データベースがまだ無いとき

`create_database_sql` を書いておくと、**繋がらなかったときに1度だけ流します。**

```conf
db {
	blog_example {
		...
		create_database_sql = "CREATE DATABASE blog_example"
	}
}
```

書かなければ何もしないので、**手で作ってあるなら要りません。**
本番では<b>権限を持たない利用者で繋ぐほうが普通</b>なので、開発と CI のためのものです。

### 読むだけでつなぐ

`DBUtil.load` は、つなぐだけでも、データベース（上の SQL）と管理の表（`db_lock` など）を作り、登録したマイグレーションを流します。
スキーマを見るだけの道具では `DBUtil.loadReadOnly(...)` を使います（3.6.0 から）。

```java
DBUtil.loadReadOnly(Conf.conf().config(), Tool.class);   // 何も作らない。書く SQL は DB が断る
```

データベースが無ければ、作らずに例外（`DB_007`）です。管理の表も用意しないので、**アプリの起動には使いません。**
`migrateCheck` と `codegenCheckReadOnly` はこれでつなぎます。

| 書ける値 | 製品 |
|---|---|
| `mysql`（既定）／ `mariadb` | MySQL 8.x / MariaDB |
| `postgresql` ／ `postgres` ／ `pgsql` | PostgreSQL 16 以降 |

省略すると `mysql` です。知らない値を書くと**起動時に落ちます**。

**アプリのコードは1行も変わりません。**

```java
// この1行が、product に応じて
//   MySQL      SELECT `post`.`id`, `post`.`title` ... LIMIT ? OFFSET ?
//   PostgreSQL SELECT "post"."id", "post"."title" ... LIMIT ? OFFSET ?
// になります
SQL.select().from(Post.instance()).where(Post.id.eq(1L));
```

データソースごとに違う製品を書けます（メインは MySQL、集計用は PostgreSQL、など）。

> [!NOTE]
> **対応している製品は MySQL（MariaDB）と PostgreSQL の2つだけです。**
> 知らない名前を書くと**起動時に落ちます**——黙って MySQL に倒すと、
> PostgreSQL のつもりで書いたアプリに**バッククォートの SQL が飛びます**。
>
> **自前の方言を足す口はありません**（`Dialect` は `sealed` です）。
> 方言には SQL 関数ごとのメソッドが 40 以上あり、
> **jimble が関数を1つ足すたびに、外の実装が壊れる**ためです。
> 対応してほしい製品があれば、枠組みに足す形で受け付けます。

### その製品で書けないもの

**書けないものは、SQL を組み立てたところで `DialectException` になります。**
実行してから製品の構文エラーで落ちる、ということはありません。

| ビルダー | PostgreSQL |
|---|---|
| `forceIndex` / `useIndex` / `ignoreIndex`（インデックスのヒント） | 書けない。PostgreSQL にヒントは無く、黙って外すと遅いことに気づけないので断ります |
| `optimizerHint`（オプティマイザヒント。3.3.0） | 書けない。インデックスのヒントと同じ理由で断ります。実行時間を抑えるなら `statement_timeout` |
| `Dsl.match(...)`（全文検索） | 書けない。`to_tsvector` は語彙の分割もスコアも別物なので、黙って置き換えません |
| `Dsl.dateFormat(col, "%Y-%m-%d")` | 書けない。`to_char` は書式の言語が違うので、置き換えると**例外にならずに違う文字列**が返ります。Java 側で整えてください |
| `Dsl.jsonExtract(col, "$.a[0]")` | 配列・ワイルドカード・引用符つきキーは書けません。`$.a.b` の形だけ |

逆に、**名前だけ違うものは黙って揃えます**（`RAND` / `RANDOM`、`IFNULL` / `COALESCE`、
`TRUNCATE` / `TRUNC` など）。`Dsl.concat(...)` は PostgreSQL では `||` になります
（PostgreSQL の `concat()` は NULL を空文字として飲み込むので、
名前だけ置き換えると MySQL と結果が変わります）。

どうしてもその製品の書き方を使いたいときは `new FreeSQL(...)` で逃げられます。

### 気をつけること

- **空間関数の座標の順が違います。**MySQL 8 の SRID 4326 は緯度・経度、
  PostGIS は経度・緯度です。jimble は吸収しないので、両方で使うなら自分で合わせてください
- マイグレーションの SQL（`conf/migration/...`）は**自分で書いたものがそのまま流れます。**
  両方の製品で動かすなら、`001_xxx.mysql.sql` / `001_xxx.postgresql.sql` と
  **ファイル名の接尾辞**で分けます（接尾辞なしはどちらでも当たります）。
  詳しくは [製品ごとに SQL を分ける](./codegen)

## 起動時に繋ぐ

**設定を書いただけでは繋がりません。**アプリの `main` で明示的に呼びます。

```java
public static void main (String[] args) {

	Migration.install();                                // 起動時マイグレーション（要るなら。DBUtil.load より前）

	DBUtil.load(Conf.conf().config(), App.class);       // 繋がらなければ例外。ここで止まります

	JimbleServer.start(new App());

}
```

`DBUtil.load` の2つ目は**クラスパスの起点**です（マイグレーション SQL をここから探します）。
自分のアプリのクラスを渡してください。

**繋がらなければ `SqlExecuteException`（`DB_007`）を投げ、起動はそこで止まります。**
戻り値はありません（`void`）。受け止めずにそのまま `main` から投げてください。

> [!NOTE]
> 1.x の `DBUtil.load` は繋がらなくても `false` を返すだけで、捨てるとサーバーが起動してしまいました。
> 2.0 で例外になりました（[2.0 への移行](./migrate-2)）。

> [!TRAP]
> **入口が複数あるなら、この並びを1か所にまとめてください。**
> Web・バッチ・スケジューラで別々に書くと、<b>どれか1つだけ古くなります</b>。
> テストからも同じものを呼びます（[落とし穴](./pitfalls) / [テスト](./testing)）。

終わるときは `DBUtil.stop()` です（Web は[グレースフルシャットダウン](./server)が呼びます。
バッチやテストでは自分で呼びます）。

## データソースが複数あるとき

> [!TIP]
> 同じ作りの DB を何本も並べ、要求ごとにクライアントの DB を選ぶ使い方は、[同じ作りの DB を並べる](./multi-db) に 1 ページでまとめてあります。

```conf
db {
	main_db { main = true, ... }
	log_db  { ... }
}
```

`DBUtil.getDB("log_db")` で別のデータソースが取れます。
`main = true` のものは `DBUtil.getMainDB()` です（引数なしの `getDB()` はありません）。

トップレベルに並べたものは、**1本ごとに独立した扱い**を受けます。

- `conf/migration/<データソース名>/` のマイグレーションが当たります（`migration_dir` で別のフォルダにできます。下を参照）
- codegen が `db/<データソース名>/` を作ります（`codegen_name` で同じ作りの DB と 1 組を共有できます。[コード生成](./codegen#同じ作りの-db-で生成コードを共有する)）
- `migration` / `db_lock` / `db_value` / `db_cache` もそちらに作られます（`framework_tables` で絞れます。下を参照）

jimble が使う表は、無ければ起動時に作ります。空の DB に何台かが同時に初めて起動しても、
ほかの台が先に作った表はそのまま使います（2.7.8 から。表のコメント「説明:版」で見分けます）。
アプリが同じ名前の表を持っているときは、これまでどおり起動で止まります。

同じ表の作りの DB を何本も並べるときは、マイグレーションのフォルダを1つにできます（2.7.8 から）。

```conf
db {
	shop_a { url = "...", migration_dir = "shop" }
	shop_b { url = "...", migration_dir = "shop" }
}
```

`conf/migration/shop/` の SQL が、`shop_a` と `shop_b` のそれぞれに1回ずつ当たります。
当たったかどうかの記録（`migration`・`migration_history`）はそれぞれの DB に残るので、
片方だけ当たっていれば、もう片方にだけ当たります。
Java で書くマイグレーション（`CodeMigration`）は主にしか当たりません。

### 同じ作りの DB をひな形から書く

同じ作りの DB を数十並べるとき、プールの大きさやサブの組を全部に書き写す必要はありません。
**ひな形を `db { }` の外に置き、HOCON の `${}` で写して上書きします**（jimble に専用のキーはありません）。

```conf
db_templates {
	tenant {
		maximum_pool_size = 6
		minimum_idle      = 0           # 並べた DB は 0 を勧めます（下を参照）
		migration_dir     = "shop"
		codegen_name      = "shop"
		required          = false
		subs {
			shop  { maximum_pool_size = 4 }
			admin { maximum_pool_size = 2 }
		}
	}
}

db {
	main   { main = true, url = "..." }
	shop_a = ${db_templates.tenant} { url = "jdbc:mysql://db1/shop_a" }
	shop_b = ${db_templates.tenant} { url = "jdbc:mysql://db1/shop_b", maximum_pool_size = 8 }
}
```

- `${db_templates.tenant} { ... }` は、ひな形を写したうえで、`{ }` の中で上書きします（サブの組も写ります）
- ひな形は `db { }` の外に置きます。中に置くとデータソースとして読まれます

### 起動時の確かめを並べる

起動時の確かめ（つなぐ・版を読む・管理の表を作る・マイグレーション）は、データソースごとに 1 つずつ行います。
データソースが多いと、その分だけ起動が延びます。`db.startup_parallelism` で並べられます（2.7.8 から）。

```conf
db {
	startup_parallelism = 8   # 既定 1（1 つずつ）
	...
}
```

- 主を先に 1 つで読み、残りを並べて読みます（データソースごとの処理が主を当てにしても大丈夫です）
- 1 つでも失敗すれば、全部が終わるのを待ってから、これまでどおり起動を止めます
- ログにはデータソースの名前が付くので、並べても、どのデータソースの話かは分かります

手元の MySQL で、空の DB に初めて起動したとき（DB と管理の表を作るところを含む）の `DBUtil.load` の時間です。

| データソースの数 | 1 つずつ | 5 並び | 10 並び |
|---|---|---|---|
| 10 | 11.3 秒 | 2.6 秒 | 1.5 秒 |
| 30 | 33.7 秒 | 7.5 秒 | 4.2 秒 |

### 接続の数を数える

プールは「データソース × 書き込み／読み取り（`read`）× 親とサブ」ごとにできます。

- **1 プロセスが常に開いている本数** ＝ それぞれのプールの `minimum_idle` の合計
- **多いときの本数** ＝ それぞれのプールの `maximum_pool_size` の合計

例：店の DB が 30 個、それぞれ `minimum_idle = 1`・`maximum_pool_size = 6` で、サブが 2 つ（それぞれ 1・4 と 1・2）なら、
常に 30 × (1 + 1 + 1) = 90 本、多いときは 30 × (6 + 4 + 2) = 360 本です。
**並べた店の DB は `minimum_idle = 0` を勧めます。**使っていない DB の接続を開いたままにしません（使うときに開くので、最初の 1 本だけ遅れます）。
DB サーバーの `max_connections` は、プロセスの数 × 多いときの本数より大きくしてください。

### 管理の表を絞る

jimble は、データソースごとに次の管理の表を作ります。店の DB のように使わない表があるなら、
`framework_tables` で作る表を絞れます（2.7.8 から）。

| 表 | 何が使うか | 外せるか |
|---|---|---|
| `db_lock` | `DBLock`（業務の Tx と同じ DB でロックする）、**マイグレーションのロック** | 外せません |
| `db_value` | `DBValue`（キーと値を置く） | 外せます |
| `db_cache` | `Cache.instance(db)` で `cache.type = db` のとき（`DBCache`） | 外せます |
| `redis_lock` | `RedisLock.lock(db, ...)` / `tryLock(db, ...)`（DB を渡すほう。印を付ける） | 外せます |
| `db_log` | `DBLog.save`（`log.db = true` のとき） | 外せます |

```conf
db {
	shop_a { url = "...", framework_tables = ["db_lock"] }
}
```

- 書かなければ、これまでどおり全部を作ります
- **外した表を使う API をそのデータソースで呼ぶと、`IllegalStateException`** になります（「表が無い」という SQL のエラーではなく、設定の名前を言います）
- 知らない名前や、`db_lock` の無い一覧は、起動で止まります
- `migration`・`migration_history` はマイグレーションが作ります（この一覧には入りません）。MQ のキューの表は `db.<名前>.mq` で絞ります（[MQ](./mq)）

### 落ちても全体を止めないデータソース

データソースを何本も並べると、**1 つがつながらないだけで起動しなくなり**、`DBUtil.healthCheck()` も false になります。
落ちても全体を止めたくないデータソースは `required = false` にします（2.7.8 から）。

```conf
db {
	main   { main = true, ... }                  # 主は required = false にできません
	shop_a { url = "...", required = false, connection_timeout = 3s }
}
```

- 起動時につながらなくても、ログを出して起動を続けます。そのデータソースを使うと、つながらない例外になります
- **DB が戻れば、そのまま使えます**（プールがつなぎ直します。HikariCP は、つながらないあいだ試す間隔を最大 5 秒まで延ばすので、戻ってから数秒かかります）
- 起動時につながらなかったデータソースには、**管理の表とマイグレーションを当てていません**。つながってから起動し直すか、CLI の `migrate --data-source` で当ててください
- つながったのにマイグレーションが失敗したときは、これまでどおり起動を止めます
- `DBUtil.healthCheck()` は `required = true` のものだけを見ます。データソースごとの状態は `DBUtil.healthCheckAll()`（名前 → 読めるか）で見ます
- つながらないデータソースは、起動が `connection_timeout` だけ延びることがあります（短めにしてください）

**設定を書き写さずにもう1本ぶら下げたい**だけなら、`subs` を使います。

```conf
db {
	main_db {
		main = true
		...
		subs {
			archive_db { }
		}
	}
}
```

`db.newSubDB("archive_db")` で取ります。

> [!TRAP]
> **接続もトランザクションも共有しません。**`subs` は親とは別のプールです。
> 同じデータベースを指していても別の接続なので、親のトランザクションの中で
> `newSubDB` に書いても**一緒には戻りません**。片方だけ残ります。
> 親から設定を引き継ぐ、それ以上のことはしていないと思ってください。

> [!NOTE]
> SQL 結果キャッシュは、別の DB を指す `subs` を親と分けます（2.7.8 から）。[キャッシュ](./cache) を見てください。

> [!TRAP]
> **`subs` にはマイグレーションも codegen も当たりません。**
> データソースごとの処理は、トップレベルの `db { }` しか回らないためです。
> だから `subs` に置けるのは「アプリが自分で作る作業用テーブル」までです。
> 表と型が要るもの（別 DB の監査ログなど）は、**トップレベルにもう1本**書いてください。
> また `subs` が別のデータベースを指すなら、**そのデータベースが先に在ること**。
> `subs` は親のデータソースを作る途中で繋ぎにいくので、あとに書いた
> トップレベルの `create_database_sql` は間に合いません
> （`failed create subs datasource` で起動が止まります）。

2本立てと `subs` を両方書いたものが `examples/approval-data` にあります。

## テーブル定義を生成する

```bash
./gradlew codegen
```

DB のスキーマから、テーブルごとのクラスを生成します。

```java
Post.id       // Column
Post.title
Post.instance()   // Table
```

`io.jimble.db` プラグインを入れると、`migrate → codegen → compileJava` が繋がります。
DDL を書いて起動すれば、コードのほうが追いつきます。

```kotlin
plugins {
	id("io.jimble.db")
}
```

生成されたクラスは**リポジトリに入れてください**。
生成物をコミットしないと、DB が無い環境でビルドできなくなります。

## 引く

```java snippet=select-nesting
```

**`select` は `Optional<Data>` を返します。**1件も無ければ空です
（上の `.orElseThrow()` は「必ずある」と決めて取り出す書き方です）。
読めなかったときは空ではなく例外です（下の「エラーの見方」）。

**SELECT の結果はテーブル名でネストします。**
`post` と `comment` を join したとき、両方に `id` があっても衝突しません。

`Column` で引けば、文字列のキーがコードに出てきません。
`row.getData(Post.instance())` で、1テーブルぶんを**平らにして**取り出せます。

> [!TRAP]
> **`extractTableData` は平らにしません。**`{post: {...}}` を<b>ネストしたまま</b>返すので、
> そのまま JSON にすると**入れ子が1段残ります**。
> 平らにしたいときは `getData(テーブル)` か `flattenTable(テーブル)` です。

> [!TRAP]
> **文字列の SQL（`db.select("SELECT ...")`）の結果はネストしません。**ネストはビルダーが列に
> `post__title` の別名を付けるから起きるので、自分で書いた SQL は平らな Data になります。
> 結合すると**同じ名前の列（`id` など）はあとの値で黙って上書き**されるので、別名を付けてください。

### JSON の列

MySQL の `JSON`、PostgreSQL の `json` / `jsonb` の列は、**読んだ時点で `Data`（オブジェクト）か `List`（配列）になります。**

```java
row.getStringList("tags");      // ["a", "b"]  配列の列
row.getData("options");         // オブジェクトの列
row.findData("options");        // 同じものを Optional で（NULL なら空。行は変わらない。3.6.0 から）
row.getString("tags");          // "a"  ← 配列の先頭の要素だけ。JSON の文字ではない
```

**配列の列を `getString` すると先頭の要素だけが返ります**（そうしたときは1度だけ WARN が出ます）。
JSON の文字のまま欲しいなら、SQL で文字にして読んでください——MySQL は `CAST(列 AS CHAR)`、PostgreSQL は `列::text` です。

## エラーの見方

```java snippet=db-error
```

**DB の失敗は例外で返ります。**SQL が通らなかった・繋がらなかったときは `SqlExecuteException`（非検査）です。
受け止めなければ上まで飛んで 500 になり、トランザクションの中なら巻き戻ります。
コードは `getCode()`（`DB_999` など）、元の JDBC の例外は `getCause().getCause()` にあります。

**0件は失敗ではありません。**空の `Optional`・空のリスト・件数 0 で返ります。

| メソッド | 返すもの | 0件のとき |
| --- | --- | --- |
| `select` / `selectCached` | `Optional<Data>` | 空の `Optional` |
| `selectList` / `selectListCached` / `selectListPerformance` | `List<Data>`（`null` は返しません） | 空リスト |
| `insert` | なし（`void`） | —— |
| `insertKey` | 採番された値。採番されなければ `SqlExecuteException` | —— |
| `update` / `delete` | 当たった件数（`int`） | `0` |
| `execute` | 当たった件数（`int`）。DDL と結果セットを返す文は `0` | `0` |
| `executeBatch` / `insertBatch` | 文ごとの件数 / 採番値の一覧 | 空の入力は空リスト |

`executeBatch` / `insertBatch` は**SQL が全部同じでなければなりません。**違うものが混ざっていれば `DB_998` の例外です。

> [!NOTE]
> **PostgreSQL では、ドライバの設定で速さが変わります。**jimble は接続の URL にドライバの設定を足しません。
>
> - **まとめて入れる**：URL に `reWriteBatchedInserts=true` を書くと、`insertBatch` の INSERT を複数行の1本にまとめて送ります
> - **大きな結果を少しずつ読む**：`fetch_size` は**トランザクションの中でしか効きません**（自動コミットのままだと、結果を全部ドライバが持ちます）。`db.transaction(...)` の中で読んでください

### 「1件も無かった」と「読めなかった」

**別のものとして返ります。**空の `Optional` は「1件も無かった」だけで、読めなかったときは例外です。

```java
Optional<Data> user = db.select(sql, id);      // 読めなければ、ここで SqlExecuteException
if (user.isEmpty()) { return 誰でもない; }      // 空は「1件も無かった」だけ

Data post = db.select(sql, id)
	.orElseThrow(() -> new HttpException(404, "記事がありません"));
```

DB が落ちた日に「そんな利用者はいません」と答えることはありません。

> [!NOTE]
> 1.x の `select` は、0件も失敗も `null` でした（`isError()` を見ないと見分けられませんでした）。
> 2.0 で分かれました。`selectOrThrow` / `selectListOrThrow` は `select` / `selectList` と同じ意味になったので、
> 非推奨です（2.x で消します）。

### 一意制約だけを受け止める

分岐したい失敗は、たいてい一意制約だけです。**それは型で分かれます。**
一意制約に当たると `DuplicateKeyException`（`SqlExecuteException` の子）が飛びます（`insert` / `insertKey` / `update` など、どれでも）。

```java
try {
	long id = db.insertKey(SQL.insert(User.instance()).value(User.email, email));
} catch (DuplicateKeyException e) {
	return 「そのメールアドレスは使われています」;
}
```

> [!TRAP]
> **トランザクションの中で受け止めて続けると、その Tx は確定できません。**
> `tx.commit()` が `TransactionException`（`DB_004`）で断り、全部巻き戻します（[トランザクション](./transaction)）。
> 「あれば更新」に使うなら、トランザクションの外で受け止めるか、
> SQL で書いてください（MySQL は `INSERT ... ON DUPLICATE KEY UPDATE`、PostgreSQL は `INSERT ... ON CONFLICT`）。

### どこで catch するか

**DB の例外は非検査なので、コンパイラは catch を求めません。**受けるところは、次の表で決めてください。表に無いものは受けずに、500 と巻き戻しに任せます。

| こう書くとき | 受ける例外 | 返すもの |
| --- | --- | --- |
| 利用者の入力を、一意制約（UNIQUE・主キー）のある列に入れる・変える（メールアドレス・ログイン ID など） | `DuplicateKeyException` | 409 などの「もう使われています」 |
| 利用者の操作で `RedisLock.lock(...)` を取る | `RedisLockException` | 409 などの「処理中です」（`tryLock(...)` の空で分けてもよい） |
| それ以外（`SqlExecuteException` / `TransactionException`） | 受けない | 枠組みが 500 を返し、ログに出す |

- **先に `select` で「まだ無い」と確かめても、catch は省けません。**同時に2つ来れば、両方が確かめを通って片方が一意制約に当たります
- **受けるのはトランザクションの外です**（上の TRAP）
- 同じ値を2回入れるテストを1本書いておくと、catch を忘れたところが 500 で見つかります

### 採番値と件数

**`insert` は何も返しません。**採番値が要るなら `insertKey`、件数が要る `INSERT ... SELECT` などは `execute` です。

```java
db.insert(SQL.insert(Tag.instance()).value(Tag.name, name));             // 入れるだけ
long id = db.insertKey(SQL.insert(Post.instance()).value(...));          // 採番値
int count = db.execute("INSERT INTO archive SELECT * FROM post WHERE ...");  // 件数
```

> [!NOTE]
> 1.x の `insert` は、採番値が取れればその値、取れなければ入った件数を返していました
> （採番列を1本足しただけで意味が変わりました）。2.0 で分けました。
> `insertNoReturnKey` は非推奨です（2.x で消します）。`insert` か `execute` を使ってください。


## マイグレーション

`conf/migration/<フォルダ名>/001_xxx.sql` に置きます（フォルダ名は `migration_dir`、無ければ `schema`、それも無ければデータソース名）。

```sql
# --- !Ups

CREATE TABLE `note` (
	`id`         BIGINT UNSIGNED AUTO_INCREMENT COMMENT 'ID' PRIMARY KEY,
	`title`      VARCHAR(200)  NOT NULL COMMENT 'タイトル',
	`created_at` DATETIME      NOT NULL COMMENT '作成日時'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='メモ';

# --- !Downs

DROP TABLE `note`;
```

```bash
./gradlew migrate
```

適用済みのものは記録されるので、二度は走りません。
複数のサーバーが同時に起動しても、ロックを取るので1つしか流れません。

いつ何が走るか、失敗したときにどうなるか、生成される型の対応は
[マイグレーションとコード生成](./codegen) にまとめてあります。
