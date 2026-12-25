// ---
// title: settlebook-api/analytics/infra/persistence/VisitorIdentityLinkEntity
// description: '익명 방문자 식별자(anonymous_visitor_id)와 로그인 인증 사용자(user_id)의 테넌트별 신원 연결 불변 JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 로그인 전 공개 유입(acquisition_touches)과 로그인 후 테넌트 사용자 행동을 결합해 유입->로그인 전환율을
//   계산하려면 익명 방문자 ID와 인증 사용자 ID의 테넌트 격리 매핑이 필요하다.
// [동작] AssignedIdEntity<UUID>와 @Immutable을 상속·선언하고 (tenant_id, anonymous_visitor_id, user_id)
//   유니크 제약 아래 최초 신원 연결 시점을 불변 기록한다.
// [확인] AcquisitionAttributionIntegrationTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 다중 브라우저 간 교차 기기 신원 통합은 쿠키·핑거프린팅 금지 정책에 따라 수행하지 않는다.

package com.settlebook.api.analytics.infra.persistence;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.Immutable;

@Getter
@ToString
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Immutable
@Entity
@Table(name = "visitor_identity_links")
public class VisitorIdentityLinkEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "anonymous_visitor_id", nullable = false, updatable = false, length = 64)
	private String anonymousVisitorId;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "session_family_id", nullable = false, updatable = false)
	private UUID sessionFamilyId;

	@Column(name = "linked_at", nullable = false, updatable = false)
	private Instant linkedAt;

	public VisitorIdentityLinkEntity(
		UUID id,
		UUID tenantId,
		String anonymousVisitorId,
		UUID userId,
		UUID sessionFamilyId,
		Instant linkedAt
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.anonymousVisitorId = Objects.requireNonNull(anonymousVisitorId, "anonymousVisitorId must not be null");
		this.userId = Objects.requireNonNull(userId, "userId must not be null");
		this.sessionFamilyId = Objects.requireNonNull(sessionFamilyId, "sessionFamilyId must not be null");
		this.linkedAt = Objects.requireNonNull(linkedAt, "linkedAt must not be null");
	}
}
