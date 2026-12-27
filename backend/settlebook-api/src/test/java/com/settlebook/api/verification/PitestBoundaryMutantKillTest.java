// ---
// title: settlebook-api/test/verification/PitestBoundaryMutantKillTest
// description: 'PITest 변이 테스팅에서 생존·미커버된 경계값·산술 연산자·분기 변이체를 표적 사멸시키는 정밀 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 코드 커버리지가 높아도 경계 부등호(>, >=), 산술 연산자(+/-), 반올림·통계·캐시·보안·원장 임계치 변이를
//   잡지 못하면 허수 테스트가 남으므로 PITest mutations.xml에서 추출한 생존·미커버 변이 포켓을 표적 사멸해야 한다.
// [동작] AbStatisticalHypothesisTester, ErpClientProperties, CacheHitRatioHealthEvaluator, SlidingWindowCacheTracker,
//   PartialRefundCalculator, SettlementCalculationEngine, TieredProgressiveRoyaltyStrategy, PasswordPolicyValidator,
//   AdminSecretMasker, InFlightReadCoalescer, OutboxMessage, AccountingVoucher, ReconciliationSnapshot, ContractGuards,
//   MoneyKrw, CsvCellSanitizer, 배달 웹훅 정규화기의 경계 조건과 수치 정확도를 엄밀하게 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:pitest --no-build-cache --rerun-tasks로 변이 점수를 확인한다.
// [한계] 동치 변이체(Equivalent Mutant)와 런타임 프록시/DB 계층은 통합·속성·상태 머신 테스트가 보완한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;

