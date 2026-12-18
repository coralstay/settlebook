// ---
// title: settlebook-api/feature/FeatureFlagService
// description: '실행 환경·전역 오버라이드·역할·테넌트별 기능 권한을 결정론적 우선순위로 계산하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-17'
// ---
// [왜] 백엔드 컨트롤러 가드와 프론트엔드 화면 조립이 동일한 단일 정본 규칙으로 유저·테넌트별 기능을 판정해야 한다.
// [동작] 환경 기본값(prod/dev) → 전역 overrides → roleEntitlements → tenantEntitlements 순으로 합산해
//   CapabilitiesView를 생성하고, requireEnabled()로 미허용 접근 시 FeatureDisabledException을 던진다.
// [확인] FeatureFlagServiceTest 단위·MockMvc 슬라이스 테스트로 검증한다.
// [한계] 설정 변경 반영은 애플리케이션 재기동 또는 설정 리로드 주기를 따른다.

package com.settlebook.api.feature;

import com.settlebook.api.kernel.ContractGuards;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class FeatureFlagService {

	public record CapabilitiesView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String environment,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String role,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Boolean> features,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> releaseFlags
	) {
		public CapabilitiesView {
			ContractGuards.requireNonBlank(environment, "environment");
			if (tenantId != null && tenantId.isBlank()) {
				throw new IllegalArgumentException("tenantId must not be blank when present");
			}
			ContractGuards.requireNonBlank(role, "role");
			features = ContractGuards.immutableMap(features, "features", false);
			releaseFlags = ContractGuards.immutableList(releaseFlags, "releaseFlags");
			for (String flag : releaseFlags) {
				ContractGuards.requireNonBlank(flag, "releaseFlags[]");
			}
		}
	}

	private final FeatureProperties properties;

	public boolean isProduction() {
		String env = properties.environment().toLowerCase();
		return "prod".equals(env) || "production".equals(env);
	}

	public CapabilitiesView resolveFor(UUID tenantId, String role) {
		boolean prod = isProduction();
		Map<String, Boolean> resolved = new LinkedHashMap<>();
		for (FeatureKey item : FeatureKey.values()) {
			resolved.put(item.key(), prod ? item.defaultProd() : item.defaultDev());
		}

		applyMap(resolved, properties.overrides());
		if (role != null && !role.isBlank()) {
			applyMap(resolved, properties.roleEntitlements().get(role));
		}
		if (tenantId != null) {
			applyMap(resolved, properties.tenantEntitlements().get(tenantId.toString()));
		}

		List<String> releaseFlags = Arrays.stream(FeatureKey.values())
			.filter(item -> item.category() == FeatureKey.Category.RELEASE)
			.map(FeatureKey::key)
			.toList();

		return new CapabilitiesView(
			properties.environment(),
			tenantId == null ? null : tenantId.toString(),
			role == null ? "ANONYMOUS" : role,
			resolved,
			releaseFlags
		);
	}

	public boolean isEnabled(@NonNull FeatureKey featureKey, @Nullable UUID tenantId, @Nullable String role) {
		return Boolean.TRUE.equals(resolveFor(tenantId, role).features().get(featureKey.key()));
	}

	public void requireEnabled(@NonNull FeatureKey featureKey, @Nullable UUID tenantId, @Nullable String role) {
		if (!isEnabled(featureKey, tenantId, role)) {
			throw new FeatureDisabledException(featureKey);
		}
	}

	public String extractRole(Authentication authentication) {
		if (authentication == null || authentication.getAuthorities() == null) {
			return "ANONYMOUS";
		}
		for (GrantedAuthority authority : authentication.getAuthorities()) {
			String value = authority.getAuthority();
			if (value != null && !value.isBlank()) {
				return value.startsWith("ROLE_") ? value.substring(5) : value;
			}
		}
		return "ANONYMOUS";
	}

	private static void applyMap(Map<String, Boolean> target, Map<String, Boolean> updates) {
		if (updates == null || updates.isEmpty()) {
			return;
		}
		for (Map.Entry<String, Boolean> entry : updates.entrySet()) {
			if (entry.getValue() == null) {
				continue;
			}
			FeatureKey.fromKey(entry.getKey()).ifPresent(key -> target.put(key.key(), entry.getValue()));
		}
	}
}
