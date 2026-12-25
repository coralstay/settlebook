// ---
// title: settlebook-api/experiment/application/ExperimentReportCatalog
// description: '클래스패스 실측 정본(baseline.json·after.json)을 파싱해 전후 비교 리포트·구조적 한계·재현 명령어 카탈로그를 조립하는 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 웹 콘솔 리포트 화면에 수치를 하드코딩하면 마크다운 리포트나 실측 JSON 스냅샷과 값이 어긋난다.
//   단일 정본 JSON(resources/experiments/baseline.json·after.json)만 파싱해 비교 지표를 기계적으로 생성해야 한다.
// [동작] 생성자 주입된 ObjectMapper로 클래스패스 JSON 두 파일을 읽어 C1~R4 시나리오별 지표 비교,
//   동시성·분산 시스템의 남은 4대 구조적 한계, 재현 명령어 목록을 ExperimentReportView로 조립한다.
// [확인] ExperimentLabIntegrationTest와 make experiment-report-check로 정본 1:1 일치를 검증한다.
// [한계] 정본 JSON 파일이 패키징에서 누락되면 요청 시 IllegalStateException으로 즉시 실패(fail-closed)한다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.experiment.application.ExperimentViews.ExperimentReportView;
import com.settlebook.api.experiment.application.ExperimentViews.ExperimentScenarioReportView;
import com.settlebook.api.experiment.application.ExperimentViews.MetricComparisonView;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Loads the canonical measured baseline/after JSON snapshots from classpath and builds the structured report view.
 */
@Component
@RequiredArgsConstructor
public class ExperimentReportCatalog {

	private static final String REPORT_DATE = "2026-12-17";
	private static final String BASELINE_RESOURCE = "experiments/baseline.json";
	private static final String AFTER_RESOURCE = "experiments/after.json";

	private final ObjectMapper objectMapper;

	public ExperimentReportView loadReport() {
		JsonNode before = readJsonResource(BASELINE_RESOURCE);
		JsonNode after = readJsonResource(AFTER_RESOURCE);

		List<ExperimentScenarioReportView> scenarios = List.of(
			buildC1(before, after),
			buildC2(before, after),
			buildC3(before, after),
			buildR1(before, after),
			buildR2(before, after),
			buildR3(before, after),
			buildR4(before, after)
		);

		return new ExperimentReportView(
			REPORT_DATE,
			scenarios,
			ExperimentReportStaticCatalog.ARCHITECTURAL_LIMITS,
			ExperimentReportStaticCatalog.REPRODUCIBLE_COMMANDS
		);
	}

