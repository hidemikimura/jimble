---
title: マイグレーションとコード生成
summary: SQL の当て方、生成されるクラス、いつ何が走るか
section: データベース
order: 6
---

# マイグレーションとコード生成

**スキーマが先、コードが後**です。SQL を書いて当てると、テーブル定義のクラスがそこから作られます。

| いつ | ローカル | それ以外（CI・staging・本番） |
| --- | --- | --- |
| ビルド時 | `migrate` → `codegen` → `compileJava` | **`compileJava` だけ** |
| 起動時 | 何もしない | **未適用のマイグレーションを当てる** |

> [!NOTE]
> **生成物はリポジトリにコミットします。**そうしないと、DB の無い環境でビルドできません。
> ずれていないかは CI で `migrateAndCodegenCheck` が見ます（[生成物がずれていないか確かめる](#生成物がずれていないか確かめる)）。

## マイグレーション

`conf/migration/<フォルダ名>/` に SQL を置きます。

```sql
# --- !Ups

CREATE TABLE `note` (
	`id`         BIGINT UNSIGNED AUTO_INCREMENT COMMENT 'ID' PRIMARY KEY,
	`title`      VARCHAR(200) NOT NULL COMMENT 'タイトル',
	`created_at` DATETIME     NOT NULL COMMENT '作成日時'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='メモ';

# --- !Downs

DROP TABLE `note`;
```

```bash
./gradlew migrate
```

> [!NOTE]
> **上は MySQL の DDL です。**マイグレーションの SQL は<b>そのまま DB に流します</b>ので、
> PostgreSQL なら PostgreSQL の書き方で書いてください
> （`BIGINT UNSIGNED AUTO_INCREMENT` → `bigserial`、`DATETIME` → `timestamp`、
> バッククォートは不要）。SQL ビルダーと違って、**ここは方言を吸収しません。**
> 両方に配りたいときは[製品ごとに分けられます](#製品ごとに-sql-を分ける)。

- ファイル名は自由。**名前の自然順**に当たります（`001_` を付けるのが分かりやすい）
- `<フォルダ名>` は `db.<名前>.migration_dir`。無ければ `schema`、それも無ければデータソース名です（`migration.resource_dir` を変えれば `conf/migration` の部分も変わります）
- 同じ表の作りの DB を何本もデータソースにするときは、どれにも同じ `migration_dir` を書きます。同じ SQL がそれぞれの DB に1回ずつ当たり、当たった記録（`migration`・`migration_history`）もそれぞれの DB に残ります
- **クラスパスから探します**。`conf/` をリソースに足しておいてください（[設定](./config)）

### 1文ずつの切り分け

1つのファイルに複数の文を書けます。「;」で切りますが、
**文字列・識別子・コメントの中の「;」では切りません。**

どこからどこまでがそれなのかは**製品で違う**ので、繋いでいる製品の決まりで読みます。

| 書き方 | MySQL | PostgreSQL |
|---|---|---|
| `'a\'b'` の `\` | エスケープ | **ただの文字**（`E'a\'b'` のときだけエスケープ） |
| `# ...` | 行コメント | コメントではない |
| `1--2` | コメントではない（`--` のあとに空白が要る） | 行コメント |
| `` `a` `` | 識別子の囲み | 囲みではない |
| `$$ ... $$` | ただの文字 | 文字列（関数の本体や `DO` ブロック） |
| `/* /* */ */` | 最初の `*/` で閉じる | 入れ子にできる |

> [!TRAP]
> **製品の決まりを取り違えると、切り分けが黙って変わります。**
> `insert into t values ('c:\');` を MySQL の読み方で読むと、
> `\'` がエスケープに見えて**文字列が閉じません**。
> そこから先の SQL が全部この1文にくっつきます。

コメントだけになった断片は捨てます（MySQL では「Query was empty」で落ちるためです）。
ただし MySQL / MariaDB の `/*!40101 ... */` `/*M!100301 ... */` は
**実行されるコメント**なので捨てません。

> [!WARN]
> **1文も取り出せなかったら失敗にします。**「全部コメントだった」を成功として通すと、
> down のときに<b>テーブルは残ったまま履歴だけ消える</b>ことになります。

### 記録と失敗

| テーブル | 中身 |
| --- | --- |
| `migration` | 当てた SQL、ハッシュ、状態（`complete` / `up_error` / `down_error`） |
| `migration_history` | **1文ごとの実行履歴**（種類・SQL・成否・日時） |

失敗すると**そこで止まり、アプリは起動しません。**中途半端な状態でリクエストを受けないためです。
失敗したことは `migration` に `up_error` として残り、次回は down → up をやり直します。

> [!WARN]
> **DDL はロールバックされません。**MariaDB / MySQL は `CREATE TABLE` などで暗黙にコミットします。
> PostgreSQL も、マイグレーションの SQL は1文ずつ確定させて流します（Tx に入れません）。
> どちらでも、1ファイルに複数の DDL を書くと、**途中まで当たった状態**で止まります。

### 当て終わった SQL を書き換えない

ハッシュを見ているので、**当たったあとに書き換えると失敗します。**

```
適用済みのマイグレーションが書き換えられています: 003_xxx.sql
（down が無効なため巻き戻せません。新しい SQL ファイルを追加してください）
```

`migration.down = true`（既定は `false`）にすると、down → 新しい up でやり直します。
**手で戻すコマンドはありません。**down が動くのは「ファイルが消えた」「ハッシュが変わった」の2つだけです。

### 製品ごとに SQL を分ける

MySQL と PostgreSQL で同じ DDL は書けません（`AUTO_INCREMENT` と `bigserial`、
`ENGINE=InnoDB`、列コメントの書き方）。**ファイル名の接尾辞**で分けます。

```
conf/migration/blog_example/
	001_create_post.mysql.sql        ← mysql / mariadb のときだけ
	001_create_post.postgresql.sql   ← postgresql のときだけ
	002_add_status.sql               ← 接尾辞なし = どちらでも
```

- 接尾辞は `db.<名前>.product` に書ける名前と同じものです（`mariadb` は `mysql` と同じ扱い）
- **接尾辞の無いファイルはどの製品でも当たります。**両方で通る SQL は分けなくていいです
- 飛ばしたファイルは起動ログに出ます

```
マイグレーション: 他の製品向けを飛ばしました（いまは postgresql）: 001_create_post.mysql.sql
```

適用済みは**ファイル名で**覚えているので、`001_create_post.mysql.sql` と
`001_create_post.postgresql.sql` は別の記録になります。
**置いてあるファイルは、他の製品向けでも「消えた」とは見ません**（down しません）。

同じ版に、いまの製品で流れるファイルを2つ置くと落ちます
（`001_x.mariadb.sql` と `001_x.mysql.sql` はどちらも MySQL で流れます）。

> [!TRAP]
> **すでに当てたファイルの名前を変えると、別のファイルになります。**
> `001_create_post.sql` を `001_create_post.mysql.sql` に変えると、
> 同じ SQL がもう一度流れて `Table 'post' already exists` になります。
>
> 名前でそれを見分けて止め、直し方を出します（**製品の接尾辞を落とした名前**で見るので、
> 分けた先で中身が変わっていても分かります）。
>
> ```
> マイグレーション SQL の名前が変わったようです（いまは mysql）:
>   001_create_post.sql → 001_create_post.mysql.sql
> 履歴の名前も変えてください。
>   UPDATE migration SET name = '001_create_post.mysql.sql' WHERE name = '001_create_post.sql';
>   UPDATE migration_history SET name = '001_create_post.mysql.sql' WHERE name = '001_create_post.sql';
> ```
>
> **中身も変わっているときは `hash` も一緒に出ます**（その版はすでに当たっているので、
> 当て直すのではなく記録を合わせます）。
> 出てくる SQL は**その DB の製品のもの**です。もう片方の製品の DB では、
> その製品向けのファイル名に読み替えてください。

> [!WARN]
> **いまの製品向けのファイルが無くなると止まります。**
> `001_create_post.sql` を `001_create_post.postgresql.sql` にだけ変えると、
> MySQL の DB では二度と読まれないファイルになります。
> 黙って down せず、`mysql` 向けを置くか履歴を消すかを選ばせます。

> [!WARN]
> **`ALTER TABLE` で足した列の位置は製品で変わります。**
> MySQL は `AFTER body` と書けますが、PostgreSQL は必ず末尾です。
> 生成されるクラスの列の並びは**物理順**なので、
> 同じスキーマでも製品によって並びが変わります（型も NULL 可否もコメントも同じです）。
> **生成は主にする製品で行ってください。**`codegenCheck` も同じ製品で回します。

### 複数のサーバーが同時に起動しても

`db_lock` の行を `FOR UPDATE` で取ってから当てるので、**1台しか流れません。**
待ちきれなかった側は起動に失敗します（`migration.lock_timeout`、既定 60 秒）。

記録の表（`migration` など）もロックを取ってから作るので、空の DB に何台かが同時に初めて起動しても取り合いません（2.7.8 から）。
ロックはロック用の接続の Tx で持ち、SQL は別の接続で流します。
DDL の暗黙のコミットは SQL を流した接続にしか効かないので、**DDL を流してもロックは外れません。**
そのため、**プールが 2 本以上要ります**（`maximum_pool_size = 1` なら、すぐに分かる例外で止まります）。
どれを当てたかは、`read` を書いていても書き込みの接続から読みます（2.7.8 から。レプリカが遅れていても、同じファイルをもう一度流しません）。

> [!NOTE]
> ロック待ちのタイムアウトは**そのセッションだけ**に設定します（MySQL は `SET SESSION`、PostgreSQL は `SET LOCAL`）。
> サーバー全体の設定は変えません。MySQL では、終わったら元の値に戻してからプールに返します（2.7.8 から）。

### Java で書くマイグレーション

SQL では書けない移行（既存データの詰め替えなど）はクラスで書きます。

```java
CodeMigration.add(new V20260901FillUserKana());
Migration.install();
```

`versionYyyyMmDd()` の順に1回だけ走り、結果は `migration_code` に残ります。
**クラスパスは走査しません**（原則2）。書いたら `add` してください。

> [!TRAP]
> **CLI の `migrate` はコードマイグレーションを走らせません。**
> 登録がアプリのコードにあるためで、動くのは**アプリの起動時**だけです。

> [!NOTE]
> **コードマイグレーションが当たるのは主のデータソース（`main = true`）だけです。**
> 同じ `migration_dir` を書いて並べたほかのデータソースには当たりません。SQL のマイグレーションとは違います。

### 並べた DB に当てる

同じ表の作りの DB を何本もデータソースにする（同じ `migration_dir` を付ける）ときは、
**起動では当てず、デプロイの段で CLI から当てる**のがおすすめです（2.7.8 から）。

```conf
db {
	main   { main = true, ... }                                    # 主は起動時に当ててよい
	shop_a { url = "...", migration_dir = "shop", migrate_on_startup = false }
	shop_b { url = "...", migration_dir = "shop", migrate_on_startup = false }
}
```

デプロイの手順は次のとおりです。

```bash
# 1. 並べた DB に当てる。1 つ失敗してもほかを続け、最後に一覧を出す（失敗があれば 0 以外で終わる）
java -cp app.jar io.jimble.db.cli.JimbleDbCli migrate --migration-dir shop --parallel 4 --keep-going
# 2. 版がそろったかを確かめる（DB には書かない。ずれがあれば 0 以外で終わる）
java -cp app.jar io.jimble.db.cli.JimbleDbCli migrateCheck --migration-dir shop
# 3. アプリを起動する
```

| オプション | 意味 |
|---|---|
| `--data-source <名前>` | 当てる先を絞る（くり返し可） |
| `--migration-dir <フォルダ>` | そのフォルダを使うデータソースに絞る（くり返し可）。`--data-source` と両方なら、両方を満たすもの |
| `--parallel <数>` | 並べて当てる数（既定 1）。1 つのデータソースにつき、接続を 2 本使います |
| `--keep-going` | 1 つ失敗してもほかを続ける（`migrate` だけ）。既定は名前の順に当て、最初の失敗で止めます |

- 絞ったときは、**選んだデータソースにしかつなぎません**（つながらない別の DB に引きずられません）
- `migrateCheck` は、フォルダの SQL ファイルとそれぞれの DB の `migration` を突き合わせ、
  **未適用・余分（ファイルが無いのに記録がある）・ハッシュ違い**をデータソースごとに出します
- `db.<名前>.migrate_on_startup` を書けば、そのデータソースだけ `migration.on_startup` より優先します。
  `migration.on_startup = false` でも、`true` と書いたデータソースには起動時に当てます
- Gradle からは `./gradlew migrate -Pjimble.migrateArgs="--migration-dir shop --keep-going"` のように渡します（[Gradle プラグイン](./gradle)）

## コード生成

```bash
./gradlew codegen
```

DB のスキーマから、データソースごとに4種類を作ります。

| 生成物 | 置き場所 | 何に使うか |
| --- | --- | --- |
| スキーマクラス | `db/<データソース>/BlogExample.java` | `BlogExample.db()`、テーブル一覧 |
| スキーマの実体 | `db/<データソース>/BlogExampleSchema.java` | テーブルクラスが使う（アプリからは使わない） |
| テーブルクラス | `db/<データソース>/table/post/Post.java` | `Post.id` などの `Column` |
| 型付きアクセサ | `db/<データソース>/table_data/post/AbstractPostData.java` | `data.title("...").published(true)` |

```java
public class Post extends Table {

	/* 記事ID */
	public static final Column id = new Column(instance(), "id", long.class, false, null, true);

	private static final List<Column> COLUMNS = List.of(id, title, body, published, created_at);
}
```

列の一覧は**生成時に確定**します（実行時にリフレクションしません）。

型付きアクセサの `setInsertSqlData(builder, req)`・`setUpdateSqlData(builder, req)` は、要求（`req`）にある列を
`value` / `set` に入れます。**主キーと作成・更新・削除の日時（`created_at`・`updated_at`・`deleted_at`）は、
登録でも更新でも要求に入っていても入れません**（更新で外すのは 3.0.3 から）。日時や論理削除は
`builder.set(Post.updated_at, Dsl.now())` のように明示して入れてください（その値はそのまま残ります）。
ほかに入れさせない列は、最後の引数 `excludeColumns` に並べます。

> [!WARN]
> **生成先のディレクトリは毎回まるごと作り直します。**
> `db/<データソース>/` の下に手で書いたファイルを置くと、**次の `codegen` で消えます。**
> 生成物の先頭にも印が入ります。

```java
/*
 * このファイルは jimble が作りました（codegen）。手で直さないでください。
 * 直しても次の codegen で消えます。
 */
```

### 同じ作りの DB で生成コードを共有する

同じ表の作りの DB を何本もデータソースにするときは、`codegen_name` に同じ名前を書くと、
**生成コードを 1 組だけ**持てます（2.7.8 から）。

```conf
db {
	main   { main = true, ... }
	shop_a { url = "...", codegen_name = "shop" }
	shop_b { url = "...", codegen_name = "shop" }
	log    { url = "...", codegen = false }      # 生成しない
}
```

- 生成するのは `db/shop/`（パッケージ `<codegen.package>.shop`、スキーマクラス `Shop`）の 1 組だけです。
  `codegenCheck` も、この 1 組を突き合わせます
- 表は**代表**（主があれば主、無ければ名前の順で最初）の DB から読みます。
  ほかの DB の表の作り（表の名前と、列の名前・型）が代表と違えば、生成のときに警告します（止めはしません）
- テーブルクラスは SQL に**表の名前しか入れない**ので、どの DB に渡してもその DB で動きます。
  **共有する組では、DB は要求ごとに選んだもの（`ContextDb` などで持っているもの）を渡して実行してください。**
  `Shop.db()` は代表の DB を返します
- `codegen_name` はパッケージ名とフォルダ名になるので、小文字で始まる小文字・数字・`_` で書きます
- `codegen = false` のデータソースは生成しません
- 書かなければ、これまでどおりデータソースごとに生成します（生成物は変わりません）

> [!NOTE]
> データソース名に大文字があると、フォルダ（`db/blog/`）とパッケージ（`db.Blog`）の綴りが揃いません。
> これまでの作りで、変えると生成物の置き場所が変わるので変えていません。生成のときに警告が出ます。
> 揃えたいときは `codegen_name = "blog"` と書いてください（パッケージが `db.blog` に変わります）。

### 型の対応

| DB の型 | Java |
| --- | --- |
| `bigint` | `long` |
| `tinyint`（`bool` も同じ） | **`boolean`** |
| `int` / `smallint` / `mediumint` | `int` |
| `decimal` / `float` / `double` | `double` |
| `datetime` / `date` / `timestamp` | `java.util.Date` |
| `varchar` / `text` など | `String` |
| `json` | `Data` |
| そのほか（`blob` / `enum` / `time` / `year` / `point` など） | `String` |

PostgreSQL では次のとおりです。

| DB の型 | Java |
| --- | --- |
| `bigint` / `bigserial` | `long` |
| `integer` / `smallint` / `serial` / `smallserial` | `int` |
| `numeric` / `real` / `double precision` | `double` |
| `boolean` | `boolean` |
| `date` / `timestamp` / `timestamp with time zone` | `java.util.Date` |
| `json` / `jsonb` | `Data` |
| ドメイン（`CREATE DOMAIN`） | **元の型と同じ**（`CREATE DOMAIN user_id AS bigint` なら `long`） |
| そのほか（`text` / `uuid` / `time` / `interval` / `point` / 範囲型 / 配列 / 独自の `enum` など） | `String` |

桁数や `unsigned` などの飾りは見ません（`bigint(20) unsigned` も `bigint` と同じです）。

> [!NOTE]
> **3.3.0 までは、型の名前に `int` や `date` を含むかで決めていました。**
> そのため `interval`・`point`・`int4range`・`integer[]` や、`fingerprint` のような独自の型が `int` に、`daterange` が `Date` になり、
> 生成されたアクセサは読むと例外になっていました。`int` などを含まない名前のドメインは、元の型に関係なく `String` でした。

> [!TRAP]
> **PostgreSQL の `interval`・`point`・範囲型・配列・独自の `enum` の列は、文字のまま書き込めません。**
> 読むのは `String`（`1 days`・`[1,5)`・`{1,2}` など）で読めますが、書くと「型が違う」という DB のエラーになります。
> アクセサで書くなら、接続の URL に `stringtype=unspecified` を付けてください（文字の型を DB に決めさせる、PostgreSQL のドライバの設定です。その接続のすべての文字に効きます）。

> [!TRAP]
> **`tinyint` は桁数に関係なく `boolean`** です。`tinyint(4)` に 0/1 以外を入れているなら
> `smallint` にしてください。
> **`decimal` / `numeric` は、既定では `double`** になるので、金額の計算には向きません。
> 次の `codegen.exact_types = true` を使ってください。

### 正確な小数と NULL（exact_types）

`codegen.exact_types = true` にすると、値を失わない型で生成します（3.6.0 から。既定は `false`）。
**`jimble new` で作ったアプリは、はじめから `true` です。**

```conf
codegen {
	package     = "db"
	exact_types = true
}
```

| 列 | `false`（既定） | `true` |
| --- | --- | --- |
| `decimal` / `numeric`（NOT NULL） | `double` | `java.math.BigDecimal`（桁とスケールは DB のまま） |
| `decimal` / `numeric`（NULL 可） | `double`。NULL は `0.0` | `BigDecimal`。NULL は `null` |
| 整数・`double`・真偽（NULL 可） | `int` / `long` / `double` / `boolean`。NULL は `0` / `false` | `Integer` / `Long` / `Double` / `Boolean`。NULL は `null` |
| 整数・`double`・真偽（NOT NULL） | primitive | 同じ |
| `float` / `real` / `double` | `double` | 同じ（もともと2進の小数です） |

`double` は `9007199254740993.00` を正しく持てません（`9007199254740992` になります）。`BigDecimal` なら変わりません。

**アクセサの `null` には2つの意味があります。**SQL の NULL と、その列を引いていないことです。`contains〜()` で見分けます。

```java
Long decidedBy = request.decidedBy();       // NULL でも、引いていなくても null
request.containsDecidedBy();                // 引いていれば true（NULL でも true）
request.containsKey(Request.decided_by);    // 同じ
```

NOT NULL の列を引いていないときは、これまでどおり `0` / `false`（`BigDecimal` は `0`）です。

- 書くメソッドは、`BigDecimal` の列は `BigDecimal` だけを受けます。NULL 可の数値と真偽は `null` を渡せる形と primitive の形の両方があり、`qty(5)` はそのまま書けます
- `Column` の型は、小数だけが `BigDecimal.class` に変わります。NULL 可の数値の `clazz()` は `int.class` などのまま（NULL 可かは `isNullable()`）なので、`sql.value_check` の動きは変わりません
- 列の既定値は `new BigDecimal("0.00")` のようにスケールごと写します。NULL 可の数値と小数の列で、既定値が関数などの式なら `0` ではなく `null`（DB が決める）と書きます
- **JSON へは桁のまま出ます**（`"price":9007199254740993.00`）。**JSON から `Data` に読んだ小数は `Double`** なので、桁の多い値は文字（`"9007199254740993.00"`）で受けるか、`BigDecimal` の項目を持つ record に `Dson.decodes(json, 型)` で読んでください
- PostgreSQL の `numeric` の `NaN` は `BigDecimal` にできないので、読むと `DataConversionException` です。`bigint unsigned` は、これまでどおり `long` です（`long` を超える値は読むと例外）

#### 移るとき

いまあるアプリは、書かなければ生成物が1バイトも変わりません。移るなら次の順です。

1. `codegen { exact_types = true }` を足して `./gradlew codegen`。スキーマクラスのコメントに `codegen.exact_types = true` が入り、どちらで作ったかが分かります
2. コンパイルエラーになったところを直す。`double price = row.price()` → `BigDecimal`、`.price(10.5)` → `.price(new BigDecimal("10.50"))`
3. **コンパイルが通ってしまうところも探す。**NULL 可の列を `int qty = row.qty()` と受けていると、NULL のとき `NullPointerException` になります。
   `BigDecimal` を比べるのは `equals` ではなく `compareTo`（`1.0` と `1.00` は `equals` で違います）。`var` で受けているところも見てください
4. 生成物をコミットして、`codegenCheckReadOnly` で確かめる

アクセサを継いだ自分のクラス（`class RateData extends AbstractRateData<RateData>`）は、`db/` の外に置いてあれば `codegen` は触りません。
使っている例は `examples/approval-data` にあります。

### PostgreSQL のとき

`db.xxx.product = postgresql` を書いておけば、**同じ `./gradlew codegen` が動きます**
（[DB を使う](./db)）。読み方だけが変わり、生成されるクラスの形は同じです。

いくつか、MySQL と揃わないところがあります。

| もの | どうなるか |
| --- | --- |
| `bigserial` / `serial` | 連番として読みます（`nextval(...)` の既定値は出ません） |
| **式インデックス** | `create unique index ... (lower(code))` のようなものは<b>一意キーに数えません</b>。列が取れないので、残った列だけで一意だと誤解しないためです |
| **部分インデックス** | `where` 付きのものも<b>一意キーに数えません</b>。条件に合う行の中でしか一意でないからです |
| 生成される `SchemaSQL` | その製品の DDL で書かれます（コメントは `comment on ...` として別に出ます） |

> [!NOTE]
> **カタログを引けなかったときは落とします。**黙って「テーブルが0件」として
> 生成物を消してしまうと、原因が分からなくなるためです。

### 生成しないテーブル

jimble が自分で作るテーブル（`migration` / `db_cache` / `session` / `batch_*` など）は自動で外れます。
**MQ のキュー表は名前をアプリが決める**ので、自分で書いてください。

```conf
codegen {
	package        = "db"
	exclude_tables = ["mq_blog", "mq_scheduler"]
}
```

> [!NOTE]
> ワイルドカードは使えません（`mq_*` とは書けません）。1つずつ並べてください。

## 生成物がずれていないか確かめる

コミットした生成物と DB のスキーマを比べます。**DB へ書き込むかで、2つに分かれています**（3.6.0 から）。

| タスク | すること | DB |
| --- | --- | --- |
| `codegenCheckReadOnly` | **いまの DB** と比べる | 読取りのみ |
| `migrateAndCodegenCheck` | 未適用のマイグレーションを当ててから比べる | **書込みあり** |
| `codegenCheck` | `migrateAndCodegenCheck` と同じ。3.5 までの名前で、動きは変えていません | **書込みあり** |

- **CI の使い捨ての DB**：`migrateAndCodegenCheck`。コミットした SQL を全部当てた形と比べます
- **ほかの人と共有する DB・本番に近い DB**：`codegenCheckReadOnly`

`codegenCheckReadOnly` は、`migrate` を呼ばないだけではなく、つなぐときに裏でしていた書込みもしません。

- データベースが無くても作りません（`create_database_sql` を流さず、無いことを言って失敗します）
- 管理の表（`db_lock` / `db_value` など）を作りません
- 接続（セッション）を読取り専用にします。何かが書こうとしても、DB が断ります
- 作るのは `build/codegen-check-readonly/` の下だけです。コミットした生成物も手書きのソースも変えません

未適用のマイグレーションがあっても止まらず、件数と名前を警告して、いまの DB と比べた結果を出します。
**そろっているかで落としたいなら `migrateCheck`** を並べてください（こちらも読取りのみです）。

```
blog_example: マイグレーションがそろっていません（未適用 1 件・余分 0 件・ハッシュ違い 0 件）。いまの DB のまま生成します。未適用: 003_add_tag.sql
```

> [!TRAP]
> **複数モジュールのアプリでは、ローカルの既定だと、依存するモジュールの `compileJava` が `migrate` を連れてきます。**
> `codegenCheckReadOnly` は、DB へ書き込むタスクが一緒に走るなら、何も始める前に失敗します。
> `-Pjimble.autoGenerate=false` を付けてください。

> [!NOTE]
> 読取り専用は接続に付ける印なので、PgBouncer のトランザクションモードのように接続をほかの利用者と使い回すものは通さず、DB に直接つないでください。
> いちばん確かなのは、読む権限だけの利用者でつなぐことです。

## 設定

```conf
migration {
	on_startup            = "auto"   # auto | true | false。auto はローカル以外で当てる
	down                  = false    # 巻き戻すか
	lock_timeout  = 1m
	resource_dir          = "migration"
}

codegen {
	package        = "db"
	exclude_tables = []
	exact_types    = false   # decimal を BigDecimal、null を許す数値と真偽を boxed 型にするか（3.6.0 から）
}
```

## CLI から

Gradle が使えないところ（CI・本番）では CLI で同じことができます。

```bash
java -cp app.jar io.jimble.db.cli.JimbleDbCli migrate
java -cp app.jar io.jimble.db.cli.JimbleDbCli migrateCheck
java -cp app.jar io.jimble.db.cli.JimbleDbCli codegen src/main/java
java -cp app.jar io.jimble.db.cli.JimbleDbCli codegenReadOnly build/generated-check
```

| コマンド | DB |
| --- | --- |
| `migrate` | 書込みあり |
| `migrateCheck` | 読取りのみ |
| `codegen` | **書込みあり**（マイグレーションは当てませんが、つなぐときに、無ければデータベースと管理の表を作ります） |
| `codegenReadOnly` | 読取りのみ。未適用があれば警告する（3.6.0 から） |

`migrateCheck` は、3.5 まではマイグレーションの表は作らないものの、つなぐときにデータベースと管理の表（`db_lock` など）を作っていました。
3.6.0 からは何も作りません。**データベースが無ければ、作らずに失敗します。**

`migrate`・`migrateCheck` に付けられるオプションは [並べた DB に当てる](#並べた-db-に当てる) を見てください。

設定も SQL も**クラスパスから**探します。
Gradle のタスクは [Gradle プラグイン](./gradle) にまとめてあります。
