package io.jimble.web.server;

import io.jimble.db.DbConfSchema;
import io.jimble.util.conf.ConfKey;
import io.jimble.util.conf.ConfSchema;
import io.jimble.web.assets.AssetConf;
import io.jimble.web.auth.Auth;
import io.jimble.web.auth.LockoutConf;
import io.jimble.web.auth.RememberConf;
import io.jimble.web.auth.RevocationConf;
import io.jimble.web.auth.mfa.MfaConf;
import io.jimble.web.auth.passkey.PasskeyConf;
import io.jimble.web.captcha.AltchaConf;
import io.jimble.web.cookie.CookieConf;
import io.jimble.web.csrf.Csrf;
import io.jimble.web.proxy.ProxyConf;
import io.jimble.web.ratelimit.RateLimitConf;
import io.jimble.web.response.SecurityHeadersConf;
import io.jimble.web.router.RouterConf;
import io.jimble.web.session.SessionConf;
import io.jimble.web.sse.SseConf;
import io.jimble.web.template.TemplateConf;
import io.jimble.web.upload.UploadConf;
import io.jimble.web.validation.ValidationConf;

import java.util.List;

/**
 * jimble-web の設定キー（D-320）
 *
 * <p>
 * DB と共通の定義（{@link DbConfSchema}）も入っている。
 * </p>
 *
 * @since 3.6.0
 */
public final class WebConfSchema {

