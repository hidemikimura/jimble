package io.jimble.db;

import io.jimble.db.cache.Cache;
import io.jimble.db.cache.MemoryCache;
import io.jimble.db.data.ResultSetConverter;
import io.jimble.db.dialect.Dialects;
import io.jimble.db.internal.generator.GeneratorConf;
import io.jimble.db.log.DBLog;
import io.jimble.db.migration.MigrationConf;
import io.jimble.db.redis.RedisClient;
import io.jimble.db.sqlcache.SqlCacheConf;
import io.jimble.util.conf.ConfKey;
import io.jimble.util.conf.ConfSchema;
import io.jimble.util.conf.ConfType;
import io.jimble.util.conf.UtilConfSchema;

import java.util.ArrayList;
import java.util.List;

/**
 * jimble-db の設定キー（D-320）
 *
 * <p>
 * 共通の定義（{@link UtilConfSchema}）も入っている。
 * {@code db.<名前>} の中に書けるキーも、起動時の検査（{@code DBUtil}）と同じこの表を使う。
 * </p>
 *
 * @since 3.6.0
 */
public final class DbConfSchema {

	/** データソース1つの中に書けるキー（{@code db.<名前>}・{@code read}・{@code subs.<名前>} で共通） */
	static final List<ConfKey> DATA_SOURCE = List.of(

		ConfKey.bool("main", "false")
		, ConfKey.string("driver", null)
		// パスワードを URL に書く人がいるので、値は出さない
		, ConfKey.string("url", null).asSecret()
		, ConfKey.string("username", null)
		, ConfKey.string("password", null).asSecret()
		, ConfKey.string(Dialects.KEY_PRODUCT, "mysql").oneOf("mysql", "mariadb", "postgresql", "postgres", "pgsql")
		, ConfKey.string("schema", "").formerly("scheme")
		, ConfKey.string("migration_dir", "")
		// 書かなければ migration.on_startup に従う
		, ConfKey.bool("migrate_on_startup", null)
		, ConfKey.string("codegen_name", "")
		, ConfKey.bool("codegen", "true")
		, ConfKey.bool("mq", "true")
		, ConfKey.bool("required", "true")
		// 書かなければ全部
		, new ConfKey("framework_tables", ConfType.STRING_LIST, null, false, List.of(), List.of(), false)
		, ConfKey.integer("maximum_pool_size", "10").formerly("maximumPoolSize")
		, ConfKey.integer("minimum_idle", "1").formerly("minimumIdle")
		, ConfKey.integer("fetch_size", "100").formerly("fetchSize")
		, ConfKey.duration("idle_timeout", "10m").formerly("idleTimeout")
		, ConfKey.duration("max_lifetime", "30m").formerly("maxLifetime")
		, ConfKey.duration("connection_timeout", "30s").formerly("connectionTimeout")
		, ConfKey.duration("keepalive_time", "30s").formerly("keepaliveTime")
		, ConfKey.duration("leak_timeout", "0s")
		, ConfKey.bool("validate_on_borrow", "false")
		, ConfKey.string("connection_init_sql", "").formerly("connectionInitSql")
		, ConfKey.string("connection_test_query", "").formerly("connectionTestQuery")
		, ConfKey.string("connection_pool_type", "hikari").oneOf("hikari", "agroal")
		, ConfKey.string("transaction_isolation", "")
		, ConfKey.string("create_database_sql", "")
		, ConfKey.bool("long_connection_log", "false")
		, ConfKey.duration("long_connection_time", "0s")
	);

	private static final ConfSchema SCHEMA = ConfSchema.of("jimble-db", all()).and(UtilConfSchema.schema());

	private DbConfSchema () {
	}

	/**
	 * 定義
	 *
	 * @return	定義
	 */
	public static ConfSchema schema () {

		return SCHEMA;

	}

