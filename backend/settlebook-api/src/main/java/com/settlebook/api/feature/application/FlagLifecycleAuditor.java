// ---
// title: settlebook-api/feature/application/FlagLifecycleAuditor
// description: '임시 피처 플래그(RELEASE · EXPERIMENT)의 소유자 누락과 만료일 초과를 지속적 통합에서 차단하는 수명 감사기'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 정식 출시 또는 실험 종료 뒤에도 제거되지 않은 임시 플래그는 좀비 분기와 기술 부채를 만든다.
//   소유자와 만료일 불변식을 빌드 시점 단위 테스트에서 강제해 만료 플래그 방치를 원천 차단한다.
// [동작] audit(definitions, referenceDate)이 소유자 공백, 임시 플래그 만료일 누락, 기준일 초과 만료를 검사해
//   불변 FlagAuditViolation 목록을 반환한다.
// [확인] OpenFeatureOopTest에서 기본 카탈로그 무위반 및 3종 위반 탐지를 단언한다.
// [한계] 실제 운영 트래픽에서의 잔존 호출 여부는 AuditTelemetryHook의 Micrometer 카운터·로그로 병행 확인한다.

package com.settlebook.api.feature.application;

import com.settlebook.api.feature.domain.FeatureFlagDefinition;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class FlagLifecycleAuditor {

	public record FlagAuditViolation(String flagKey, String code, String message) {
	}

	public List<FlagAuditViolation> audit(Collection<FeatureFlagDefinition> definitions, LocalDate referenceDate) {
		LocalDate today = referenceDate == null ? LocalDate.now(ZoneOffset.UTC) : referenceDate;
		List<FlagAuditViolation> violations = new ArrayList<>();
		for (FeatureFlagDefinition def : definitions) {
			if (def.owner().isBlank()) {
				violations.add(new FlagAuditViolation(
					def.key(),
					"FLAG_MISSING_OWNER",
					"플래그 '" + def.key() + "'에 책임 소유자(owner)가 지정되지 않았습니다."
				));
			}
			if (def.category().requiresExpiration()) {
				if (def.expiresAt() == null) {
					violations.add(new FlagAuditViolation(
						def.key(),
						"TEMP_FLAG_MISSING_EXPIRATION",
						"임시 플래그 '" + def.key() + "'(" + def.category() + ")는 반드시 만료일(expiresAt)을 선언해야 합니다."
					));
				} else if (def.expiresAt().isBefore(today)) {
					violations.add(new FlagAuditViolation(
						def.key(),
						"TEMP_FLAG_EXPIRED",
						"임시 플래그 '" + def.key() + "'의 만료일(" + def.expiresAt()
							+ ")이 기준일(" + today + ")을 초과했습니다."
					));
				}
			}
		}
		return List.copyOf(violations);
	}
}
