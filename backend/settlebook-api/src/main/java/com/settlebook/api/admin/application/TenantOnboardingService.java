// ---
// title: settlebook-api/admin/application/TenantOnboardingService
// description: 'SUPER_ADMIN 전용 B2B 신규 고객사 원자 온보딩(테넌트·초기 관리자·선택 매장·암호화 웹훅 비밀키 3종·기본 정산 규칙 v1·감사 로그) 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] B2B SaaS 납품 직전 수준에서 신규 프랜차이즈 고객사를 수동 SQL 없이 단일 API로 안전하게 프로비저닝하되,
//   테넌트·초기 TENANT_ADMIN·AES-256-GCM 웹훅 비밀키·초기 정산 규칙 v1·감사 기록이 모두 성공하거나 전부 롤백되어야 한다.
// [동작] 입력 검증(테넌트 코드·이메일·KISA 비밀번호 규칙·선택 매장) 후 BCrypt 해싱과 3종 난수 키 생성을 DB 락 밖에서
//   수행하고, 신규 tenantId의 단일 RLS 트랜잭션 + 자문 락 안에서 모든 엔티티와 기본 규칙 v1·TENANT_ONBOARDED 감사를 원자 커밋한다.
// [확인] ComplianceHardeningIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 평문 웹훅 비밀키 3종은 온보딩 응답에서 1회만 반환되며 이후 재조회할 수 없고, 분실 시 비밀키 회전 API로 재발급해야 한다.

package com.settlebook.api.admin.application;

import com.settlebook.api.audit.application.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.event.TenantOnboardedEvent;
import com.settlebook.api.security.application.WebhookSecretCipher;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Atomic B2B customer tenant provisioning service restricted to {@code SUPER_ADMIN}.
 */
@Service
public class TenantOnboardingService {

	private static final Pattern TENANT_CODE_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{2,63}$");
	private static final List<String> DEFAULT_PLATFORMS = List.of("BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM");

	private final TenantRepository tenantRepository;
	private final StoreRepository storeRepository;
	private final UserRepository userRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final TenantSettlementRuleRepository ruleRepository;
	private final SecurityAuditService securityAuditService;
	private final TenantTransactionExecutor tenantTx;
	private final PasswordEncoder passwordEncoder;
	private final WebhookSecretCipher webhookSecretCipher;
	private final ObjectMapper objectMapper;
	private final ApplicationEventPublisher domainEventPublisher;
	private final Clock clock;
	private final String dataResidencyRegion;

	public TenantOnboardingService(
		TenantRepository tenantRepository,
		StoreRepository storeRepository,
		UserRepository userRepository,
		TenantWebhookSecretRepository secretRepository,
		TenantSettlementRuleRepository ruleRepository,
		SecurityAuditService securityAuditService,
		TenantTransactionExecutor tenantTx,
		PasswordEncoder passwordEncoder,
		WebhookSecretCipher webhookSecretCipher,
		ObjectMapper objectMapper,
		ApplicationEventPublisher domainEventPublisher,
		Clock clock,
		@Value("${settlebook.compliance.data-residency-region:asia-northeast3}") String dataResidencyRegion
	) {
		this.tenantRepository = tenantRepository;
		this.storeRepository = storeRepository;
		this.userRepository = userRepository;
		this.secretRepository = secretRepository;
		this.ruleRepository = ruleRepository;
		this.securityAuditService = securityAuditService;
		this.tenantTx = tenantTx;
		this.passwordEncoder = passwordEncoder;
		this.webhookSecretCipher = webhookSecretCipher;
		this.objectMapper = objectMapper;
		this.domainEventPublisher = domainEventPublisher;
		this.clock = clock;
		this.dataResidencyRegion = (dataResidencyRegion == null || dataResidencyRegion.isBlank())
			? "asia-northeast3"
			: dataResidencyRegion.trim();
	}

	public AdminViews.OnboardTenantResponse onboardTenant(@NonNull OnboardTenantCommand command) {
		PreparedOnboardingContext onboardingContext = prepareOnboardingContext(command);
		UUID newTenantId = UUID.randomUUID();
		UUID adminUserId = UUID.randomUUID();
		Instant now = clock.instant();

		AdminViews.OnboardTenantResponse onboardingResponse = tenantTx.executeAsTenant(
			newTenantId,
			() -> persistProvisionedTenant(newTenantId, adminUserId, onboardingContext, now)
		);

		domainEventPublisher.publishEvent(new TenantOnboardedEvent(
			onboardingResponse.tenantId(),
			onboardingResponse.tenantCode(),
			onboardingResponse.tenantName(),
			onboardingResponse.adminUserId(),
			onboardingResponse.dataResidencyRegion(),
			now
		));
		return onboardingResponse;
	}

