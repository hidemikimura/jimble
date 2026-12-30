package io.jimble.web.ratelimit;

public final class RateLimits {
	public static RateLimitStore store () { return null; }
	public static Object tryConsume (String key, long limit, java.time.Duration duration) { return null; }
}
