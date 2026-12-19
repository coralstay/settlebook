// ---
// title: settlebook-api/feature/FeatureFlagService
// description: 'CNCF OpenFeature 표준 Client · ProgrammableOpenFeatureProvider · 전략 라우터로 기능 권한을 평가하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-19'
// ---
// [왜] 백엔드 컨트롤러 가드와 프론트엔드 화면 조립이 CNCF OpenFeature 단일 표준 계약을 통해
//   테넌트·역할·환경별 기능을 평가하고, 전략 패턴 라우팅과 수명 감사를 일관되게 제공해야 한다.
// [동작] 도메인 격리된 OpenFeature Client와 ProgrammableOpenFeatureProvider로 환경·오버라이드·역할·테넌트
//   권한을 평가해 CapabilitiesView를 생성하며, 전략 라우터와 FlagLifecycleAuditor를 노출한다.
// [확인] FeatureFlagServiceTest, OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 인프로세스 프로바이더 기반 설정 변경은 재기동 또는 외부 OpenFeature Provider 교체로 실시간화한다.

package com.settlebook.api.feature;

import com.settlebook.api.kernel.ContractGuards;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.MutableContext;
import dev.openfeature.sdk.OpenFeatureAPI;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

@Service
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
	private final ProgrammableOpenFeatureProvider provider;
	private final Client openFeatureClient;
	private final AuditTelemetryHook auditHook;
	private final FlagLifecycleAuditor lifecycleAuditor;

	public FeatureFlagService(FeatureProperties properties) {
		this(properties, new AuditTelemetryHook());
	}

	public FeatureFlagService(FeatureProperties properties, AuditTelemetryHook auditHook) {
		this.properties = properties;
		this.auditHook = auditHook;
		this.provider = new ProgrammableOpenFeatureProvider(properties, auditHook);
		String isolatedDomain = "settlebook-standalone:" + UUID.randomUUID();
		OpenFeatureAPI api = OpenFeatureAPI.getInstance();
		api.setProviderAndWait(isolatedDomain, this.provider);
		this.openFeatureClient = api.getClient(isolatedDomain);
		this.lifecycleAuditor = new FlagLifecycleAuditor();
	}

	@Autowired
	public FeatureFlagService(
		FeatureProperties properties,
		ProgrammableOpenFeatureProvider provider,
		Client openFeatureClient,
		AuditTelemetryHook auditHook
	) {
		this.properties = properties;
		this.provider = provider;
		this.openFeatureClient = openFeatureClient;
		this.auditHook = auditHook;
		this.lifecycleAuditor = new FlagLifecycleAuditor();
	}
	public boolean isProduction() {
		String env = properties.environment().toLowerCase(Locale.ROOT);
		return "prod".equals(env) || "production".equals(env);
	}

	public EvaluationContext buildContext(UUID tenantId, String role) {
		return buildContext(tenantId, role, Map.of());
	}

	public EvaluationContext buildContext(UUID tenantId, String role, Map<String, String> extraAttributes) {
		MutableContext ctx = new MutableContext();
		if (tenantId != null) {
			ctx.setTargetingKey(tenantId.toString());
			ctx.add("tenantId", tenantId.toString());
		}
		ctx.add("environment", properties.environment());
		ctx.add("role", role == null || role.isBlank() ? "ANONYMOUS" : role);
		if (extraAttributes != null) {
			extraAttributes.forEach(ctx::add);
		}
		return ctx;
	}

	public CapabilitiesView resolveFor(UUID tenantId, String role) {
		EvaluationContext ctx = buildContext(tenantId, role);
		Map<String, Boolean> resolved = new LinkedHashMap<>();
		for (FeatureKey item : FeatureKey.values()) {
			boolean enabled = openFeatureClient.getBooleanValue(item.key(), false, ctx);
			resolved.put(item.key(), enabled);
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
		EvaluationContext ctx = buildContext(tenantId, role);
		return openFeatureClient.getBooleanValue(featureKey.key(), false, ctx);
	}

	public FlagEvaluationDetails<Boolean> evaluateBooleanDetails(
		@NonNull String flagKey,
		@Nullable UUID tenantId,
		@Nullable String role,
		boolean defaultValue
	) {
		return openFeatureClient.getBooleanDetails(flagKey, defaultValue, buildContext(tenantId, role));
	}

	public void requireEnabled(@NonNull FeatureKey featureKey, @Nullable UUID tenantId, @Nullable String role) {
		if (!isEnabled(featureKey, tenantId, role)) {
			throw new FeatureDisabledException(featureKey);
		}
	}

	public FeatureStrategyRouter<FeatureStrategyRouter.PreviewProbePayloadStrategy> previewProbeStrategyRouter() {
		return FeatureStrategyRouter.ofString(
			openFeatureClient,
			FeatureFlagDefinition.PREVIEW_PROBE_MODE_FLAG_KEY,
			Map.of(
				"standard", new FeatureStrategyRouter.StandardPreviewProbeStrategy(),
				"detailed", new FeatureStrategyRouter.DetailedPreviewProbeStrategy()
			),
			"standard"
		);
	}

	public List<FlagLifecycleAuditor.FlagAuditViolation> auditLifecycle(LocalDate referenceDate) {
		return lifecycleAuditor.audit(provider.definitions().values(), referenceDate);
	}

	public ProgrammableOpenFeatureProvider provider() {
		return provider;
	}

	public Client openFeatureClient() {
		return openFeatureClient;
	}

	public AuditTelemetryHook auditHook() {
		return auditHook;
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
}
