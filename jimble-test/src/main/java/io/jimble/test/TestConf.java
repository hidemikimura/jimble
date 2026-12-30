package io.jimble.test;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;

import io.jimble.util.conf.Conf;

import java.util.Objects;

/**
 * 設定を差し替え、閉じると戻す
 *
 * <pre>{@code
 * try (TestConf _ = TestConf.with("upload.max_file_size = 10")) {
 *     // この中だけ 10
 * }
 * }</pre>
 *
 * <p>
 * 変数を中で使わないなら、名前を {@code _} にする（{@code -Xlint:try} の警告が出ない）。
 * いまの設定に重ねる。<b>プロセス全体に効く。</b>
 * 起動のときに1度だけ読む設定（ポート・接続プール・セッションの置き場など）は、立てたあとに差し替えても変わらない。
 * </p>
 */
public final class TestConf implements AutoCloseable {

	private final Config previous;

	private final Config replaced;

	private boolean closed;

	private TestConf (Config previous, Config replaced) {

		this.previous = previous;
		this.replaced = replaced;

	}

	/**
	 * 差し替える
	 *
	 * @param hocon	重ねる設定（HOCON。何行でもよい）
	 * @return	閉じると元に戻すもの
	 */
	public static TestConf with (String hocon) {

		return with(ConfigFactory.parseString(Objects.requireNonNull(hocon, "hocon")));

	}

	/**
	 * 差し替える
	 *
	 * @param config	重ねる設定
	 * @return	閉じると元に戻すもの
	 */
	public static TestConf with (Config config) {

		Config previous = Conf.conf().config();
		Config replaced = config.withFallback(previous).resolve();

		Conf.replace(replaced);

		return new TestConf(previous, replaced);

	}

	/**
	 * 差し替える前の設定に戻す（2回呼んでもよい）
	 *
	 * @throws IllegalStateException  差し替えたあとで、ほかの差し替えが残っているか、{@code Conf.reload()} されているとき
	 */
	@Override
	public void close () {

		if (closed) {
			return;
		}

		closed = true;

		if (Conf.conf().config() != replaced) {
			throw new IllegalStateException("差し替えた設定が、閉じる前に別のものになっています。あとから差し替えたほうを先に閉じてください（途中で Conf.replace / Conf.reload を呼んでいないかも見てください）"
				+ TestEnv.SEE);
		}

		Conf.replace(previous);

	}

}
