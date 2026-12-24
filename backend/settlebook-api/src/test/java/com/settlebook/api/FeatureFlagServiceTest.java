// ---
// title: settlebook-api/test/FeatureFlagServiceTest
// description: '환경별 임시 출시 플래그·역할/테넌트별 영구 권한 평가·@RequiresFeature 403 차단·noindex 헤더 단위/슬라이스 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-25'
// ---
// [왜] 단일 수동 배포 산출물 위에서 외부 운영 사용자와 개발자·권한 부여 테넌트별 화면과 API 노출이
//   서버 단일 정본으로 안전하게 격리되고 미허용 직접 호출이 403으로 차단됨을 컨테이너 없이 빠르게 검증한다.
// [동작] FeatureFlagService 우선순위(prod/dev 기본 → overrides → roleEntitlements → tenantEntitlements)와
//   MockMvc standaloneSetup + FeatureGuardInterceptor + GlobalExceptionHandler의 200/403 및 X-Robots-Tag를 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests '*FeatureFlagServiceTest*' 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 Spring Security JWT 체인 결합은 OpenApiContractSnapshotTest 및 통합 테스트에서 병행 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.config.GlobalExceptionHandler;
import com.settlebook.api.feature.api.CapabilitiesController;
import com.settlebook.api.feature.domain.FeatureDisabledException;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.infra.FeatureGuardInterceptor;
import com.settlebook.api.feature.domain.FeatureKey;
import com.settlebook.api.feature.infra.FeatureProperties;
import com.settlebook.api.feature.infra.OpenFeatureConfig;
import com.settlebook.api.tenancy.domain.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class FeatureFlagServiceTest {

	@AfterEach
	void cleanupContext() {
		TenantContext.clear();
		SecurityContextHolder.clearContext();
	}

	@Test
	void evaluatesEnvironmentRoleAndTenantEntitlementPrecedenceDeterministically() {
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();

		FeatureProperties prodProps = new FeatureProperties(
			"prod",
			Map.of("dev_beta_analytics", false),
			Map.of("FINANCE_VIEWER", Map.of("chaos_simulator", false)),
			Map.of(tenantB.toString(), Map.of("dev_beta_analytics", true, "chaos_simulator", true))
		);
		FeatureFlagService prodService = OpenFeatureConfig.standaloneService(prodProps);

		// 외부 운영 기본(Tenant A, FINANCE_VIEWER): 개발 플래그 OFF + 역할 권한으로 시뮬레이터 숨김
		FeatureFlagService.CapabilitiesView viewA = prodService.resolveFor(tenantA, "FINANCE_VIEWER");
		assertThat(prodService.isProduction()).isTrue();
		assertThat(viewA.features().get("dashboard_overview")).isTrue();
		assertThat(viewA.features().get("chaos_simulator")).isFalse();
		assertThat(viewA.features().get("dev_beta_analytics")).isFalse();
		assertThat(viewA.releaseFlags()).containsExactly("dev_beta_analytics");
		assertThatThrownBy(() -> prodService.requireEnabled(FeatureKey.DEV_BETA_ANALYTICS, tenantA, "FINANCE_VIEWER"))
			.isInstanceOf(FeatureDisabledException.class);

		// 동일 운영 배포에서 Tenant B만 맞춤 권한으로 베타 분석 및 시뮬레이터 활성화
		FeatureFlagService.CapabilitiesView viewB = prodService.resolveFor(tenantB, "FINANCE_VIEWER");
		assertThat(viewB.features().get("dev_beta_analytics")).isTrue();
		assertThat(viewB.features().get("chaos_simulator")).isTrue();

		// 개발(dev) 환경에서는 임시 출시 플래그가 기본 활성화된다
		FeatureFlagService devService = OpenFeatureConfig.standaloneService(new FeatureProperties("dev", Map.of(), Map.of(), Map.of()));
		assertThat(devService.isProduction()).isFalse();
		assertThat(devService.isEnabled(FeatureKey.DEV_BETA_ANALYTICS, tenantA, "TENANT_ADMIN")).isTrue();
	}

	@Test
	void featureGuardInterceptorBlocksProdPreviewProbeWith403AndAllowsEntitledTenantAndDevWithNoindex() throws Exception {
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		var auth = new UsernamePasswordAuthenticationToken(
			"user@settlebook.dev",
			"n/a",
			List.of(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN"))
		);
		SecurityContextHolder.getContext().setAuthentication(auth);

		FeatureFlagService prodService = OpenFeatureConfig.standaloneService(new FeatureProperties(
			"prod",
			Map.of(),
			Map.of(),
			Map.of(tenantB.toString(), Map.of("dev_beta_analytics", true))
		));
		MockMvc prodMvc = MockMvcBuilders.standaloneSetup(new CapabilitiesController(prodService))
			.addInterceptors(new FeatureGuardInterceptor(prodService))
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();

		// Tenant A: capabilities 조회 200 (noindex 없음), preview-probe는 서버가 403 RFC 9457 차단
		TenantContext.set(tenantA);
		prodMvc.perform(get("/api/v1/capabilities").principal(auth))
			.andExpect(status().isOk())
			.andExpect(header().doesNotExist("X-Robots-Tag"))
			.andExpect(jsonPath("$.environment").value("prod"))
			.andExpect(jsonPath("$.features.dev_beta_analytics").value(false));

		prodMvc.perform(get("/api/v1/capabilities/preview-probe").principal(auth))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.type").value("https://settlebook.dev/problems/feature-disabled"))
			.andExpect(jsonPath("$.feature").value("dev_beta_analytics"));

		// Tenant B: 동일 운영 배포에서 권한이 부여되어 200 허용
		TenantContext.set(tenantB);
		prodMvc.perform(get("/api/v1/capabilities/preview-probe").principal(auth))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("enabled"));

		// 개발(dev) 환경에서는 X-Robots-Tag: noindex, nofollow 부착 및 preview-probe 200 허용
		FeatureFlagService devService = OpenFeatureConfig.standaloneService(new FeatureProperties("dev", Map.of(), Map.of(), Map.of()));
		MockMvc devMvc = MockMvcBuilders.standaloneSetup(new CapabilitiesController(devService))
			.addInterceptors(new FeatureGuardInterceptor(devService))
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();
		TenantContext.set(tenantA);
		devMvc.perform(get("/api/v1/capabilities/preview-probe").principal(auth))
			.andExpect(status().isOk())
			.andExpect(header().string("X-Robots-Tag", "noindex, nofollow"));
	}
}
