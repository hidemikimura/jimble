package io.jimble.db.internal.generator;

import io.jimble.util.internal.convertor.Conversions;
import io.jimble.util.io.FileUtil;
import io.jimble.util.io.output.TextOutput;
import io.jimble.util.string.StringUtil;
import io.jimble.util.data.Data;
import io.jimble.util.date.DateUtil;
import io.jimble.db.DB;
import io.jimble.db.DBSource;
import io.jimble.db.DBUtil;
import io.jimble.db.internal.generator.info.ColumnInfo;
import io.jimble.db.internal.generator.info.IndexInfo;
import io.jimble.db.internal.generator.info.TableInfo;
import io.jimble.db.sql.definition.column.Column;
import io.jimble.db.sql.SQL;
import io.jimble.util.log.Log;

import java.io.File;
import java.math.BigDecimal;
import java.util.*;

/**
 * ソースコード生成
 *
 * <p>
 * DB のスキーマからテーブル定義クラス（{@code static final Column} を持つ）と
 * 型付きアクセサ（{@code Abstract<Table>Data}）を生成する（要件 F-G-01〜03）。
 * </p>
 *
 * <h2>移送元から変えたところ</h2>
 * <ol>
 *   <li><b>列一覧を静的に出力する</b>（D-17）。移送元の生成コードは
 *       {@code instance().getColumnList()} を呼び、実行時にリフレクションで
 *       フィールドを集めていた。生成する側は列を全部知っているのだから、
 *       {@code List.of(...)} を書き出せばリフレクションは要らない</li>
 *   <li><b>失敗を握りつぶさない。</b>移送元は出力の失敗を {@code Log.error} して
 *       黙って戻っていたため、<b>生成物が欠けたままビルドが進んでいた。</b>
 *       {@link GeneratorException} を投げる</li>
 *   <li><b>jimble の管理テーブルを生成対象から外す</b>（{@link io.jimble.db.FrameworkTables#ALL}）。
 *       移送元は {@code SHOW TABLE STATUS} の結果をそのまま生成しており、
 *       {@code migration} や {@code db_lock} がアプリのコードに現れていた</li>
 *   <li><b>生成前に出力先を掃除する。</b>消えたテーブルのクラスが残らないようにする</li>
 * </ol>
 */
public class Generator {


	/**
	 * 生成物の先頭に置く印（要件 F-G-03 / D-88）
	 *
	 * <p>
	 * <b>手で直しても次の {@code codegen} で消える。</b>
	 * 消えることを知らずに直すと、直したはずの変更が黙って戻る。
	 * </p>
	 */
	private static final List<String> GENERATED_HEADER = List.of(
		"/*"
		, " * このファイルは jimble が作りました（codegen）。手で直さないでください。"
		, " * 直しても次の codegen で消えます。"
		, " */"
	);

	/**
	 * 生成物の印を書く
	 *
	 * @param textOutput	出力先
	 * @throws Exception	書けなかった場合
	 */
	private static void writeGeneratedHeader (TextOutput textOutput) throws Exception {

		for (String line : GENERATED_HEADER) {
			textOutput.writeLine(line);
		}

		textOutput.writeLine("");

	}

	/**
	 * 区切り文字がテーブル名や列名に紛れていないか確かめる（D-173）
	 *
	 * <p>
	 * SQL の結果は <b>{@code テーブル名__列名}</b> という名前で1枚に並ぶ
	 * （{@code Column.SPLITTER}）。だから<b>名前そのものに {@code __} が入っていると、
	 * どこが区切りなのかが決まらない</b>——テーブル {@code a} の列 {@code b__c} と、
	 * テーブル {@code a__b} の列 {@code c} は、どちらも {@code a__b__c} になる。
	 * </p>
	 *
	 * <p>
	 * <b>黙って混ざる。</b>例外も出ないし SQL も通る。おかしいのは読み出した値だけである。
	 * </p>
	 *
	 * <p>
	 * <b>{@code Column.SPLITTER} は {@code public static final String} なので、
	 * アプリのバイトコードに焼き付く。</b>あとから別の区切りに変えても、
	 * すでにコンパイルされたアプリは古い区切りを持ち続ける——
	 * だから<b>直せるのは「見つけて止める」ことだけ</b>である。
	 * </p>
	 *
	 * @param tableInfo	テーブル
	 */
	private static void checkSplitterCollision (TableInfo tableInfo) {

		if (tableInfo.name.contains(Column.SPLITTER)) {
			throw new GeneratorException(
				"テーブル名に \"%s\" が入っています: %s（SQL 結果の列名 %s列名 と見分けが付きません）"
					.formatted(Column.SPLITTER, tableInfo.name, "テーブル名" + Column.SPLITTER));
		}

		for (ColumnInfo columnInfo : tableInfo.columnList) {

			if (columnInfo.name.contains(Column.SPLITTER)) {
				throw new GeneratorException(
					"列名に \"%s\" が入っています: %s.%s（SQL 結果の列名の区切りと見分けが付きません）"
						.formatted(Column.SPLITTER, tableInfo.name, columnInfo.name));
			}

		}

	}

	/**
	 * ソースコード生成
	 *
	 * <p>
	 * データソースを {@code codegen_name}（無ければデータソース名）ごとにまとめ、<b>1 組ずつ</b>生成する。
	 * 同じ {@code codegen_name} のデータソースは、代表（主があれば主、無ければ名前の順で最初）の DB から生成し、
	 * ほかの表の作りが代表と違えば警告する。{@code codegen = false} のデータソースは生成しない。
	 * </p>
	 *
	 * @param outputDir     出力ディレクトリ
	 * @param packageName   パッケージ名
	 */
	public static void generate (File outputDir, String packageName) {

		outputDir.mkdirs();

		Log.info("codegen: %s = %s".formatted(GeneratorConf.KEY_EXACT_TYPES, GeneratorConf.exactTypes()));

		for (Map.Entry<String, List<DBSource>> group : CodegenGroups.of(DBUtil.getDataSourceList()).entrySet()) {

			List<DBSource> sources = group.getValue();
			DBSource representative = CodegenGroups.representative(sources);

			if (sources.size() > 1) {
				Log.info("codegen: %s を %s から生成します（%s で共有）".formatted(group.getKey(), representative.name()
					, sources.stream().map(DBSource::name).toList()));
				CodegenGroups.warnIfDifferent(representative, sources);
			}

			generate(outputDir, packageName, representative, group.getKey());

		}

	}

