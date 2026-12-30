package io.jimble.web.auth;

public final class Lockout {
	public static long attempt (String key) { return 0; }
	public static long waitSeconds (String key) { return 0; }
	public static void fail (String key) {}
}