	private ExperimentScenarioReportView buildC1(JsonNode before, JsonNode after) {
		JsonNode bFlat = before.path("expC1_webhookContention").path("flatRate");
		JsonNode aFlat = after.path("expC1_webhookContention").path("flatRate");
		JsonNode bTier = before.path("expC1_webhookContention").path("tieredProgressive");
		JsonNode aTier = after.path("expC1_webhookContention").path("tieredProgressive");
		return new ExperimentScenarioReportView(
			"C1",
			"CONCURRENCY",
			"웹훅 중복 폭주(12스레드) + 신규 주문(4스레드) 동시 경합",
			"배달 플랫폼 중복 재전송 12스레드와 신규 주문 4스레드가 동일 가맹점에 동시 유입될 때 정액제/누진제 행 잠금 경합과 계산 정확도를 측정합니다.",
			"중복 이벤트를 잠금 획득 전에 선제거하고 누진 로열티(TIERED_PROGRESSIVE)만 FOR NO KEY UPDATE 잠금·월 누적 매출 조회를 수행하며 정액제(FLAT_RATE)는 무잠금·월매출 조회 생략 경로로 처리합니다.",
			"오류 0건, 정액제·누진제 5회 교차 반복 전 라운드 주문 각 5건 및 로열티 3,000 KRW / 4,400 KRW 정확 일치",
			"make experiment SCENARIO=C1",
			List.of(
				exactMetric("tiered.royaltyFeeKrw", "누진제 로열티 정산 합계 (KRW · 결정론적)", bTier.path("royaltyFeeKrw"), aTier.path("royaltyFeeKrw"), true),
				exactMetric("tiered.errors", "동시 처리 오류 건수 (결정론적)", bTier.path("errors"), aTier.path("errors"), true),
				observationalMetric("tiered.freshP50Ms", "누진제 신규 주문 p50 지연 (ms · 워밍업 2회 · 교차 5회 n=20)", bTier.path("freshP50Ms"), aTier.path("freshP50Ms")),
				observationalMetric("tiered.freshP95Ms", "누진제 신규 주문 p95 지연 (ms · 워밍업 2회 · 교차 5회 n=20)", bTier.path("freshP95Ms"), aTier.path("freshP95Ms")),
				observationalMetric("flat.freshP95Ms", "정액제 신규 주문 p95 지연 (ms · 워밍업 2회 · 교차 5회 n=20)", bFlat.path("freshP95Ms"), aFlat.path("freshP95Ms")),
				observationalMetric("flat.wallMs", "정액제 중앙 완료 시간 (ms · 워밍업 2회 · 교차 5회)", bFlat.path("wallMs"), aFlat.path("wallMs")),
				observationalMetric("tiered.wallMs", "누진제 중앙 완료 시간 (ms · 워밍업 2회 · 교차 5회)", bTier.path("wallMs"), aTier.path("wallMs")),
				observationalMetric("flat.dupP95Ms", "정액제 중복 차단 p95 지연 (ms · 워밍업 2회 · 교차 5회 n=60)", bFlat.path("dupP95Ms"), aFlat.path("dupP95Ms"))
			)
		);
	}

	private ExperimentScenarioReportView buildC2(JsonNode before, JsonNode after) {
		JsonNode beforeMetrics = before.path("expC2_singleVoucherAmplification");
		JsonNode afterMetrics = after.path("expC2_singleVoucherAmplification");
		return new ExperimentScenarioReportView(
			"C2",
			"CONCURRENCY",
			"단일 전표 8스레드 동시 전송 증폭 및 회로 차단기 오개방",
			"재시도 워커와 수동 재전송이 같은 전표 1건을 동시에 8스레드로 호출하면 외부 POST 호출이 8배 증폭되고 장애 전표 1건이 테넌트 전체 회로 차단기를 OPEN 시킵니다.",
			"VoucherDispatchService에 전표 식별자 기준 단일 비행 병합(Single-Flight)을 적용해 동시 호출 8건을 1회 외부 실행에 합류시켰습니다.",
			"정상/503 모두 외부 POST 1회, 회로 차단기 실패 누적 1회, 회로 차단기 상태 CLOSED 유지",
			"make experiment SCENARIO=C2",
			List.of(
				numericMetric("erpPostCallsOnSuccess", "정상 응답 시 외부 POST 호출 수", beforeMetrics.path("erpPostCallsOnSuccess"), afterMetrics.path("erpPostCallsOnSuccess"), true),
				numericMetric("erpPostCallsOn503", "HTTP 503 장애 시 외부 POST 호출 수", beforeMetrics.path("erpPostCallsOn503"), afterMetrics.path("erpPostCallsOn503"), true),
				numericMetric("cbFailedCalls", "단일 전표로 누적된 회로 차단기 실패 수", beforeMetrics.path("circuitBreakerFailedCallsFromSingleVoucher"), afterMetrics.path("circuitBreakerFailedCallsFromSingleVoucher"), true),
				stateMetric("cbState", "실행 직후 회로 차단기 상태", beforeMetrics.path("circuitBreakerStateAfterSingleVoucher"), afterMetrics.path("circuitBreakerStateAfterSingleVoucher"), "CLOSED")
			)
		);
	}