	/**
	 * ソースコード生成（設定のパッケージ名を使う）
	 *
	 * @param outputDir	出力ディレクトリ
	 */
	public static void generate (File outputDir) {

		generate(outputDir, GeneratorConf.packageName());

	}

	/**
	 * 対象データソースのソースコードを生成する
	 *
	 * @param outputDir     出力ディレクトリ
	 * @param packageName   パッケージ名
	 * @param dbSource      DBソース
	 */
	public static void generate (File outputDir, String packageName, DBSource dbSource) {

		generate(outputDir, packageName, dbSource, CodegenGroups.codegenName(dbSource));

	}

	/**
	 * 対象データソースのソースコードを、名前を決めて生成する
	 *
	 * @param outputDir     出力ディレクトリ
	 * @param packageName   パッケージ名
	 * @param dbSource      DBソース（表を読む。{@code db()} もこれに結び付く）
	 * @param segment       パッケージの末尾とクラス名の元
	 */
	private static void generate (File outputDir, String packageName, DBSource dbSource, String segment) {

		// ルートディレクトリ(db/{スキーマ名})
		File rootDir = new File(outputDir, segment.toLowerCase());

		// 消えたテーブルのクラスが残らないよう、生成前に掃除する
		FileUtil.delete(rootDir);
		rootDir.mkdirs();

		// スキーマクラス名
		String schemeClassName = upperCamel(segment);

		// テーブル定義一覧を取得する
		List<TableInfo> tableInfoList = getTableInfoList(dbSource);

		// スキーマの実体（テーブルの定数を持たない。テーブルクラスはこちらを使う）
		outputSchemeBase(rootDir, packageName, dbSource, segment, schemeClassName);

		// スキーマクラス（SchemaSQL は製品ごとの DDL で書く。要件 F-D-30）
		outputScheme(rootDir, packageName, dbSource, segment, segment, schemeClassName, tableInfoList
			, TableMetaReader.of(dbSource.dialect()));

		// テーブルクラス
		for (TableInfo tableInfo : tableInfoList) {
			outputTable(rootDir, packageName, dbSource, segment, schemeClassName, tableInfo);
			outputTableData(rootDir, packageName, dbSource, segment, schemeClassName, tableInfo);
		}

	}

	// region スキーマクラスソースコード出力

	/**
	 * スキーマの実体の名前（{@code Aqsell} なら {@code AqsellSchema}）
	 *
	 * @param schemeClassName	スキーマクラス名
	 * @return	実体のクラス名
	 */
	static String schemeBaseClassName (String schemeClassName) {

		return schemeClassName + "Schema";

	}

	/**
	 * スキーマの実体のソースコード出力
	 *
	 * <p>
	 * <b>クラスの初期化を輪にしないため</b>に、スキーマを2つに分ける。
	 * スキーマクラス（{@code Aqsell}）は全テーブルの定数を持ち、初期化の中で全テーブルクラスを初期化する。
	 * テーブルクラスは列を作るときに自分のスキーマを {@code new} する。
	 * <b>そこでスキーマクラスを {@code new} すると、2つのクラスが互いの初期化を必要とする輪になる</b>——
	 * 1つのスレッドなら通る（D-174）が、<b>2つのスレッドが輪の別の場所から同時に入ると、互いの初期化の終わりを待って止まる</b>
	 * （Web のリクエストが {@code Shop} を、MQ が {@code JobHistory} を初めて触ったとき、など）。
	 * </p>
	 *
	 * <p>
	 * テーブルクラスは、テーブルの定数を持たないこちら（{@code AqsellSchema}）を {@code new} する。
	 * {@code Aqsell} はこれを継承するので、アプリから見える書き方（{@code Aqsell.shop} / {@code Aqsell.db()}）は変わらない。
	 * </p>
	 *
	 * @param rootDir           ルートディレクトリ
	 * @param packageName       パッケージ名
	 * @param dbSource          DBソース
	 * @param segment           パッケージの末尾（codegen_name、無ければデータソース名）
	 * @param schemeClassName   スキーマクラス名
	 */
	private static void outputSchemeBase (File rootDir, String packageName, DBSource dbSource, String segment, String schemeClassName) {

		String baseClassName = schemeBaseClassName(schemeClassName);
		File sourceFile = new File(rootDir, baseClassName + ".java");

		try (
			TextOutput textOutput = new TextOutput(sourceFile)
		) {

			writeGeneratedHeader(textOutput);

			textOutput.writeLine("package %s.%s;".formatted(packageName, segment));
			textOutput.writeLine("");
			textOutput.writeLine("import io.jimble.db.sql.definition.schema.AbstractSchema;");
			textOutput.writeLine("");
			textOutput.writeLine("/**");
			textOutput.writeLine(" * %s（スキーマの実体。テーブルの定数は {@link %s}）".formatted(segment, schemeClassName));
			textOutput.writeLine(" *");
			textOutput.writeLine(" * <p>");
			textOutput.writeLine(" * テーブルクラスはこちらを使う。{@link %s} を使うと、クラスの初期化が輪になり、".formatted(schemeClassName));
			textOutput.writeLine(" * 2つのスレッドが同時に初めて触ったときに止まる。");
			textOutput.writeLine(" * </p>");
			textOutput.writeLine(" */");
			textOutput.writeLine("public class %s extends AbstractSchema {".formatted(baseClassName));
			textOutput.writeLine("");
			textOutput.writeLine("	/**");
			textOutput.writeLine("	 * {@inheritDoc}");
			textOutput.writeLine("	 */");
			textOutput.writeLine("	@Override");
			textOutput.writeLine("	public String name () { return \"%s\"; }".formatted(dbSource.name()));
			textOutput.writeLine("");
			textOutput.writeLine("	/**");
			textOutput.writeLine("	 * テーブルの定数を持つクラス（{@link #tableList()} が読む。初期化はそのときまで遅らせる）");
			textOutput.writeLine("	 *");
			textOutput.writeLine("	 * @return\tクラス");
			textOutput.writeLine("	 */");
			textOutput.writeLine("	@Override");
			textOutput.writeLine("	protected Class<?> tableHolder () { return %s.class; }".formatted(schemeClassName));
			textOutput.writeLine("");
			textOutput.writeLine("}");

		} catch (Exception ex) {
			throw new IllegalStateException("スキーマの実体を書き出せませんでした: " + sourceFile, ex);
		}

	}