import com.settlebook.api.accounting.domain.AccountingPeriodRules;
import com.settlebook.api.admin.domain.AdminSecretMasker;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester.SampleRatioCheckResult;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester.StatisticalComparisonResult;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester.VariantConversionInput;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.HealthAssessment;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.HealthStatus;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.WindowMetrics;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.LocalCacheStore;
import com.settlebook.api.caching.domain.SlidingWindowCacheTracker;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.infra.BaeminSimNormalizer;
import com.settlebook.api.ingestion.infra.CoupangEatsSimNormalizer;
import com.settlebook.api.ingestion.infra.YogiyoSimNormalizer;
import com.settlebook.api.kernel.CoalescedReadTimeoutException;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.CsvCellSanitizer;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.PasswordPolicyValidator;
import com.settlebook.api.kernel.ReconciliationStatus;
import com.settlebook.api.kernel.event.PrincipalAccessChangedEvent;
import com.settlebook.api.order.domain.PartialRefundCalculator;
import com.settlebook.api.outbox.domain.OutboxMessage;
import com.settlebook.api.reconciliation.domain.ReconciliationSnapshot;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.domain.rule.TieredProgressiveRoyaltyStrategy;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import com.settlebook.api.voucher.infra.ErpClientProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class PitestBoundaryMutantKillTest {

	private static final Instant FIXED_INSTANT = Instant.parse("2026-12-27T04:00:00Z");
	private static final OffsetDateTime FIXED_OFFSET_TIME = OffsetDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);

	private final RoundingStrategyRegistry roundingRegistry = new RoundingStrategyRegistry();
	private final SettlementCalculationEngine calculationEngine = new SettlementCalculationEngine(
		roundingRegistry,
		new RoyaltyStrategyRegistry()
	);

	@Test
	void killsAbStatisticalHypothesisTesterArithmeticAndBoundaryMutants() {
		// Exact standard normal two-sided p-value benchmarks (kills Abramowitz-Stegun polynomial & edge mutants)
		assertThat(AbStatisticalHypothesisTester.twoSidedNormalPValue(Double.NaN)).isEqualTo(1.0);
		assertThat(AbStatisticalHypothesisTester.twoSidedNormalPValue(Double.POSITIVE_INFINITY)).isEqualTo(1.0);
		assertThat(AbStatisticalHypothesisTester.twoSidedNormalPValue(0.0)).isEqualTo(1.0);
		assertThat(AbStatisticalHypothesisTester.twoSidedNormalPValue(1.0)).isCloseTo(0.3173105, offset(1e-5));
		assertThat(AbStatisticalHypothesisTester.twoSidedNormalPValue(1.959963984540054))
			.isCloseTo(0.05, offset(1e-5));
		assertThat(AbStatisticalHypothesisTester.twoSidedNormalPValue(-1.959963984540054))
			.isCloseTo(0.05, offset(1e-5));
		assertThat(AbStatisticalHypothesisTester.twoSidedNormalPValue(2.5758293035489004))
			.isCloseTo(0.01, offset(1e-5));
		assertThat(AbStatisticalHypothesisTester.twoSidedNormalPValue(0.5)).isCloseTo(0.617075, offset(1e-5));

		// Exact two-proportion z-test statistics (10/50 vs 25/50)
		StatisticalComparisonResult treatmentWins = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 50L, 10L),
			new VariantConversionInput("treatment", 50L, 25L),
			50
		);
		assertThat(treatmentWins.controlConversionRatePct()).isCloseTo(20.0, offset(0.001));
		assertThat(treatmentWins.treatmentConversionRatePct()).isCloseTo(50.0, offset(0.001));
		assertThat(treatmentWins.absoluteLiftPct()).isCloseTo(30.0, offset(0.001));
		assertThat(treatmentWins.relativeLiftPct()).isCloseTo(150.0, offset(0.001));
		assertThat(treatmentWins.zScore()).isCloseTo(3.1449, offset(0.001));
		assertThat(treatmentWins.pValue()).isCloseTo(0.0017, offset(0.001));
		assertThat(treatmentWins.confidenceInterval95LowPct()).isCloseTo(12.25, offset(0.02));
		assertThat(treatmentWins.confidenceInterval95HighPct()).isCloseTo(47.75, offset(0.02));
		assertThat(treatmentWins.statisticallySignificant()).isTrue();
		assertThat(treatmentWins.verdict()).isEqualTo("TREATMENT_WINS");

		// Control wins symmetry + negative relative lift
		StatisticalComparisonResult controlWins = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 50L, 25L),
			new VariantConversionInput("treatment", 50L, 10L),
			50
		);
		assertThat(controlWins.absoluteLiftPct()).isCloseTo(-30.0, offset(0.001));
		assertThat(controlWins.relativeLiftPct()).isCloseTo(-60.0, offset(0.001));
		assertThat(controlWins.zScore()).isCloseTo(-3.1449, offset(0.001));
		assertThat(controlWins.confidenceInterval95LowPct()).isCloseTo(-47.75, offset(0.02));
		assertThat(controlWins.confidenceInterval95HighPct()).isCloseTo(-12.25, offset(0.02));
		assertThat(controlWins.verdict()).isEqualTo("CONTROL_WINS");

		// Asymmetric sample sizes (n1=30 != n2=70) + exact half-away-from-zero rounding symmetry (32/1 vs 20/3)
		StatisticalComparisonResult asymmetric = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 30L, 6L),
			new VariantConversionInput("treatment", 70L, 35L),
			70
		);
		assertThat(asymmetric.controlConversionRatePct()).isCloseTo(20.0, offset(0.001));
		assertThat(asymmetric.treatmentConversionRatePct()).isCloseTo(50.0, offset(0.001));
		assertThat(asymmetric.zScore()).isCloseTo(2.7952, offset(0.001));
		assertThat(asymmetric.confidenceInterval95LowPct()).isCloseTo(11.50, offset(0.02));
		assertThat(asymmetric.confidenceInterval95HighPct()).isCloseTo(48.50, offset(0.02));
		assertThat(asymmetric.sampleRatioMismatchDetected()).isFalse();

		StatisticalComparisonResult halfUpForward = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 32L, 1L),
			new VariantConversionInput("treatment", 20L, 3L),
			50
		);
		StatisticalComparisonResult halfUpSwapped = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 20L, 3L),
			new VariantConversionInput("treatment", 32L, 1L),
			50
		);
		assertThat(halfUpForward.absoluteLiftPct()).isEqualTo(11.88);
		assertThat(halfUpSwapped.absoluteLiftPct()).isEqualTo(-11.88);

		// Zero-session boundaries (control==0 and treatment==0)
		StatisticalComparisonResult zeroControl = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 0L, 0L),
			new VariantConversionInput("treatment", 40L, 20L),
			50
		);
		assertThat(zeroControl.controlConversionRatePct()).isZero();
		assertThat(zeroControl.relativeLiftPct()).isZero();
		assertThat(zeroControl.zScore()).isZero();
		assertThat(zeroControl.pValue()).isEqualTo(1.0);
		assertThat(zeroControl.verdict()).isEqualTo("INSUFFICIENT_SAMPLE");

		StatisticalComparisonResult zeroTreatment = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 40L, 20L),
			new VariantConversionInput("treatment", 0L, 0L),
			50
		);
		assertThat(zeroTreatment.treatmentConversionRatePct()).isZero();
		assertThat(zeroTreatment.pValue()).isEqualTo(1.0);
		assertThat(zeroTreatment.verdict()).isEqualTo("INSUFFICIENT_SAMPLE");

		// Zero control conversions with positive control sessions -> relativeLiftPct == 0.0
		StatisticalComparisonResult zeroControlConversions = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 20L, 0L),
			new VariantConversionInput("treatment", 20L, 10L),
			50
		);
		assertThat(zeroControlConversions.relativeLiftPct()).isZero();
		assertThat(zeroControlConversions.absoluteLiftPct()).isCloseTo(50.0, offset(0.001));
		assertThat(zeroControlConversions.statisticallySignificant()).isTrue();
		assertThat(zeroControlConversions.verdict()).isEqualTo("TREATMENT_WINS");

		// Pooled standard error == 0 (0% vs 0% and 100% vs 100%)
		StatisticalComparisonResult allZero = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 20L, 0L),
			new VariantConversionInput("treatment", 20L, 0L),
			50
		);
		assertThat(allZero.zScore()).isZero();
		assertThat(allZero.pValue()).isEqualTo(1.0);
		assertThat(allZero.verdict()).isEqualTo("NO_SIGNIFICANT_DIFFERENCE");

		StatisticalComparisonResult allConverted = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 20L, 20L),
			new VariantConversionInput("treatment", 20L, 20L),
			50
		);
		assertThat(allConverted.zScore()).isZero();
		assertThat(allConverted.pValue()).isEqualTo(1.0);
		assertThat(allConverted.verdict()).isEqualTo("NO_SIGNIFICANT_DIFFERENCE");

		// Exact MIN_SESSIONS_PER_VARIANT == 20 boundary (19 vs 20)
		assertThat(AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 19L, 1L),
			new VariantConversionInput("treatment", 20L, 18L),
			50
		).verdict()).isEqualTo("INSUFFICIENT_SAMPLE");
		assertThat(AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 20L, 1L),
			new VariantConversionInput("treatment", 19L, 18L),
			50
		).verdict()).isEqualTo("INSUFFICIENT_SAMPLE");

		// Borderline alpha = 0.05 significance boundary (40/100 vs 54/100 -> p=0.0475 < 0.05; 40/100 vs 53/100 -> p=0.0656)
		StatisticalComparisonResult justSignificant = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 100L, 40L),
			new VariantConversionInput("treatment", 100L, 54L),
			50
		);
		assertThat(justSignificant.pValue()).isLessThan(0.05);
		assertThat(justSignificant.statisticallySignificant()).isTrue();

		StatisticalComparisonResult justNotSignificant = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput("control", 100L, 40L),
			new VariantConversionInput("treatment", 100L, 53L),
			50
		);
		assertThat(justNotSignificant.pValue()).isGreaterThanOrEqualTo(0.05);
		assertThat(justNotSignificant.statisticallySignificant()).isFalse();

		// SRM exact boundaries: totalSessions=29 vs 30, rollout=0/1/99/100, alpha=0.01 borderline
		SampleRatioCheckResult belowSrmMin = AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(29L, 0L, 50);
		assertThat(belowSrmMin.mismatchDetected()).isFalse();
		assertThat(belowSrmMin.pValue()).isEqualTo(1.0);

		SampleRatioCheckResult atSrmMin = AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(29L, 1L, 50);
		assertThat(atSrmMin.mismatchDetected()).isTrue();
		assertThat(atSrmMin.chiSquareStatistic()).isGreaterThan(20.0);

		assertThat(AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(50L, 50L, 0).mismatchDetected()).isFalse();
		assertThat(AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(50L, 50L, 100).mismatchDetected()).isFalse();
		assertThat(AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(50L, 50L, 1).mismatchDetected()).isTrue();
		assertThat(AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(50L, 50L, 99).mismatchDetected()).isTrue();

		assertThat(AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(63L, 37L, 50).mismatchDetected()).isTrue();
		assertThat(AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(62L, 38L, 50).mismatchDetected()).isFalse();
	}

	@Test
	void killsErpClientPropertiesValidationAndBoundaryMutants() {
		ErpClientProperties valid = new ErpClientProperties(
			"https://erp.settlebook.internal:8443",
			Duration.ofMillis(1),
			Duration.ofMillis(1),
			1,
			1,
			Duration.ZERO,
			new ErpClientProperties.CircuitBreakerSettings(1, 100.0f, Duration.ofMillis(1), 1),
			true
		);
		assertThat(valid.baseUrl()).isEqualTo("https://erp.settlebook.internal:8443");
		assertThat(valid.connectTimeout()).isEqualTo(Duration.ofMillis(1));
		assertThat(valid.readTimeout()).isEqualTo(Duration.ofMillis(1));
		assertThat(valid.maxVoucherAttempts()).isEqualTo(1);
		assertThat(valid.maxConcurrentCalls()).isEqualTo(1);
		assertThat(valid.bulkheadMaxWait()).isEqualTo(Duration.ZERO);
		assertThat(valid.circuitBreaker().slidingWindowSize()).isEqualTo(1);
		assertThat(valid.circuitBreaker().failureRateThreshold()).isEqualTo(100.0f);
		assertThat(valid.circuitBreaker().permittedCallsInHalfOpenState()).isEqualTo(1);
		assertThat(valid.internalIamAuthEnabled()).isTrue();

		ErpClientProperties validHttp = new ErpClientProperties(
			"http://erp.internal",
			Duration.ZERO,
			Duration.ofMillis(-5),
			0,
			-1,
			Duration.ofMillis(-1),
			new ErpClientProperties.CircuitBreakerSettings(0, 0.0f, Duration.ZERO, 0)
		);
		assertThat(validHttp.baseUrl()).isEqualTo("http://erp.internal");
		assertThat(validHttp.connectTimeout()).isEqualTo(Duration.ofSeconds(3));
		assertThat(validHttp.readTimeout()).isEqualTo(Duration.ofSeconds(5));
		assertThat(validHttp.maxVoucherAttempts()).isEqualTo(3);
		assertThat(validHttp.maxConcurrentCalls()).isEqualTo(10);
		assertThat(validHttp.bulkheadMaxWait()).isEqualTo(Duration.ofSeconds(2));
		assertThat(validHttp.circuitBreaker().slidingWindowSize()).isEqualTo(4);
		assertThat(validHttp.circuitBreaker().failureRateThreshold()).isEqualTo(50.0f);
		assertThat(validHttp.circuitBreaker().waitDurationInOpenState()).isEqualTo(Duration.ofSeconds(30));
		assertThat(validHttp.circuitBreaker().permittedCallsInHalfOpenState()).isEqualTo(2);

		// Invalid URLs and invalid percentage boundaries (> 100, NaN, Infinity, null/blank, ftp, hostless, malformed)
		for (String badUrl : new String[] {null, "   ", "ftp://erp.internal", "http://", "http://[::1"}) {
			ErpClientProperties fallback = new ErpClientProperties(badUrl, null, null, 3, 5, null, null);
			assertThat(fallback.baseUrl()).isEqualTo("http://localhost:8081");
		}
		assertThat(new ErpClientProperties.CircuitBreakerSettings(4, 100.1f, Duration.ofSeconds(10), 2)
			.failureRateThreshold()).isEqualTo(50.0f);
		assertThat(new ErpClientProperties.CircuitBreakerSettings(4, Float.NaN, Duration.ofSeconds(10), 2)
			.failureRateThreshold()).isEqualTo(50.0f);
		assertThat(new ErpClientProperties.CircuitBreakerSettings(4, Float.POSITIVE_INFINITY, Duration.ofSeconds(10), 2)
			.failureRateThreshold()).isEqualTo(50.0f);
		assertThat(new ErpClientProperties.CircuitBreakerSettings(4, 0.1f, Duration.ofSeconds(10), 2)
			.failureRateThreshold()).isEqualTo(0.1f);
	}

	@Test
	void killsCacheHealthEvaluatorAndSlidingWindowBoundaryMutants() {
		// Exact 49 vs 50 requests threshold
		assertThat(CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT, new WindowMetrics(49, 0, 0, 0, 0)
		).status()).isEqualTo(HealthStatus.LOW_VOLUME);
		assertThat(CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT, new WindowMetrics(50, 0, 0, 0, 0)
		).status()).isEqualTo(HealthStatus.HEALTHY);

		// Exact warningHitRate and targetHitRate boundaries + recommendedAction text distinction
		double warningRate = CacheNamespace.RULE_VERSION_SNAPSHOT.warningHitRatePercent();
		double targetRate = CacheNamespace.RULE_VERSION_SNAPSHOT.targetHitRatePercent();
		long hitsAtWarning = Math.round(warningRate);
		HealthAssessment atWarning = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT, new WindowMetrics(hitsAtWarning, 100L - hitsAtWarning, 0, 0, 0)
		);
		assertThat(atWarning.status()).isEqualTo(HealthStatus.HEALTHY);
		assertThat(atWarning.recommendedAction()).contains("경고 하한");

		long hitsAtTarget = Math.round(targetRate);
		HealthAssessment atTarget = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT, new WindowMetrics(hitsAtTarget, 100L - hitsAtTarget, 0, 0, 0)
		);
		assertThat(atTarget.status()).isEqualTo(HealthStatus.HEALTHY);
		assertThat(atTarget.recommendedAction()).contains("목표 적중률");

		// Exact tie-breakers for degraded root-cause classification (missCount=40 -> quarter=10, half=20)
		HealthAssessment capacityTie = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT, new WindowMetrics(10, 40, 10, 10, 10)
		);
		assertThat(capacityTie.status()).isEqualTo(HealthStatus.DEGRADED_CAPACITY_THRASH);
		assertThat(capacityTie.recommendedAction()).contains("용량 축출");

		HealthAssessment invalidationTie = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT, new WindowMetrics(10, 40, 20, 9, 20)
		);
		assertThat(invalidationTie.status()).isEqualTo(HealthStatus.DEGRADED_INVALIDATION_CHURN);
		assertThat(invalidationTie.recommendedAction()).contains("무효화");

		HealthAssessment expiryTie = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT, new WindowMetrics(10, 40, 10, 9, 19)
		);
		assertThat(expiryTie.status()).isEqualTo(HealthStatus.DEGRADED_TTL_EXPIRY);
		assertThat(expiryTie.recommendedAction()).contains("시간 만료");

		HealthAssessment coldBelowAll = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT, new WindowMetrics(10, 40, 9, 9, 19)
		);
		assertThat(coldBelowAll.status()).isEqualTo(HealthStatus.DEGRADED_COLD_OR_HIGH_CARDINALITY);
		assertThat(coldBelowAll.recommendedAction()).contains("카디널리티");

		// SlidingWindowCacheTracker: all 3 removal categories, exact 4-min inclusion vs 5-min expiration, resetAll
		MutableTestClock mutableClock = new MutableTestClock(FIXED_INSTANT);
		SlidingWindowCacheTracker tracker = new SlidingWindowCacheTracker(mutableClock);
		tracker.recordHit(CacheNamespace.TENANT_UI_PROFILE);
		tracker.recordHit(CacheNamespace.TENANT_UI_PROFILE);
		tracker.recordMiss(CacheNamespace.TENANT_UI_PROFILE);
		tracker.recordRemoval(CacheNamespace.TENANT_UI_PROFILE, LocalCacheStore.RemovalCategory.EXPIRED);
		tracker.recordRemoval(CacheNamespace.TENANT_UI_PROFILE, LocalCacheStore.RemovalCategory.SIZE);
		tracker.recordRemoval(CacheNamespace.TENANT_UI_PROFILE, LocalCacheStore.RemovalCategory.SIZE);
		tracker.recordRemoval(CacheNamespace.TENANT_UI_PROFILE, LocalCacheStore.RemovalCategory.EXPLICIT);

		mutableClock.advance(Duration.ofMinutes(4));
		tracker.recordHit(CacheNamespace.TENANT_UI_PROFILE);
		WindowMetrics atFourMinutes = tracker.snapshot(CacheNamespace.TENANT_UI_PROFILE);
		assertThat(atFourMinutes.hitCount()).isEqualTo(3L);
		assertThat(atFourMinutes.missCount()).isEqualTo(1L);
		assertThat(atFourMinutes.expiredRemovals()).isEqualTo(1L);
		assertThat(atFourMinutes.sizeEvictions()).isEqualTo(2L);
		assertThat(atFourMinutes.explicitInvalidations()).isEqualTo(1L);

		mutableClock.advance(Duration.ofMinutes(1));
		WindowMetrics atFiveMinutes = tracker.snapshot(CacheNamespace.TENANT_UI_PROFILE);
		assertThat(atFiveMinutes.hitCount()).isEqualTo(1L);
		assertThat(atFiveMinutes.missCount()).isZero();
		assertThat(atFiveMinutes.sizeEvictions()).isZero();

		tracker.resetAll();
		WindowMetrics afterReset = tracker.snapshot(CacheNamespace.TENANT_UI_PROFILE);
		assertThat(afterReset.totalRequests()).isZero();
		assertThat(afterReset.sizeEvictions()).isZero();
	}

	@Test
	void killsPartialRefundCalculatorAndSettlementEngineBoundaryMutants() {
		RoundingStrategy halfUp = roundingRegistry.resolve(SettlementRuleSpec.RoundingMode.HALF_UP);
		RoundingStrategy ceilKrw = roundingRegistry.resolve(SettlementRuleSpec.RoundingMode.CEIL_KRW);

		// PartialRefundCalculator boundary cases
		assertThatThrownBy(() -> PartialRefundCalculator.calculate(new PartialRefundCalculator.PartialRefundInput(
			MoneyKrw.of(10_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
			MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(1L), halfUp
		))).isInstanceOf(IllegalStateException.class);

		// Delivery-only remaining (goodsRemaining == 0) + maxGoodsRefundable == 0 (netPayment <= deliveryFee)
		PartialRefundCalculator.PartialRefundBreakdown deliveryOnly = PartialRefundCalculator.calculate(
			new PartialRefundCalculator.PartialRefundInput(
				MoneyKrw.of(10_000L), MoneyKrw.of(3_000L), MoneyKrw.ZERO, MoneyKrw.of(3_000L),
				MoneyKrw.ZERO, MoneyKrw.of(909L), MoneyKrw.of(10_000L), MoneyKrw.ZERO, MoneyKrw.of(3_000L), halfUp
			)
		);
		assertThat(deliveryOnly.goodsRefundKrw()).isZero();
		assertThat(deliveryOnly.deliveryRefundKrw()).isEqualTo(3_000L);
		assertThat(deliveryOnly.refundVatKrw()).isZero();
		assertThat(deliveryOnly.nextStatus()).isEqualTo(OrderStatus.CANCELLED);

		// Prior VAT already exceeds prorated target -> deltaVat clamps to 0 (never adds alreadyRefundedVat)
		PartialRefundCalculator.PartialRefundBreakdown zeroRemainingVatDelta = PartialRefundCalculator.calculate(
			new PartialRefundCalculator.PartialRefundInput(
				MoneyKrw.of(10_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(10_000L),
				MoneyKrw.of(1_000L), MoneyKrw.of(909L), MoneyKrw.of(10_000L), MoneyKrw.of(500L),
				MoneyKrw.of(1_000L), halfUp
			)
		);
		assertThat(zeroRemainingVatDelta.refundVatKrw()).isZero();
		assertThat(zeroRemainingVatDelta.refundSupplyKrw()).isEqualTo(1_000L);

		// estimateOriginalVatKrw boundary when vatExempt > grossAmount
		assertThat(PartialRefundCalculator.estimateOriginalVatKrw(5_000L, 6_000L, halfUp)).isZero();

		// SettlementCalculationEngine: 100% merchant coupon allowance lines (taxable + exempt mixed & pure exempt)
		SettlementRuleSpec zeroFeeReduceRule = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 0),
			false,
			new SettlementRuleSpec.CouponPolicy(0, 10_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 0, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		SettlementCalculationResult fullCouponMixed = calculationEngine.calculate(
			new SettlementOrderInput(
				"BAEMIN_SIM", "FULL-CPN-MIX", FIXED_INSTANT,
				10_000L, 0L, 0L, 0L, 0L, 10_000L, 4_000L, 0L
			),
			zeroFeeReduceRule,
			1
		);
		assertThat(fullCouponMixed.storeCouponKrw()).isEqualTo(10_000L);
		assertThat(fullCouponMixed.hqCouponKrw()).isZero();
		assertThat(fullCouponMixed.ledgerDraft().sumFor(EntrySide.DEBIT, SettlementCalculationEngine.SALES_ALLOWANCE_ACCOUNT_CODE))
			.isEqualTo(MoneyKrw.of(10_000L));
		assertThat(fullCouponMixed.ledgerDraft().sumFor(EntrySide.CREDIT, zeroFeeReduceRule.accounts().taxableSales()))
			.isEqualTo(MoneyKrw.of(6_000L));
		assertThat(fullCouponMixed.ledgerDraft().sumFor(EntrySide.CREDIT, zeroFeeReduceRule.accounts().exemptSales()))
			.isEqualTo(MoneyKrw.of(4_000L));

		SettlementCalculationResult fullCouponPureExempt = calculationEngine.calculate(
			new SettlementOrderInput(
				"BAEMIN_SIM", "FULL-CPN-EXEMPT", FIXED_INSTANT,
				10_000L, 0L, 0L, 10_000L, 0L, 0L, 10_000L, 0L
			),
			zeroFeeReduceRule,
			1
		);
		assertThat(fullCouponPureExempt.ledgerDraft().sumFor(EntrySide.CREDIT, zeroFeeReduceRule.accounts().taxableSales()))
			.isEqualTo(MoneyKrw.ZERO);
		assertThat(fullCouponPureExempt.ledgerDraft().sumFor(EntrySide.CREDIT, zeroFeeReduceRule.accounts().exemptSales()))
			.isEqualTo(MoneyKrw.of(10_000L));

		// Coupon split with platformShareBps==0 & hq==5000 & store==5000 vs hq==10000 & store==0
		SettlementRuleSpec hqStoreHalfRule = zeroFeeReduceRule.withCouponPolicy(
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY)
		).withRoundingMode(SettlementRuleSpec.RoundingMode.CEIL_KRW);
		SettlementCalculationResult halfSplit = calculationEngine.calculate(
			new SettlementOrderInput(
				"BAEMIN_SIM", "HALF-SPLIT", FIXED_INSTANT,
				10_000L, 0L, 0L, 0L, 0L, 101L, 0L, 0L
			),
			hqStoreHalfRule,
			1
		);
		assertThat(halfSplit.hqCouponKrw()).isEqualTo(51L);
		assertThat(halfSplit.storeCouponKrw()).isEqualTo(50L);
		assertThat(halfSplit.platformCouponKrw()).isZero();

		SettlementRuleSpec hqOnlyCouponRule = zeroFeeReduceRule.withCouponPolicy(
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY)
		);
		SettlementCalculationResult hqOnlySplit = calculationEngine.calculate(
			new SettlementOrderInput(
				"BAEMIN_SIM", "HQ-ONLY-SPLIT", FIXED_INSTANT,
				10_000L, 0L, 0L, 0L, 0L, 1_500L, 0L, 0L
			),
			hqOnlyCouponRule,
			1
		);
		assertThat(hqOnlySplit.hqCouponKrw()).isEqualTo(1_500L);
		assertThat(hqOnlySplit.storeCouponKrw()).isZero();
		assertThat(hqOnlySplit.platformCouponKrw()).isZero();

		// TieredProgressiveRoyaltyStrategy exact boundaries (base==0, mtd==tierLimit, exact tier fit, top-tier spill)
		TieredProgressiveRoyaltyStrategy tieredStrategy = new TieredProgressiveRoyaltyStrategy();
		SettlementRuleSpec.RoyaltyPolicy tieredPolicy = new SettlementRuleSpec.RoyaltyPolicy(
			SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
			0,
			0L,
			true,
			List.of(
				new SettlementRuleSpec.RoyaltyTier(10_000L, 200),
				new SettlementRuleSpec.RoyaltyTier(20_000L, 400)
			),
			600
		);
		assertThat(tieredStrategy.calculateRoyaltyKrw(0L, 0L, tieredPolicy, halfUp)).isZero();
		assertThat(tieredStrategy.calculateRoyaltyKrw(10_000L, 10_000L, tieredPolicy, halfUp)).isEqualTo(400L);
		assertThat(tieredStrategy.calculateRoyaltyKrw(10_000L, 0L, tieredPolicy, halfUp)).isEqualTo(200L);
		assertThat(tieredStrategy.calculateRoyaltyKrw(15_000L, 10_000L, tieredPolicy, halfUp)).isEqualTo(700L);

		// RoundingStrategy.applyBps, SettlementRuleSpec, SettlementOrderInput boundaries
		assertThat(ceilKrw.applyBps(0L, 500)).isZero();
		assertThat(ceilKrw.applyBps(10_000L, 0)).isZero();
		assertThat(ceilKrw.applyBps(1L, 1)).isEqualTo(1L);
		assertThat(zeroFeeReduceRule.withPlatformCommissionBps(Map.of("BAEMIN_SIM", 5_000))
			.platformCommissionBps().get("BAEMIN_SIM")).isEqualTo(5_000);
		List<SettlementRuleSpec.RoyaltyTier> twentyTiers = new ArrayList<>();
		for (int index = 1; index <= 20; index++) {
			twentyTiers.add(new SettlementRuleSpec.RoyaltyTier(index * 1_000_000L, 100));
		}
		SettlementRuleSpec.RoyaltyPolicy maxTierPolicy = new SettlementRuleSpec.RoyaltyPolicy(
			SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE, 0, 0L, true, twentyTiers, 300
		);
		assertThat(maxTierPolicy.tiers()).hasSize(20);
		List<SettlementRuleSpec.RoyaltyTier> twentyOneTiers = new ArrayList<>(twentyTiers);
		twentyOneTiers.add(new SettlementRuleSpec.RoyaltyTier(21_000_000L, 100));
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(
			SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE, 0, 0L, true, twentyOneTiers, 300
		)).isInstanceOf(IllegalArgumentException.class);

		SettlementOrderInput maxDeliveryInput = new SettlementOrderInput(
			"BAEMIN_SIM", "MAX-BND", FIXED_INSTANT,
			SettlementOrderInput.MAX_ORDER_AMOUNT_KRW, SettlementOrderInput.MAX_ORDER_AMOUNT_KRW,
			0L, 0L, 0L, 0L, 0L, SettlementOrderInput.MAX_MONTHLY_SALES_KRW
		);
		assertThat(maxDeliveryInput.deliveryFeeKrw()).isEqualTo(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW);
		assertThatThrownBy(() -> new SettlementOrderInput(
			"BAEMIN_SIM", "OVER-BND", FIXED_INSTANT,
			10_000L, SettlementOrderInput.MAX_ORDER_AMOUNT_KRW + 1L,
			0L, 0L, 0L, 0L, 0L, 0L
		)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void killsKernelSecurityOutboxVoucherReconciliationAndNormalizerMutants() throws Exception {
		// PasswordPolicyValidator exact boundaries: 3 identical allowed, 4 rejected; 'a'/'z'/'0'/'9' boundaries verified
		PasswordPolicyValidator.validateStrongPassword("AAA!9x@m7K", "ops@settlebook.test");
		PasswordPolicyValidator.validateStrongPassword("Abc!7x9z0K", "ops@settlebook.test");
		PasswordPolicyValidator.validateStrongPassword("Zyx!7m9a0K", "ops@settlebook.test");
		PasswordPolicyValidator.validateStrongPassword("!\"#$9aKm7Z", "ops@settlebook.test");
		PasswordPolicyValidator.validateStrongPassword("/012!Ax@mK", "ops@settlebook.test");
		PasswordPolicyValidator.validateStrongPassword("789:!Ax@mK", "ops@settlebook.test");
		PasswordPolicyValidator.validateStrongPassword("`abc!9x@mK", "ops@settlebook.test");
		PasswordPolicyValidator.validateStrongPassword("xyz{!9x@mK", "ops@settlebook.test");
		assertThatThrownBy(() -> PasswordPolicyValidator.validateStrongPassword("AAAA!9x@m7K", null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PasswordPolicyValidator.validateStrongPassword("Abcd!9x@m7K", null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PasswordPolicyValidator.validateStrongPassword("Wxyz!9@m7K", null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PasswordPolicyValidator.validateStrongPassword("0123!Ax@m7K", null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PasswordPolicyValidator.validateStrongPassword("Dcba!9x@m7K", null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PasswordPolicyValidator.validateStrongPassword("9876!Ax@m7K", null))
			.isInstanceOf(IllegalArgumentException.class);

		// AdminSecretMasker email boundaries (exact length 254 vs 255, trailing @, leading/trailing dot)
		String localMax = "a".repeat(244);
		String exact254Email = localMax + "@brand.com";
		assertThat(exact254Email).hasSize(254);
		assertThat(AdminSecretMasker.normalizeAndValidateEmail(exact254Email)).isEqualTo(exact254Email);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail(localMax + "b@brand.com"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail("user@"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail("user@.brand.com"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail("user@brand."))
			.isInstanceOf(IllegalArgumentException.class);

		// ContractGuards, MoneyKrw, EntryType, CsvCellSanitizer, PrincipalAccessChangedEvent, CoalescedReadTimeoutException
		assertThat(ContractGuards.requireNonNegative(7, "count")).isEqualTo(7);
		assertThat(ContractGuards.requireNonNegative(9L, "amount")).isEqualTo(9L);
		assertThat(ContractGuards.requireFiniteNonNegative(2.5, "ratio")).isEqualTo(2.5);
		assertThat(MoneyKrw.ZERO.abs()).isEqualTo(MoneyKrw.ZERO);
		assertThat(MoneyKrw.of(5L).min(MoneyKrw.of(5L))).isEqualTo(MoneyKrw.of(5L));
		assertThat(MoneyKrw.of(5L).max(MoneyKrw.of(5L))).isEqualTo(MoneyKrw.of(5L));
		assertThat(EntryType.ORIGINAL.applySign(MoneyKrw.of(100L))).isEqualTo(MoneyKrw.of(100L));
		assertThat(EntryType.REVERSAL.applySign(MoneyKrw.of(100L))).isEqualTo(MoneyKrw.of(-100L));
		assertThat(CsvCellSanitizer.escapeCell(",lead")).isEqualTo("\",lead\"");
		assertThat(CsvCellSanitizer.escapeCell("\"lead")).isEqualTo("\"\"\"lead\"");
		assertThat(CsvCellSanitizer.escapeCell("\rlead")).isEqualTo("\"'\\rlead\"".replace("\\r", "\r"));
		assertThat(CsvCellSanitizer.escapeCell("\nlead")).isEqualTo("\"'\\nlead\"".replace("\\n", "\n"));
		assertThat(CsvCellSanitizer.escapeCell("a\rb")).isEqualTo("\"a\rb\"");
		assertThat(CsvCellSanitizer.escapeCell("a\nb")).isEqualTo("\"a\nb\"");

		// AccountingPeriodRules pure domain boundary checks (close advance, reopen rollback, dual approval)
		LocalDate d1 = LocalDate.of(2026, 12, 10);
		LocalDate d2 = LocalDate.of(2026, 12, 20);
		AccountingPeriodRules.requireCloseDateAdvances(d1, null);
		AccountingPeriodRules.requireCloseDateAdvances(d2, d1);
		assertThatThrownBy(() -> AccountingPeriodRules.requireCloseDateAdvances(d1, d1))
			.isInstanceOf(IllegalStateException.class);
		assertThat(AccountingPeriodRules.requireReopenDateRollsBack(d2, d1)).isEqualTo(d2);
		assertThat(AccountingPeriodRules.requireReopenDateRollsBack(d2, null)).isEqualTo(d2);
		assertThatThrownBy(() -> AccountingPeriodRules.requireReopenDateRollsBack(null, d1))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AccountingPeriodRules.requireReopenDateRollsBack(d1, d1))
			.isInstanceOf(IllegalStateException.class);
		UUID actorId = UUID.randomUUID();
		UUID approverId = UUID.randomUUID();
		AccountingPeriodRules.requireDistinctApproverId(actorId, approverId);
		assertThatThrownBy(() -> AccountingPeriodRules.requireDistinctApproverId(actorId, actorId))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AccountingPeriodRules.requireDistinctApproverId(actorId, null))
			.isInstanceOf(IllegalStateException.class);
		AccountingPeriodRules.requireApproverEligible(approverId, true, "TENANT_ADMIN");
		AccountingPeriodRules.requireApproverEligible(approverId, true, "SUPER_ADMIN");
		assertThatThrownBy(() -> AccountingPeriodRules.requireApproverEligible(approverId, false, "TENANT_ADMIN"))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AccountingPeriodRules.requireApproverEligible(approverId, true, "VIEWER"))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AccountingPeriodRules.requireApproverEligible(approverId, true, null))
			.isInstanceOf(IllegalStateException.class);

		UUID userId = UUID.randomUUID();
		UUID tenantId = UUID.randomUUID();
		PrincipalAccessChangedEvent userEvent = PrincipalAccessChangedEvent.forUserAccessChange(userId, tenantId);
		assertThat(userEvent.userId()).isEqualTo(userId);
		assertThat(userEvent.tenantOffboarded()).isFalse();
		PrincipalAccessChangedEvent offboardEvent = PrincipalAccessChangedEvent.forTenantOffboarding(tenantId, "BRAND-A");
		assertThat(offboardEvent.tenantCode()).isEqualTo("BRAND-A");
		assertThat(offboardEvent.tenantOffboarded()).isTrue();

		CoalescedReadTimeoutException timeoutException = new CoalescedReadTimeoutException(1_200L, "open_financial_read");
		assertThat(timeoutException.waitedMillis()).isEqualTo(1_200L);
		assertThat(timeoutException.flightScope()).isEqualTo("open_financial_read");

		// InFlightReadCoalescer exact timeout=10ms, activeFlightCount, follower interrupt, Error propagation
		assertThatThrownBy(() -> new InFlightReadCoalescer(9L)).isInstanceOf(IllegalArgumentException.class);
		InFlightReadCoalescer coalescer = new InFlightReadCoalescer(500L);
		assertThat(coalescer.followerWaitTimeoutMillis()).isEqualTo(500L);
		assertThat(new InFlightReadCoalescer(10L).followerWaitTimeoutMillis()).isEqualTo(10L);

		AtomicInteger observedActiveFlights = new AtomicInteger();
		CountDownLatch leaderInside = new CountDownLatch(1);
		CountDownLatch releaseLeader = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			Future<String> leader = pool.submit(() -> coalescer.executeCoalesced(tenantId, "k-int", () -> {
				observedActiveFlights.set(coalescer.activeFlightCount());
				leaderInside.countDown();
				try {
					releaseLeader.await(2, TimeUnit.SECONDS);
				} catch (InterruptedException ignored) {
					Thread.currentThread().interrupt();
				}
				return "done";
			}));
			assertThat(leaderInside.await(2, TimeUnit.SECONDS)).isTrue();
			assertThat(observedActiveFlights.get()).isEqualTo(1);

			AtomicReference<Boolean> interruptFlagPreserved = new AtomicReference<>(false);
			Future<Throwable> interruptedFollower = pool.submit(() -> {
				Thread.currentThread().interrupt();
				try {
					coalescer.executeCoalesced(tenantId, "k-int", () -> "never");
					return null;
				} catch (Throwable thrown) {
					interruptFlagPreserved.set(Thread.currentThread().isInterrupted());
					Thread.interrupted();
					return thrown;
				}
			});
			Throwable followerThrowable = interruptedFollower.get(2, TimeUnit.SECONDS);
			assertThat(followerThrowable).isInstanceOf(IllegalStateException.class);
			assertThat(interruptFlagPreserved.get()).isTrue();
			releaseLeader.countDown();
			assertThat(leader.get(2, TimeUnit.SECONDS)).isEqualTo("done");
		}
		assertThat(coalescer.activeFlightCount()).isZero();
		assertThatThrownBy(() -> coalescer.executeCoalesced(tenantId, "k-err", () -> {
			throw new AssertionError("boom-error");
		})).isInstanceOf(AssertionError.class);

		// OutboxMessage & AccountingVoucher exact MAX_ERROR_LENGTH (1000 vs 1001) + releaseLeaseForImmediateRetry
		String exact1000 = "E".repeat(1_000);
		String over1001 = "E".repeat(1_001);
		OutboxMessage outbox = OutboxMessage.reconstitute(
			UUID.randomUUID(), tenantId, OutboxStatus.PENDING, 0, FIXED_OFFSET_TIME, null, null
		);
		outbox.recordPublishFailure(exact1000, 5, FIXED_OFFSET_TIME);
		assertThat(outbox.lastError()).hasSize(1_000);
		outbox.deferWithoutBudgetBurn(exact1000, Duration.ofSeconds(10), FIXED_OFFSET_TIME);
		assertThat(outbox.lastError()).hasSize(1_000);
		outbox.deferWithoutBudgetBurn(over1001, Duration.ofSeconds(10), FIXED_OFFSET_TIME);
		assertThat(outbox.lastError()).hasSize(1_000);
		OffsetDateTime releaseTime = FIXED_OFFSET_TIME.plusSeconds(30);
		outbox.releaseLeaseForImmediateRetry(releaseTime);
		assertThat(outbox.status()).isEqualTo(OutboxStatus.PENDING);
		assertThat(outbox.nextAttemptAt()).isEqualTo(releaseTime);
		outbox.markPublished(releaseTime);
		outbox.markPublished(releaseTime.plusMinutes(5));
		assertThat(outbox.publishedAt()).isEqualTo(releaseTime);
		assertThatThrownBy(() -> outbox.releaseLeaseForImmediateRetry(releaseTime))
			.isInstanceOf(IllegalStateException.class);

		// Dead-letter OutboxMessage must refuse both deferral and immediate lease release (no dead-letter resurrection)
		OutboxMessage deadOutbox = OutboxMessage.reconstitute(
			UUID.randomUUID(), tenantId, OutboxStatus.PENDING, 0, FIXED_OFFSET_TIME, null, null
		);
		deadOutbox.recordPublishFailure("fatal", 1, FIXED_OFFSET_TIME);
		assertThat(deadOutbox.status()).isEqualTo(OutboxStatus.DEAD_LETTER);
		assertThatThrownBy(() -> deadOutbox.deferWithoutBudgetBurn("cb-open", Duration.ofSeconds(30), releaseTime))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> deadOutbox.releaseLeaseForImmediateRetry(releaseTime))
			.isInstanceOf(IllegalStateException.class);

		AccountingVoucher voucher = AccountingVoucher.createPending(
			UUID.randomUUID(), tenantId, LocalDate.of(2026, 12, 27), UUID.randomUUID(),
			"VCH:MUT:1", "ERP_SIM", FIXED_OFFSET_TIME
		);
		voucher.recordDispatchFailure(exact1000, 3, FIXED_OFFSET_TIME);
		assertThat(voucher.lastError()).hasSize(1_000);
		voucher.recordDispatchFailure(over1001, 3, FIXED_OFFSET_TIME);
		assertThat(voucher.lastError()).hasSize(1_000);

		// ReconciliationSnapshot freshPending = pending - stalePending & alertable() == false when MATCHED
		ReconciliationSnapshot inFlightWithStale = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(
					UUID.randomUUID(), tenantId, LocalDate.of(2026, 12, 27), FIXED_OFFSET_TIME
				),
				new ReconciliationSnapshot.LedgerBookSummary(
					MoneyKrw.of(30_000L), MoneyKrw.of(30_000L),
					MoneyKrw.of(30_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO
				),
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(10_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
					MoneyKrw.of(20_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
					MoneyKrw.ZERO, 3, 1, 0, 0, 0, 0
				)
			)
		);
		assertThat(inFlightWithStale.details().get("freshPendingVoucherCount")).isEqualTo(2);
		assertThat(inFlightWithStale.alertable()).isTrue();

		ReconciliationSnapshot matched = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(
					UUID.randomUUID(), tenantId, LocalDate.of(2026, 12, 27), FIXED_OFFSET_TIME
				),
				new ReconciliationSnapshot.LedgerBookSummary(
					MoneyKrw.of(10_000L), MoneyKrw.of(10_000L),
					MoneyKrw.of(10_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO
				),
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(10_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
					0, 0, 0, 0, 0
				)
			)
		);
		assertThat(matched.status()).isEqualTo(ReconciliationStatus.MATCHED);
		assertThat(matched.alertable()).isFalse();

		// Normalizers (String overload, platformCode, coreFingerprint, MAX_ORDER_AMOUNT_KRW, WebhookJsonExtractor boundaries)
		BaeminSimNormalizer baeminNormalizer = new BaeminSimNormalizer();
		CoupangEatsSimNormalizer coupangNormalizer = new CoupangEatsSimNormalizer();
		YogiyoSimNormalizer yogiyoNormalizer = new YogiyoSimNormalizer();

		assertThat(baeminNormalizer.platformCode()).isEqualTo("BAEMIN_SIM");
		assertThat(coupangNormalizer.platformCode()).isEqualTo("COUPANG_EATS_SIM");
		assertThat(yogiyoNormalizer.platformCode()).isEqualTo("YOGIYO_SIM");

		NormalizedDeliveryCommand baeminCmd = baeminNormalizer.normalize("""
			{
			  "eventId": "evt-bm-1",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "STORE-A",
			  "orderNo": "BM-001",
			  "orderedAt": "2026-12-27T04:00:00Z",
			  "amounts": { "foodAmount": 100000000000, "deliveryTip": 3000 }
			}
			""");
		assertThat(baeminCmd.coreFingerprint().grossAmountKrw()).isEqualTo(SettlementOrderInput.MAX_ORDER_AMOUNT_KRW);
		assertThat(baeminCmd.coreFingerprint().externalOrderId()).isEqualTo("BM-001");

		NormalizedDeliveryCommand coupangCmd = coupangNormalizer.normalize("""
			{
			  "event_id": "evt-ce-1",
			  "action": "DELIVERED",
			  "merchant_store_id": "STORE-A",
			  "order_id": "CE-001",
			  "created_at_epoch_ms": 1798344000000,
			  "gross_krw": 22000,
			  "rider_fee_krw": 3000
			}
			""");
		assertThat(coupangCmd.platformCode()).isEqualTo("COUPANG_EATS_SIM");
		assertThat(coupangCmd.orderedAt()).isEqualTo(Instant.ofEpochMilli(1_798_344_000_000L));

		NormalizedDeliveryCommand yogiyoCmd = yogiyoNormalizer.normalize("""
			{
			  "meta": {
			    "eventId": "evt-yg-1",
			    "eventType": "COMPLETED",
			    "occurredAt": "2026-12-27T04:00:00Z"
			  },
			  "shop": { "code": "STORE-A" },
			  "order": { "id": "YG-001", "grossKrw": 18000, "deliveryKrw": 2000 }
			}
			""");
		assertThat(yogiyoCmd.platformCode()).isEqualTo("YOGIYO_SIM");

		assertThatThrownBy(() -> baeminNormalizer.normalize("   ")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> baeminNormalizer.normalize("[]")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> coupangNormalizer.normalize((tools.jackson.databind.JsonNode) null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> coupangNormalizer.normalize("""
			{
			  "event_id": "evt-ce-zero",
			  "action": "DELIVERED",
			  "merchant_store_id": "STORE-A",
			  "order_id": "CE-002",
			  "created_at_epoch_ms": 0,
			  "gross_krw": 10000
			}
			""")).isInstanceOf(IllegalArgumentException.class);
	}

	private static final class MutableTestClock extends Clock {
		private Instant currentInstant;

		private MutableTestClock(Instant initialInstant) {
			this.currentInstant = initialInstant;
		}

		void advance(Duration duration) {
			this.currentInstant = this.currentInstant.plus(duration);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return currentInstant;
		}
	}
}
