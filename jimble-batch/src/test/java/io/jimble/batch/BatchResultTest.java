package io.jimble.batch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 結果の見方と終了コード（R12 / D-326）
 */
class BatchResultTest {

	/* 結果, 走ったか, 成功したか, completed_only, allow_skipped */
	private static final String[] TABLE = {
		"completed,              true,  true,  0, 0"
		, "error,                  true,  false, 1, 1"
		, "canceled,               true,  false, 1, 1"
		, "skipped_not_registered, false, false, 1, 1"
		, "skipped_no_master,      false, false, 1, 1"
		, "skipped_disabled,       false, false, 1, 0"
		, "skipped_concurrent,     false, false, 1, 0"
		, "skipped_all_stopped,    false, false, 1, 0"
		, "invalid_args,           false, false, 1, 1"
	};

	static Stream<Arguments> rows () {

		return Arrays.stream(TABLE).map(it -> Arguments.of((Object[]) it.split(",\\s*")));

	}

	@Test
	@DisplayName("表は、全部の結果と全部の方針を並べている")
	void tableIsComplete () {

		assertEquals(Arrays.stream(BatchResult.values()).map(Enum::name).toList()
			, Arrays.stream(TABLE).map(it -> it.split(",")[0]).toList());
		assertEquals(List.of(ExitCodePolicy.completed_only, ExitCodePolicy.allow_skipped), List.of(ExitCodePolicy.values()));

	}

	@ParameterizedTest(name = "{0}")
	@DisplayName("走ったか・成功したか・方針ごとの終了コード")
	@MethodSource("rows")
	void table (BatchResult result, boolean executed, boolean success, int completedOnly, int allowSkipped) {

		// 前からある2つの意味は変えていない
		assertEquals(executed, result.isExecuted());
		assertEquals(!executed, result.isSkipped());

		assertEquals(success, result.isSuccess());
		assertEquals(completedOnly, result.exitCode(ExitCodePolicy.completed_only));
		assertEquals(allowSkipped, result.exitCode(ExitCodePolicy.allow_skipped));

	}

}