	/**
	 * スキーマクラスソースコード出力
	 *
	 * @param rootDir           ルートディレクトリ
	 * @param packageName       パッケージ名
	 * @param dbSource          DBソース
	 * @param segment           パッケージの末尾（codegen_name、無ければデータソース名）
	 * @param schemeName        スキーマ名
	 * @param schemeClassName   スキーマクラス名
	 * @param tableInfoList     テーブル情報一覧
	 * @param reader            テーブル定義の読み手（DDL の書き方も持つ）
	 */
	private static void outputScheme (File rootDir, String packageName, DBSource dbSource, String segment, String schemeName, String schemeClassName, List<TableInfo> tableInfoList, TableMetaReader reader) {

		File sourceFile = new File(rootDir, schemeClassName + ".java");

		try (
			TextOutput textOutput = new TextOutput(sourceFile)
		) {

			writeGeneratedHeader(textOutput);

			textOutput.writeLine("package %s.%s;".formatted(packageName, segment));
			textOutput.writeLine("");

			for (TableInfo tableInfo : tableInfoList) {
				textOutput.writeLine("import %s.%s.table.%s.%s;".formatted(packageName, segment, tableInfo.name, tableInfo.className));
			}
			textOutput.writeLine("import io.jimble.db.DB;");
			textOutput.writeLine("import io.jimble.db.DBUtil;");
			textOutput.writeLine("import io.jimble.db.sql.definition.schema.AbstractSchema;");
			textOutput.writeLine("import io.jimble.db.sql.definition.table.Table;");
			textOutput.writeLine("");


			textOutput.writeLine("/**");
			textOutput.writeLine(" * %s".formatted(schemeName));
			if (GeneratorConf.exactTypes()) {
				// どちらの方式で作ったかを、生成物から見分けられるようにする（既定の生成物には何も足さない）
				textOutput.writeLine(" *");
				textOutput.writeLine(" * <p>%s = true（decimal / numeric は BigDecimal、null を許す数値と真偽は boxed 型）</p>".formatted(GeneratorConf.KEY_EXACT_TYPES));
			}
			textOutput.writeLine(" */");
			textOutput.writeLine("public class %s extends %s {".formatted(schemeClassName, schemeBaseClassName(schemeClassName)));
			textOutput.writeLine("");
			/*
			 * 生成したときの jimble の版。
			 *
			 * <b>誰も読まない。読ませない。</b>
			 * 移送元は起動時にこれをリフレクションで覗いて
			 * 「古ければ作り直す」判定にしていたが、
			 * <b>スキーマが変わっても版は変わらない</b>ので、
			 * マイグレーションのあとに作り直しを飛ばしてしまう。
			 * jimble は生成を build の段（codegen タスク）に寄せ、
			 * 鮮度は codegenCheck が<b>生成物そのものを突き合わせて</b>見る。
			 * この行はそこで差分として出るための印である。
			 */
			textOutput.writeLine("\tprivate static final long SQL_VERSION = %s;".formatted(SQL.VERSION));
			textOutput.writeLine("");
			for (TableInfo tableInfo : tableInfoList) {
				textOutput.writeLine("\t/* %s */".formatted(javaComment(tableInfo.comment)));
				textOutput.writeLine("\tpublic static final Table %s = %s.instance();".formatted(tableInfo.name, tableInfo.className));
				textOutput.writeLine("");
			}
			textOutput.writeLine("");


			// name() は実体（%sSchema）が持つ
			textOutput.writeLine("\t/**");
			textOutput.writeLine("\t * get DB instance");
			textOutput.writeLine("\t *");
			textOutput.writeLine("\t * @return DB");
			textOutput.writeLine("\t */");
			textOutput.writeLine("\tpublic static DB db () { return DBUtil.getDB(\"%s\"); }".formatted(dbSource.name()));
			textOutput.writeLine("");

			if (!dbSource.subDbSourceNames().isEmpty()) {
				for (String subDbName : dbSource.subDbSourceNames()) {
					textOutput.writeLine("\t/**");
					textOutput.writeLine("\t * get sub DB instance");
					textOutput.writeLine("\t *");
					textOutput.writeLine("\t * @return sub DB");
					textOutput.writeLine("\t */");
					textOutput.writeLine("\tpublic static DB %sDB () { return DBUtil.getDB(\"%s\").newSubDB(\"%s\"); }".formatted(subDbName, dbSource.name(), subDbName));
					textOutput.writeLine("");
				}
			}

			/*
			 * <b>テーブルごとのメソッドで、1行ずつ append して組み立てる</b>（D-294）。
			 *
			 * かつては全テーブルぶんを「+」でつないだ1つの式にしていた。javac は「+」の連なりを入れ子の木として
			 * 再帰でたどるので、テーブルと列が多い DB（1,400 行・数千の「+」）では<b>スタックの限界すれすれ</b>になった。
			 * 1つのメソッドにまとめると、今度はメソッドの大きさ（64KB）に当たりうるので、テーブルごとに分ける。
			 * 出来上がる文字列は前と同じ。
			 */
			textOutput.writeLine("\t/**");
			textOutput.writeLine("\t * schema SQL");
			textOutput.writeLine("\t */");
			textOutput.writeLine("\tpublic static final String SchemaSQL = schemaSql();");
			textOutput.writeLine("");
			textOutput.writeLine("\t/* schema SQL を組み立てる（テーブルごとに分ける。1つの式にすると javac が深く再帰する） */");
			textOutput.writeLine("\tprivate static String schemaSql () {");
			textOutput.writeLine("");
			textOutput.writeLine("\t\tStringBuilder sql = new StringBuilder();");
			textOutput.writeLine("");
			for (TableInfo tableInfo : tableInfoList) {
				textOutput.writeLine("\t\tschemaSql_%s(sql);".formatted(tableInfo.name));
			}
			textOutput.writeLine("");
			textOutput.writeLine("\t\treturn sql.toString();");
			textOutput.writeLine("");
			textOutput.writeLine("\t}");

			for (TableInfo tableInfo : tableInfoList) {

				textOutput.writeLine("");

				String tableComment = tableInfo.getCommentNoVersion();
				textOutput.write("\t/* " + tableInfo.name);
				if (tableComment != null && !tableComment.isEmpty()) {
					textOutput.write("（" + javaComment(tableComment) + "）");
				}
				textOutput.write(" */\n");

				textOutput.writeLine("\tprivate static void schemaSql_%s (StringBuilder sql) {".formatted(tableInfo.name));
				textOutput.writeLine("");

				textOutput.writeLine("\t\tsql.append(\"create table \").append(%s).append(\" ( \");".formatted(tableInfo.name));

				for (int i = 0; i < tableInfo.columnList.size(); i++) {
					ColumnInfo columnInfo = tableInfo.columnList.get(i);

					textOutput.write("\t\tsql.append(");
					textOutput.write(tableInfo.className + "." + columnInfo.name);
					/*
					 * DB から読んだものは、Java の文字列の中に書くので必ずエスケープする。
					 * かつては既定値をそのまま埋め込んでいたので、jsonb の既定値 '{"a": 1}' の " で文字列が閉じ、
					 * 生成したソースがコンパイルできなかった（2.7.10）
					 */
					textOutput.write(").append(\" " + javaString(columnInfo.type));
					if (columnInfo.extra != null && !columnInfo.extra.isEmpty()) {
						textOutput.write(" " + javaString(columnInfo.extra));
					}
					if (columnInfo.defaultValueString != null) {
						textOutput.write(" default " + javaString(reader.defaultValueSql(columnInfo.typeClass, columnInfo.defaultValueString)));
					}
					if (!columnInfo.nullable) {
						textOutput.write(" not null");
					}
					// PostgreSQL は列の定義にコメントを書けない。あとで COMMENT ON を出す
					if (reader.inlineComment()
						&& columnInfo.comment != null && !columnInfo.comment.isEmpty()) {
						textOutput.write(" comment '" + escapeComment(sqlLiteral(columnInfo.comment)) + "'");
					}
					if (i < tableInfo.columnList.size() - 1) {
						textOutput.write(",");
					}
					textOutput.write("\");\n");
				}

				textOutput.write("\t\tsql.append(\")");
				if (reader.inlineComment() && tableComment != null && !tableComment.isEmpty()) {
					textOutput.write(" comment '" + escapeComment(sqlLiteral(tableComment)) + "'");
				}
				textOutput.write("; \");\n");

				for (IndexInfo indexInfo : tableInfo.indexList) {
					if (indexInfo.isPrimary) {
						textOutput.writeLine("\t\tsql.append(\"" + javaString(reader.addPrimaryKeySql(tableInfo.name, indexInfo.columnNameList)) + "\");");
					} else if (indexInfo.isUnique) {
						textOutput.writeLine("\t\tsql.append(\"" + javaString(reader.addUniqueSql(tableInfo.name, indexInfo.name, indexInfo.columnNameList)) + "\");");
					} else {
						// 部分索引の条件（pg_get_expr）には "Status" のような名前が出ることがある
						textOutput.writeLine("\t\tsql.append(\"" + javaString(reader.addIndexSql(tableInfo.name, indexInfo.name, indexInfo.columnNameList, indexInfo.predicate)) + "\");");
					}
				}

				// 列の定義に書けない製品では、コメントを別の文で出す
				if (!reader.inlineComment()) {

					if (tableComment != null && !tableComment.isEmpty()) {
						textOutput.writeLine("\t\tsql.append(\"" + escapeComment(reader.tableCommentSql(tableInfo.name, tableComment)) + "\");");
					}

					for (ColumnInfo columnInfo : tableInfo.columnList) {
						if (columnInfo.comment != null && !columnInfo.comment.isEmpty()) {
							textOutput.writeLine("\t\tsql.append(\""
								+ escapeComment(reader.columnCommentSql(tableInfo.name, columnInfo.name, columnInfo.comment))
								+ "\");");
						}
					}

				}

				textOutput.writeLine("");
				textOutput.writeLine("\t}");

			}


			textOutput.writeLine("}");

		} catch (Exception ex) {
			throw new GeneratorException("スキーマクラスを出力できませんでした: " + sourceFile, ex);
		}

	}

