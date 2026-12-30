package io.jimble.db;

import com.zaxxer.hikari.util.DriverDataSource;

import io.jimble.db.dialect.Dialects;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * つないだ接続を、渡す前に読取り専用にするデータソース（D-322）
 *
 * <p>
 * JDBC の {@code setReadOnly(true)} は使わない。<b>ドライバへのヒントでしかなく</b>、
 * MariaDB のドライバは何も送らず、PostgreSQL のドライバはトランザクションの外の文を止めない。
 * セッションを読取り専用にする SQL を流せば、DDL も含めて DB が断る。
 * </p>
 *
 * <p>
 * {@code connection_init_sql} は、読取り専用にした<b>あと</b>に流す
 * （そこに書込みが書いてあっても、DB が断る）。
 * </p>
 */
final class ReadOnlyDataSource implements DataSource {

	/** つなぐもの */
	private final DataSource delegate;

	/** 読取り専用にする SQL */
	private final String readOnlySql;

	/** 接続した直後に流す SQL（無ければ null） */
	private final String initSql;

	/**
	 * コンストラクタ
	 *
	 * @param conf	接続設定
	 */
	ReadOnlyDataSource (DBConf conf) {

		String driver = conf.driver() == null || conf.driver().isEmpty() ? null : conf.driver();
		String user = conf.user() == null || conf.user().isEmpty() ? null : conf.user();

		this.delegate = new DriverDataSource(conf.url(), driver, new Properties(), user, conf.password());
		this.readOnlySql = Dialects.of(conf.product()).readOnlySessionSql();
		this.initSql = conf.connectionInitSql() == null || conf.connectionInitSql().isEmpty() ? null : conf.connectionInitSql();

	}

	@Override
	public Connection getConnection () throws SQLException {

		return readOnly(delegate.getConnection());

	}

	@Override
	public Connection getConnection (String username, String password) throws SQLException {

		return readOnly(delegate.getConnection(username, password));

	}

	/**
	 * 読取り専用にする（できなければ閉じて、渡さない）
	 */
	private Connection readOnly (Connection connection) throws SQLException {

		try (Statement statement = connection.createStatement()) {

			statement.execute(readOnlySql);

			if (initSql != null) {
				statement.execute(initSql);
			}

			return connection;

		} catch (SQLException ex) {

			try {
				connection.close();
			} catch (SQLException closeFailed) {
				ex.addSuppressed(closeFailed);
			}
			throw ex;

		}

	}

	@Override
	public PrintWriter getLogWriter () throws SQLException {

		return delegate.getLogWriter();

	}

	@Override
	public void setLogWriter (PrintWriter out) throws SQLException {

		delegate.setLogWriter(out);

	}

	@Override
	public void setLoginTimeout (int seconds) throws SQLException {

		delegate.setLoginTimeout(seconds);

	}

	@Override
	public int getLoginTimeout () throws SQLException {

		return delegate.getLoginTimeout();

	}

	@Override
	public Logger getParentLogger () throws SQLFeatureNotSupportedException {

		return delegate.getParentLogger();

	}

	@Override
	public <T> T unwrap (Class<T> type) throws SQLException {

		if (type.isInstance(this)) {
			return type.cast(this);
		}

		return delegate.unwrap(type);

	}

	@Override
	public boolean isWrapperFor (Class<?> type) throws SQLException {

		return type.isInstance(this) || delegate.isWrapperFor(type);

	}

}
