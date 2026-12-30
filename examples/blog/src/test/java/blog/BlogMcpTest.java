package blog;

import blog.mcp.BlogMcp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * MCP のツールの宣言（DB は要らない）
 */
class BlogMcpTest {

	@Test
	@DisplayName("書いたとおりに効かない条件が、宣言に無い")
	void schemas () {

// docs:begin mcp-schema-problems
		assertEquals(Map.of(), new BlogMcp().registry().schemaProblems());
// docs:end

	}

	@Test
	@DisplayName("件数の範囲は、ツールの前に確かめる")
	void limitRange () {

		var schema = new blog.mcp.SearchPostsTool().inputSchema();

		assertEquals(List.of(), schema.validate(Map.of("keyword", "a", "limit", 50), 10));
		assertEquals("limit", schema.validate(Map.of("keyword", "a", "limit", 51), 10).getFirst().path());

	}

}