	/**
	 * Java の文字列リテラルの中に書けるようにする
	 *
	 * <p>
	 * かつては {@code "} だけを直していたので、DB のコメントに &#92; や改行があると、
	 * 生成したソースがコンパイルできないか、別の文字列になった（D-252）。
	 * </p>
	 *
	 * @param comment	コメント
	 * @return	エスケープしたもの
	 */
	static String escapeComment (String comment) {

		return javaString(comment);

	}

	/**
	 * Java の文字列リテラルの中に書けるようにする（DB から読んだ既定値・型・索引の SQL など）
	 *
	 * @param text	文字列
	 * @return	エスケープしたもの
	 */
	static String javaString (String text) {

		return text
			.replace("\\", "\\\\")
			.replace("\"", "\\\"")
			.replace("\n", "\\n")
			.replace("\r", "\\r");

	}

	/**
	 * MySQL の {@code comment '...'} の中に書けるようにする（D-252）
	 *
	 * @param comment	コメント
	 * @return	エスケープしたもの
	 */
	static String sqlLiteral (String comment) {

		return comment.replace("\\", "\\\\").replace("'", "''");

	}

	/**
	 * Java のコメント（{@code /* *}{@code /} と Javadoc）の中に書けるようにする
	 *
	 * <p>
	 * <b>DB のコメントをそのまま生成するソースのコメントに書いていた</b>（D-252）。
	 * コメントに {@code *}{@code /} があるとそこでコメントが閉じ、続きが<b>コードとしてコンパイルされた</b>。
	 * Java はコメントの中でも &#92;u002a のような Unicode エスケープを先に解くので、&#92; も直す。
	 * DB のコメントを書ける人が、生成物を取り込むアプリのビルドにコードを差し込めた。
	 * </p>
	 *
	 * @param comment	コメント
	 * @return	エスケープしたもの
	 */
	static String javaComment (String comment) {

		return comment.replace("\\", "&#92;").replace("*/", "*&#47;");

	}

