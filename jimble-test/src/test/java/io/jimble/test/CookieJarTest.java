package io.jimble.test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("D-310 Cookie の入れ物")
class CookieJarTest {

	@Test
	@DisplayName("Path を見て送り、同じ名前なら長い Path を使う。Max-Age=0 で消える")
	void pathAndExpiry () {

		CookieJar jar = new CookieJar();
		jar.accept("sid=root; Path=/; HttpOnly; Secure");
		jar.accept("sid=admin==; Path=/admin; Max-Age=60");
		jar.accept("壊れた値");

		assertEquals("sid=root", jar.header("/"));
		assertEquals("sid=root", jar.header("/administrator"));
		assertEquals("sid=admin==", jar.header("/admin"));
		assertEquals("sid=admin==", jar.header("/admin/users"));

		jar.accept("sid=; Path=/admin; Max-Age=0");
		assertEquals("sid=root", jar.header("/admin"));

		jar.accept("sid=; Path=/; Max-Age=0");
		assertEquals("", jar.header("/"));

	}

}