	private PreparedOnboardingContext prepareOnboardingContext(OnboardTenantCommand command) {
		String normalizedTenantCode = normalizeTenantCode(command.tenantCode());
		String cleanTenantName = ContractGuards.requireMaxLength(command.tenantName().trim(), 200, "tenantName");
		String normalizedAdminEmail = AdminSecretMasker.normalizeAndValidateEmail(command.adminEmail());
		AdminSecretMasker.validateStrongPassword(command.adminPassword(), normalizedAdminEmail);

		OptionalStoreSpec storeSpec = parseOptionalStore(
			command.initialStoreCode(),
			command.initialStoreName(),
			command.initialBusinessRegistrationNo()
		);
		String hashedPassword = passwordEncoder.encode(command.adminPassword());
		List<PreparedSecret> preparedSecrets = generateDefaultWebhookSecrets();
		String defaultRuleJson = serializeDefaultRuleSpec();
		return new PreparedOnboardingContext(
			normalizedTenantCode, cleanTenantName, normalizedAdminEmail, hashedPassword,
			storeSpec, preparedSecrets, defaultRuleJson
		);
	}

	private List<PreparedSecret> generateDefaultWebhookSecrets() {
		List<PreparedSecret> preparedSecrets = new ArrayList<>(DEFAULT_PLATFORMS.size());
		for (String platform : DEFAULT_PLATFORMS) {
			String rawSecret = AdminSecretMasker.generateHexSecret();
			preparedSecrets.add(new PreparedSecret(
				platform,
				rawSecret,
				AdminSecretMasker.maskSecret(rawSecret),
				webhookSecretCipher.encrypt(rawSecret)
			));
		}
		return List.copyOf(preparedSecrets);
	}

	private AdminViews.OnboardTenantResponse persistProvisionedTenant(
		UUID newTenantId,
		UUID adminUserId,
		PreparedOnboardingContext context,
		Instant now
	) {
		tenantTx.acquireAdvisoryXactLock("tenant-onboard:" + context.tenantCode());
		if (tenantRepository.findByCode(context.tenantCode()).isPresent()) {
			throw new IllegalStateException("Tenant code already exists: " + context.tenantCode());
		}
		if (userRepository.findByEmailIgnoreCase(context.adminEmail()).isPresent()) {
			throw new IllegalStateException("Admin email is not available");
		}

		TenantEntity tenant = tenantRepository.saveAndFlush(new TenantEntity(
			newTenantId, context.tenantCode(), context.tenantName(), "ACTIVE", now, now
		));
		UserEntity admin = userRepository.saveAndFlush(new UserEntity(
			adminUserId, newTenantId, context.adminEmail(), context.hashedPassword(), "TENANT_ADMIN", true, now, now
		));
		UUID createdStoreId = persistOptionalInitialStore(newTenantId, context.storeSpec(), now);
		List<AdminViews.ProvisionedWebhookSecretView> secretViews =
			persistProvisionedSecrets(newTenantId, context.preparedSecrets(), now);
		persistDefaultSettlementRule(newTenantId, context.defaultRuleJson(), context.adminEmail(), now);
		recordOnboardingAudit(newTenantId, context);

		return new AdminViews.OnboardTenantResponse(
			tenant.getId(), tenant.getCode(), tenant.getName(), tenant.getStatus(),
			admin.getId(), admin.getEmail(), createdStoreId, 1, dataResidencyRegion,
			secretViews, OffsetDateTime.ofInstant(now, ZoneOffset.UTC)
		);
	}

	private @Nullable UUID persistOptionalInitialStore(
		UUID newTenantId,
		@Nullable OptionalStoreSpec storeSpec,
		Instant now
	) {
		if (storeSpec == null) {
			return null;
		}
		StoreEntity store = storeRepository.saveAndFlush(new StoreEntity(
			UUID.randomUUID(),
			newTenantId,
			storeSpec.storeCode(),
			storeSpec.name(),
			storeSpec.businessRegistrationNo(),
			"ACTIVE",
			now,
			now
		));
		return store.getId();
	}

