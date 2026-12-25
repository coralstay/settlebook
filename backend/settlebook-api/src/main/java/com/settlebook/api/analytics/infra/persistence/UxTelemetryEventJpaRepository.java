// ---
// title: settlebook-api/analytics/infra/persistence/UxTelemetryEventJpaRepository
// description: '불변 UX 텔레메트리 이벤트의 단건·배치 영속화를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] DDD+JPA+jOOQ 경계 원칙에 따라 단건·배치 쓰기는 Spring Data JPA 저장소로 캡슐화하고,
//   집계 조회는 별도 jOOQ 리포지토리 어댑터(UxAnalyticsRepository)로 분리해야 한다.
// [동작] UxTelemetryEventEntity의 기본 JPA INSERT 연산(save/saveAll)을 제공한다.
// [확인] ArchitectureBoundaryTest 및 UxAnalyticsIntegrationTest로 검증한다.
// [한계] UPDATE·DELETE 호출은 Flyway V13 불변 트리거와 settlebook_app 최소 권한에 의해 데이터베이스에서 차단된다.

package com.settlebook.api.analytics.infra.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UxTelemetryEventJpaRepository extends JpaRepository<UxTelemetryEventEntity, UUID> {
}