	// endregion

	// region テーブルクラス出力

	/**
	 * テーブルクラス出力
	 *
	 * @param rootDir           ルートディレクトリ
	 * @param packageName       パッケージ名
	 * @param dbSource          DBソース
	 * @param segment           パッケージの末尾（codegen_name、無ければデータソース名）
	 * @param schemeClassName   スキーマクラス名
	 * @param tableInfo         テーブル情報
	 */
	/**
	 * インデックスの列がすべて生成対象にあるか
	 *
	 * @param tableInfo	テーブル
	 * @param indexInfo	インデックス
	 * @return	すべてあれば true
	 */
	private static boolean hasAllColumns (TableInfo tableInfo, IndexInfo indexInfo) {

		for (String columnName : indexInfo.columnNameList) {

			boolean found = false;

			for (ColumnInfo columnInfo : tableInfo.columnList) {
				if (columnInfo.name.equals(columnName)) {
					found = true;
					break;
				}
			}

			if (!found) {
				return false;
			}

		}

		return !indexInfo.columnNameList.isEmpty();

	}

	private static void outputTable (File rootDir, String packageName, DBSource dbSource, String segment, String schemeClassName, TableInfo tableInfo) {

		File tableRootDir = new File(rootDir, "table");
		File tableDir = new File(tableRootDir, tableInfo.name);
		tableDir.mkdirs();

		checkSplitterCollision(tableInfo);

		File sourceFile = new File(tableDir, tableInfo.className + ".java");
		try (
			TextOutput textOutput = new TextOutput(sourceFile)
		) {

			writeGeneratedHeader(textOutput);

			textOutput.writeLine("package %s.%s.table.%s;".formatted(packageName, segment, tableInfo.name));
			textOutput.writeLine("");

			textOutput.writeLine("import %s.%s.%s;".formatted(packageName, segment, schemeBaseClassName(schemeClassName)));
			textOutput.writeLine("import io.jimble.db.sql.definition.column.Column;");
			textOutput.writeLine("import io.jimble.util.data.definition.ISchema;");
			textOutput.writeLine("import io.jimble.db.sql.definition.table.Table;");
			textOutput.writeLine("");
			textOutput.writeLine("import java.util.List;");
			textOutput.writeLine("");

			textOutput.writeLine("/**");
			textOutput.writeLine(" * %s".formatted(javaComment(tableInfo.comment)));
			textOutput.writeLine(" */");
			textOutput.writeLine("public class %s extends Table {".formatted(tableInfo.className));
			textOutput.writeLine("");

			/*
			 * <b>{@code instance()} は毎回 new を返す。ここを共有の定数にしてはいけない（D-174）。</b>
			 *
			 * 一度シングルトンにしたが、<b>静的初期化が輪になっていて壊れた</b>。
			 *
			 * <pre>
			 * Group.&lt;clinit&gt;  → new Oreteki()            スキーマの clinit を起こす
			 *   Oreteki.&lt;clinit&gt; → Group.instance()       Group はまだ初期化の途中
			 *     → INSTANCE はまだ null
			 *   Oreteki.group = null                        ← ここ
			 * </pre>
			 *
			 * <b>どちらのクラスを先に触るかで結果が変わる。</b>
			 * スキーマクラスを先に触れば通り、テーブルクラスを先に触ると null になる。
			 * しかも <b>{@code NullPointerException} は出ない</b>——
			 * {@code from(null)} が黙って通っていたので、
			 * <b>SELECT と FROM だけが消えた SQL</b> が発行される。
			 *
			 * <b>毎回 new なら輪になっても null にならない。</b>
			 * 初期化の途中の静的フィールドを<b>読まない</b>からである。
			 *
			 * 「同じテーブルが列の数だけできる」のはクラス初期化のとき1度きりで、
			 * <b>{@code Staff.id.table()} と {@code Staff.instance()} が等しくない</b>ほうは
			 * {@code Table} / {@code Column} に {@code equals} を入れれば直せる——
			 * <b>それは 1.0 のあとでもできる</b>（equals の追加は互換である）。
			 */
			for (ColumnInfo columnInfo : tableInfo.columnList) {
				textOutput.writeLine("\t/* %s */".formatted(javaComment(columnInfo.comment)));
				textOutput.writeLine("\tpublic static final Column %s = new Column(instance(), \"%s\", %s.class, %s, %s, %s);".formatted(columnInfo.name, columnInfo.name, columnInfo.typeClass.getTypeName(), String.valueOf(columnInfo.nullable), getColumnDefaultValueString(columnInfo), String.valueOf(columnInfo.primaryKey)));
				textOutput.writeLine("");
			}
			textOutput.writeLine("");

			// 列一覧を静的に出力する（D-17）。実行時のリフレクションを無くすため
			{
				List<String> names = new ArrayList<>();
				for (ColumnInfo columnInfo : tableInfo.columnList) {
					names.add(columnInfo.name);
				}
				textOutput.writeLine("\t/* 列一覧（生成時に確定。実行時のリフレクションはしない） */");
				textOutput.writeLine("\tprivate static final List<Column> COLUMNS = List.of(%s);".formatted(StringUtil.concat(", ", names)));
				textOutput.writeLine("");
			}

			/*
			 * 一意キーを静的に出力する（要件 F-D-28 / D-94）。
			 *
			 * SHOW INDEX では取っていたのに、Java には出していなかった。
			 * SQL 結果のキャッシュが「どの行か」を決めるのに要る。
			 */
			{
				List<String> keys = new ArrayList<>();

				for (IndexInfo indexInfo : tableInfo.indexList) {

					// 主キーは Column.isPrimaryKey() で分かるので二重に持たない
					if (indexInfo.isPrimary || !indexInfo.isUnique) {
						continue;
					}

					// 生成していない列（別名など）が混ざっていたら、そのキーは出さない
					if (!hasAllColumns(tableInfo, indexInfo)) {
						continue;
					}

					keys.add("List.of(%s)".formatted(StringUtil.concat(", ", indexInfo.columnNameList)));

				}

				textOutput.writeLine("\t/* 一意キー（生成時に確定。要件 F-D-28） */");
				textOutput.writeLine("\tprivate static final List<List<Column>> UNIQUE_KEYS = List.of(%s);"
					.formatted(StringUtil.concat(", ", keys)));
				textOutput.writeLine("");
			}

			textOutput.writeLine("\t/**");
			textOutput.writeLine("\t * {@inheritDoc}");
			textOutput.writeLine("\t */");
			textOutput.writeLine("\t@Override");
			textOutput.writeLine("\tprotected List<Column> declareColumns () { return COLUMNS; }");
			textOutput.writeLine("");

			textOutput.writeLine("\t/**");
			textOutput.writeLine("\t * {@inheritDoc}");
			textOutput.writeLine("\t */");
			textOutput.writeLine("\t@Override");
			textOutput.writeLine("\tprotected List<List<Column>> declareUniqueKeys () { return UNIQUE_KEYS; }");
			textOutput.writeLine("");

			textOutput.writeLine("\tpublic static List<Column> columns () { return COLUMNS; }");
			textOutput.writeLine("");

			textOutput.writeLine("\tpublic static List<List<Column>> uniqueKeys () { return UNIQUE_KEYS; }");
			textOutput.writeLine("");

			textOutput.writeLine("\tpublic %s (ISchema schema, String name) { super(schema, name); }".formatted(tableInfo.className));
			textOutput.writeLine("");

			// スキーマの実体を使う（スキーマクラスを new すると、初期化が輪になる）
			textOutput.writeLine("\tpublic static %s instance () { return new %s(new %s(), \"%s\"); }".formatted(tableInfo.className, tableInfo.className, schemeBaseClassName(schemeClassName), tableInfo.name));
			textOutput.writeLine("");

			textOutput.writeLine("}");

		} catch (Exception ex) {
			throw new GeneratorException("テーブルクラスを出力できませんでした: " + sourceFile, ex);
		}

	}

