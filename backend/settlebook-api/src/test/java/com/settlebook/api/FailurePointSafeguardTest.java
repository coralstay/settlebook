// ---
// title: settlebook-api/test/FailurePointSafeguardTest
// description: '웹훅 정규화 64비트 절삭·길이·시각, 계정과목 중복·예약 코드, 조회 기간 상한, 설정 보정, 대사 오버플로 방어 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2027-01-01'
// ---
// [왜] Settlebook 운영 장애 포인트인 64비트 정수 절삭, 컬럼 길이 초과 409 오판, 계정과목 중복으로 인한 3자 대사 거짓 불일치,
//   수년 치 파티션 풀스캔, 잘못된 회로 차단기 설정이 회귀하지 않도록 경계값 단위 테스트로 고정해야 한다.
// [동작] 준비: 경계값·오버플로·비정상 입력 픽스처 구성 → 실행: 정규화기·커맨드·규칙·리포트·대사·설정 생성자 호출 →
//   단언: 정상 경계는 통과하고 위반 입력은 즉시 IllegalArgumentException 또는 안전 기본값으로 처리됨을 확인한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.FailurePointSafeguardTest 실행으로 검증한다.
// [한계] 데이터베이스 DDL 제약·실제 PostgreSQL 파티션 프루닝 계획은 ProductionResilienceIntegrationTest가 보완한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.ingestion.infra.BaeminSimNormalizer;
import com.settlebook.api.ingestion.infra.CoupangEatsSimNormalizer;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizerRegistry;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.reconciliation.domain.ReconciliationSnapshot;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.infra.ErpClientProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class FailurePointSafeguardTest {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
	private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-17T06:00:00Z"), ZoneOffset.UTC);

	@Nested
	@DisplayName("1. 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)")
	class WebhookIngestionSafeguards {

		private final BaeminSimNormalizer baemin = new BaeminSimNormalizer();
		private final CoupangEatsSimNormalizer coupang = new CoupangEatsSimNormalizer();

		@Test
		void baeminRejectsBigIntegerOverflowAndNonObjectPayload() {
			String overflowJson = """
				{
				  "eventId": "EVT-OVF-1",
				  "eventType": "ORDER_COMPLETED",
				  "storeCode": "STORE-01",
				  "orderNo": "ORD-01",
				  "orderedAt": "2026-12-17T03:00:00Z",
				  "amounts": { "foodAmount": 99999999999999999999 }
				}
				""";

			assertThatThrownBy(() -> baemin.normalize(OBJECT_MAPPER.readTree(overflowJson)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("64-bit integer");
			assertThatThrownBy(() -> baemin.normalize(OBJECT_MAPPER.readTree("[]")))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("JSON object");
			assertThatThrownBy(() -> baemin.normalize((JsonNode) null))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> baemin.normalize((String) null))
				.isInstanceOf(IllegalArgumentException.class);
		}

		@Test
		void coupangRejectsBigIntegerOverflowAndExtremeEpochMillisWithoutDateTimeException() {
			String overflowAmountJson = """
				{
				  "event_id": "CE-OVF-1",
				  "action": "DELIVERED",
				  "merchant_store_id": "STORE-01",
				  "order_id": "ORD-01",
				  "created_at_epoch_ms": 1797476400000,
				  "gross_krw": 99999999999999999999
				}
				""";
			String maxEpochJson = """
				{
				  "event_id": "CE-EPOCH-1",
				  "action": "DELIVERED",
				  "merchant_store_id": "STORE-01",
				  "order_id": "ORD-01",
				  "created_at_epoch_ms": 9223372036854775807,
				  "gross_krw": 15000
				}
				""";
			String year1970Json = """
				{
				  "event_id": "CE-1970-1",
				  "action": "DELIVERED",
				  "merchant_store_id": "STORE-01",
				  "order_id": "ORD-01",
				  "created_at_epoch_ms": 1000,
				  "gross_krw": 15000
				}
				""";

			assertThatThrownBy(() -> coupang.normalize(OBJECT_MAPPER.readTree(overflowAmountJson)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("64-bit integer");
			assertThatThrownBy(() -> coupang.normalize(OBJECT_MAPPER.readTree(maxEpochJson)))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> coupang.normalize(OBJECT_MAPPER.readTree(year1970Json)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("created_at_epoch_ms");
		}

		@Test
		void normalizedDeliveryCommandEnforcesColumnLengthAndAmountBounds() {
			String exact80 = "O".repeat(NormalizedDeliveryCommand.MAX_EXTERNAL_ORDER_ID_LENGTH);
			String over80 = "O".repeat(NormalizedDeliveryCommand.MAX_EXTERNAL_ORDER_ID_LENGTH + 1);

			NormalizedDeliveryCommand ok = NormalizedDeliveryCommand.builder()
				.platformCode("COUPANG_EATS_SIM")
				.externalEventId("E".repeat(128))
				.eventType(NormalizedDeliveryCommand.EventType.ORDER_COMPLETED)
				.storeCode("S".repeat(64))
				.externalOrderId(exact80)
				.orderedAt(Instant.parse("2026-12-17T03:00:00Z"))
				.grossAmountKrw(30_000L)
				.build();
			assertThat(ok.externalOrderId()).hasSize(80);

			assertThatThrownBy(() -> ok.withExternalOrderId(over80))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("externalOrderId");
			assertThatThrownBy(() -> ok.withStoreCode("S".repeat(65)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("storeCode");
			assertThatThrownBy(() -> ok.withGrossAmountKrw(-1L))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("grossAmountKrw");
			assertThatThrownBy(() -> ok.withOrderedAt(Instant.parse("2099-01-01T00:00:00Z")))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("orderedAt");
		}

		@Test
		void ingestionServiceRejectsBlankAndNonObjectPayloadsBeforeOpeningTransaction() {
			TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
			DeliveryEventIngestionService service = DeliveryEventIngestionService.forPreTransactionGuardTest(
				new DeliveryPlatformNormalizerRegistry(List.of(baemin, coupang)),
				tenantTx,
				OBJECT_MAPPER,
				FIXED_CLOCK
			);
			UUID tenantId = UUID.randomUUID();

			for (String invalid : List.of("", "   ", "null", "[]", "123", "{bad")) {
				assertThatThrownBy(() -> service.ingest(tenantId, "BAEMIN_SIM", "sig", invalid))
					.isInstanceOf(IllegalArgumentException.class)
					.hasMessageContaining("Malformed JSON");
			}
			verifyNoInteractions(tenantTx);
		}
	}

	@Nested
	@DisplayName("2. 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)")
	class SettlementRuleAccountGuards {

		@Test
		void accountCodeMappingRejectsOversizedDuplicateAndReservedCodes() {
			SettlementRuleSpec.AccountCodeMapping base = SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault();

			// Exact 32-char boundary allowed
			assertThat(base.withPlatformReceivable("A".repeat(32)).platformReceivable()).hasSize(32);

			// 33 chars exceeds ledger_lines.account_code VARCHAR(32)
			assertThatThrownBy(() -> base.withPlatformReceivable("A".repeat(33)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("platformReceivable");

			// Reserved system accounts (2590 platform payable, 4090 sales allowance) blocked
			assertThatThrownBy(() -> base.withPlatformReceivable("2590"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("reserved system account code");
			assertThatThrownBy(() -> base.withTaxableSales(" 4090 "))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("reserved system account code");

			// Duplicate across roles breaks ReconciliationRepository & DailySettlementDelta
			assertThatThrownBy(() -> base.withRoyaltyExpense(base.platformCommissionExpense()))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("Duplicate account code");
			assertThatThrownBy(() -> base.withStoreCouponExpense(" " + base.hqCouponExpense() + " "))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("Duplicate account code");
		}

		@Test
		void tenantRuleServiceRejectsOutOfWindowEffectiveFromBeforeOpeningTransaction() {
			TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
			TenantRuleService service = new TenantRuleService(
				mock(TenantSettlementRuleRepository.class),
				tenantTx,
				mock(SettlementCalculationEngine.class),
				OBJECT_MAPPER,
				FIXED_CLOCK
			);
			SettlementRuleSpec spec = new SettlementRuleSpec(
				4,
				Map.of("BAEMIN_SIM", 680),
				false,
				new SettlementRuleSpec.CouponPolicy(5000, 5000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
				new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
				SettlementRuleSpec.RoundingMode.HALF_UP,
				SettlementRuleSpec.VoucherGrouping.PER_ORDER,
				SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
			);

			assertThatThrownBy(() -> service.createNewVersion(
				UUID.randomUUID(),
				Instant.parse("2099-01-01T00:00:00Z"),
				spec,
				"ops@settlebook.dev"
			)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("effectiveFrom");

			verifyNoInteractions(tenantTx);
		}
	}

	@Nested
	@DisplayName("3. 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정")
	class ReportReconciliationAndConfigGuards {

		@Test
		void contractGuardsEnforce366DayMaxRangeAndBusinessDateWindow() {
			assertThat(ContractGuards.requireMaxLength("abcd", 4, "code")).isEqualTo("abcd");
			assertThat(ContractGuards.requireBusinessDateWindow(LocalDate.of(2020, 1, 1), "d")).isEqualTo(LocalDate.of(2020, 1, 1));
			assertThat(ContractGuards.requireBusinessDateWindow(LocalDate.of(2035, 12, 31), "d")).isEqualTo(LocalDate.of(2035, 12, 31));
			LocalDate referenceDay = LocalDate.of(2027, 1, 1);
			assertThat(ContractGuards.requireNotFarFutureBusinessDate(LocalDate.of(2027, 1, 3), referenceDay, 2, "businessDate"))
				.isEqualTo(LocalDate.of(2027, 1, 3));
			assertThat(ContractGuards.requireNotFarFutureBusinessDate(LocalDate.of(2026, 12, 1), referenceDay, 0, "businessDate"))
				.isEqualTo(LocalDate.of(2026, 12, 1));
			assertThatThrownBy(() -> ContractGuards.requireNotFarFutureBusinessDate(
				LocalDate.of(2027, 1, 4), referenceDay, 2, "businessDate"
			)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("must not exceed 2027-01-03");
			assertThatThrownBy(() -> ContractGuards.requireNotFarFutureBusinessDate(
				LocalDate.of(2031, 5, 1), referenceDay, 2, "businessDate"
			)).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireNotFarFutureBusinessDate(
				LocalDate.of(2027, 1, 1), null, 2, "businessDate"
			)).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireNotFarFutureBusinessDate(
				LocalDate.of(2027, 1, 1), referenceDay, -1, "businessDate"
			)).isInstanceOf(IllegalArgumentException.class);
			assertThat(ContractGuards.requireBusinessTimestampWindow(ContractGuards.MIN_BUSINESS_TIMESTAMP, "ts"))
				.isEqualTo(ContractGuards.MIN_BUSINESS_TIMESTAMP);
			ContractGuards.requireDateRangeBounded(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 2), 366, "ledger");
			ContractGuards.requireDateRangeBounded(null, null, 366, "ledger");
			assertThatThrownBy(() -> ContractGuards.requireDateRangeBounded(
				LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 10), 366, "ledger"
			)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("from must not be after to");
			assertThatThrownBy(() -> ContractGuards.requireBusinessDateWindow(null, "businessDate"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireBusinessTimestampWindow(null, "orderedAt"))
				.isInstanceOf(IllegalArgumentException.class);

			assertThatThrownBy(() -> ContractGuards.requireDateRangeBounded(
				LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 3), 366, "ledger"
			)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("must not exceed 366 days");

			assertThatThrownBy(() -> ContractGuards.requireBusinessDateWindow(LocalDate.of(2019, 12, 31), "businessDate"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireBusinessDateWindow(LocalDate.of(2036, 1, 1), "businessDate"))
				.isInstanceOf(IllegalArgumentException.class);

			// Extended ContractGuards helpers (optional max length, optional allowed, pattern, long/finite ranges)
			assertThat(ContractGuards.requireOptionalMaxLength(null, 4, "opt")).isNull();
			assertThat(ContractGuards.requireOptionalMaxLength("abcd", 4, "opt")).isEqualTo("abcd");
			assertThatThrownBy(() -> ContractGuards.requireOptionalMaxLength("abcde", 4, "opt"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThat(ContractGuards.requireOptionalAllowed(null, Set.of("A", "B"), "optAllowed")).isNull();
			assertThat(ContractGuards.requireOptionalAllowed("A", Set.of("A", "B"), "optAllowed")).isEqualTo("A");
			assertThatThrownBy(() -> ContractGuards.requireOptionalAllowed("C", Set.of("A", "B"), "optAllowed"))
				.isInstanceOf(IllegalArgumentException.class);
			java.util.regex.Pattern alphaNumeric = java.util.regex.Pattern.compile("^[a-z0-9]+$");
			assertThat(ContractGuards.requirePattern("abc12", alphaNumeric, "key", "alphanumeric")).isEqualTo("abc12");
			assertThatThrownBy(() -> ContractGuards.requirePattern("BAD!", alphaNumeric, "key", "alphanumeric"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThat(ContractGuards.requireLongRange(0L, 0L, 10L, "longField")).isZero();
			assertThat(ContractGuards.requireLongRange(10L, 0L, 10L, "longField")).isEqualTo(10L);
			assertThatThrownBy(() -> ContractGuards.requireLongRange(-1L, 0L, 10L, "longField"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireLongRange(11L, 0L, 10L, "longField"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThat(ContractGuards.requireFiniteNonNegative(0.0, "rate")).isZero();
			assertThatThrownBy(() -> ContractGuards.requireFiniteNonNegative(-0.01, "rate"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireFiniteNonNegative(Double.NaN, "rate"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireFiniteNonNegative(Double.POSITIVE_INFINITY, "rate"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThat(ContractGuards.requireFiniteRange(0.0, 0.0, 1.0, "prob")).isZero();
			assertThat(ContractGuards.requireFiniteRange(1.0, 0.0, 1.0, "prob")).isEqualTo(1.0);
			assertThatThrownBy(() -> ContractGuards.requireFiniteRange(-0.1, 0.0, 1.0, "prob"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireFiniteRange(1.1, 0.0, 1.0, "prob"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> ContractGuards.requireFiniteRange(Double.NaN, 0.0, 1.0, "prob"))
				.isInstanceOf(IllegalArgumentException.class);
		}

		@Test
		void reportAndReconciliationServicesBlockUnboundedRangesBeforeTouchingDb() {
			TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
			InFlightReadCoalescer openReadCoalescer = new InFlightReadCoalescer();
			SettlementReportService reportService = new SettlementReportService(null, tenantTx, null, openReadCoalescer);
			ReconciliationService reconciliationService = new ReconciliationService(
				null, null, null, tenantTx, null, new SimpleMeterRegistry(), FIXED_CLOCK, openReadCoalescer
			);
			UUID tenantId = UUID.randomUUID();

			assertThatThrownBy(() -> reportService.listDailyStoreSettlements(
				tenantId, LocalDate.of(2025, 1, 1), LocalDate.of(2027, 1, 1), null, null
			)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("366 days");

			assertThatThrownBy(() -> reportService.listLedgersKeyset(
				tenantId, LocalDate.of(2025, 1, 1), LocalDate.of(2027, 1, 1), null, null, 20
			)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("366 days");

			assertThatThrownBy(() -> reconciliationService.runReconciliation(tenantId, LocalDate.of(2099, 12, 31)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("businessDate");

			assertThatThrownBy(() -> reconciliationService.listRuns(
				tenantId, LocalDate.of(2025, 1, 1), LocalDate.of(2027, 1, 1)
			)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("366 days");

			verifyNoInteractions(tenantTx);
		}

		@Test
		void reconciliationSnapshotGuardsAgainstNullAmountsAndIntCountOverflow() {
			OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);

			assertThatThrownBy(() -> ReconciliationSnapshot.evaluate(
				new ReconciliationSnapshot.ReconciliationEvaluationCommand(
					new ReconciliationSnapshot.ReconciliationScope(
						UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), now
					),
					new ReconciliationSnapshot.LedgerBookSummary(
						MoneyKrw.ZERO, MoneyKrw.ZERO, null, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO
					),
					new ReconciliationSnapshot.VoucherDispatchSummary(
						MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, 0, 0, 0, 0, 0
					)
				)
			)).isInstanceOf(NullPointerException.class)
				.hasMessageContaining("ledgerOriginal");

			assertThatThrownBy(() -> ReconciliationSnapshot.evaluate(
				new ReconciliationSnapshot.ReconciliationEvaluationCommand(
					new ReconciliationSnapshot.ReconciliationScope(
						UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), now
					),
					new ReconciliationSnapshot.LedgerBookSummary(
						MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO
					),
					new ReconciliationSnapshot.VoucherDispatchSummary(
						MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, Integer.MAX_VALUE, 0, 1, 0, 0
					)
				)
			)).isInstanceOf(ArithmeticException.class);
		}

		@Test
		void erpClientPropertiesNormalizesZeroNegativeTimeoutsInvalidUriAndOutOfRangeThresholds() {
			ErpClientProperties normalized = new ErpClientProperties(
				"ftp://invalid-scheme",
				Duration.ZERO,
				Duration.ofSeconds(-5),
				0,
				-1,
				Duration.ofSeconds(-1),
				new ErpClientProperties.CircuitBreakerSettings(0, 105.0f, Duration.ZERO, 0)
			);
			assertThat(normalized.baseUrl()).isEqualTo("http://localhost:8081");
			assertThat(normalized.connectTimeout()).isEqualTo(Duration.ofSeconds(3));
			assertThat(normalized.readTimeout()).isEqualTo(Duration.ofSeconds(5));
			assertThat(normalized.maxVoucherAttempts()).isEqualTo(3);
			assertThat(normalized.maxConcurrentCalls()).isEqualTo(10);
			assertThat(normalized.bulkheadMaxWait()).isEqualTo(Duration.ofSeconds(2));
			assertThat(normalized.circuitBreaker().slidingWindowSize()).isEqualTo(4);
			assertThat(normalized.circuitBreaker().failureRateThreshold()).isEqualTo(50.0f);
			assertThat(normalized.circuitBreaker().waitDurationInOpenState()).isEqualTo(Duration.ofSeconds(30));
			assertThat(normalized.circuitBreaker().permittedCallsInHalfOpenState()).isEqualTo(2);

			var nanCb = new ErpClientProperties.CircuitBreakerSettings(4, Float.NaN, Duration.ofSeconds(-1), 2);
			assertThat(nanCb.failureRateThreshold()).isEqualTo(50.0f);
			assertThat(nanCb.waitDurationInOpenState()).isEqualTo(Duration.ofSeconds(30));
		}
	}
}