	private static List<ConfKey> all () {

		List<ConfKey> keys = new ArrayList<>(List.of(

			ConfKey.bool(ResultSetConverter.KEY_REMOVE_ALL_NULL_TABLE_DATA, "false")
			, ConfKey.integer(DBUtil.KEY_STARTUP_PARALLELISM, "1")

			, ConfKey.bool(DBSticky.KEY_USE, "true")
			, ConfKey.bool(DBLog.KEY_ENABLED, "false")

			, ConfKey.string(MigrationConf.KEY_ON_STARTUP, "auto").oneOf("auto", "true", "false")
			, ConfKey.bool(MigrationConf.KEY_DOWN, "false")
			, ConfKey.duration(MigrationConf.KEY_LOCK_TIMEOUT, "60s")
			, ConfKey.string(MigrationConf.KEY_RESOURCE_DIR, "migration")

			, ConfKey.string(GeneratorConf.KEY_PACKAGE, "db")
			, ConfKey.list(GeneratorConf.KEY_EXCLUDE_TABLES)
			, ConfKey.bool(GeneratorConf.KEY_EXACT_TYPES, "false")

			, ConfKey.bool("sql.select_alias", "false")
			, ConfKey.string("sql.value_check", "error").oneOf("error", "warn")

			, ConfKey.string(Cache.KEY_TYPE, "db").oneOf("db", "memory", "redis")
			, ConfKey.string(Cache.KEY_TEMP_DIR, "")
			, ConfKey.duration(MemoryCache.KEY_EXPIRE, "0s")

			, ConfKey.bool(SqlCacheConf.KEY_ENABLED, "false")
			, ConfKey.string(SqlCacheConf.KEY_STORE, "memory").oneOf("memory", "redis", "db")
			, ConfKey.duration(SqlCacheConf.KEY_TTL, "5m")
			, ConfKey.integer(SqlCacheConf.KEY_MAX, "10000")
			, ConfKey.string(SqlCacheConf.KEY_NAMESPACE, "")

			, ConfKey.string(RedisClient.KEY_HOST, "")
			, ConfKey.integer(RedisClient.KEY_PORT, "6379")
			, ConfKey.bool(RedisClient.KEY_SSL, "false")
			, ConfKey.string(RedisClient.KEY_SSL_VERIFICATION, "strict").oneOf("strict", "ca_only")
			, ConfKey.string(RedisClient.KEY_USERNAME, "")
			, ConfKey.string(RedisClient.KEY_PASSWORD, "").asSecret()
			, ConfKey.duration(RedisClient.KEY_CONNECTION_TIMEOUT, "10s")
			, ConfKey.duration(RedisClient.KEY_TIMEOUT, "3s")
			, ConfKey.integer(RedisClient.KEY_CONNECTION_MINIMUM_IDLE, "24")
			, ConfKey.integer(RedisClient.KEY_CONNECTION_POOL_SIZE, "64")
			, ConfKey.integer(RedisClient.KEY_RETRY_ATTEMPTS, "3")
			, ConfKey.duration(RedisClient.KEY_RETRY_MINIMUM_INTERVAL, "500ms")
			, ConfKey.duration(RedisClient.KEY_RETRY_MAXIMUM_INTERVAL, "2s")
			, ConfKey.duration(RedisClient.KEY_IDLE_CONNECTION_TIMEOUT, "10s")
			, ConfKey.integer(RedisClient.KEY_SUBSCRIPTION_CONNECTION_MINIMUM_IDLE_SIZE, "1")
			, ConfKey.integer(RedisClient.KEY_SUBSCRIPTION_CONNECTION_POOL_SIZE, "50")
			, ConfKey.listOrText(RedisClient.KEY_CLUSTER_NODES)
			, ConfKey.duration(RedisClient.KEY_CLUSTER_SCAN_INTERVAL, "5s")
		));

		for (String place : List.of("db.*", "db.*.read", "db.*.subs.*", "db.*.subs.*.read")) {
			DATA_SOURCE.forEach(key -> keys.add(key.under(place)));
		}

		return keys;

	}

}
