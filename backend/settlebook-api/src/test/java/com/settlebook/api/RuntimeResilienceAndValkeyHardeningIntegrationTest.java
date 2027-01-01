// ---
// title: settlebook-api/test/RuntimeResilienceAndValkeyHardeningIntegrationTest
// description: 'Valkey 회로 개방 무효화 복구, 재기동 0->1 오염 차단, 오염 페이로드 자가 치유, 실 Valkey 8 사설 CA TLS 신뢰, 빈 URI Fail-Open, 마감 월 500건 무절단·재개방 우회 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2027-01-01'
// ---
// [왜] 1라운드 무맥락 비정상 경로 파괴에서 재현된 중앙 Valkey 무효화 유실(최대 1,035초 구데이터),
//   Valkey 재기동 세대 0->1 오염, 오염 JSON 무한 미스 루프, 사설 CA TLS 실패, 빈 URI 기동 크래시,
//   마감 월 500행 침묵 절단·재개방 우회, ERP FORCED_OPEN 미인식을 실제 PostgreSQL 18 + Valkey 8 컨테이너로 봉쇄 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18 + Valkey 8(평문 + 사설 CA TLS) 컨테이너로 7대 비정상 경로 붕괴 시나리오의
//   수정 후 불변식 유지를 종단간 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests '*RuntimeResilienceAndValkeyHardeningIntegrationTest*'로 검증한다.
// [한계] Google Cloud Memorystore 다중 샤드 CLUSTER 실네트워크 토폴로지 전환은 단위·Terraform 테스트로 보완한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.caching.application.CachingTelemetry;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CacheInvalidationSignal;
import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheLookupResult.CacheHitLayer;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import com.settlebook.api.caching.infra.CacheVersionRepository;
import com.settlebook.api.caching.infra.CachingConfig;
import com.settlebook.api.caching.infra.CaffeineLocalCacheStore;
import com.settlebook.api.caching.infra.NoOpSharedKeyValueCacheAdapter;
import com.settlebook.api.caching.infra.ValkeySharedKeyValueCacheAdapter;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.reconciliation.application.ClosedMonthSummaryService;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.reconciliation.application.SettlementReportService.DailySettlementView;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.infra.ErpVoucherGateway;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RuntimeResilienceAndValkeyHardeningIntegrationTest {

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private TenantTransactionExecutor tenantTransactionExecutor;

	@Autowired
	private CacheVersionRepository cacheVersionRepository;

	@Autowired
	private AccountingPeriodService accountingPeriodService;

	@Autowired
	private SettlementReportService settlementReportService;

	@Autowired
	private ClosedMonthSummaryService closedMonthSummaryService;

	@Autowired
	private TwoTierCacheService twoTierCacheService;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private ErpVoucherGateway erpVoucherGateway;

	@Autowired
	private CircuitBreaker erpCircuitBreaker;

	@Test
	void centralValkeyRecoversDeferredInvalidationBlocksRestartCollisionAndSelfHealsCorruptedPayload() throws Exception {
		try (GenericContainer<?> valkey = new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
			.withExposedPorts(6379)) {
			valkey.start();
			String valkeyUri = "redis://" + valkey.getHost() + ":" + valkey.getMappedPort(6379);
			UUID tenantId = seedTenant("VK_HARDEN_" + UUID.randomUUID().toString().substring(0, 6));

			try (ValkeySharedKeyValueCacheAdapter realAdapter =
				new ValkeySharedKeyValueCacheAdapter(valkeyUri, 200L, "sb:test:harden")) {
				AtomicBoolean simulateOutage = new AtomicBoolean(false);
				SharedKeyValueCachePort outageInjectablePort = new OutageInjectableCachePort(realAdapter, simulateOutage);
				TwoTierCacheService cacheService = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"pod-a",
						new CaffeineLocalCacheStore(new SimpleMeterRegistry()),
						outageInjectablePort,
						cacheVersionRepository,
						tenantTransactionExecutor,
						new SimpleMeterRegistry(),
						Clock.systemUTC()
					),
					new CachingTelemetry.CachingOptions(2_000L, 2_000L, 0.0d, 1_200L)
				);

				// --- Part A: Lost invalidation during Valkey outage must reconcile on recovery ---
				AtomicReference<String> dbState = new AtomicReference<>("v1-before-outage");
				assertThat(cacheService.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "versions-top100",
					() -> Optional.of(dbState.get()), s -> s, s -> s
				).value()).isEqualTo("v1-before-outage");
				assertThat(cacheService.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "versions-top100",
					() -> Optional.of("should-not-hit-db"), s -> s, s -> s
				).hitLayer()).isEqualTo(CacheHitLayer.L4B_VALKEY);

				simulateOutage.set(true);
				dbState.set("v2-mutated-during-outage");
				cacheService.invalidateNamespaceAfterCommit(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId);
				simulateOutage.set(false);

				CacheLookupResult<String> postRecovery = cacheService.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "versions-top100",
					() -> Optional.of(dbState.get()), s -> s, s -> s
				);
				assertThat(postRecovery.value()).isEqualTo("v2-mutated-during-outage");
				assertThat(postRecovery.hitLayer()).isEqualTo(CacheHitLayer.L6_DATABASE);

				// --- Part B: Corrupted payload in Valkey self-heals on first miss instead of looping forever ---
				UUID healTenantId = seedTenant("VK_HEAL_" + UUID.randomUUID().toString().substring(0, 6));
				String healStorageKey = CacheKeyPolicy.toClusterSlotHashTaggedKey(
					CacheKeyPolicy.buildTenantScopedKey(CacheNamespace.RULE_VERSION_SNAPSHOT, healTenantId, "heal-key"),
					healTenantId
				);
				realAdapter.put(healStorageKey, "{corrupted-json", Duration.ofMinutes(5));
				AtomicInteger healDbLoads = new AtomicInteger(0);
				CacheLookupResult<String> healedFirst = cacheService.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, healTenantId, "heal-key",
					() -> {
						healDbLoads.incrementAndGet();
						return Optional.of("valid-healed-value");
					},
					value -> "OK:" + value,
					raw -> {
						if (!raw.startsWith("OK:")) {
							throw new IllegalArgumentException("Corrupted schema");
						}
						return raw.substring(3);
					}
				);
				assertThat(healedFirst.value()).isEqualTo("valid-healed-value");
				assertThat(healDbLoads.get()).isEqualTo(1);
				// Second read hits healed Valkey entry with 0 additional DB loads
				CacheLookupResult<String> healedSecond = cacheService.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, healTenantId, "heal-key",
					() -> {
						healDbLoads.incrementAndGet();
						return Optional.of("should-not-reload");
					},
					value -> "OK:" + value,
					raw -> raw.substring(3)
				);
				assertThat(healedSecond.hitLayer()).isEqualTo(CacheHitLayer.L4B_VALKEY);
				assertThat(healedSecond.value()).isEqualTo("valid-healed-value");
				assertThat(healDbLoads.get()).isEqualTo(1);

				// --- Part C: Valkey FLUSHALL restart (gen -> 0) during in-flight load cannot poison active generation ---
				TwoTierCacheService podB = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"pod-b",
						new CaffeineLocalCacheStore(new SimpleMeterRegistry()),
						realAdapter,
						cacheVersionRepository,
						tenantTransactionExecutor,
						new SimpleMeterRegistry(),
						Clock.systemUTC()
					),
					new CachingTelemetry.CachingOptions(2_000L, 2_000L, 0.0d, 1_200L)
				);
				UUID restartTenantId = seedTenant("VK_RST_" + UUID.randomUUID().toString().substring(0, 6));
				podB.invalidateNamespaceAfterCommit(CacheNamespace.RULE_VERSION_SNAPSHOT, restartTenantId);

				CountDownLatch loaderEntered = new CountDownLatch(1);
				CountDownLatch releaseLoader = new CountDownLatch(1);
				try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
					Future<CacheLookupResult<String>> staleFlight = executor.submit(() -> podB.getOrLoad(
						CacheNamespace.RULE_VERSION_SNAPSHOT, restartTenantId, "versions-top100",
						() -> {
							loaderEntered.countDown();
							try {
								releaseLoader.await(5, TimeUnit.SECONDS);
							} catch (InterruptedException interrupted) {
								Thread.currentThread().interrupt();
							}
							return Optional.of("stale-v1-before-restart");
						},
						s -> s, s -> s
					));
					assertThat(loaderEntered.await(5, TimeUnit.SECONDS)).isTrue();
					valkey.execInContainer("valkey-cli", "FLUSHALL");
					releaseLoader.countDown();
					staleFlight.get(5, TimeUnit.SECONDS);
				}

				podB.invalidateNamespaceAfterCommit(CacheNamespace.RULE_VERSION_SNAPSHOT, restartTenantId);
				CacheLookupResult<String> afterRestartRead = podB.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, restartTenantId, "versions-top100",
					() -> Optional.of("fresh-v2-after-restart"), s -> s, s -> s
				);
				assertThat(afterRestartRead.value()).isEqualTo("fresh-v2-after-restart");

				// --- Part D (BREAK-05): Multi-instance Valkey outage split-brain healing via durable cache_versions floor ---
				UUID splitBrainTenantId = seedTenant("VK_SPLIT_" + UUID.randomUUID().toString().substring(0, 6));
				TwoTierCacheService podASplit = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"pod-a-split",
						new CaffeineLocalCacheStore(new SimpleMeterRegistry()),
						outageInjectablePort,
						cacheVersionRepository,
						tenantTransactionExecutor,
						new SimpleMeterRegistry(),
						Clock.systemUTC()
					),
					new CachingTelemetry.CachingOptions(0L, 2_000L, 0.0d, 1_200L)
				);
				TwoTierCacheService podBSplit = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"pod-b-split",
						new CaffeineLocalCacheStore(new SimpleMeterRegistry()),
						realAdapter,
						cacheVersionRepository,
						tenantTransactionExecutor,
						new SimpleMeterRegistry(),
						Clock.systemUTC()
					),
					new CachingTelemetry.CachingOptions(0L, 2_000L, 0.0d, 1_200L)
				);
				AtomicReference<String> splitDbValue = new AtomicReference<>("rule-v1-before-split");
				assertThat(podASplit.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, splitBrainTenantId, "active-rule",
					() -> Optional.of(splitDbValue.get()), s -> s, s -> s
				).value()).isEqualTo("rule-v1-before-split");
				assertThat(podBSplit.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, splitBrainTenantId, "active-rule",
					() -> Optional.of("should-hit-valkey"), s -> s, s -> s
				).hitLayer()).isEqualTo(CacheHitLayer.L4B_VALKEY);

				// Valkey drops during pod-a mutation; pod-a increments PostgreSQL cache_versions inside tenant TX,
				// while Valkey generation advance fails and stays only in pod-a memory (pod-b has zero pending floor).
				simulateOutage.set(true);
				splitDbValue.set("rule-v2-after-outage-split");
				long durableEpoch = tenantTransactionExecutor.executeAsTenant(
					splitBrainTenantId,
					() -> podASplit.bumpNamespaceEpochInActiveTransaction(
						CacheNamespace.RULE_VERSION_SNAPSHOT, splitBrainTenantId
					)
				);
				assertThat(durableEpoch).isGreaterThanOrEqualTo(1L);
				podASplit.evictNamespaceImmediately(CacheNamespace.RULE_VERSION_SNAPSHOT, splitBrainTenantId, durableEpoch);
				simulateOutage.set(false);

				// pod-b MUST detect PostgreSQL durable epoch floor (1) > Valkey generation (0), advance Valkey, and return v2!
				CacheLookupResult<String> podBAfterOutage = podBSplit.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, splitBrainTenantId, "active-rule",
					() -> Optional.of(splitDbValue.get()), s -> s, s -> s
				);
				assertThat(podBAfterOutage.value()).isEqualTo("rule-v2-after-outage-split");
				assertThat(podBAfterOutage.hitLayer()).isEqualTo(CacheHitLayer.L6_DATABASE);
			}
		}
	}

	@Test
	void closedMonthSummaryDoesNotTruncateBeyond500RowsAndBypassesConcurrentReopen() {
		twoTierCacheService.clearAllLocalCachesForTesting();
		UUID tenantId = seedTenant("CLOSED_558_" + UUID.randomUUID().toString().substring(0, 6));
		UUID adminUserId = seedAdminUser(tenantId, "closed558-" + UUID.randomUUID().toString().substring(0, 6) + "@settlebook.dev");
		List<UUID> storeIds = new ArrayList<>();
		for (int storeIndex = 1; storeIndex <= 6; storeIndex++) {
			UUID storeId = UUID.randomUUID();
			storeIds.add(storeId);
			String storeCode = "ST-0" + storeIndex;
			String storeName = "Store " + storeIndex;
			String bizRegNo = "120-81-0000" + storeIndex;
			Instant now = Instant.now();
			tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
				new StoreEntity(storeId, tenantId, storeCode, storeName, bizRegNo, "ACTIVE", now, now)
			));
		}

		// Seed 6 stores * 3 platforms * 31 days = 558 rows in 2026-01 (exceeds legacy LIMIT 500)
		List<String> platforms = List.of("BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM");
		tenantTransactionExecutor.runAsTenant(tenantId, () -> {
			for (int day = 1; day <= 31; day++) {
				LocalDate businessDate = LocalDate.of(2026, 1, day);
				for (UUID storeId : storeIds) {
					for (String platform : platforms) {
						jdbcTemplate.update(
							"INSERT INTO daily_store_settlements ("
								+ "id, tenant_id, store_id, business_date, platform_code, order_count, cancelled_count, "
								+ "gross_sales_krw, platform_fee_krw, royalty_fee_krw, delivery_fee_krw, "
								+ "coupon_hq_krw, coupon_store_krw, vat_amount_krw, net_settlement_krw, updated_at"
								+ ") VALUES (?, ?, ?, ?, ?, 1, 0, 10000, 500, 300, 0, 0, 0, 909, 8291, now())",
							UUID.randomUUID(), tenantId, storeId, businessDate, platform
						);
					}
				}
			}
		});

		accountingPeriodService.closePeriod(
			tenantId, adminUserId, "admin@settlebook.dev", "TENANT_ADMIN",
			LocalDate.of(2026, 1, 31), "close jan 2026"
		);

		UUID sixthStoreId = storeIds.get(5);
		List<DailySettlementView> directRows = settlementReportService.listDailyStoreSettlements(
			tenantId, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2), sixthStoreId, null
		);
		CacheLookupResult<List<DailySettlementView>> cachedLookup = closedMonthSummaryService
			.listDailySettlementsWithCaching(
				tenantId, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2), sixthStoreId, null
			);

		assertThat(directRows).hasSize(6);
		assertThat(cachedLookup.value()).hasSize(6);
		assertThat(cachedLookup.value()).containsExactlyElementsOf(directRows);

		CacheLookupResult<List<DailySettlementView>> secondLookup = closedMonthSummaryService
			.listDailySettlementsWithCaching(
				tenantId, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2), sixthStoreId, null
			);
		assertThat(secondLookup.hitLayer()).isEqualTo(CacheHitLayer.L4A_CAFFEINE);
		assertThat(secondLookup.value()).hasSize(6);

		accountingPeriodService.reopenPeriod(
			tenantId, adminUserId, "admin@settlebook.dev", "TENANT_ADMIN",
			null, "reopen jan 2026", null
		);
		CacheLookupResult<List<DailySettlementView>> afterReopen = closedMonthSummaryService
			.listDailySettlementsWithCaching(
				tenantId, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2), sixthStoreId, null
			);
		assertThat(afterReopen.hitLayer()).isEqualTo(CacheHitLayer.BYPASS_OPEN_FINANCIAL);
		assertThat(afterReopen.value()).hasSize(6);
	}

	@Test
	void realValkey8PrivateCaTlsTrustsConfiguredPemAndBlankUriFailsOpenSafely() throws Exception {
		// 1. Blank URI with provider=valkey must fall back to NoOp instead of crashing Spring Bean creation
		CachingConfig config = new CachingConfig();
		SharedKeyValueCachePort fallbackPort = config.sharedKeyValueCachePort(
			"valkey", "   ", 50L, "sb:inv", false, ""
		);
		assertThat(fallbackPort).isInstanceOf(NoOpSharedKeyValueCacheAdapter.class);
		assertThat(fallbackPort.isEnabled()).isFalse();

		// 2. Real Valkey 8 TLS container signed by private self-signed CA (not in default JVM cacerts)
		Path tempDir = Files.createTempDirectory("sb-valkey-ca-");
		Path keystorePath = tempDir.resolve("server.p12");
		Path certPemPath = tempDir.resolve("server.crt");
		try {
			runKeytool(
				"-genkeypair", "-alias", "valkey", "-keyalg", "RSA", "-keysize", "2048",
				"-validity", "2", "-storetype", "PKCS12",
				"-keystore", keystorePath.toString(), "-storepass", "changeit",
				"-dname", "CN=memorystore-internal-valkey"
			);
			runKeytool(
				"-exportcert", "-rfc", "-alias", "valkey",
				"-keystore", keystorePath.toString(), "-storepass", "changeit",
				"-file", certPemPath.toString()
			);
			String privateCaPem = Files.readString(certPemPath, StandardCharsets.UTF_8);
			String privateKeyPem = exportPrivateKeyPem(keystorePath, "valkey", "changeit");

			try (GenericContainer<?> tlsValkey = new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
				.withExposedPorts(6379)
				.withCopyToContainer(Transferable.of(privateCaPem, 0644), "/tmp/valkey.crt")
				.withCopyToContainer(Transferable.of(privateKeyPem, 0644), "/tmp/valkey.key")
				.withCommand(
					"valkey-server",
					"--port", "0",
					"--tls-port", "6379",
					"--tls-cert-file", "/tmp/valkey.crt",
					"--tls-key-file", "/tmp/valkey.key",
					"--tls-auth-clients", "no"
				)) {
				tlsValkey.start();
				String redissUri = "rediss://" + tlsValkey.getHost() + ":" + tlsValkey.getMappedPort(6379);

				// Without private CA PEM: default JVM cacerts MUST reject handshake -> fail-open unhealthy
				try (ValkeySharedKeyValueCacheAdapter withoutCa = new ValkeySharedKeyValueCacheAdapter(
					redissUri, 400L, "sb:inv", false, null
				)) {
					assertThat(withoutCa.isHealthy()).isFalse();
				}

				// With private CA PEM: TLS handshake succeeds over private IP (SslVerifyMode.CA)
				try (ValkeySharedKeyValueCacheAdapter withPrivateCa = new ValkeySharedKeyValueCacheAdapter(
					redissUri, 400L, "sb:inv", false, privateCaPem
				)) {
					assertThat(withPrivateCa.isHealthy()).isTrue();
					withPrivateCa.put("sb:v1:tls:probe", "tls-ok", Duration.ofMinutes(1));
					assertThat(withPrivateCa.get("sb:v1:tls:probe")).contains("tls-ok");
					assertThat(withPrivateCa.tryAdvanceGeneration("sb:v1:gen:tls:{probe}", 1L)).hasValue(1L);
				}
			}
		} finally {
			Files.deleteIfExists(keystorePath);
			Files.deleteIfExists(certPemPath);
			Files.deleteIfExists(tempDir);
		}
	}

	@Test
	void erpVoucherGatewayTreatsForcedOpenAsCircuitOpen() {
		try {
			erpCircuitBreaker.transitionToForcedOpenState();
			assertThat(erpVoucherGateway.isCircuitOpen()).isTrue();
		} finally {
			erpCircuitBreaker.reset();
		}
		assertThat(erpVoucherGateway.isCircuitOpen()).isFalse();
	}

	private static String exportPrivateKeyPem(Path keystorePath, String alias, String password) throws Exception {
		KeyStore keyStore = KeyStore.getInstance("PKCS12");
		try (InputStream stream = Files.newInputStream(keystorePath)) {
			keyStore.load(stream, password.toCharArray());
		}
		Key privateKey = keyStore.getKey(alias, password.toCharArray());
		String encoded = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
			.encodeToString(privateKey.getEncoded());
		return "-----BEGIN PRIVATE KEY-----\n" + encoded + "\n-----END PRIVATE KEY-----\n";
	}

	private static void runKeytool(String... arguments) throws Exception {
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
		command.addAll(List.of(arguments));
		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		process.getInputStream().transferTo(output);
		assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
		assertThat(process.exitValue())
			.withFailMessage("keytool failed: %s", output.toString(StandardCharsets.UTF_8))
			.isEqualTo(0);
	}

	private UUID seedTenant(String tenantCode) {
		UUID tenantId = UUID.randomUUID();
		Instant now = Instant.now();
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, tenantCode, "ACTIVE", now, now));
		return tenantId;
	}

	private UUID seedAdminUser(UUID tenantId, String email) {
		UUID userId = UUID.randomUUID();
		Instant now = Instant.now();
		userRepository.saveAndFlush(new UserEntity(
			userId, tenantId, email, passwordEncoder.encode("Hardening!2026"), "TENANT_ADMIN", true, now, now
		));
		return userId;
	}

	private static final class OutageInjectableCachePort implements SharedKeyValueCachePort {
		private final SharedKeyValueCachePort delegate;
		private final AtomicBoolean outageActive;

		private OutageInjectableCachePort(SharedKeyValueCachePort delegate, AtomicBoolean outageActive) {
			this.delegate = delegate;
			this.outageActive = outageActive;
		}

		@Override
		public String providerName() {
			return delegate.providerName();
		}

		@Override
		public boolean isEnabled() {
			return delegate.isEnabled();
		}

		@Override
		public boolean isHealthy() {
			return !outageActive.get() && delegate.isHealthy();
		}

		@Override
		public Optional<String> get(String cacheKey) {
			if (outageActive.get()) {
				throw new IllegalStateException("Injected Valkey outage");
			}
			return delegate.get(cacheKey);
		}

		@Override
		public Map<String, String> getBatch(List<String> cacheKeys) {
			if (outageActive.get()) {
				throw new IllegalStateException("Injected Valkey outage");
			}
			return delegate.getBatch(cacheKeys);
		}

		@Override
		public void put(String cacheKey, String serializedValue, Duration ttl) {
			if (!outageActive.get()) {
				delegate.put(cacheKey, serializedValue, ttl);
			}
		}

		@Override
		public void putIfGenerationMatches(
			String generationKey, long expectedGeneration, String cacheKey, String serializedValue, Duration ttl
		) {
			if (!outageActive.get()) {
				delegate.putIfGenerationMatches(generationKey, expectedGeneration, cacheKey, serializedValue, ttl);
			}
		}

		@Override
		public void delete(String cacheKey) {
			if (!outageActive.get()) {
				delegate.delete(cacheKey);
			}
		}

		@Override
		public long currentGeneration(String generationKey) {
			if (outageActive.get()) {
				throw new IllegalStateException("Injected Valkey outage");
			}
			return delegate.currentGeneration(generationKey);
		}

		@Override
		public OptionalLong tryAdvanceGeneration(String generationKey, long minimumGeneration) {
			if (outageActive.get()) {
				return OptionalLong.empty();
			}
			return delegate.tryAdvanceGeneration(generationKey, minimumGeneration);
		}

		@Override
		public void publishInvalidationKey(CacheInvalidationSignal signal) {
			if (!outageActive.get()) {
				delegate.publishInvalidationKey(signal);
			}
		}

		@Override
		public void subscribeInvalidations(Consumer<CacheInvalidationSignal> listener) {
			delegate.subscribeInvalidations(listener);
		}
	}
}
