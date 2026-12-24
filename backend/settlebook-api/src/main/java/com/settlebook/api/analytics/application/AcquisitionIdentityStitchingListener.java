// ---
// title: settlebook-api/analytics/application/AcquisitionIdentityStitchingListener
// description: 'UserAuthenticatedEvent를 구독해 익명 방문자와 로그인 사용자를 느슨하게 신원 연결하는 모듈 경계 이벤트 리스너'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 인증(security) 컨텍스트가 분석(analytics) 컨텍스트에 직접 의존하지 않으면서도 로그인 직후
//   익명 방문자 ID(X-Settlebook-Visitor)와 테넌트 사용자 ID를 자동 연결해야 한다(ADR-0005).
// [동작] Spring @EventListener로 UserAuthenticatedEvent를 수신해 AcquisitionService.stitchAuthenticatedVisitor()를
//   호출하며, 분석 계층의 일시 오류가 로그인 자체를 실패시키지 않도록 예외를 경고 로그로 흡수한다.
// [확인] AcquisitionAttributionIntegrationTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 단일 프로세스 인프로세스 이벤트 기반 최선 노력(best-effort) 신원 연결이다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.kernel.event.UserAuthenticatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AcquisitionIdentityStitchingListener {

	private final AcquisitionService acquisitionService;

	@EventListener
	public void onUserAuthenticated(UserAuthenticatedEvent authenticatedEvent) {
		if (authenticatedEvent.tenantId() == null || authenticatedEvent.anonymousVisitorId() == null) {
			return;
		}
		try {
			acquisitionService.stitchAuthenticatedVisitor(authenticatedEvent);
		} catch (RuntimeException stitchingFailure) {
			log.warn(
				"Best-effort acquisition identity stitching skipped for tenantId={} userId={}: {}",
				authenticatedEvent.tenantId(),
				authenticatedEvent.userId(),
				stitchingFailure.getMessage()
			);
		}
	}
}
