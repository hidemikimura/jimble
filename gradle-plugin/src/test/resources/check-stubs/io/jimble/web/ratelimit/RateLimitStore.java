package io.jimble.web.ratelimit;

public interface RateLimitStore {
	Object consume (String key, long limit, java.time.Duration duration) throws Exception;
}
