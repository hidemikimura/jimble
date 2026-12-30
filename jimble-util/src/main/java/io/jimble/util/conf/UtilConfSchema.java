package io.jimble.util.conf;

import io.jimble.util.data.async.AsyncPrefetch;
import io.jimble.util.hash.CipherUtil;
import io.jimble.util.hash.PasswordUtil;
import io.jimble.util.mail.MailConf;
import io.jimble.util.metrics.MetricsConf;
import io.jimble.util.paging.Paging;

import java.util.List;

/**
 * 共通の設定キー（どのアプリでも使うもの。D-320）
 *
 * <p>
 * {@code jimble.*} と {@code paging.*} は、読むのが jimble-web や jimble-db のものもここに書く。
 * 1つの名前を2つのモジュールで分けて持つと、片方だけ渡したときに、もう片方のキーを「知らない」と言ってしまう。
 * </p>
 *
 * @since 3.6.0
 */
public final class UtilConfSchema {

	private static final ConfSchema SCHEMA = ConfSchema.of("jimble-util", List.of(

		ConfKey.string(ConfCheck.KEY_MODE, ConfCheck.MODE_WARN).oneOf(ConfCheck.MODE_WARN, ConfCheck.MODE_ERROR, ConfCheck.MODE_OFF)
		, ConfKey.list(ConfCheck.KEY_APP_KEYS)
		, ConfKey.bool("jimble.read_only_container", "false")
		, ConfKey.bytes("jimble.io.buffer_size", "64KiB").withBareNumber()

		, ConfKey.bool(MetricsConf.KEY_ENABLED, "true")

		, ConfKey.string(Paging.KEY_NAME_PAGE, "page")
		, ConfKey.string(Paging.KEY_NAME_PER, "per")
		, ConfKey.integer(Paging.KEY_MAX_PER, "200")
		, ConfKey.string("paging.cursor_secret", "").asSecret()
		, ConfKey.list("paging.cursor_previous_secrets").asSecret()

		, ConfKey.string(CipherUtil.KEY_CIPHER_KEY, "").asSecret()
		, ConfKey.string(CipherUtil.KEY_CIPHER_IV, "").asSecret()

		, ConfKey.bool(PasswordUtil.KEY_ENCRYPT, "false")
		, ConfKey.string(PasswordUtil.KEY_PEPPER, "").asSecret()
		, ConfKey.string(PasswordUtil.KEY_ALGORITHM, "argon2id").oneOf("argon2id", "bcrypt")
		, ConfKey.integer(PasswordUtil.KEY_COST, "10")
		, ConfKey.bytes(PasswordUtil.KEY_ARGON2_MEMORY, "19MiB")
		, ConfKey.integer(PasswordUtil.KEY_ARGON2_ITERATIONS, "2")
		, ConfKey.integer(PasswordUtil.KEY_ARGON2_PARALLELISM, "1")
		// 既定は CPU の数
		, ConfKey.integer(PasswordUtil.KEY_ARGON2_MAX_CONCURRENCY, null)

		, ConfKey.string(MailConf.KEY_TRANSPORT, "smtp").oneOf("smtp", "log", "memory")
		, ConfKey.string(MailConf.KEY_FROM, "")
		, ConfKey.string(MailConf.KEY_FROM_NAME, "")
		, ConfKey.string(MailConf.KEY_SMTP_HOST, "")
		// 既定は security から決まる
		, ConfKey.integer(MailConf.KEY_SMTP_PORT, null)
		, ConfKey.string(MailConf.KEY_SMTP_SECURITY, "starttls").oneOf("starttls", "tls", "none", "ssl", "smtps")
		, ConfKey.string(MailConf.KEY_SMTP_USERNAME, "")
		, ConfKey.string(MailConf.KEY_SMTP_PASSWORD, "").asSecret()
		, ConfKey.duration(MailConf.KEY_SMTP_CONNECT_TIMEOUT, "10s")
		, ConfKey.duration(MailConf.KEY_SMTP_TIMEOUT, "30s")
		, ConfKey.string(MailConf.KEY_SMTP_HELO, "")
		, ConfKey.string(MailConf.KEY_SMTP_ENVELOPE_FROM, "")

		, ConfKey.bool(AsyncPrefetch.KEY_ON_RESPONSE, "false")
		, ConfKey.integer(AsyncPrefetch.KEY_MAX_DEPTH, "5")
	));

	private UtilConfSchema () {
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
