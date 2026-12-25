// ---
// title: settlebook-api/feature/infra/OpenFeatureConfig
// description: 'Spring Boot 컨텍스트에 도메인 격리된 CNCF OpenFeature Provider · AuditTelemetryHook · Client 빈을 조립하는 설정 클래스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] OpenFeatureAPI 전역 싱글턴에 프로바이더를 한 곳에서 안전하게 바인딩하고 Micrometer 메트릭 훅을
//   Spring 의존성 주입 생명주기에 통합해 애플리케이션 전역에서 동일한 표준 Client를 사용해야 한다.
// [동작] AuditTelemetryHook, ProgrammableOpenFeatureProvider, 도메인("settlebook-api") 바인딩 OpenFeature Client를
//   Spring Bean으로 생성한다.
// [확인] OpenFeatureOopTest, OpenApiContractSnapshotTest 및 SettlebookApiApplicationTests로 검증한다.
// [한계] 다중 컨텍스트 테스트에서 도메인 충돌을 피하기 위해 OpenFeatureAPI.setProviderAndWait(domain, provider)를 사용한다.

package com.settlebook.api.feature.infra;

import com.settlebook.api.feature.application.FeatureFlagService;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.OpenFeatureAPI;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenFeatureConfig {

	public static final String SETTLEBOOK_DOMAIN = "settlebook-api";

	@Bean
	public AuditTelemetryHook auditTelemetryHook(ObjectProvider<MeterRegistry> meterRegistryProvider) {
		return new AuditTelemetryHook(meterRegistryProvider.getIfAvailable());
	}

	@Bean
	public ProgrammableOpenFeatureProvider programmableOpenFeatureProvider(
		FeatureProperties properties,
		AuditTelemetryHook auditTelemetryHook
	) {
		return new ProgrammableOpenFeatureProvider(properties, auditTelemetryHook);
	}

	@Bean
	public Client openFeatureClient(ProgrammableOpenFeatureProvider provider) {
		OpenFeatureAPI api = OpenFeatureAPI.getInstance();
		api.setProviderAndWait(SETTLEBOOK_DOMAIN, provider);
		return api.getClient(SETTLEBOOK_DOMAIN);
	}

	public static FeatureFlagService standaloneService(FeatureProperties properties) {
		return standaloneService(properties, new AuditTelemetryHook());
	}

	public static FeatureFlagService standaloneService(
		FeatureProperties properties,
		AuditTelemetryHook auditHook
	) {
		ProgrammableOpenFeatureProvider provider = new ProgrammableOpenFeatureProvider(properties, auditHook);
		String isolatedDomain = "settlebook-standalone:" + UUID.randomUUID();
		OpenFeatureAPI api = OpenFeatureAPI.getInstance();
		api.setProviderAndWait(isolatedDomain, provider);
		Client client = api.getClient(isolatedDomain);
		return new FeatureFlagService(properties, provider, client);
	}
}
