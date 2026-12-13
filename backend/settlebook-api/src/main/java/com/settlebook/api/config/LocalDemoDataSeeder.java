// ---
// title: settlebook-api/config/LocalDemoDataSeeder
// description: 'dev 프로필 기동 시 시연용 테넌트·매장·계정·웹훅 비밀키·초기 정산 규칙을 적재하는 시더'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 로컬 개발 및 웹 콘솔 시연 시 수동 데이터베이스 입력 없이 곧바로 로그인·웹훅 수신·정산 규칙
//   미리보기를 실행할 수 있는 기본 프랜차이즈 데이터 세트가 필요하다.
// [동작] @Profile({"dev", "demo"})에서만 ApplicationRunner로 실행되며, 코드가 CHICKEN_KING인 테넌트가 이미 있으면
//   즉시 종료해 멱등성을 지킨다. 없으면 테넌트 1건, 행 수준 보안 트랜잭션(TenantTransactionExecutor)
//   내부에 매장 2건(CK-GANGNAM, CK-HONGDAE), 역할별 사용자 2명(TENANT_ADMIN, FINANCE_VIEWER), 배달 플랫폼
//   시뮬레이터 웹훅 비밀키 2건(BAEMIN_SIM, COUPANG_EATS_SIM), 그리고 누진 로열티 정책이 포함된 초기 정산
//   규칙 버전 1을 생성한다.
// [확인] 로컬 전체 스택 실기동(SPRING_PROFILES_ACTIVE=dev + docker compose up -d, 2026-12-13)으로
//   CHICKEN_KING 시드 생성·로그인·웹훅 서명 검증·3자 대사(MATCHED, 0원) 및 ArchitectureBoundaryTest 통과를 확인함.
// [한계] 시연 편의를 위해 기본 비밀번호(Settlebook!2026)와 웹훅 비밀키가 코드에 평문 상수로 포함되어
//   있으므로 dev·demo 시연 프로필에서만 활성화하고 실고객 prod 프로필에서는 비활성화한다. 이미 CHICKEN_KING 테넌트가 존재하면 하위
//   매장·계정·규칙의 부분 누락 여부는 재검사하지 않고 건너뛴다.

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
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seeds a realistic demo franchise tenant, stores, RBAC users, webhook secrets, and initial rule version
 * strictly under the 'dev' Spring profile (disabled in production and automated tests).
 */
@Component
@Profile({"dev", "demo"})
public class LocalDemoDataSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(LocalDemoDataSeeder.class);

	private final TenantRepository tenantRepository;
	private final StoreRepository storeRepository;
	private final UserRepository userRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final TenantRuleService tenantRuleService;
	private final TenantTransactionExecutor tenantTx;
	private final PasswordEncoder passwordEncoder;
	private final JdbcTemplate jdbcTemplate;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	public LocalDemoDataSeeder(
		TenantRepository tenantRepository,
		StoreRepository storeRepository,
		UserRepository userRepository,
		TenantWebhookSecretRepository secretRepository,
		TenantRuleService tenantRuleService,
		TenantTransactionExecutor tenantTx,
		PasswordEncoder passwordEncoder,
		JdbcTemplate jdbcTemplate,
		PlatformTransactionManager transactionManager,
		Clock clock
	) {
		this.tenantRepository = tenantRepository;
		this.storeRepository = storeRepository;
		this.userRepository = userRepository;
		this.secretRepository = secretRepository;
		this.tenantRuleService = tenantRuleService;
		this.tenantTx = tenantTx;
		this.passwordEncoder = passwordEncoder;
		this.jdbcTemplate = jdbcTemplate;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	@Override
	public void run(ApplicationArguments args) {
		try {
			UUID seededTenantId = seedCoreTenantEntities();
			if (seededTenantId == null) {
				return;
			}
			seedDemoStores(seededTenantId);
			tenantRuleService.createNewVersion(
				seededTenantId,
				Instant.parse("2026-01-01T00:00:00Z"),
				defaultDemoRuleSpec(),
				"admin@settlebook.dev"
			);
			log.info("Seeded local dev tenant CHICKEN_KING (tenantId={})", seededTenantId);
		} catch (DataIntegrityViolationException ex) {
			log.info("Demo tenant CHICKEN_KING already seeded concurrently by another replica: {}", ex.getMostSpecificCause().getMessage());
		}
	}

	private UUID seedCoreTenantEntities() {
		return transactionTemplate.execute(status -> {
			jdbcTemplate.queryForObject(
				"SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
				Object.class,
				"settlebook-demo-seed:CHICKEN_KING"
			);
			if (tenantRepository.findByCode("CHICKEN_KING").isPresent()) {
				return null;
			}
			Instant now = clock.instant();
			UUID tenantId = UUID.randomUUID();
			tenantRepository.saveAndFlush(new TenantEntity(tenantId, "CHICKEN_KING", "치킨킹 프랜차이즈 본사", "ACTIVE", now, now));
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
			return tenantId;
		});
	}

	private void seedDemoStores(UUID tenantId) {
		Instant now = clock.instant();
		tenantTx.runAsTenant(tenantId, () -> {
			storeRepository.saveAndFlush(new StoreEntity(
				UUID.randomUUID(), tenantId, "CK-GANGNAM", "치킨킹 강남직영점", "120-81-00001", "ACTIVE", now, now
			));
			storeRepository.saveAndFlush(new StoreEntity(
				UUID.randomUUID(), tenantId, "CK-HONGDAE", "치킨킹 홍대점", "120-81-00002", "ACTIVE", now, now
			));
		});
	}

	private static SettlementRuleSpec defaultDemoRuleSpec() {
		return new SettlementRuleSpec(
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
	}
}
