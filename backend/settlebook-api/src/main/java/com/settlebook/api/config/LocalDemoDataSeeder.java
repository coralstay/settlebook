package com.settlebook.api.config;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.service.TenantRuleService;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Seeds a realistic demo franchise tenant, stores, RBAC users, webhook secrets, and initial rule version
 * strictly under the 'dev' Spring profile (disabled in production and automated tests).
 */
@Component
@Profile("dev")
public class LocalDemoDataSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(LocalDemoDataSeeder.class);

	private final TenantRepository tenantRepository;
	private final StoreRepository storeRepository;
	private final UserRepository userRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final TenantRuleService tenantRuleService;
	private final TenantTransactionExecutor tenantTx;
	private final PasswordEncoder passwordEncoder;

	public LocalDemoDataSeeder(
		TenantRepository tenantRepository,
		StoreRepository storeRepository,
		UserRepository userRepository,
		TenantWebhookSecretRepository secretRepository,
		TenantRuleService tenantRuleService,
		TenantTransactionExecutor tenantTx,
		PasswordEncoder passwordEncoder
	) {
		this.tenantRepository = tenantRepository;
		this.storeRepository = storeRepository;
		this.userRepository = userRepository;
		this.secretRepository = secretRepository;
		this.tenantRuleService = tenantRuleService;
		this.tenantTx = tenantTx;
		this.passwordEncoder = passwordEncoder;
	}

	@Override
	public void run(ApplicationArguments args) {
		if (tenantRepository.findByCode("CHICKEN_KING").isPresent()) {
			return;
		}
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "CHICKEN_KING", "치킨킹 프랜차이즈 본사", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> {
			storeRepository.saveAndFlush(new StoreEntity(
				UUID.randomUUID(), tenantId, "CK-GANGNAM", "치킨킹 강남직영점", "120-81-00001", "ACTIVE", now, now
			));
			storeRepository.saveAndFlush(new StoreEntity(
				UUID.randomUUID(), tenantId, "CK-HONGDAE", "치킨킹 홍대점", "120-81-00002", "ACTIVE", now, now
			));
		});

		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, "admin@settlebook.dev",
			passwordEncoder.encode("Settlebook!2026"), "TENANT_ADMIN", true, now, now
		));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, "viewer@settlebook.dev",
			passwordEncoder.encode("Settlebook!2026"), "FINANCE_VIEWER", true, now, now
		));

		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", "dev-baemin-hmac-secret", true, now
		));
		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "COUPANG_EATS_SIM", "dev-coupang-hmac-secret", true, now
		));

		SettlementRuleSpec defaultRule = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				true,
				List.of(new SettlementRuleSpec.RoyaltyTier(30_000_000L, 300)),
				400
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), defaultRule, "admin@settlebook.dev");
		log.info("Seeded local dev tenant CHICKEN_KING (tenantId={})", tenantId);
	}
}