	// endregion

	// region テーブルデータクラス出力

	/**
	 * テーブルデータクラス出力
	 *
	 * @param rootDir           ルートディレクトリ
	 * @param packageName       パッケージ名
	 * @param dbSource          DBソース
	 * @param segment           パッケージの末尾（codegen_name、無ければデータソース名）
	 * @param schemeClassName   スキーマクラス名
	 * @param tableInfo         テーブル情報
	 */
	private static void outputTableData (File rootDir, String packageName, DBSource dbSource, String segment, String schemeClassName, TableInfo tableInfo) {

		File tableRootDir = new File(rootDir, "table_data");
		File tableDir = new File(tableRootDir, tableInfo.name);
		tableDir.mkdirs();

		String className = "Abstract%sData".formatted(tableInfo.className);

		File sourceFile = new File(tableDir, className + ".java");
		try (
			TextOutput textOutput = new TextOutput(sourceFile)
		) {

			writeGeneratedHeader(textOutput);

			textOutput.writeLine("package %s.%s.table_data.%s;".formatted(packageName, segment, tableInfo.name));
			textOutput.writeLine("");

			textOutput.writeLine("import %s.%s.table.%s.%s;".formatted(packageName, segment, tableInfo.name, tableInfo.className));
			textOutput.writeLine("import io.jimble.db.generator.data.AbstractTableData;");
			textOutput.writeLine("import io.jimble.util.data.Data;");
			textOutput.writeLine("import io.jimble.db.sql.InsertBuilder;");
			textOutput.writeLine("import io.jimble.db.sql.UpdateBuilder;");
			textOutput.writeLine("import io.jimble.db.sql.definition.column.Column;");
			textOutput.writeLine("");

			textOutput.writeLine("/**");
			textOutput.writeLine(" * %s".formatted(javaComment(tableInfo.comment)));
			textOutput.writeLine(" */");
			textOutput.writeLine("public abstract class %s<T extends %s<?>> extends AbstractTableData {".formatted(className, className));
			for (ColumnInfo columnInfo : tableInfo.columnList) {

				textOutput.writeLine("");
				textOutput.writeLine("\t/**");
				textOutput.writeLine("\t * get %s".formatted(columnInfo.name));
				textOutput.writeLine("\t * ");
				textOutput.writeLine("\t * @return %s".formatted(columnInfo.name));
				textOutput.writeLine("\t */");
				textOutput.writeLine("\tpublic %s %s () {".formatted(columnInfo.accessorTypeName(), columnInfo.nameLowerCamel()));
				textOutput.writeLine("\t\treturn %s(%s.%s);".formatted(columnInfo.dataGetterName(), tableInfo.className, columnInfo.name));
				textOutput.writeLine("\t}");

				outputSetter(textOutput, tableInfo, columnInfo, columnInfo.accessorTypeName());

				/*
				 * null を渡せる型（Long など）だけにすると、count(5) のような int の値が渡せなくなる
				 * （int は Long にならない）。もとの型でも書けるようにしておく
				 */
				if (columnInfo.isNullableAccessor() && columnInfo.typeClass.isPrimitive()) {
					outputSetter(textOutput, tableInfo, columnInfo, columnInfo.typeClass.getTypeName());
				}

				textOutput.writeLine("");
				textOutput.writeLine("\t/**");
				textOutput.writeLine("\t * contains %s".formatted(columnInfo.name));
				textOutput.writeLine("\t * ");
				textOutput.writeLine("\t * @return boolean");
				textOutput.writeLine("\t */");
				textOutput.writeLine("\tpublic boolean contains%s () {".formatted(columnInfo.nameUpperCamel()));
				textOutput.writeLine("\t\treturn containsKey(%s.%s);".formatted(tableInfo.className, columnInfo.name));
				textOutput.writeLine("\t}");

			}
			textOutput.writeLine("");
			textOutput.writeLine("");

			textOutput.writeLine("\t/**");
			textOutput.writeLine("\t * set insert sql data");
			textOutput.writeLine("\t * ");
			textOutput.writeLine("\t * @param builder InsertBuilder");
			textOutput.writeLine("\t * @param req request");
			textOutput.writeLine("\t * @param excludeColumns exclude columns");
			textOutput.writeLine("\t */");
			textOutput.writeLine("\tpublic static void setInsertSqlData (InsertBuilder builder, Data req, Column...excludeColumns) {");
			textOutput.writeLine("\t\tsetInsertData(builder, %s.instance(), req, excludeColumns);".formatted(tableInfo.className));
			textOutput.writeLine("\t}");
			textOutput.writeLine("");

			textOutput.writeLine("\t/**");
			textOutput.writeLine("\t * set update sql data");
			textOutput.writeLine("\t * ");
			textOutput.writeLine("\t * @param builder UpdateBuilder");
			textOutput.writeLine("\t * @param req request");
			textOutput.writeLine("\t * @param excludeColumns exclude columns");
			textOutput.writeLine("\t */");
			textOutput.writeLine("\tpublic static void setUpdateSqlData (UpdateBuilder builder, Data req, Column...excludeColumns) {");
			textOutput.writeLine("\t\tsetUpdateData(builder, %s.instance(), req, excludeColumns);".formatted(tableInfo.className));
			textOutput.writeLine("\t}");
			textOutput.writeLine("");

			textOutput.writeLine("}");

		} catch (Exception ex) {
			throw new GeneratorException("テーブルデータクラスを出力できませんでした: " + sourceFile, ex);
		}

	}