	private List<AdminViews.ProvisionedWebhookSecretView> persistProvisionedSecrets(
		UUID newTenantId,
		List<PreparedSecret> preparedSecrets,
		Instant now
	) {
		List<AdminViews.ProvisionedWebhookSecretView> secretViews = new ArrayList<>(preparedSecrets.size());
		for (PreparedSecret secret : preparedSecrets) {
			secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
				UUID.randomUUID(), newTenantId, secret.platformCode(), secret.storedSecret(), true, now
			));
			secretViews.add(new AdminViews.ProvisionedWebhookSecretView(
				secret.platformCode(), secret.maskedSecret(), secret.rawSecret()
			));
		}
		return secretViews;
	}

	private void persistDefaultSettlementRule(
		UUID newTenantId,
		String defaultRuleJson,
		String adminEmail,
		Instant now
	) {
		Instant initialRuleEffectiveFrom = now.atZone(ZoneId.of("Asia/Seoul"))
			.toLocalDate()
			.atStartOfDay(ZoneId.of("Asia/Seoul"))
			.toInstant();
		ruleRepository.saveAndFlush(new TenantSettlementRuleEntity(
			UUID.randomUUID(), newTenantId, 1, initialRuleEffectiveFrom, defaultRuleJson, adminEmail, now
		));
	}

	private void recordOnboardingAudit(UUID newTenantId, PreparedOnboardingContext context) {
		securityAuditService.recordWithinTenantTransaction(newTenantId, AuditEventCommand.of(
			SecurityAuditService.CATEGORY_ACCESS_CONTROL,
			"TENANT_ONBOARDED",
			"TENANT",
			newTenantId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"tenantCode=" + context.tenantCode()
				+ ",adminEmail=" + SecurityAuditService.maskEmail(context.adminEmail())
				+ ",initialStore=" + (context.storeSpec() != null ? context.storeSpec().storeCode() : "NONE")
				+ ",platforms=" + DEFAULT_PLATFORMS.size()
				+ ",region=" + dataResidencyRegion
		));
	}

	private record PreparedOnboardingContext(
		String tenantCode,
		String tenantName,
		String adminEmail,
		String hashedPassword,
		@Nullable OptionalStoreSpec storeSpec,
		List<PreparedSecret> preparedSecrets,
		String defaultRuleJson
	) {
	}

	private static String normalizeTenantCode(String rawCode) {
		ContractGuards.requireNonBlank(rawCode, "tenantCode");
		String normalized = rawCode.trim().toUpperCase(Locale.ROOT);
		if (!TENANT_CODE_PATTERN.matcher(normalized).matches()) {
			throw new IllegalArgumentException(
				"Invalid tenantCode format (expected 3..64 chars of A-Z, 0-9, -, _): " + normalized
			);
		}
		return normalized;
	}

	private static @Nullable OptionalStoreSpec parseOptionalStore(
		@Nullable String storeCode,
		@Nullable String storeName,
		@Nullable String bizRegNo
	) {
		boolean anyProvided = !isBlank(storeCode) || !isBlank(storeName) || !isBlank(bizRegNo);
		if (!anyProvided) {
			return null;
		}
		if (isBlank(storeCode) || isBlank(storeName) || isBlank(bizRegNo)) {
			throw new IllegalArgumentException(
				"initialStoreCode, initialStoreName, and initialBusinessRegistrationNo must all be provided together"
			);
		}
		return new OptionalStoreSpec(
			AdminSecretMasker.normalizeAndValidateStoreCode(storeCode),
			ContractGuards.requireMaxLength(storeName.trim(), 200, "initialStoreName"),
			ContractGuards.requireMaxLength(bizRegNo.trim(), 32, "initialBusinessRegistrationNo")
		);
	}

	private static boolean isBlank(@Nullable String value) {
		return value == null || value.isBlank();
	}

	private String serializeDefaultRuleSpec() {
		SettlementRuleSpec defaultSpec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FLAT_RATE,
				300,
				0L,
				true,
				List.of(),
				0
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		try {
			return objectMapper.writeValueAsString(defaultSpec);
		} catch (JacksonException ex) {
			throw new IllegalStateException("Failed to serialize default settlement rule spec", ex);
		}
	}

	private record OptionalStoreSpec(String storeCode, String name, String businessRegistrationNo) {
	}

	private record PreparedSecret(String platformCode, String rawSecret, String maskedSecret, String storedSecret) {
	}

	public record OnboardTenantCommand(
		@NonNull String tenantCode,
		@NonNull String tenantName,
		@NonNull String adminEmail,
		@NonNull String adminPassword,
		@Nullable String initialStoreCode,
		@Nullable String initialStoreName,
		@Nullable String initialBusinessRegistrationNo
	) {
		@Override
		public String toString() {
			return "OnboardTenantCommand[tenantCode=" + tenantCode
				+ ", tenantName=" + tenantName
				+ ", adminEmail=" + adminEmail
				+ ", adminPassword=[REDACTED]]";
		}
	}
}