	private static final ConfSchema SCHEMA = ConfSchema.of("jimble-web", List.of(

		ConfKey.string(ServerConf.KEY_HOST, "")
		, ConfKey.integer(ServerConf.KEY_PORT, "9000")
		, ConfKey.bytes(ServerConf.KEY_MAX_REQUEST_SIZE, "10MiB")
		, ConfKey.bytes(ServerConf.KEY_MAX_HEADER_SIZE, "16KiB")
		, ConfKey.duration(ServerConf.KEY_IDLE_TIMEOUT, "60s")
		, ConfKey.bool(ServerConf.KEY_COMPRESSION, "true")
		, ConfKey.bool(ServerConf.KEY_TRUST_PROXY, "false")
		, ConfKey.list("server.trusted_proxies")
		, ConfKey.string("server.client_ip_header", "")
		, ConfKey.bool(ServerConf.KEY_ACCESS_LOG, "true")
		, ConfKey.bool(ServerConf.KEY_BOT_ACCESS_LOG, "true")
		, ConfKey.list(ServerConf.KEY_ACCESS_LOG_MASK)
		, ConfKey.bool(ServerConf.KEY_STRICT_ROUTES, "false")
		, ConfKey.duration(ServerConf.KEY_SHUTDOWN_GRACE, "0s")
		, ConfKey.duration(ServerConf.KEY_SHUTDOWN_TIMEOUT, "15s")
		, ConfKey.integer(ServerConf.KEY_BACKLOG, "1024")
		, ConfKey.integer(ServerConf.KEY_WRITE_QUEUE_LENGTH, "0")
		, ConfKey.bool(ServerConf.KEY_SMART_ASYNC_WRITES, "false")
		, ConfKey.bool(ServerConf.KEY_TCP_NO_DELAY, "true")

		, ConfKey.bool(RouterConf.KEY_IGNORE_CASE, "false")
		, ConfKey.bool(RouterConf.KEY_REDIRECT_TO_CANONICAL, "false")

		, ConfKey.bool(CookieConf.KEY_SECURE, "true")
		, ConfKey.bool(CookieConf.KEY_HTTP_ONLY, "true")
		, ConfKey.string(CookieConf.KEY_SAME_SITE, "lax").oneOf("none", "strict", "lax")
		, ConfKey.string(CookieConf.KEY_DOMAIN, "")
		, ConfKey.duration(CookieConf.KEY_MAX_AGE, "365d")
		, ConfKey.string(CookieConf.KEY_SECRET, "").asSecret()
		, ConfKey.list(CookieConf.KEY_PREVIOUS_SECRETS).asSecret()
		, ConfKey.bool(CookieConf.KEY_ACCEPT_UNSIGNED, "false")
		, ConfKey.bool(CookieConf.KEY_ACCEPT_LEGACY_SIGNATURE, "false")

		, ConfKey.duration(Csrf.KEY_MAX_AGE, "1d")
		, ConfKey.bool(Csrf.KEY_BIND_SESSION, "false")

		, ConfKey.string(SessionConf.KEY_STORE, "none").oneOf("none", "db", "redis", "cookie")
		, ConfKey.duration(SessionConf.KEY_TIMEOUT, "30m")
		, ConfKey.duration(SessionConf.KEY_ABSOLUTE_TIMEOUT, "1d")
		, ConfKey.string(SessionConf.KEY_COOKIE_NAME, "sid")
		, ConfKey.string(SessionConf.KEY_TABLE, "session")
		, ConfKey.string(SessionConf.KEY_SECRET, "").asSecret()
		, ConfKey.list(SessionConf.KEY_PREVIOUS_SECRETS).asSecret()

		, ConfKey.bytes(UploadConf.KEY_MAX_FILE_SIZE, "10MiB")
		, ConfKey.bytes(UploadConf.KEY_MAX_TOTAL_SIZE, "10MiB")
		, ConfKey.integer(UploadConf.KEY_MAX_FILES, "20")
		, ConfKey.string(UploadConf.KEY_TEMP_DIR, "")

		, ConfKey.duration(AssetConf.KEY_MAX_AGE, "0s")
		, ConfKey.duration(AssetConf.KEY_IMMUTABLE_MAX_AGE, "365d")
		, ConfKey.bool(AssetConf.KEY_IF_MODIFIED_SINCE, "true")
		, ConfKey.bool(AssetConf.KEY_ETAG, "true")

		, ConfKey.string(TemplateConf.KEY_PACKAGE, "gg.jte.generated.precompiled")
		, ConfKey.string(TemplateConf.KEY_CONTENT_TYPE, "Html").oneOf("Html", "Plain")
		, ConfKey.bool(TemplateConf.KEY_JSON_FALLBACK, "false")

		, ConfKey.bool(SecurityHeadersConf.KEY_ENABLED, "true")
		, ConfKey.string(SecurityHeadersConf.KEY_CONTENT_TYPE_OPTIONS, "nosniff")
		, ConfKey.string(SecurityHeadersConf.KEY_FRAME_OPTIONS, "SAMEORIGIN")
		, ConfKey.string(SecurityHeadersConf.KEY_REFERRER_POLICY, "strict-origin-when-cross-origin")
		, ConfKey.duration(SecurityHeadersConf.KEY_HSTS, "0s")
		, ConfKey.bool(SecurityHeadersConf.KEY_HSTS_INCLUDE_SUBDOMAINS, "false")

		, ConfKey.duration(Auth.KEY_FULL_AUTH_MAX_AGE, "0s")
		, ConfKey.bool(LockoutConf.KEY_ENABLED, "true")
		, ConfKey.integer(LockoutConf.KEY_FREE_ATTEMPTS, "3")
		, ConfKey.duration(LockoutConf.KEY_BASE, "1s")
		, ConfKey.duration(LockoutConf.KEY_MAX, "5m")
		, ConfKey.duration(LockoutConf.KEY_FORGET, "24h")
		, ConfKey.bool(RememberConf.KEY_ENABLED, "true")
		, ConfKey.string(RememberConf.KEY_COOKIE_NAME, "remember")
		, ConfKey.duration(RememberConf.KEY_SLIDING, "30d")
		, ConfKey.duration(RememberConf.KEY_ABSOLUTE, "90d")
		, ConfKey.duration(RememberConf.KEY_GRACE, "60s")
		, ConfKey.bool(RevocationConf.KEY_ENABLED, "true")
		, ConfKey.duration(RevocationConf.KEY_CACHE_TTL, "5s")

		, ConfKey.bool(MfaConf.KEY_ENABLED, "true")
		, ConfKey.string(MfaConf.KEY_ISSUER, "")
		, ConfKey.integer(MfaConf.KEY_DIGITS, "6")
		, ConfKey.integer(MfaConf.KEY_PERIOD, "30")
		, ConfKey.integer(MfaConf.KEY_WINDOW, "1")
		, ConfKey.integer(MfaConf.KEY_RECOVERY_CODES, "10")
		, ConfKey.duration(MfaConf.KEY_PENDING, "5m")
		, ConfKey.string(MfaConf.KEY_SECRET_KEY, "").asSecret()

		, ConfKey.bool(PasskeyConf.KEY_ENABLED, "true")
		, ConfKey.string(PasskeyConf.KEY_RP_ID, "")
		, ConfKey.string(PasskeyConf.KEY_RP_NAME, "")
		, ConfKey.list(PasskeyConf.KEY_ORIGINS)
		, ConfKey.duration(PasskeyConf.KEY_TIMEOUT, "5m")

		// プロバイダの名前は、書く人が決める（OidcConf）
		, ConfKey.string("auth.oidc.*.issuer", "")
		, ConfKey.string("auth.oidc.*.client_id", "")
		, ConfKey.string("auth.oidc.*.client_secret", "").asSecret()
		, ConfKey.string("auth.oidc.*.redirect_uri", "")
		, ConfKey.string("auth.oidc.*.authorization_endpoint", "")
		, ConfKey.string("auth.oidc.*.token_endpoint", "")
		, ConfKey.string("auth.oidc.*.jwks_uri", "")
		, ConfKey.string("auth.oidc.*.scopes", "openid email profile")
		, ConfKey.duration("auth.oidc.*.clock_skew", "60s").withBareNumber()
		, ConfKey.duration("auth.oidc.*.discovery_ttl", "1h").withBareNumber()

		, ConfKey.bool(RateLimitConf.KEY_ENABLED, "true")
		, ConfKey.string(RateLimitConf.KEY_STORE, "memory").oneOf("memory", "redis", "db")

		, ConfKey.string(AltchaConf.KEY_SECRET, "").asSecret()
		, ConfKey.integer(AltchaConf.KEY_COST, "5000")
		, ConfKey.string(ValidationConf.KEY_INTERNAL_ERROR, ValidationConf.THROW).oneOf(ValidationConf.THROW, ValidationConf.INVALID)
		, ConfKey.integer(AltchaConf.KEY_COUNTER_MAX, "10000")
		, ConfKey.duration(AltchaConf.KEY_EXPIRES, "10m")

		, ConfKey.duration(ProxyConf.KEY_CONNECT_TIMEOUT, "5s")
		, ConfKey.duration(ProxyConf.KEY_REQUEST_TIMEOUT, "30s")
		, ConfKey.duration(ProxyConf.KEY_BODY_TIMEOUT, "0s")

		, ConfKey.duration(SseConf.KEY_MAX_DURATION, "5m")
		, ConfKey.integer(SseConf.KEY_MAX_EVENTS, "0")
		, ConfKey.duration(SseConf.KEY_RETRY, "3s")
	)).and(DbConfSchema.schema());

	private WebConfSchema () {
	}

	/**
	 * 定義
	 *
	 * @return	定義
	 */
	public static ConfSchema schema () {

		return SCHEMA;

	}

}
