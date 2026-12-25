// ---
// title: settlebook-api/ingestion/infra/config/IngestionDomainConfig
// description: '순수 도메인 DeliveryPlatformNormalizerRegistry를 플랫폼 정규화 어댑터 목록으로 조립하는 Spring 설정'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] ingestion.domain.DeliveryPlatformNormalizerRegistry에서 @Component를 제거해 도메인 순수성을 보장한다.
// [동작] 등록된 DeliveryPlatformNormalizer 구현체 목록을 주입해 DeliveryPlatformNormalizerRegistry 빈을 생성한다.
// [확인] M3EndToEndPipelineIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 동일 플랫폼 코드로 중복 등록된 정규화기는 기동 시 예외를 발생시킨다.

package com.settlebook.api.ingestion.infra.config;

import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizer;
import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizerRegistry;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class IngestionDomainConfig {

	@Bean
	DeliveryPlatformNormalizerRegistry deliveryPlatformNormalizerRegistry(
		List<DeliveryPlatformNormalizer> normalizers
	) {
		return new DeliveryPlatformNormalizerRegistry(normalizers);
	}
}
