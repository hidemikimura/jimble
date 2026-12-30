package io.jimble.util.conf;

import com.typesafe.config.ConfigFactory;
import io.jimble.util.data.Data;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 設定の情報の書き出し（要件 D-324）
 */
class ConfInfoMainTest {

	@AfterEach
	void restore () {

		Conf.reload();

	}

	@Test
	@DisplayName("検査の結果を出し、秘密も文字列の値も出さない。使っていないモジュールの定義は飛ばす")
	void collectsWithoutValues (@TempDir Path dir) throws Exception {

		Conf.replace(ConfigFactory.parseString("""
			cipher { key = "himitsu-no-kagi" }
			mail { host = "smtp.internal.example" }
			jimble { conf_chek = "error" }
			my_token = "app-secret-value"
			"""));

		Path file = dir.resolve("conf.json");
		ConfInfoMain.main(new String[]{ file.toString() });
		String json = Files.readString(file);

		assertTrue(json.contains("\"status\":\"ok\""), json);
		assertTrue(json.contains("conf_chek"), json);
		assertFalse(json.contains("himitsu") || json.contains("smtp.internal") || json.contains("app-secret"), json);

		Data info = ConfInfoMain.collect();
		assertTrue(info.getStringList("schemas").isEmpty(), "jimble-util だけのクラスパスには、ほかの定義は無い");

	}

	@Test
	@DisplayName("名前の一覧に、web と db が入っている")
	void knownSchemas () {

		assertEquals("io.jimble.web.server.WebConfSchema", ConfCheck.schemaClasses().getFirst());
		assertTrue(ConfCheck.schemaClasses().contains("io.jimble.mcp.McpConfSchema"));

	}

}
