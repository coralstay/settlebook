// ---
// title: settlebook-api/analytics/infra/persistence/AcquisitionTouchJpaRepository
// description: 'acquisition_touches 추가 전용 유입 귀속 엔티티 저장 Spring Data JPA 리포지토리'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 공개 유입 이벤트 적재는 단건 JPA INSERT 경로로 수행해 도메인 경계와 행 수준 보안(RLS)을 일관되게 강제해야 한다.
// [동작] AcquisitionTouchEntity의 저장과 조회를 제공하는 Spring Data JPA 인터페이스를 정의한다.
// [확인] AcquisitionAttributionIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 채널별 퍼널 집계 쿼리는 AcquisitionRepository의 jOOQ 읽기 어댑터에 위임한다.

package com.settlebook.api.analytics.infra.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AcquisitionTouchJpaRepository extends JpaRepository<AcquisitionTouchEntity, UUID> {
}
