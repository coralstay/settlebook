// ---
// title: settlebook-api/test/ModularMonolithDomainEventTest
// description: 'ADR-0005 순수 커널 도메인 이벤트(UserAuthenticatedEvent·TenantOnboardedEvent) 불변식 및 로그인·온보딩 커밋 후 이벤트 발행 검증 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 인증·테넌트 관리 컨텍스트가 분석·실험 컨텍스트와 직접 결합하지 않고 도메인 이벤트를 통해 안전하게
//   신원 연결 및 초기 구성을 연동하려면 이벤트 불변식과 실제 커밋 후 발행 동작을 자동 테스트로 보증해야 한다.
// [동작] 단위 테스트로 필수 인자 누락 차단을 검증하고, Testcontainers PostgreSQL 18 통합 테스트에서
//   테넌트 온보딩과 로그인 성공 시 TenantOnboardedEvent와 UserAuthenticatedEvent가 정확히 발행되는지 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests com.settlebook.api.ModularMonolithDomainEventTest
// [한계] 인프로세스 이벤트 리스너 비동기 처리 및 익명 방문자 신원 연결 로직 자체는 2단계에서 추가 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.admin.application.AdminViews;
import com.settlebook.api.admin.application.TenantOnboardingService;
import com.settlebook.api.kernel.event.TenantOnboardedEvent;
import com.settlebook.api.kernel.event.UserAuthenticatedEvent;
import com.settlebook.api.security.application.AuthService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;

@Import({TestcontainersConfiguration.class, ModularMonolithDomainEventTest.CapturingEventListenerConfig.class})
@SpringBootTest
class ModularMonolithDomainEventTest {

	@Autowired
	private TenantOnboardingService tenantOnboardingService;

	@Autowired
	private AuthService authService;

	@Autowired
	private CapturingDomainEventListener capturingDomainEventListener;

	@BeforeEach
	void clearCapturedEvents() {
		capturingDomainEventListener.clear();
	}

	@Test
	void enforcesPureDomainEventInvariants() {
		UUID sampleUserId = UUID.randomUUID();
		UUID sampleTenantId = UUID.randomUUID();
		UUID sampleFamilyId = UUID.randomUUID();
		Instant occurredAt = Instant.parse("2026-12-22T08:00:00Z");

		UserAuthenticatedEvent superAdminEvent = new UserAuthenticatedEvent(
			sampleUserId, null, "SUPER_ADMIN", sampleFamilyId, false, occurredAt
		);
		assertThat(superAdminEvent.tenantId()).isNull();

		assertThatThrownBy(() -> new UserAuthenticatedEvent(
			null, sampleTenantId, "TENANT_ADMIN", sampleFamilyId, false, occurredAt
		)).isInstanceOf(NullPointerException.class);
		assertThatThrownBy(() -> new UserAuthenticatedEvent(
			sampleUserId, sampleTenantId, "  ", sampleFamilyId, false, occurredAt
		)).isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> new TenantOnboardedEvent(
			sampleTenantId, "  ", "Tenant Name", sampleUserId, "asia-northeast3", occurredAt
		)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void publishesTenantOnboardedAndUserAuthenticatedEventsAfterCommit() {
		String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
		String tenantCode = "EVT_TENANT_" + uniqueSuffix;
		String adminEmail = "evt-admin-" + uniqueSuffix.toLowerCase() + "@settlebook.dev";
		String rawPassword = "EventBus!2026#Safe";

		AdminViews.OnboardTenantResponse onboardedTenant = tenantOnboardingService.onboardTenant(
			new TenantOnboardingService.OnboardTenantCommand(
				tenantCode,
				"이벤트 테스트 테넌트",
				adminEmail,
				rawPassword,
				"EVT-STORE-1",
				"이벤트 1호점",
				"123-45-67890"
			)
		);

		assertThat(capturingDomainEventListener.onboardedEvents())
			.anySatisfy(onboardedEvent -> {
				assertThat(onboardedEvent.tenantId()).isEqualTo(onboardedTenant.tenantId());
				assertThat(onboardedEvent.tenantCode()).isEqualTo(tenantCode);
				assertThat(onboardedEvent.initialAdminUserId()).isEqualTo(onboardedTenant.adminUserId());
				assertThat(onboardedEvent.dataResidencyRegion()).isEqualTo(onboardedTenant.dataResidencyRegion());
			});

		authService.login(adminEmail, rawPassword);

		assertThat(capturingDomainEventListener.authenticatedEvents())
			.anySatisfy(authenticatedEvent -> {
				assertThat(authenticatedEvent.userId()).isEqualTo(onboardedTenant.adminUserId());
				assertThat(authenticatedEvent.tenantId()).isEqualTo(onboardedTenant.tenantId());
				assertThat(authenticatedEvent.role()).isEqualTo("TENANT_ADMIN");
				assertThat(authenticatedEvent.usedMultiFactorAuth()).isFalse();
			});
	}

	@TestConfiguration
	static class CapturingEventListenerConfig {

		@Bean
		CapturingDomainEventListener capturingDomainEventListener() {
			return new CapturingDomainEventListener();
		}
	}

	static class CapturingDomainEventListener {

		private final List<TenantOnboardedEvent> onboardedEvents = new CopyOnWriteArrayList<>();
		private final List<UserAuthenticatedEvent> authenticatedEvents = new CopyOnWriteArrayList<>();

		@EventListener
		public void onTenantOnboarded(TenantOnboardedEvent event) {
			onboardedEvents.add(event);
		}

		@EventListener
		public void onUserAuthenticated(UserAuthenticatedEvent event) {
			authenticatedEvents.add(event);
		}

		List<TenantOnboardedEvent> onboardedEvents() {
			return List.copyOf(onboardedEvents);
		}

		List<UserAuthenticatedEvent> authenticatedEvents() {
			return List.copyOf(authenticatedEvents);
		}

		void clear() {
			onboardedEvents.clear();
			authenticatedEvents.clear();
		}
	}
}
