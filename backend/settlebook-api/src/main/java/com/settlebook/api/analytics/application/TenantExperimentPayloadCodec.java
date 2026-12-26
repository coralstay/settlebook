// ---
// title: settlebook-api/analytics/application/TenantExperimentPayloadCodec
// description: '테넌트 A/B 실험 JSONB 슬롯 페이로드 직렬화·역직렬화와 뷰 변환·정규화를 전담하는 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] JSONB 페이로드 직렬화/역직렬화와 기본 카탈로그·커스텀 실험 뷰 매핑 로직을 TenantExperimentRegistryService에서
//   분리해 파일 크기와 책임을 명확히 낮춰야 한다.
// [동작] 슬롯 페이로드 Map <-> JSON 문자열 변환, 실험 뷰 조립, 경로·변형명·사유 정규화를 제공한다.
// [확인] UxAnalyticsIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실험 키 충돌 검증 및 트랜잭션 영속화는 TenantExperimentRegistryService가 담당한다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.analytics.infra.persistence.ExperimentRolloutOverrideEntity;
import com.settlebook.api.analytics.infra.persistence.TenantAbExperimentEntity;
import com.settlebook.api.feature.domain.FeatureFlagDefinition;
import com.settlebook.api.feature.domain.TenantExperimentRegistryLookup.TenantExperimentDescriptor;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
class TenantExperimentPayloadCodec {

	private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {
	};
	private static final TypeReference<List<TenantExperimentDescriptor>> EXPERIMENT_DESCRIPTOR_LIST_TYPE =
		new TypeReference<>() {
		};

	private final ObjectMapper objectMapper;

	String serializeExperimentDescriptors(List<TenantExperimentDescriptor> descriptors) {
		return objectMapper.writeValueAsString(descriptors);
	}

	List<TenantExperimentDescriptor> deserializeExperimentDescriptors(String rawJson) {
		List<TenantExperimentDescriptor> parsed = objectMapper.readValue(rawJson, EXPERIMENT_DESCRIPTOR_LIST_TYPE);
		return parsed == null ? List.of() : List.copyOf(parsed);
	}

	String serializePayloadMap(@Nullable Map<String, String> payloadMap) {
		if (payloadMap == null || payloadMap.isEmpty()) {
			return "{}";
		}
		return objectMapper.writeValueAsString(new LinkedHashMap<>(payloadMap));
	}

	Map<String, String> deserializePayloadMap(@Nullable String rawPayloadJson) {
		if (rawPayloadJson == null || rawPayloadJson.isBlank() || "{}".equals(rawPayloadJson.trim())) {
			return Map.of();
		}
		try {
			Map<String, String> parsedMap = objectMapper.readValue(rawPayloadJson, STRING_MAP_TYPE);
			return parsedMap == null ? Map.of() : Map.copyOf(parsedMap);
		} catch (RuntimeException ignored) {
			return Map.of();
		}
	}

	UxAnalyticsViews.TenantAbExperimentView toCustomExperimentView(TenantAbExperimentEntity experimentEntity) {
		return new UxAnalyticsViews.TenantAbExperimentView(
			experimentEntity.getId(),
			experimentEntity.getTenantId(),
			experimentEntity.getExperimentKey(),
			experimentEntity.getName(),
			experimentEntity.getHypothesis(),
			experimentEntity.getTargetRoute(),
			experimentEntity.getPrimaryConversionTrackId(),
			experimentEntity.getControlVariant(),
			experimentEntity.getTreatmentVariant(),
			experimentEntity.getRolloutPercentage(),
			experimentEntity.getStatus(),
			"TENANT_CUSTOM",
			experimentEntity.getExpiresAt(),
			deserializePayloadMap(experimentEntity.getControlPayloadJson()),
			deserializePayloadMap(experimentEntity.getTreatmentPayloadJson()),
			experimentEntity.getCreatedBy(),
			experimentEntity.getUpdatedBy(),
			experimentEntity.getCreatedAt(),
			experimentEntity.getUpdatedAt(),
			experimentEntity.getVersion()
		);
	}

	UxAnalyticsViews.TenantAbExperimentView toBuiltinCatalogExperimentView(
		UUID tenantId,
		FeatureFlagDefinition flagDefinition,
		Optional<ExperimentRolloutOverrideEntity> rolloutOverride,
		int defaultRolloutPercentage,
		Instant currentInstant
	) {
		int rolloutPercentage = rolloutOverride
			.map(ExperimentRolloutOverrideEntity::getRolloutPercentage)
			.orElse(defaultRolloutPercentage);
		String rolloutStatus = rolloutOverride
			.map(ExperimentRolloutOverrideEntity::getStatus)
			.orElse(ExperimentRolloutOverrideEntity.STATUS_RUNNING);
		String updatedBy = rolloutOverride.map(ExperimentRolloutOverrideEntity::getUpdatedBy).orElse("system-config");
		Instant updatedAt = rolloutOverride.map(ExperimentRolloutOverrideEntity::getUpdatedAt).orElse(currentInstant);
		long version = rolloutOverride.map(ExperimentRolloutOverrideEntity::getVersion).orElse(0L);
		UUID deterministicCatalogId = UUID.nameUUIDFromBytes(
			(tenantId + ":" + flagDefinition.key()).getBytes(StandardCharsets.UTF_8)
		);
		String hypothesis = flagDefinition.description().isBlank()
			? "대시보드 정산 인사이트 배너·빠른 작업 카드 노출에 따른 전환율 비교"
			: flagDefinition.description();
		return new UxAnalyticsViews.TenantAbExperimentView(
			deterministicCatalogId,
			tenantId,
			flagDefinition.key(),
			"대시보드 정산 인사이트 레이아웃 기본 실험",
			hypothesis,
			"/",
			"ab-treatment-recon-cta",
			flagDefinition.disabledVariant(),
			flagDefinition.enabledVariant(),
			rolloutPercentage,
			rolloutStatus,
			"BUILTIN_CATALOG",
			flagDefinition.expiresAt(),
			Map.of(),
			Map.of(),
			"system-config",
			updatedBy,
			rolloutOverride.map(ExperimentRolloutOverrideEntity::getCreatedAt).orElse(currentInstant),
			updatedAt,
			version
		);
	}

	static String normalizeTargetRoute(@Nullable String rawTargetRoute) {
		return (rawTargetRoute == null || rawTargetRoute.isBlank()) ? "/" : rawTargetRoute.trim();
	}

	static String normalizeVariantName(@Nullable String rawVariantName, String fallbackVariant) {
		return (rawVariantName == null || rawVariantName.isBlank())
			? fallbackVariant
			: rawVariantName.trim().toLowerCase(Locale.ROOT);
	}

	static String normalizeActorLabel(@Nullable String rawActorLabel) {
		return (rawActorLabel == null || rawActorLabel.isBlank()) ? "tenant-admin" : rawActorLabel.trim();
	}

	static String extractLifecycleReason(
		UxAnalyticsViews.@Nullable ExperimentLifecycleRequest lifecycleRequest,
		String defaultReason
	) {
		if (lifecycleRequest != null && lifecycleRequest.reason() != null && !lifecycleRequest.reason().isBlank()) {
			return lifecycleRequest.reason().trim();
		}
		return defaultReason;
	}
}
