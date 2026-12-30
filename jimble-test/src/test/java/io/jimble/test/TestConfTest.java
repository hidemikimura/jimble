package io.jimble.test;

import io.jimble.util.conf.Conf;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DisplayName("D-310 設定の差し替え")
class TestConfTest {

	private static final String KEY = "test_kit.value";

	private static int value () {
		return Conf.conf().getInt(KEY, 0);
	}

	@AfterEach
	void reload () {
		Conf.reload();
	}

	@Test
	@DisplayName("閉じると戻る。入れ子は1段ずつ戻る。例外で抜けても戻る")
	void restores () {

		try (TestConf _ = TestConf.with(KEY + " = 1")) {

			assertEquals(1, value());

			assertThrows(UnsupportedOperationException.class, () -> {
				try (TestConf _ = TestConf.with(KEY + " = 2")) {
					assertEquals(2, value());
					throw new UnsupportedOperationException();
				}
			});

			assertEquals(1, value());

		}

		assertEquals(0, value());

	}

	@Test
	@DisplayName("いまの設定に重ねる（書いていないものは残る）")
	void layers () {

		try (TestConf _ = TestConf.with("test_kit.other = 5"); TestConf _ = TestConf.with(KEY + " = 2")) {
			assertEquals(5, Conf.conf().getInt("test_kit.other", 0));
		}

	}

	@Test
	@DisplayName("閉じる順を間違えると例外になる。2回閉じるのはよい")
	void wrongOrder () {

		TestConf outer = TestConf.with(KEY + " = 1");
		TestConf inner = TestConf.with(KEY + " = 2");

		assertThrows(IllegalStateException.class, outer::close);
		assertEquals(2, value());

		inner.close();
		inner.close();
		assertEquals(1, value());

	}

}
