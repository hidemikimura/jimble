package blog.mcp;

import db.blog_example.BlogExample;
import db.blog_example.table.post.Post;
import io.jimble.db.sql.SQL;
import io.jimble.mcp.schema.JsonSchema;
import io.jimble.mcp.tool.McpTool;
import io.jimble.mcp.tool.ToolResult;
import io.jimble.db.SqlExecuteException;
import io.jimble.util.data.Data;
import io.jimble.web.context.WebContext;

import java.util.ArrayList;
import java.util.List;

/**
 * 記事を探す
 */
public class SearchPostsTool implements McpTool {

	/** 一度に返せる上限 */
	private static final int MAX_LIMIT = 50;

	/**
	 * {@inheritDoc}
	 */
	@Override
	public String description () {

		/*
		 * ここはモデルが読む。
		 * 「いつ使うか」と「何ができないか」を書く。
		 */
		return "ブログの記事をタイトルで探す。本文の全文検索はできない";

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public JsonSchema inputSchema () {

		return JsonSchema.object()
			.string("keyword", "タイトルに含まれる語").required()
			.integer("limit", "返す件数（既定 10、最大 %d）".formatted(MAX_LIMIT)).min(1).max(MAX_LIMIT);

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public JsonSchema outputSchema () {

		return JsonSchema.object()
			.integer("count", "見つかった件数").required()
			.array("posts", "記事", JsonSchema.object()
				.integer("id", "記事ID").required()
				.string("title", "タイトル").required()).required();

	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public ToolResult call (WebContext context, Data arguments) {

		String keyword = arguments.getString("keyword");

		// 型と範囲（1〜MAX_LIMIT）は inputSchema で確かめてある。合わなければここへは来ない
		int limit = arguments.getInt("limit", 10);

		List<Data> rows;
		try {
			rows = BlogExample.db().selectList(
				SQL.select()
					.from(Post.instance())
					.where(Post.title.like("%" + keyword + "%"))
					.orderByDesc(Post.created_at)
					.limit(limit));
		} catch (SqlExecuteException ex) {
			// ツールの失敗として AI に返す（例外にすると会話ごと落ちる）
			return ToolResult.error("記事を検索できませんでした");
		}

		List<Data> posts = new ArrayList<>();
		StringBuilder text = new StringBuilder();

		for (Data row : rows) {

			Data post = row.extractTableData(Post.instance());

			posts.add(new Data()
				.putData("id", post.getLong(Post.id))
				.putData("title", post.getString(Post.title)));

			text.append("- [%d] %s%n".formatted(post.getLong(Post.id), post.getString(Post.title)));

		}

		if (posts.isEmpty()) {
			return ToolResult.text("「%s」を含む記事はありませんでした".formatted(keyword))
				.structured(new Data().putData("count", 0).putData("posts", posts));
		}

		return ToolResult.text("%d 件見つかりました。%n%s".formatted(posts.size(), text))
			.structured(new Data().putData("count", posts.size()).putData("posts", posts));

	}

}
