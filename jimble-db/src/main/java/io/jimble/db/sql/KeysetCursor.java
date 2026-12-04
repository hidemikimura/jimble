package io.jimble.db.sql;

import io.jimble.util.conf.Conf;
import io.jimble.util.crypto.KeyMatch;
import io.jimble.util.crypto.Secrets;
import io.jimble.util.crypto.Signer;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * キーセットのページングで画面に渡すカーソル（3.1.0）
 *
 * <p>
 * 形は {@code 1.<向き>.<値>.<値>...~<署名>}。値は「型の印 1 文字 + Base64URL」で、
 * <b>DB が返したときと同じ Java の型に戻す</b>——列の宣言の型（{@code long.class} や {@code Date.class}）から
 * 戻すと、{@code DATETIME} の列を {@code Date} と宣言しているだけで比べる値の型がずれる。
 * </p>
 *
 * <p>
 * <b>署名は名前（どの並びのカーソルか）に結びつける</b>（{@link Signer#signFor}）。
 * 別の一覧のカーソルを差し込まれても、並びが違えば検証に落ちる。
 * 値は WHERE のパラメータに入るだけなので SQL の注入にはならないが、
 * 型の崩れた値で SQL エラー（500）になるのを、ここで「読めないカーソル」として止める。
 * </p>
 */
final class KeysetCursor {

	/** カーソルの形の版 */
	private static final String VERSION = "1";

	/** 区切り */
	private static final char DOT = '.';

	/** 本体と署名の区切り（URL でそのまま使える文字） */
	private static final char SIGN_SEPARATOR = '~';

	/** {@link Signer} の署名の頭と区切り */
	private static final String SIGNER_PREFIX = Signer.BOUND_PREFIX;
	private static final char SIGNER_SEPARATOR = '|';

	/** 受け付けるカーソルの長さの上限（利用者が打てる値なので、検証の前に切る） */
	static final int MAX_LENGTH = 2048;

	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

	private KeysetCursor () {}

	/**
	 * 向き
	 */
	enum Direction {

		/** 次のページ（キーより後ろ） */
		NEXT("n"),

		/** 前のページ（キーより前） */
		PREVIOUS("p");

		private final String mark;

		Direction (String mark) {
			this.mark = mark;
		}

		static Optional<Direction> of (String mark) {

			for (Direction direction : values()) {
				if (direction.mark.equals(mark)) {
					return Optional.of(direction);
				}
			}
			return Optional.empty();

		}

	}

	/**
	 * 読めたカーソル
	 *
	 * @param direction	向き
	 * @param values	キーの値（キーの並びと同じ順）
	 */
	record Decoded (Direction direction, List<Object> values) {

		Decoded {
			values = List.copyOf(values);
		}

	}

	/**
	 * 値の型と、文字列との行き来
	 */
	private enum Type {

		LONG('l', Long.class, Long::valueOf),
		INTEGER('i', Integer.class, Integer::valueOf),
		SHORT('h', Short.class, Short::valueOf),
		STRING('s', String.class, s -> s),
		DECIMAL('d', BigDecimal.class, BigDecimal::new),
		LOCAL_DATE_TIME('t', LocalDateTime.class, LocalDateTime::parse),
		LOCAL_DATE('a', LocalDate.class, LocalDate::parse),
		LOCAL_TIME('m', LocalTime.class, LocalTime::parse),
		OFFSET_DATE_TIME('o', OffsetDateTime.class, OffsetDateTime::parse),
		INSTANT('z', Instant.class, Instant::parse),
		UUID_VALUE('u', UUID.class, UUID::fromString),
		BOOLEAN('b', Boolean.class, Boolean::valueOf);

		private final char mark;
		private final Class<?> javaType;
		private final Function<String, Object> parser;

		Type (char mark, Class<?> javaType, Function<String, Object> parser) {
			this.mark = mark;
			this.javaType = javaType;
			this.parser = parser;
		}

		static Optional<Type> ofValue (Object value) {

			for (Type type : values()) {
				if (type.javaType == value.getClass()) {
					return Optional.of(type);
				}
			}
			return Optional.empty();

		}

		static Optional<Type> ofMark (char mark) {

			for (Type type : values()) {
				if (type.mark == mark) {
					return Optional.of(type);
				}
			}
			return Optional.empty();

		}

	}

	/**
	 * DB が返した値を、カーソルに入れられる値にそろえる
	 *
	 * <p>
	 * JDBC は {@code DATETIME} を {@link java.sql.Timestamp}、{@code DATE} を {@link java.sql.Date} で返すことがある。
	 * 戻すときに同じ型で比べられるよう、java.time に直してから入れる。
	 * </p>
	 *
	 * @param value	値（null はそのまま）
	 * @return	そろえた値
	 */
	static Object normalize (Object value) {

		return switch (value) {
			case null -> null;
			case java.sql.Timestamp timestamp -> timestamp.toLocalDateTime();
			case java.sql.Date date -> date.toLocalDate();
			// toLocalTime() は秒までしか持たない。TIME(3) の小数秒を落とすと、境目の行が次のページにも出る
			case java.sql.Time time -> time.toLocalTime().withNano((int) Math.floorMod(time.getTime(), 1000L) * 1_000_000);
			case java.math.BigInteger integer -> new BigDecimal(integer);
			default -> value;
		};

	}

	/**
	 * キーにできる値か
	 *
	 * @param value	値（{@link #normalize} したもの）
	 * @return	できれば true
	 */
	static boolean supports (Object value) {

		return value != null && Type.ofValue(value).isPresent();

	}

	/**
	 * カーソルを作る
	 *
	 * @param scope		どの並びのカーソルか（署名に結びつける）
	 * @param direction	向き
	 * @param values	キーの値（{@link #normalize} したもの）
	 * @return	カーソル
	 * @throws IllegalStateException	鍵が設定されていない・カーソルが長すぎるとき
	 */
	static String encode (String scope, Direction direction, List<Object> values) {

		StringBuilder payload = new StringBuilder(VERSION).append(DOT).append(direction.mark);

		for (Object value : values) {
			Type type = Type.ofValue(value).orElseThrow(() -> new IllegalStateException(
				"キーセットのキーにできない型です: " + value.getClass().getName()));
			payload.append(DOT).append(type.mark)
				.append(ENCODER.encodeToString(String.valueOf(value).getBytes(StandardCharsets.UTF_8)));
		}

		String body = payload.toString();
		String signed = Signer.signFor(scope, body, currentSecret());

		// v2:<署名>|<本体> から署名だけを取り出して、URL でそのまま使える形にする
		String signature = signed.substring(SIGNER_PREFIX.length(), signed.indexOf(SIGNER_SEPARATOR));

		String cursor = body + SIGN_SEPARATOR + signature;

		/*
		 * 読む側は MAX_LENGTH を超えるカーソルを断る。作れてしまうと、次のリクエストで読めずに 1 ページ目に戻り、
		 * nextCursor をたどる画面は 1 ページ目を回り続ける。作る時点で落とす
		 */
		if (cursor.length() > MAX_LENGTH) {
			throw new IllegalStateException(
				"キーセットのカーソルが長すぎます（%d 文字。上限 %d）。長い文字列の列をキーにしないでください"
					.formatted(cursor.length(), MAX_LENGTH));
		}

		return cursor;

	}

	/**
	 * カーソルを読む
	 *
	 * <p>
	 * <b>読めないものは例外にせず空を返す。</b>カーソルは利用者が URL で渡す値で、
	 * 改ざんや古い鍵で作られたものが来るのは異常ではない（{@code ?page=abc} を 1 ページ目にするのと同じ扱い）。
	 * </p>
	 *
	 * @param scope		どの並びのカーソルか
	 * @param cursor	カーソル
	 * @param keyCount	キーの数
	 * @return	読めたカーソル（読めなければ空）
	 * @throws IllegalStateException	鍵が設定されていないとき
	 */
	static Optional<Decoded> decode (String scope, String cursor, int keyCount) {

		if (cursor == null || cursor.isEmpty() || cursor.length() > MAX_LENGTH) {
			return Optional.empty();
		}

		int separator = cursor.lastIndexOf(SIGN_SEPARATOR);
		if (separator < 0) {
			return Optional.empty();
		}

		String body = cursor.substring(0, separator);
		String signed = SIGNER_PREFIX + cursor.substring(separator + 1) + SIGNER_SEPARATOR + body;

		KeyMatch match = Signer.unsignAnyFor(scope, signed, secrets(), false);
		if (match == null) {
			return Optional.empty();
		}

		return parse(match.value(), keyCount);

	}

	/**
	 * 署名を確かめた本体を読む
	 */
	private static Optional<Decoded> parse (String body, int keyCount) {

		String[] parts = body.split("\\.", -1);

		if (parts.length != keyCount + 2 || !VERSION.equals(parts[0])) {
			return Optional.empty();
		}

		Optional<Direction> direction = Direction.of(parts[1]);
		if (direction.isEmpty()) {
			return Optional.empty();
		}

		List<Object> values = new ArrayList<>(keyCount);
		for (int i = 2; i < parts.length; i++) {
			Optional<Object> value = parseValue(parts[i]);
			if (value.isEmpty()) {
				return Optional.empty();
			}
			values.add(value.get());
		}

		return Optional.of(new Decoded(direction.get(), values));

	}

	/**
	 * 値を 1 つ読む
	 */
	private static Optional<Object> parseValue (String part) {

		if (part.isEmpty()) {
			return Optional.empty();
		}

		Optional<Type> type = Type.ofMark(part.charAt(0));
		if (type.isEmpty()) {
			return Optional.empty();
		}

		try {
			String text = new String(DECODER.decode(part.substring(1)), StandardCharsets.UTF_8);
			return Optional.of(type.get().parser.apply(text));
		} catch (RuntimeException ex) {
			// 署名は通っているので、ここに来るのは型の変換の失敗だけ（版の違いなど）。読めないカーソルとして扱う
			return Optional.empty();
		}

	}

	/**
	 * いま署名に使う鍵
	 */
	private static String currentSecret () {

		return secrets().getFirst();

	}

	/**
	 * 鍵の並び（先頭がいまの鍵）
	 *
	 * @throws IllegalStateException	鍵が設定されていないとき
	 */
	private static List<String> secrets () {

		Conf conf = Conf.conf();

		List<String> secrets = Secrets.of(
			conf.getString(Keyset.KEY_CURSOR_SECRET, ""),
			conf.getStringListOptional(Keyset.KEY_CURSOR_PREVIOUS_SECRETS));

		if (secrets.isEmpty()) {
			throw new IllegalStateException(
				("キーセットのカーソルに署名する鍵がありません。%s を設定してください"
					+ "（例: %s = ${?PAGING_CURSOR_SECRET}。32 文字以上の推測できない値）")
					.formatted(Keyset.KEY_CURSOR_SECRET, Keyset.KEY_CURSOR_SECRET));
		}

		return secrets;

	}

}
