package com.settlebook.api.ingestion;

import java.util.List;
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
				n -> n.platformCode().toUpperCase(),
				Function.identity()
			));
	}

	public DeliveryPlatformNormalizer resolve(String platformCode) {
		DeliveryPlatformNormalizer normalizer = normalizers.get(platformCode.toUpperCase());
		if (normalizer == null) {
			throw new IllegalArgumentException("No delivery normalizer registered for platform: " + platformCode);
		}
		return normalizer;
	}
}