	/**
	 * 列に値を入れるメソッドを書く
	 *
	 * @param textOutput	出力先
	 * @param tableInfo		テーブル情報
	 * @param columnInfo	列情報
	 * @param typeName		引数の型
	 * @throws Exception	書けなかった場合
	 */
	private static void outputSetter (TextOutput textOutput, TableInfo tableInfo, ColumnInfo columnInfo, String typeName) throws Exception {

		textOutput.writeLine("");
		textOutput.writeLine("\t/**");
		textOutput.writeLine("\t * set %s".formatted(columnInfo.name));
		textOutput.writeLine("\t * ");
		textOutput.writeLine("\t * @return Data");
		textOutput.writeLine("\t */");
		// (T) this は必ず安全（自己型パラメータ）。利用側のビルドに警告を出さない
		textOutput.writeLine("\t@SuppressWarnings(\"unchecked\")");
		textOutput.writeLine("\tpublic T %s (%s %s) {".formatted(columnInfo.nameLowerCamel(), typeName, columnInfo.name));
		textOutput.writeLine("\t\tputData(%s.%s, %s);".formatted(tableInfo.className, columnInfo.name, columnInfo.name));
		textOutput.writeLine("\t\treturn (T) this;");
		textOutput.writeLine("\t}");

	}

	// endregion


	// region テーブル定義一覧を取得する

	/**
	 * テーブル定義一覧を取得する
	 *
	 * @param dbSource  DBソース
	 * @return  テーブル定義一覧
	 */
	static List<TableInfo> getTableInfoList (DBSource dbSource) {

		List<TableInfo> tableInfoList = new ArrayList<>();
		Set<String> excludes = GeneratorConf.excludeTables();
		boolean exactTypes = GeneratorConf.exactTypes();

		try (
			// 当てたばかりのスキーマを読むので、遅れているかもしれない読み取り用（レプリカ）は使わない
			DB db = DBUtil.getDB(dbSource).setUseWriteConnectionOnly()
		) {

			/*
			 * 読み方は製品ごとに違う（要件 F-D-30 / D-98）。
			 * MySQL は SHOW TABLE STATUS / SHOW FULL COLUMNS / SHOW INDEX、
			 * PostgreSQL は pg_catalog。<b>キー名を揃えたあと</b>だけをここで見る。
			 */
			TableMetaReader reader = TableMetaReader.of(db.dialect());

			/*
			 * 外したテーブルは<b>名前を出す</b>。
			 *
			 * jimble の管理テーブルの名前（session / batch_master / sql_cache …）は
			 * アプリの業務テーブルとぶつかりうる。黙って外すと、
			 * <b>自分のテーブルのクラスがいつまでも生成されない</b>のに
			 * 何も言われない、という形でしか気づけない（D-68）。
			 */
			List<String> excluded = new ArrayList<>();

			List<Data> tableList = reader.tables(db);
			for (Data table : tableList) {

				// jimble の管理テーブルはアプリのテーブル定義に出さない
				if (excludes.contains(table.getString("name").toLowerCase())) {
					excluded.add(table.getString("name"));
					continue;
				}

				TableInfo tableInfo = new TableInfo();
				tableInfo.name = table.getString("name");
				tableInfo.className = upperCamel(tableInfo.name);
				tableInfo.comment = table.getStringOptional("comment");
				if (tableInfo.comment.isEmpty()) {
					tableInfo.comment = tableInfo.name;
				}

				List<Data> columnList = reader.columns(db, tableInfo.name);
				for (Data column : columnList) {

					ColumnInfo columnInfo = new ColumnInfo();
					columnInfo.name = column.getString("name");
					columnInfo.type = column.getString("type");
					columnInfo.extra = column.getString("extra");
					columnInfo.typeClass = reader.typeClass(column.getString("base_type"), exactTypes);
					columnInfo.exactTypes = exactTypes;
					columnInfo.nullable = column.getBoolean("nullable");
					columnInfo.primaryKey = column.getBoolean("primary_key");
					columnInfo.comment = column.getStringOptional("comment");
					if (columnInfo.comment.isEmpty()) {
						columnInfo.comment = columnInfo.name;
					}
					getColumnDefaultValue(columnInfo, column.getString("default_value"));
					tableInfo.columnList.add(columnInfo);

				}

				{
					Map<String, List<Data>> tableIndexDataList = new HashMap<>();
					List<Data> indexList = reader.indexes(db, tableInfo.name);
					for (Data index : indexList) {

						String indexName = index.getString("name");
						if (tableIndexDataList.containsKey(indexName)) {
							tableIndexDataList.get(indexName).add(index);
						} else {
							List<Data> indexDataList = new ArrayList<>();
							indexDataList.add(index);
							tableIndexDataList.put(indexName, indexDataList);
						}

					}

					for (String indexName : tableIndexDataList.keySet()) {

						IndexInfo indexInfo = new IndexInfo();
						indexInfo.name = indexName;

						List<Data> indexDataList = tableIndexDataList.get(indexName);
						indexDataList.sort((o1, o2) -> o1.getInt("seq") - o2.getInt("seq"));
						for (Data indexData : indexDataList) {

							if (indexData.getBoolean("is_primary")) {
								indexInfo.isPrimary = true;
							} else if (indexData.getBoolean("is_unique")) {
								indexInfo.isUnique = true;
							}

							indexInfo.columnNameList.add(indexData.getString("column_name"));
							indexInfo.predicate = indexData.getString("predicate");

						}

						tableInfo.indexList.add(indexInfo);

					}
					tableInfo.indexList.sort((o1, o2) -> {
						if (o1.isPrimary) {
							return -1;
						} else if (o2.isPrimary) {
							return 1;
						} else if (o1.isUnique) {
							return -1;
						} else if (o2.isUnique) {
							return 1;
						} else {
							return o1.name.compareTo(o2.name);
						}
					});
				}

				tableInfoList.add(tableInfo);

			}

			if (!excluded.isEmpty()) {
				Log.info("codegen: 生成対象から外しました（jimble の管理テーブル）: %s"
					.formatted(String.join(", ", excluded)));
			}

		} catch (Exception ex) {

			throw new GeneratorException("テーブル定義を取得できませんでした: " + dbSource.name(), ex);

		}

		return tableInfoList;

	}