	private ExperimentScenarioReportView buildC3(JsonNode before, JsonNode after) {
		JsonNode beforeMetrics = before.path("expC3_liveReconciliationInFlight");
		JsonNode afterMetrics = after.path("expC3_liveReconciliationInFlight");
		return new ExperimentScenarioReportView(
			"C3",
			"CONCURRENCY",
			"활성 트래픽 중 실시간 3자 대사 및 진행 중 오탐 경보",
			"비동기 전표 전송(PENDING)이 진행 중인 상태에서 3자 대사를 실행하면 정상 전송 중인 전표까지 불일치 경보(MISMATCHED)로 오탐됩니다.",
			"REPEATABLE READ 스냅샷 + 자문 락을 유지하면서 5분 유예 구간 내 진행 중 전표를 PIPELINE_IN_FLIGHT(alertable=false)로 분류했습니다.",
			"찢어진 읽기 0건, 진행 중 거짓 경보 0건, 유예 구간 정상 분류 확인",
			"make experiment SCENARIO=C3",
			List.of(
				numericMetric("falsePositive", "진행 중 전표 거짓 경보 건수 (결정론적)", beforeMetrics.path("falsePositiveMismatchedOnFreshPending"), afterMetrics.path("falsePositiveMismatchedOnFreshPending"), true),
				numericMetric("inFlightClassified", "PIPELINE_IN_FLIGHT 정상 분류 건수", beforeMetrics.path("inFlightClassified"), afterMetrics.path("inFlightClassified"), false),
				exactMetric("tornReads", "찢어진 읽기(Torn Read) 건수 (결정론적)", beforeMetrics.path("tornReads"), afterMetrics.path("tornReads"), true),
				observationalMetric("p95LatencyMs", "실시간 대사 p95 지연 시간 (ms · 참고 소표본 n=8)", beforeMetrics.path("p95LatencyMs"), afterMetrics.path("p95LatencyMs"))
			)
		);
	}

	private ExperimentScenarioReportView buildR1(JsonNode before, JsonNode after) {
		JsonNode beforeMetrics = before.path("expR1_to_R4_reconciliationFaults").path("R1_silentWebhookDrop_1of5Missing");
		JsonNode afterMetrics = after.path("expR1_to_R4_reconciliationFaults").path("R1_silentWebhookDrop_1of5Missing");
		return new ExperimentScenarioReportView(
			"R1",
			"RECONCILIATION",
			"배달 플랫폼 웹훅 침묵 유실 (정산서 5건 중 1건 미도달)",
			"웹훅이 Settlebook에 아예 도착하지 않으면 내부 주문·원장·전표가 모두 4건으로 같아 1계층 내부 대사가 MATCHED(0 KRW)로 오판합니다.",
			"2계층 외부 원천 대사(POST /api/v1/reconciliations/verify-external)에서 외부 정산서 주문 키와 내부 주문 키의 차집합을 비교합니다.",
			"1계층 MATCHED(0 KRW) 한계를 보완해 2계층에서 누락 주문 1건(MISMATCHED) 정확 탐지",
			"make experiment SCENARIO=R1",
			List.of(
				stateMetric("tier1", "1계층 내부 대사 탐지 여부", beforeMetrics.path("detectedByInternalTier1"), afterMetrics.path("detectedByInternalTier1"), "false"),
				stateMetric("tier2", "2계층 외부 원천 대사 탐지 여부", beforeMetrics.path("detectedByTier2External"), afterMetrics.path("detectedByTier2External"), "true"),
				stateMetric("missingOrdersCount", "탐지된 누락 주문 건수", beforeMetrics.path("missingOrdersCount"), afterMetrics.path("missingOrdersCount"), "1")
			)
		);
	}

