// ---
// title: settlebook-api/ingestion/infra/WebhookJsonExtractor
// description: '배달 플랫폼별 웹훅 JSON 객체·필수 문자열·64비트 원화 정수·시각·이벤트 유형 추출 공통 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 배민·쿠팡이츠·요기요 3개 웹훅 정규화기에 중복된 JSON 객체·텍스트·64비트 정수·시각 검증 코드를
//   단일 정본으로 추출해 어댑터 순환 복잡도와 오류 메시지 일관성을 동시에 높인다.
// [동작] 플랫폼명과 필드명을 받아 JSON 객체 검증, 공백 제거 문자열 추출, 64비트 정수 범위 검사,
//   ISO-8601 또는 에포크 밀리초 허용 영업 시각 창 검증, 허용 이벤트 매핑을 수행한다.
// [확인] FailurePointSafeguardTest, YogiyoSimNormalizerPropertyAndUnitTest, PITest 변이 테스트로 검증한다.
// [한계] 배달 웹훅 JSON 파싱 전용 패키지 내부 헬퍼이며 범용 스키마 검증기 역할을 대체하지 않는다.

package com.settlebook.api.ingestion.infra;

import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.kernel.ContractGuards;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Shared JSON field extraction and validation helper for delivery platform webhook normalizers.
 */
final class WebhookJsonExtractor {

	private static final ObjectMapper SHARED_OBJECT_MAPPER = new ObjectMapper();

	private WebhookJsonExtractor() {
	}

	static JsonNode parseJsonObject(String rawPayloadJson) {
		if (rawPayloadJson == null || rawPayloadJson.isBlank()) {
			throw new IllegalArgumentException("Malformed JSON request payload");
		}
		JsonNode payloadNode;
		try {
			payloadNode = SHARED_OBJECT_MAPPER.readTree(rawPayloadJson);
		} catch (JacksonException parseException) {
			throw new IllegalArgumentException("Malformed JSON request payload", parseException);
		}
		if (payloadNode == null || !payloadNode.isObject()) {
			throw new IllegalArgumentException("Malformed JSON request payload: expected JSON object");
		}
		return payloadNode;
	}

	static void requireRootObject(JsonNode payload, String platformCode) {
		if (payload == null || !payload.isObject()) {
			throw new IllegalArgumentException(platformCode + " payload must be a JSON object");
		}
	}

	static JsonNode requireChildObject(JsonNode parent, String field, String platformCode) {
		JsonNode child = parent.path(field);
		if (child.isMissingNode() || !child.isObject()) {
			throw new IllegalArgumentException(platformCode + " payload missing '" + field + "' object");
		}
		return child;
	}

	static String requireText(JsonNode node, String field, String platformCode) {
		JsonNode child = node.path(field);
		boolean missingOrBlank = child.isMissingNode() || child.isNull() || !child.isString() || child.asString().isBlank();
		if (missingOrBlank) {
			throw new IllegalArgumentException(platformCode + " payload missing required field: " + field);
		}
		return child.asString().trim();
	}

	static long optionalIntegralLong(JsonNode node, String field, String platformCode) {
		JsonNode child = node.path(field);
		if (child.isMissingNode() || child.isNull()) {
			return 0L;
		}
		if (!child.isIntegralNumber() || !child.canConvertToLong()) {
			throw new IllegalArgumentException(platformCode + " field '" + field + "' must be a 64-bit integer KRW amount");
		}
		return child.longValue();
	}

	static Instant parseIsoInstant(String rawTimestamp, String field, String platformCode) {
		try {
			return ContractGuards.requireBusinessTimestampWindow(OffsetDateTime.parse(rawTimestamp).toInstant(), field);
		} catch (DateTimeParseException exception) {
			throw new IllegalArgumentException(platformCode + " payload has invalid ISO-8601 " + field);
		}
	}

	static Instant parseEpochMillisInstant(JsonNode payload, String field, String platformCode) {
		JsonNode epochNode = payload.path(field);
		boolean invalidNode = epochNode.isMissingNode()
			|| !epochNode.isIntegralNumber()
			|| !epochNode.canConvertToLong()
			|| epochNode.longValue() <= 0L;
		if (invalidNode) {
			throw new IllegalArgumentException(platformCode + " payload missing valid " + field);
		}
		try {
			return ContractGuards.requireBusinessTimestampWindow(Instant.ofEpochMilli(epochNode.longValue()), field);
		} catch (DateTimeException exception) {
			throw new IllegalArgumentException(platformCode + " payload has out-of-range " + field);
		}
	}

	static NormalizedDeliveryCommand.EventType resolveEventType(
		String rawType,
		Map<String, NormalizedDeliveryCommand.EventType> mapping,
		String errorPrefix
	) {
		NormalizedDeliveryCommand.EventType resolved = mapping.get(rawType.toUpperCase(Locale.ROOT));
		if (resolved == null) {
			throw new IllegalArgumentException(errorPrefix + ": " + rawType);
		}
		return resolved;
	}
}
