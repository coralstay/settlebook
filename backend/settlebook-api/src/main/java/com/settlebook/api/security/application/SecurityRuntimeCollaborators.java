// ---
// title: settlebook-api/security/application/SecurityRuntimeCollaborators
// description: '보안 응용 서비스가 공유하는 트랜잭션 실행기·시계·메트릭·감사 로그 런타임 협력자 묶음 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] SessionTokenService와 AccountSecurityService에 반복 주입되던 트랜잭션·시계·메트릭·감사 의존성을
//   응집된 단일 런타임 협력자 객체로 통합해 생성자 인자 수를 7개 이하로 낮춘다.
// [동작] TenantTransactionExecutor, TransactionTemplate, Clock, MeterRegistry, SecurityAuditService를 제공한다.
// [확인] M2SecurityAndRulesIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 시스템 수준 트랜잭션과 테넌트 격리 트랜잭션 선택 책임은 호출 서비스에 둔다.

package com.settlebook.api.security.application;

import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class SecurityRuntimeCollaborators {

	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final TransactionTemplate transactionTemplate;
	private final SecurityAuditService securityAuditService;
	private final MeterRegistry meterRegistry;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;

	public SecurityRuntimeCollaborators(
		TenantTransactionExecutor tenantTransactionExecutor,
		PlatformTransactionManager transactionManager,
		SecurityAuditService securityAuditService,
		MeterRegistry meterRegistry,
		ApplicationEventPublisher eventPublisher,
		Clock clock
	) {
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.securityAuditService = securityAuditService;
		this.meterRegistry = meterRegistry;
		this.eventPublisher = eventPublisher;
		this.clock = clock;
	}

	public TenantTransactionExecutor tenantTransactionExecutor() {
		return tenantTransactionExecutor;
	}

	public TransactionTemplate transactionTemplate() {
		return transactionTemplate;
	}

	public SecurityAuditService securityAuditService() {
		return securityAuditService;
	}

	public MeterRegistry meterRegistry() {
		return meterRegistry;
	}

	public ApplicationEventPublisher eventPublisher() {
		return eventPublisher;
	}

	public Clock clock() {
		return clock;
	}
}