	private ExperimentScenarioReportView buildR2(JsonNode before, JsonNode after) {
		JsonNode beforeMetrics = before.path("expR1_to_R4_reconciliationFaults").path("R2_erpManualDeleteAndOrphan");
		JsonNode afterMetrics = after.path("expR1_to_R4_reconciliationFaults").path("R2_erpManualDeleteAndOrphan");
		return new ExperimentScenarioReportView(
			"R2",
			"RECONCILIATION",
			"외부 회계 수동 삭제(1건) + 시점 복구 고아 전표(1건)",
			"외부 회계 담당자가 전표를 수동 삭제하거나 데이터베이스 시점 복구(PITR) 뒤 고아 전표가 남아도 Settlebook 내부 SENT 테이블은 이를 알지 못합니다.",
			"트랜잭션 밖에서 외부 GET /erp/v1/vouchers(명시적 ISO-8601 날짜 파라미터)를 직접 조회해 내부 SENT 전표 키 집합과 양방향 대조합니다.",
			"외부 누락 전표 1건 + 외부 고아 전표 1건 동시 탐지(MISMATCHED)",
			"make experiment SCENARIO=R2",
			List.of(
				stateMetric("tier1", "1계층 내부 대사 탐지 여부", beforeMetrics.path("detectedByInternalTier1"), afterMetrics.path("detectedByInternalTier1"), "false"),
				stateMetric("tier2", "2계층 외부 원천 대사 탐지 여부", beforeMetrics.path("detectedByTier2External"), afterMetrics.path("detectedByTier2External"), "true"),
				stateMetric("missingInErpCount", "외부 원장 누락 전표 건수", beforeMetrics.path("missingInErpCount"), afterMetrics.path("missingInErpCount"), "1"),
				stateMetric("orphanInErpCount", "외부 원장 고아 전표 건수", beforeMetrics.path("orphanInErpCount"), afterMetrics.path("orphanInErpCount"), "1")
			)
		);
	}

	private ExperimentScenarioReportView buildR3(JsonNode before, JsonNode after) {
		JsonNode beforeMetrics = before.path("expR1_to_R4_reconciliationFaults").path("R3_offsettingSumZeroKeyDivergence");
		JsonNode afterMetrics = after.path("expR1_to_R4_reconciliationFaults").path("R3_offsettingSumZeroKeyDivergence");
		return new ExperimentScenarioReportView(
			"R3",
			"RECONCILIATION",
			"합계 0원 상쇄 불일치 (+22,000 누락 / -22,000 초과)",
			"주문 A가 누락되고 같은 금액의 초과 주문 EXTRA가 존재하면 일별 금액 합계가 완전히 같아 합계 기반 대사가 불일치를 은폐합니다.",
			"ExternalReconciliationEvaluator 순수 차집합 엔진으로 주문 키 집합의 누락(missing)과 초과(extra)를 독립 버킷으로 분리 보고합니다.",
			"합계 차액 0 KRW여도 누락 주문 1건·초과 주문 1건 동시 탐지(MISMATCHED)",
			"make experiment SCENARIO=R3",
			List.of(
				stateMetric("tier1", "1계층 내부 대사 탐지 여부", beforeMetrics.path("detectedByInternalTier1"), afterMetrics.path("detectedByInternalTier1"), "false"),
				stateMetric("tier2", "2계층 외부 원천 대사 탐지 여부", beforeMetrics.path("detectedByTier2External"), afterMetrics.path("detectedByTier2External"), "true"),
				stateMetric("missingOrdersCount", "누락 주문 건수", beforeMetrics.path("missingOrdersCount"), afterMetrics.path("missingOrdersCount"), "1"),
				stateMetric("extraOrdersCount", "초과 주문 건수", beforeMetrics.path("extraOrdersCount"), afterMetrics.path("extraOrdersCount"), "1")
			)
		);
	}

