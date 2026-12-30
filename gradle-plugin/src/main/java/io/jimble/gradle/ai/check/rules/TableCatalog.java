package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaTypes;
import io.jimble.gradle.ai.check.Jimble;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * モジュールから見える表（codegen の生成コード）の一覧。宣言に書いた名前が実在するかを確かめるのに使う
 */
final class TableCatalog {

	/* 生成コードの置き場：<パッケージ>/<スキーマ>/table/<表>/<クラス>.java */
	private static final Pattern GENERATED = Pattern.compile("(?:.*/)?table/[^/]+/[^/]+\\.java");

	private static final String JAVA = ".java";

	private final JavaTypes types;

	private final Map<String, TypeElement> tables = new LinkedHashMap<>();

	private TableCatalog (JavaTypes types) {

		this.types = types;

	}

	/**
	 * 集める
	 *
	 * @param files			このモジュールのソース
	 * @param sourcepath	隣のモジュールと生成コードの置き場
	 * @return	一覧
	 */
	static TableCatalog of (List<JavaFile> files, List<Path> sourcepath) {

		TableCatalog catalog = new TableCatalog(files.get(0).types());

		for (JavaFile file : files) {
			for (Tree type : file.unit().getTypeDecls()) {
				catalog.add(file.types().element(new TreePath(new TreePath(file.unit()), type)));
			}
			// 生成コードが jar でしか無いときは、使っている表だけが分かる
			file.unit().getImports().stream().filter(it -> !it.isStatic()).map(it -> it.getQualifiedIdentifier().toString())
				.filter(it -> !it.endsWith("*")).forEach(it -> catalog.add(catalog.types.typeElement(it)));
		}

		sourcepath.stream().filter(Files::isDirectory).forEach(catalog::addAll);

		return catalog;

	}

	private void addAll (Path dir) {

		try (Stream<Path> paths = Files.walk(dir)) {
			paths.map(path -> dir.relativize(path).toString().replace('\\', '/')).filter(path -> GENERATED.matcher(path).matches())
				.forEach(path -> add(types.typeElement(path.substring(0, path.length() - JAVA.length()).replace('/', '.'))));
		} catch (IOException ex) {
			throw new UncheckedIOException("生成コードの置き場を読めませんでした: " + dir, ex);
		}

	}

	private void add (Element element) {

		if (element instanceof TypeElement type && isTable(types, type)) {
			tables.put(type.getQualifiedName().toString(), type);
		}

	}

	/**
	 * 1つの表を指すクラスか（{@code Table} そのものと、名前だけの表は違う）
	 *
	 * @param types	型
	 * @param type	クラス
	 * @return	そうなら true
	 */
	static boolean isTable (JavaTypes types, TypeElement type) {

		return !type.getQualifiedName().contentEquals(Jimble.TABLE) && types.isA(type.asType(), Jimble.TABLE)
			&& !types.isA(type.asType(), Jimble.TEMPORARY_TABLE);

	}

	/**
	 * 表の列
	 *
	 * @param types	型
	 * @param table	表
	 * @param name	列の名前
	 * @return	列の印（{@link Conditions} の印と同じ形。無ければ null）
	 */
	static String column (JavaTypes types, TypeElement table, String name) {

		return types.members(table).stream()
			.filter(it -> it.getKind() == ElementKind.FIELD && it.getSimpleName().contentEquals(name) && types.isA(it.asType(), Jimble.COLUMN))
			.map(TableCatalog::node).findFirst().orElse(null);

	}

	/**
	 * 列の印（{@code db.demo.table.post.Post.id}）
	 *
	 * @param column	列のフィールド
	 * @return	印
	 */
	static String node (Element column) {

		return ((TypeElement) column.getEnclosingElement()).getQualifiedName() + "." + column.getSimpleName();

	}

	/**
	 * 名前がその表を指すか（表の名前＝生成コードのパッケージの最後か、クラスの名前）
	 *
	 * @param table	表
	 * @param name	宣言に書いた名前
	 * @return	指すなら true
	 */
	static boolean isNamed (TypeElement table, String name) {

		String qualified = table.getQualifiedName().toString();
		String owner = qualified.substring(0, Math.max(0, qualified.lastIndexOf('.')));

		return qualified.equals(name) || owner.substring(owner.lastIndexOf('.') + 1).equals(name);

	}

	boolean isEmpty () {

		return tables.isEmpty();

	}

	boolean hasColumn (String name) {

		return tables.values().stream().anyMatch(table -> column(types, table, name) != null);

	}

	boolean hasTable (String name) {

		return tables.values().stream().anyMatch(table -> isNamed(table, name));

	}

}
