// ---
// title: settlebook-api/admin/application/AdminRuntimeContext
// description: '관리자·온보딩·컴플라이언스 서비스가 공유하는 시계·리전·리비전 런타임 설정 묶음 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] 각 관리자 서비스 생성자에 반복 주입되던 Clock, dataResidencyRegion, runtimeRevision, PasswordEncoder를
//   단일 런타임 컨텍스트로 묶어 생성자 인자 수를 7개 이하로 유지한다.
// [동작] 환경 변수 기본값을 정규화해 dataResidencyRegion("asia-northeast3"), runtimeRevision("local"),
//   Clock, PasswordEncoder를 불변 접근자로 제공한다.
// [확인] ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 런타임 환경 속성 변경은 애플리케이션 재기동 시 반영된다.

package com.settlebook.api.admin.application;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class AdminRuntimeContext {

	private final Clock clock;
	private final PasswordEncoder passwordEncoder;
	private final ApplicationEventPublisher eventPublisher;
	private final String dataResidencyRegion;
	private final String runtimeRevision;

	public AdminRuntimeContext(
		Clock clock,
		PasswordEncoder passwordEncoder,
		ApplicationEventPublisher eventPublisher,
		@Value("${settlebook.compliance.data-residency-region:asia-northeast3}") String dataResidencyRegion,
		@Value("${K_REVISION:local}") String runtimeRevision
	) {
		this.clock = clock;
		this.passwordEncoder = passwordEncoder;
		this.eventPublisher = eventPublisher;
		this.dataResidencyRegion = (dataResidencyRegion == null || dataResidencyRegion.isBlank())
			? "asia-northeast3"
			: dataResidencyRegion.trim();
		this.runtimeRevision = (runtimeRevision == null || runtimeRevision.isBlank())
			? "local"
			: runtimeRevision.trim();
	}

	public Clock clock() {
		return clock;
	}

	public PasswordEncoder passwordEncoder() {
		return passwordEncoder;
	}

	public ApplicationEventPublisher eventPublisher() {
		return eventPublisher;
	}

	public String dataResidencyRegion() {
		return dataResidencyRegion;
	}

	public String runtimeRevision() {
		return runtimeRevision;
	}
}