	/**
	 * 列のデフォルト値を設定する
	 *
	 * @param columnInfo    列定義
	 * @param value         デフォルト値
	 */
	private static void getColumnDefaultValue (ColumnInfo columnInfo, String value) {

		if (value == null) {
			return;
		}

		columnInfo.defaultValueString = value;

		try {
			columnInfo.defaultValue = Conversions.convert(value, columnInfo.typeClass);
		} catch (Exception ignore) {
			columnInfo.defaultValue = value;
		}

	}

	/**
	 * デフォルト値の文字列値を取得する
	 *
	 * @param columnInfo    列定義
	 * @return  デフォルト値の文字列値
	 */
	private static String getColumnDefaultValueString (ColumnInfo columnInfo) {

		if (columnInfo.defaultValue == null) {
			return "null";
		}

		/*
		 * 正確な型では、数として書けない既定値（関数など）を 0 と書かない。
		 * 0 は「0 が入る」、null は「DB が決める」で、意味が違う（D-318）
		 */
		if (columnInfo.isNullableAccessor() && !boolean.class.equals(columnInfo.typeClass) && !isNumber(columnInfo.defaultValueString)) {
			return "null";
		}

		if (BigDecimal.class.equals(columnInfo.typeClass)) {
			// 文字から作る（double を通すと桁が落ちる）
			return isNumber(columnInfo.defaultValueString)
				? "new java.math.BigDecimal(\"%s\")".formatted(columnInfo.defaultValueString) : "null";
		}

		if (String.class.equals(columnInfo.typeClass)) {
			// " や \ があっても、元の文字列に戻るリテラルにする（2.7.10）
			return "\"%s\"".formatted(javaString(columnInfo.defaultValueString));
		}

		if (Date.class.equals(columnInfo.typeClass)) {
			// current_timestamp() のような関数は日時リテラルではない。
			// 移送元はこれも parseDate に渡していて、クラス初期化のたびに解析に失敗して null になっていた
			if (DateUtil.parseDate(columnInfo.defaultValueString) == null) {
				return "null";
			}
			return "io.jimble.util.date.DateUtil.parseDate(\"%s\")".formatted(javaString(columnInfo.defaultValueString));
		}

		if (int.class.equals(columnInfo.typeClass)) {
			return isNumber(columnInfo.defaultValueString) ? columnInfo.defaultValueString : "0";
		}

		if (boolean.class.equals(columnInfo.typeClass)) {
			// tinyint(1) の既定値は "1" / "0" で返ってくる。
			// 移送元はそれをそのまま書き出していたため、boolean 列の既定値が
			// Boolean ではなく Integer になっていた
			return String.valueOf(Boolean.TRUE.equals(columnInfo.defaultValue));
		}

		if (long.class.equals(columnInfo.typeClass)) {
			return isNumber(columnInfo.defaultValueString) ? "%sL".formatted(columnInfo.defaultValueString) : "0L";
		}

		if (double.class.equals(columnInfo.typeClass)) {
			return isNumber(columnInfo.defaultValueString) ? "%sD".formatted(columnInfo.defaultValueString) : "0D";
		}

		if (Data.class.equals(columnInfo.typeClass)) {
			return "null";
		}

		return columnInfo.defaultValueString;

	}

	/**
	 * 数として書けるか
	 *
	 * <p>
	 * <b>数の列に関数の既定値</b>（{@code nextval(...)} や {@code NaN}）が
	 * 付いていることがある。そのまま書き出すと
	 * <b>生成した Java がコンパイルできない</b>。
	 * </p>
	 *
	 * @param value	既定値
	 * @return	数として書ける場合 = true
	 */
	private static boolean isNumber (String value) {

		return value != null && value.matches("[+-]?\\d+(\\.\\d+)?");

	}

	// endregion

	// region Upper Camel

	/* 区切り文字 */
	private static final Set<Character> UPPER_CAMEL_SPLITTER = new HashSet<>();
	static {
		UPPER_CAMEL_SPLITTER.add(' ');
		UPPER_CAMEL_SPLITTER.add('_');
		UPPER_CAMEL_SPLITTER.add('-');
		UPPER_CAMEL_SPLITTER.add('.');
	}

	/**
	 * 文字列をアッパーキャメルに変換する
	 *
	 * @param src   文字列
	 * @return  アッパーキャメル文字列
	 */
	private static String upperCamel (String src) {

		StringBuilder sb = new StringBuilder();
		boolean isStart = true;
		for (char c : src.toCharArray()) {

			if (UPPER_CAMEL_SPLITTER.contains(c)) {
				isStart = true;
				continue;
			}

			if (isStart) {
				sb.append(Character.toUpperCase(c));
				isStart = false;
			} else {
				sb.append(c);
			}

		}

		return sb.toString();

	}

	// endregion

}
