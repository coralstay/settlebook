// ---
// title: settlebook-api/feature/FeatureProperties
// description: 'settlebook.features.* 환경·리비전·전역 오버라이드·역할별·테넌트별 기능 권한 및 실험 비율 설정 바인딩 모델'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-19'
// ---
// [왜] 단일 수동 배포 산출물 위에서 코드 수정 없이 환경 변수(K_REVISION 포함)나 설정 오버라이드만으로
//   운영·개발 노출, 테넌트·역할별 맞춤 기능, A/B 실험 비율(0~100%)을 안전하게 제어해야 한다.
// [동작] @ConfigurationProperties(prefix = "settlebook.features")로 환경명, 런타임 리비전, 전역 오버라이드,
//   역할별·테넌트별 권한 맵, 실험 비율 맵(0~100% 범위 검증)을 null-safe 불변 컬렉션으로 바인딩한다.
// [확인] FeatureFlagServiceTest, OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실시간 데이터베이스 기반 콘솔 토글은 추후 테넌트 설정 테이블 확장 시 병합 계층으로 추가한다.

package com.settlebook.api.feature;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "settlebook.features")
public record FeatureProperties(
	String environment,
	Map<String, Boolean> overrides,
	Map<String, Map<String, Boolean>> roleEntitlements,
	Map<String, Map<String, Boolean>> tenantEntitlements,
	String revision,
	Map<String, Integer> experimentRollouts
) {
	@ConstructorBinding
	public FeatureProperties {
		environment = (environment == null || environment.isBlank()) ? "prod" : environment.trim();
		overrides = overrides == null ? Map.of() : Map.copyOf(overrides);
		roleEntitlements = roleEntitlements == null ? Map.of() : Map.copyOf(roleEntitlements);
		tenantEntitlements = tenantEntitlements == null ? Map.of() : Map.copyOf(tenantEntitlements);
		String normalizedRevision = (revision == null || revision.isBlank()) ? "local" : revision.trim();
		if (normalizedRevision.length() > 128) {
			normalizedRevision = normalizedRevision.substring(0, 128);
		}
		revision = normalizedRevision;
		if (experimentRollouts == null || experimentRollouts.isEmpty()) {
			experimentRollouts = Map.of();
		} else {
			Map<String, Integer> validated = new LinkedHashMap<>();
			for (Map.Entry<String, Integer> entry : experimentRollouts.entrySet()) {
				if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
					continue;
				}
				int pct = entry.getValue();
				if (pct < 0 || pct > 100) {
					throw new IllegalArgumentException(
						"experimentRollouts percentage must be between 0 and 100 for key=" + entry.getKey()
					);
				}
				validated.put(entry.getKey().trim().toLowerCase(Locale.ROOT), pct);
			}
			experimentRollouts = Map.copyOf(validated);
		}
	}

	public FeatureProperties(
		String environment,
		Map<String, Boolean> overrides,
		Map<String, Map<String, Boolean>> roleEntitlements,
		Map<String, Map<String, Boolean>> tenantEntitlements
	) {
		this(environment, overrides, roleEntitlements, tenantEntitlements, "local", Map.of());
	}
}
