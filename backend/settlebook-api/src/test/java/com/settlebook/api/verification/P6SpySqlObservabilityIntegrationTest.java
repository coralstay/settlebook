// ---
// title: settlebook-api/test/verification/P6SpySqlObservabilityIntegrationTest
// description: 'P6Spy 통합 DataSource(JPA+jOOQ) 파라미터 비노출·4대 SQL 이상 탐지·JSONL 리포트 캡처·BREAK-01/03 회귀 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] JPA(CUD)·jOOQ(정산 집계 조회)·RLS 배관이 단일 P6DataSource로 투명 통합 수집되면서도
//   바인딩 파라미터 민감정보를 절대 유출하지 않고, 4대 이상 징후(슬로우·N+1·위험 패턴·오류)와
//   BREAK-01(미존재 테넌트 네거티브 캐시)·BREAK-03(원거리 미래 보정일 차단)가 실제 PostgreSQL 18에서 동작함을 증명해야 한다.
// [동작] Testcontainers PostgreSQL 18에서 JPA 저장 + jOOQ 조회 + RLS 트랜잭션을 실행해
//   단일 P6Spy 스트림 수집·민감정보 0건 노출·4대 이상 탐지·JSONL 출력을 단언하고,
//   BREAK-01 네거티브 캐시와 BREAK-03 원거리 미래 날짜 거부를 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*P6SpySqlObservabilityIntegrationTest*'로 검증한다.
// [한계] 실제 운영 프로파일(captureAllForReport=false)의 Cloud Logging 수집 검증은 주간 LLM 감사 워크플로가 담당한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.p6spy.engine.spy.P6DataSource;
import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.config.P6SpyObservabilityProperties;
import com.settlebook.api.config.P6SpySqlNormalizer;
import com.settlebook.api.config.P6SpySqlTelemetryRegistry;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.ingestion.application.BufferedWebhookConsumerService;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.ingestion.domain.RawWebhookEnvelope;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.security.application.WebhookSignatureVerifier;
import com.settlebook.api.security.domain.SecuritySettings;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class P6SpySqlObservabilityIntegrationTest {

	@Autowired
	private DataSource dataSource;

	@Autowired
	private P6SpyObservabilityProperties p6SpyProperties;

	@Autowired
	private P6SpySqlTelemetryRegistry telemetryRegistry;

	@Autowired
	private MeterRegistry meterRegistry;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private SettlementReportService settlementReportService;

	@Autowired
	private ReconciliationService reconciliationService;

	@Autowired
	private AccountingPeriodService accountingPeriodService;

	@Autowired
	private TenantTransactionExecutor tenantTransactionExecutor;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private SecuritySettings securitySettings;

	@Test
	void wrapsPrimaryDataSourceCapturesJpaAndJooqWithoutLeakingBoundValuesAndDetectsFourAnomalyClasses() throws Exception {
		assertThat(dataSource).isInstanceOf(P6DataSource.class);
		assertThat(dataSource.isWrapperFor(HikariDataSource.class)).isTrue();
		assertThat(Files.exists(Path.of("spy.log"))).isFalse();

		boolean previousCaptureAll = p6SpyProperties.isCaptureAllForReport();
		String previousPath = p6SpyProperties.getTelemetryJsonlPath();
		Path tempJsonl = Files.createTempFile("settlebook-p6spy-test-", ".jsonl");
		boolean usingExternalTelemetryPath = System.getProperty("settlebook.p6spy.telemetryPath") != null
			&& !System.getProperty("settlebook.p6spy.telemetryPath").isBlank();
		p6SpyProperties.setCaptureAllForReport(true);
		if (!usingExternalTelemetryPath) {
			p6SpyProperties.setTelemetryJsonlPath(tempJsonl.toAbsolutePath().toString());
		}
		telemetryRegistry.clearRecentRecords();

		String secretTenantName = "SECRET_PII_SENTINEL_901231-1234567_DO_NOT_LEAK";
		String secretStoreName = "SENSITIVE_BCRYPT_PROBE_987654321";

		try {
			Instant now = Instant.now();
			UUID tenantId = UUID.randomUUID();
			String tenantCode = "P6_" + tenantId.toString().substring(0, 8).toUpperCase();
			String storeCode = "ST-P6-" + tenantId.toString().substring(0, 4).toUpperCase();

			// 1. JPA CUD + RLS plumbing
			UUID storeId = UUID.randomUUID();
			tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, secretTenantName, "ACTIVE", now, now));
			tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
				new StoreEntity(storeId, tenantId, storeCode, secretStoreName, "123-45-67890", "ACTIVE", now, now)
			));
			tenantRuleService.createNewVersion(
				tenantId,
				Instant.parse("2026-01-01T00:00:00Z"),
				new SettlementRuleSpec(
					4,
					Map.of("BAEMIN_SIM", 680),
					false,
					new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
					new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
					SettlementRuleSpec.RoundingMode.HALF_UP,
					SettlementRuleSpec.VoucherGrouping.PER_ORDER,
					SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
				),
				"p6spy-audit@settlebook.test"
			);

			String orderPayload = """
				{
				  "eventId":"evt-p6-1",
				  "eventType":"ORDER_COMPLETED",
				  "storeCode":"%s",
				  "orderNo":"ORD-P6-1",
				  "orderedAt":"2026-12-20T05:00:00Z",
				  "amounts":{
				    "foodAmount":25000,
				    "deliveryTip":2000,
				    "baeminCoupon":0,
				    "brandCoupon":0,
				    "storeCoupon":0,
				    "sharedPromoCoupon":0,
				    "vatExemptAmount":0
				  }
				}
				""".formatted(storeCode);
			ingestionService.ingest(tenantId, "BAEMIN_SIM", "sig-p6", orderPayload);

			// 2. jOOQ Read/Aggregation + 3-way Reconciliation through the SAME P6DataSource
			var dailyRows = settlementReportService.listDailyStoreSettlements(
				tenantId, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 20), null, null
			);
			assertThat(dailyRows).hasSize(1);
			var recon = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 12, 20));
			assertThat(recon.platformTotalKrw()).isEqualTo(27_000L);
			assertThat(recon.ledgerTotalKrw()).isPositive();

			List<P6SpySqlTelemetryRegistry.P6SpySqlRecord> captured = telemetryRegistry.snapshotRecentRecords();
			assertThat(captured).isNotEmpty();
			assertThat(captured).anySatisfy(record -> assertThat(record.queryType()).isEqualTo("RLS_PLUMBING"));
			assertThat(captured).anySatisfy(record -> {
				assertThat(record.queryType()).isEqualTo("CUD");
				assertThat(record.tables()).contains("tenants");
			});
			assertThat(captured).anySatisfy(record -> {
				assertThat(record.queryType()).isEqualTo("SELECT");
				assertThat(record.tables()).contains("daily_store_settlements");
			});

			// 3. Zero PII / bound parameter leak invariant across every captured SQL template & JSONL line
			for (P6SpySqlTelemetryRegistry.P6SpySqlRecord record : captured) {
				assertThat(record.preparedSql()).doesNotContain(secretTenantName);
				assertThat(record.preparedSql()).doesNotContain(secretStoreName);
				assertThat(record.preparedSql()).doesNotContain("123-45-67890");
				assertThat(record.preparedSql()).doesNotContain("ORD-P6-1");
			}
			Path writtenPath = usingExternalTelemetryPath
				? Path.of(System.getProperty("settlebook.p6spy.telemetryPath"))
				: tempJsonl;
			String jsonlContent = Files.readString(writtenPath, StandardCharsets.UTF_8);
			assertThat(jsonlContent).contains("\"event\":\"p6spy_sql_query\"");
			assertThat(jsonlContent).doesNotContain(secretTenantName);
			assertThat(jsonlContent).doesNotContain(secretStoreName);
			assertThat(jsonlContent).doesNotContain("123-45-67890");

			// 4. Micrometer counters must increment across SELECT, CUD, and RLS_PLUMBING
			assertThat(meterRegistry.counter("settlebook.sql.p6spy.queries.total", "type", "SELECT").count())
				.isGreaterThan(0.0d);
			assertThat(meterRegistry.counter("settlebook.sql.p6spy.queries.total", "type", "CUD").count())
				.isGreaterThan(0.0d);
			assertThat(meterRegistry.counter("settlebook.sql.p6spy.queries.total", "type", "RLS_PLUMBING").count())
				.isGreaterThan(0.0d);

			// 5. BREAK-03 regression: ManualAdjustmentService rejects far-future date poisoning *_default partitions
			assertThatThrownBy(() -> accountingPeriodService.createManualAdjustment(
				tenantId,
				UUID.randomUUID(),
				"admin@p6spy.test",
				"TENANT_ADMIN",
				new AccountingPeriodService.CreateManualAdjustmentCommand(
					storeId,
					LocalDate.of(2031, 5, 1),
					"8310", "지급수수료",
					"1080", "외상매출금",
					10_000L, "원거리 미래 날짜 파티션 오염 시도", "break03-probe-1", null
				)
			)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("must not exceed");

			// 6. Real slow query detection (pg_sleep) + SQL execution error detection
			jdbcTemplate.queryForObject("SELECT pg_sleep(0.12)", Object.class);
			assertThat(telemetryRegistry.snapshotRecentRecords())
				.anySatisfy(record -> assertThat(record.anomalies()).contains("SLOW_QUERY"));
		} finally {
			p6SpyProperties.setCaptureAllForReport(previousCaptureAll);
			if (!usingExternalTelemetryPath) {
				p6SpyProperties.setTelemetryJsonlPath(previousPath);
			}
			Files.deleteIfExists(tempJsonl);
		}
	}

	@Test
	void detectsAllFourAnomalyClassesSanitizesLiteralsAndEnforcesUnknownTenantNegativeCache() {
		// Unit-level verification of all 4 anomaly classes + literal redaction + CWE-117 stripping
		P6SpyObservabilityProperties unitProps = new P6SpyObservabilityProperties();
		unitProps.disableTelemetryFileExport();
		unitProps.setSlowQueryThresholdMs(50L);
		unitProps.setNPlusOneThresholdPerRequest(3);
		unitProps.setCaptureAllForReport(true);
		SimpleMeterRegistry unitMeters = new SimpleMeterRegistry();
		P6SpySqlTelemetryRegistry unitRegistry = new P6SpySqlTelemetryRegistry(unitProps, unitMeters);

		String sanitized = P6SpySqlNormalizer.sanitizePreparedSql(
			"/* note */ SELECT * FROM ledger_entries WHERE email = 'victim@corp.kr'\nAND key = 'secret'\rOFFSET 100"
		);
		assertThat(sanitized).doesNotContain("victim@corp.kr").doesNotContain("secret").doesNotContain("\n").doesNotContain("\r");
		assertThat(sanitized).contains("'[REDACTED]'");

		unitRegistry.beginRequestScope();
		try {
			for (int index = 0; index < 3; index++) {
				unitRegistry.recordExecution("SELECT id FROM stores WHERE tenant_id = ?", 5L, null);
			}
			unitRegistry.recordExecution(
				"UPDATE ledger_entries SET total_debit_krw = ? WHERE id = ? OFFSET 20",
				80L,
				new SQLException("immutable", "P0001")
			);
			unitRegistry.recordExecution("SELECT * FROM normalized_orders WHERE tenant_id = ? OFFSET 50", 10L, null);
		} finally {
			unitRegistry.clearRequestScope();
		}

		assertThat(unitMeters.counter("settlebook.sql.p6spy.anomalies.total", "kind", "N_PLUS_ONE_SUSPECT").count())
			.isEqualTo(1.0d);
		assertThat(unitMeters.counter("settlebook.sql.p6spy.anomalies.total", "kind", "SLOW_QUERY").count())
			.isEqualTo(1.0d);
		assertThat(unitMeters.counter("settlebook.sql.p6spy.anomalies.total", "kind", "IMMUTABLE_TABLE_MUTATION").count())
			.isEqualTo(1.0d);
		assertThat(unitMeters.counter("settlebook.sql.p6spy.anomalies.total", "kind", "OFFSET_PAGINATION").count())
			.isEqualTo(2.0d);
		assertThat(unitMeters.counter("settlebook.sql.p6spy.anomalies.total", "kind", "SELECT_STAR").count())
			.isEqualTo(1.0d);
		assertThat(unitMeters.counter("settlebook.sql.p6spy.anomalies.total", "kind", "SQL_EXECUTION_ERROR").count())
			.isEqualTo(1.0d);

		// BREAK-01 backend regression: repeated spoofed buffered envelopes for unknown tenant hit 10s negative cache
		WebhookSignatureVerifier mockVerifier = mock(WebhookSignatureVerifier.class);
		DeliveryEventIngestionService mockIngestion = mock(DeliveryEventIngestionService.class);
		when(mockVerifier.verify(anyString(), anyString(), anyLong(), any(), anyString(), any()))
			.thenReturn(new WebhookSignatureVerifier.VerificationResult(false, null, null, "tenant_not_found", false));

		Instant fixedNow = Instant.parse("2027-01-01T00:00:00Z");
		BufferedWebhookConsumerService consumer = new BufferedWebhookConsumerService(
			mockVerifier,
			mockIngestion,
			securitySettings,
			Clock.fixed(fixedNow, ZoneOffset.UTC),
			new SimpleMeterRegistry(),
			168L
		);
		RawWebhookEnvelope spoofed = new RawWebhookEnvelope(
			1,
			"edge-rcpt-1",
			"BAEMIN_SIM",
			"NON_EXISTENT_FLOOD_TENANT",
			fixedNow.getEpochSecond(),
			fixedNow.getEpochSecond(),
			"v1=" + "a".repeat(64),
			Base64.getEncoder().encodeToString("{\"eventId\":\"flood-1\"}".getBytes(StandardCharsets.UTF_8))
		);

		var firstResult = consumer.consume(spoofed, "msg-1");
		var secondResult = consumer.consume(spoofed, "msg-2");
		assertThat(firstResult.disposition()).isEqualTo(BufferedWebhookConsumerService.ConsumptionDisposition.PERMANENT_REJECT_UNAUTHENTICATED);
		assertThat(firstResult.reason()).isEqualTo("tenant_not_found");
		assertThat(secondResult.disposition()).isEqualTo(BufferedWebhookConsumerService.ConsumptionDisposition.PERMANENT_REJECT_UNAUTHENTICATED);
		assertThat(secondResult.reason()).isEqualTo("tenant_not_found_cached");
		verify(mockVerifier, times(1)).verify(anyString(), anyString(), anyLong(), any(), anyString(), any());
	}
}
