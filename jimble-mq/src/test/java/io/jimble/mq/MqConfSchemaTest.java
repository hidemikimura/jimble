package io.jimble.mq;

import io.jimble.mq.status.MqExecuteType;
import io.jimble.util.conf.Conf;
import io.jimble.util.conf.ConfCheck;
import io.jimble.util.conf.ConfKey;
import io.jimble.util.conf.ConfProblem;

import com.typesafe.config.ConfigFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MQ の設定キーの定義が、実行種別（{@link MqExecuteType}）を漏らしていないか
 */
class MqConfSchemaTest {

	private static List<ConfProblem> problems (String hocon) {

		return ConfCheck.inspect(new Conf(ConfigFactory.parseString(hocon)), MqConfSchema.schema()).problems();

	}

	@ParameterizedTest
	@EnumSource(MqExecuteType.class)
	@DisplayName("どの種別の mq.thread_count も、知らないキーと言わない")
	void everyExecuteTypeIsKnown (MqExecuteType type) {

		assertEquals(List.of(), problems("mq.thread_count.%s = 6".formatted(type.name())));

	}

	@Test
	@DisplayName("mq.thread_count の定義は種別と過不足が無く、既定も同じ")
	void threadCountKeysMatchExecuteTypes () {

		Map<String, String> expected = Arrays.stream(MqExecuteType.values())
			.collect(Collectors.toMap(type -> "mq.thread_count." + type.name(), type -> String.valueOf(type.defaultThreadCount())));

		Map<String, String> actual = MqConfSchema.schema().keys().stream()
			.filter(key -> key.path().startsWith("mq.thread_count."))
			.collect(Collectors.toMap(ConfKey::path, ConfKey::defaultText));

		assertEquals(expected, actual);

	}

	@Test
	@DisplayName("知らない種別は、近い名前つきで見つける")
	void unknownExecuteTypeIsReported () {

		List<ConfProblem> found = problems("mq.thread_count.midle_time = 6");

		assertEquals(1, found.size(), found::toString);
		assertEquals(ConfProblem.Kind.UNKNOWN, found.getFirst().kind());
		assertEquals("mq.thread_count.midle_time", found.getFirst().key());
		assertTrue(found.getFirst().message().contains("middle_time"), found::toString);

	}

	@Test
	@DisplayName("種別の値が整数でなければ見つける")
	void wrongTypeIsReported () {

		List<ConfProblem> found = problems("mq.thread_count.middle_time = many");

		assertEquals(List.of(ConfProblem.Kind.TYPE), found.stream().map(ConfProblem::kind).toList(), found::toString);

	}

}
