package io.jimble.gradle.ai.check.rules;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.jimble.gradle.ai.JimbleChecker;
import io.jimble.gradle.ai.JimbleChecker.Finding;
import io.jimble.gradle.ai.JimbleChecker.Level;
import io.jimble.gradle.ai.check.JavaFile;
import io.jimble.gradle.ai.check.JavaRule;
import io.jimble.gradle.ai.check.Jimble;
import io.jimble.gradle.ai.check.Report;
import io.jimble.gradle.ai.check.SourceText;

import javax.lang.model.element.VariableElement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * J304：codegen を使っているのに、MQ の表を {@code codegen.exclude_tables} に書いていない
 *
 * <p>Java の側（キューの名前とスケジューラ）だけを構文木で見て、設定は文字のまま見る。</p>
 */
public final class MqTablesRule extends JavaRule {

	private static final String SCHEDULER_TABLE = "mq_scheduler";

	private static final Pattern QUEUE_TABLE = Pattern.compile("mq_[A-Za-z0-9_]+");

	private static final Pattern EXCLUDE = Pattern.compile("exclude_tables\\s*[=:]\\s*\\[([^\\]]*)\\]");

	private static final Pattern QUOTED = Pattern.compile("\"([^\"]+)\"");

	/** codegen が書き出す所 */
	private static final String GENERATED = "src/main/java/db/";

	/**
	 * コンストラクタ
	 */
	public MqTablesRule () {

		super("J304", Level.WARN, JimbleChecker.DOCS + "codegen.md");

	}

	@Override
	public void checkProject (List<JavaFile> files, List<SourceText> conf, Report report) {

		String allConf = conf.stream().map(SourceText::raw).collect(Collectors.joining("\n"));

		if (!allConf.contains("codegen") && files.stream().noneMatch(file -> file.source().name().startsWith(GENERATED))) {
			return;
		}

		Set<String> excluded = excluded(allConf);

		for (String table : tables(files)) {
			if (!excluded.contains(table.toLowerCase(Locale.ROOT))) {
				report.add(new Finding(id(), level(), "", 0
					, "MQ の表 %s を codegen が外さない（名前をアプリが決めるので、jimble の管理テーブルに入っていない）".formatted(table)
					, "conf/application.conf の codegen.exclude_tables に \"%s\" を足す（ワイルドカードは使えない）".formatted(table)
					, url()));
			}
		}

	}

	private static Set<String> excluded (String conf) {

		Set<String> names = new LinkedHashSet<>();
		Matcher list = EXCLUDE.matcher(conf);

		while (list.find()) {
			Matcher name = QUOTED.matcher(list.group(1));
			while (name.find()) {
				names.add(name.group(1).toLowerCase(Locale.ROOT));
			}
		}

		return names;

	}

	private static Set<String> tables (List<JavaFile> files) {

		List<String> queues = new ArrayList<>();
		boolean[] scheduler = new boolean[1];

		for (JavaFile file : files) {
			new TreePathScanner<Void, Void>() {

				@Override
				public Void visitNewClass (NewClassTree node, Void unused) {

					scheduler[0] |= file.types().isClass(new TreePath(getCurrentPath(), node.getIdentifier()), Jimble.DB_SCHEDULER);
					return super.visitNewClass(node, unused);

				}

				@Override
				public Void visitReturn (ReturnTree node, Void unused) {

					TreePath method = getCurrentPath().getParentPath().getParentPath();
					if (method.getLeaf() instanceof MethodTree declared && declared.getName().contentEquals("queueName")
						&& declared.getParameters().isEmpty() && node.getExpression() != null) {
						String name = constant(file, new TreePath(getCurrentPath(), node.getExpression()));
						if (name != null && QUEUE_TABLE.matcher(name).matches()) {
							queues.add(name);
						}
					}
					return super.visitReturn(node, unused);

				}

			}.scan(file.unit(), null);
		}

		Set<String> tables = new LinkedHashSet<>();
		if (scheduler[0]) {
			tables.add(SCHEDULER_TABLE);
		}
		tables.addAll(queues);

		return tables;

	}

	/* 定数の文字列（リテラル・static final・その連結）。分からなければ null */
	private static String constant (JavaFile file, TreePath path) {

		Tree tree = path.getLeaf();

		if (tree instanceof LiteralTree literal) {
			return literal.getValue() == null ? null : literal.getValue().toString();
		}

		if (tree instanceof BinaryTree binary && tree.getKind() == Tree.Kind.PLUS) {
			String left = constant(file, new TreePath(path, binary.getLeftOperand()));
			String right = constant(file, new TreePath(path, binary.getRightOperand()));
			return left == null || right == null ? null : left + right;
		}

		return file.types().element(path) instanceof VariableElement variable && variable.getConstantValue() != null
			? variable.getConstantValue().toString() : null;

	}

}
