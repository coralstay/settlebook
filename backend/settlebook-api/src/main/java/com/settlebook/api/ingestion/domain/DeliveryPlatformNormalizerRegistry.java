// ---
// title: settlebook-api/ingestion/domain/DeliveryPlatformNormalizerRegistry
// description: '플랫폼 코드 대문자 기준으로 배달 웹훅 정규화 어댑터 구현체를 조회하는 레지스트리'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 플랫폼 분기문 없이 스프링 빈으로 등록된 모든 정규화 어댑터를 안전하게 탐색해야 한다.
// [동작] 기동 시 DeliveryPlatformNormalizer 빈 목록을 대문자 플랫폼 코드 불변 맵으로 색인하고,
//   미등록 플랫폼 요청 시 IllegalArgumentException으로 즉시 실패한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 동일 플랫폼 코드로 어댑터가 중복 등록되면 기동 시점 예외가 발생하며 동적 런타임 등록은 지원하지 않는다.

package com.settlebook.api.ingestion.domain;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class DeliveryPlatformNormalizerRegistry {

	private final Map<String, DeliveryPlatformNormalizer> normalizers;

	public DeliveryPlatformNormalizerRegistry(List<DeliveryPlatformNormalizer> implementations) {
		this.normalizers = implementations.stream()
			.collect(Collectors.toUnmodifiableMap(
				n -> n.platformCode().toUpperCase(Locale.ROOT),
				Function.identity()
			));
	}

	public DeliveryPlatformNormalizer resolve(String platformCode) {
		DeliveryPlatformNormalizer normalizer = normalizers.get(platformCode.toUpperCase(Locale.ROOT));
		if (normalizer == null) {
			throw new IllegalArgumentException("No delivery normalizer registered for platform: " + platformCode);
		}
		return normalizer;
	}
}