	private ExperimentScenarioReportView buildR4(JsonNode before, JsonNode after) {
		JsonNode beforeMetrics = before.path("expR1_to_R4_reconciliationFaults").path("R4_commitThenTimeoutRetry");
		JsonNode afterMetrics = after.path("expR1_to_R4_reconciliationFaults").path("R4_commitThenTimeoutRetry");
		return new ExperimentScenarioReportView(
			"R4",
			"RECONCILIATION",
			"외부 커밋 후 504 시간 초과 재시도 (재시도 전 선조회)",
			"외부 회계 시스템이 전표를 저장한 직후 응답이 504 시간 초과되면, 재시도 워커가 블라인드 POST를 다시 보내 중복 요청을 유발합니다.",
			"attemptCount > 0 또는 비-PENDING 재시도 전에 GET /erp/v1/vouchers?idempotencyKey=... 선조회를 실행해 기커밋 전표를 중복 POST 없이 SENT로 회수합니다.",
			"1차 시도 FAILED 후 2차 재시도에서 GET 선조회 1회만으로 SENT 복구(총 POST 1회)",
			"make experiment SCENARIO=R4",
			List.of(
				numericMetric("totalErpGetProbes", "재시도 전 외부 GET 선조회 횟수", beforeMetrics.path("totalErpGetProbes"), afterMetrics.path("totalErpGetProbes"), false),
				numericMetric("totalErpPostCalls", "누적 외부 POST 전송 횟수", beforeMetrics.path("totalErpPostCalls"), afterMetrics.path("totalErpPostCalls"), true),
				exactMetric("retryAttemptStatus", "재시도 최종 전표 상태", beforeMetrics.path("retryAttemptStatus"), afterMetrics.path("retryAttemptStatus"), true)
			)
		);
	}

	private static MetricComparisonView numericMetric(
		String key,
		String label,
		JsonNode beforeNode,
		JsonNode afterNode,
		boolean lowerIsBetter
	) {
		long beforeValue = beforeNode.asLong(0L);
		long afterValue = afterNode.asLong(0L);
		long diff = afterValue - beforeValue;
		String delta = diff == 0L ? "0" : String.format("%+d", diff);
		boolean improved = lowerIsBetter ? afterValue < beforeValue : afterValue > beforeValue;
		return new MetricComparisonView(key, label, String.valueOf(beforeValue), String.valueOf(afterValue), delta, improved);
	}

	private static MetricComparisonView observationalMetric(
		String key,
		String label,
		JsonNode beforeNode,
		JsonNode afterNode
	) {
		long beforeValue = beforeNode.asLong(0L);
		long afterValue = afterNode.asLong(0L);
		long diff = afterValue - beforeValue;
		String delta = (diff == 0L ? "0" : String.format("%+d", diff)) + " (참고)";
		return new MetricComparisonView(key, label, String.valueOf(beforeValue), String.valueOf(afterValue), delta, false);
	}

	private static MetricComparisonView exactMetric(
		String key,
		String label,
		JsonNode beforeNode,
		JsonNode afterNode,
		boolean healthy
	) {
		String beforeText = formatNode(beforeNode);
		String afterText = formatNode(afterNode);
		String delta = beforeText.equals(afterText) ? "유지" : beforeText + " -> " + afterText;
		return new MetricComparisonView(key, label, beforeText, afterText, delta, healthy);
	}

	private static MetricComparisonView stateMetric(
		String key,
		String label,
		JsonNode beforeNode,
		JsonNode afterNode,
		String targetValue
	) {
		String beforeText = formatNode(beforeNode);
		String afterText = formatNode(afterNode);
		String delta = beforeText.equals(afterText) ? "유지" : beforeText + " -> " + afterText;
		boolean improved = targetValue.equals(afterText) && !targetValue.equals(beforeText);
		return new MetricComparisonView(key, label, beforeText, afterText, delta, improved);
	}

	private static String formatNode(JsonNode node) {
		if (node == null || node.isMissingNode() || node.isNull()) {
			return "-";
		}
		if (node.isTextual()) {
			return node.asString();
		}
		if (node.isBoolean()) {
			return String.valueOf(node.asBoolean());
		}
		if (node.isNumber()) {
			return node.asString();
		}
		return node.toString();
	}

	private JsonNode readJsonResource(String path) {
		ClassPathResource resource = new ClassPathResource(path);
		try (InputStream resourceStream = resource.getInputStream()) {
			return objectMapper.readTree(resourceStream);
		} catch (IOException readException) {
			throw new IllegalStateException("실험 정본 리소스를 읽을 수 없습니다: " + path, readException);
		}
	}
}
