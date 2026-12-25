// ---
// title: settlebook-api/reconciliation/infra/ReconciliationAuditRepository
// description: '1계층·2계층 정산 대사 감사 스냅샷과 외부 차집합 이력을 영속 저장·조회하는 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 1계층 대사 스냅샷 및 2계층 외부 차집합 감사 원장의 저장·조회 책임을 다중 테이블 집계 쿼리와 분리해
//   각 어댑터의 크기와 복잡도를 낮춰야 한다.
// [동작] Spring Data JPA로 reconciliation_runs와 external_reconciliation_diffs를 저장·조회하고,
//   jOOQ로 기간별 1계층 대사 이력(최근 100건)을 안전하게 역직렬화해 반환한다.
// [확인] M4ReconciliationAndQueryOptimizationTest 및 AccountingPeriodAndExternalReconIntegrationTest로 검증한다.
// [한계] 차집합 항목 목록은 감사 레코드당 최대 500건으로 절단해 JSONB 비대화를 방지한다.

package com.settlebook.api.reconciliation.infra;

import static com.settlebook.api.jooq.Tables.RECONCILIATION_RUNS;

import com.settlebook.api.domain.settlement.ExternalReconciliationDiffEntity;
import com.settlebook.api.domain.settlement.ExternalReconciliationDiffJpaRepository;
import com.settlebook.api.domain.settlement.ReconciliationRunEntity;
import com.settlebook.api.domain.settlement.ReconciliationRunJpaRepository;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.reconciliation.domain.ReconciliationSnapshot;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Persistence adapter managing immutable Tier-1 reconciliation snapshots and Tier-2 external diff audit records.
 */
@Slf4j
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReconciliationAuditRepository {

	private static final int MAX_PERSISTED_DIFF_ITEMS = 500;
	private static final LocalDate MIN_FILTER_DATE = LocalDate.of(2000, 1, 1);
	private static final LocalDate MAX_FILTER_DATE = LocalDate.of(2100, 12, 31);

	private final ReconciliationRunJpaRepository reconciliationRunJpaRepository;
	private final ExternalReconciliationDiffJpaRepository externalDiffJpaRepository;
	private final DSLContext dsl;
	private final ObjectMapper objectMapper;

	public void saveSnapshot(ReconciliationSnapshot snapshot) {
		String detailsJson = objectMapper.writeValueAsString(snapshot.details());
		ReconciliationRunEntity entity = new ReconciliationRunEntity(
			snapshot.id(),
			snapshot.tenantId(),
			snapshot.businessDate(),
			snapshot.status().name(),
			snapshot.platformNetTotal().amountKrw(),
			snapshot.ledgerNetTotal().amountKrw(),
			snapshot.erpVoucherNetTotal().amountKrw(),
			snapshot.discrepancy().amountKrw(),
			detailsJson,
			snapshot.executedAt().toInstant()
		);
		reconciliationRunJpaRepository.saveAndFlush(entity);
	}

	public void saveExternalDiff(
		UUID id,
		UUID tenantId,
		ExternalReconciliationEvaluator.ExternalGroundTruthReport report,
		String executedByEmail,
		OffsetDateTime executedAt
	) {
		Map<String, Object> detailsMap = buildPersistedDiffDetails(report);
		String reasonCodesJson = objectMapper.writeValueAsString(report.reasonCodes());
		String detailsJson = objectMapper.writeValueAsString(detailsMap);
		ExternalReconciliationDiffEntity entity = new ExternalReconciliationDiffEntity(
			id,
			tenantId,
			report.businessDate(),
			report.status(),
			report.alertable(),
			reasonCodesJson,
			report.internalRun().id(),
			report.externalPlatformOrderCount(),
			report.internalOrderCount(),
			report.externalErpVoucherCount(),
			report.internalSentVoucherCount(),
			report.missingInSettlebookOrders().size(),
			report.extraInSettlebookOrders().size(),
			report.platformAmountDriftOrders().size(),
			report.missingInExternalErpVouchers().size(),
			report.orphanInExternalErpVouchers().size(),
			report.erpAmountDriftVouchers().size(),
			detailsJson,
			executedByEmail,
			executedAt.toInstant()
		);
		externalDiffJpaRepository.saveAndFlush(entity);
	}

	public List<ReconciliationService.ExternalReconciliationDiffView> findExternalDiffs(
		UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to
	) {
		List<ExternalReconciliationDiffEntity> entities = (from == null && to == null)
			? externalDiffJpaRepository.findTop50ByTenantIdOrderByBusinessDateDescExecutedAtDesc(tenantId)
			: externalDiffJpaRepository.findTop50ByTenantIdAndBusinessDateBetweenOrderByBusinessDateDescExecutedAtDesc(
				tenantId,
				from != null ? from : MIN_FILTER_DATE,
				to != null ? to : MAX_FILTER_DATE
			);
		return entities.stream().map(this::toExternalDiffView).toList();
	}

	public List<ReconciliationService.ReconciliationRunView> findRuns(@Nullable LocalDate from, @Nullable LocalDate to) {
		Condition condition = DSL.trueCondition();
		if (from != null) {
			condition = condition.and(RECONCILIATION_RUNS.BUSINESS_DATE.ge(from));
		}
		if (to != null) {
			condition = condition.and(RECONCILIATION_RUNS.BUSINESS_DATE.le(to));
		}
		return dsl.select(
				RECONCILIATION_RUNS.ID,
				RECONCILIATION_RUNS.BUSINESS_DATE,
				RECONCILIATION_RUNS.STATUS,
				RECONCILIATION_RUNS.PLATFORM_TOTAL_KRW,
				RECONCILIATION_RUNS.LEDGER_TOTAL_KRW,
				RECONCILIATION_RUNS.ERP_VOUCHER_TOTAL_KRW,
				RECONCILIATION_RUNS.DISCREPANCY_KRW,
				RECONCILIATION_RUNS.DETAILS,
				RECONCILIATION_RUNS.EXECUTED_AT
			)
			.from(RECONCILIATION_RUNS)
			.where(condition)
			.orderBy(RECONCILIATION_RUNS.BUSINESS_DATE.desc(), RECONCILIATION_RUNS.EXECUTED_AT.desc())
			.limit(100)
			.fetch(record -> {
				UUID runId = record.get(RECONCILIATION_RUNS.ID);
				Map<String, Object> parsedDetails = parseDetailsSafely(runId, record.get(RECONCILIATION_RUNS.DETAILS));
				return new ReconciliationService.ReconciliationRunView(
					runId,
					record.get(RECONCILIATION_RUNS.BUSINESS_DATE),
					record.get(RECONCILIATION_RUNS.STATUS),
					record.get(RECONCILIATION_RUNS.PLATFORM_TOTAL_KRW),
					record.get(RECONCILIATION_RUNS.LEDGER_TOTAL_KRW),
					record.get(RECONCILIATION_RUNS.ERP_VOUCHER_TOTAL_KRW),
					record.get(RECONCILIATION_RUNS.DISCREPANCY_KRW),
					parsedDetails,
					record.get(RECONCILIATION_RUNS.EXECUTED_AT)
				);
			});
	}

	private static Map<String, Object> buildPersistedDiffDetails(
		ExternalReconciliationEvaluator.ExternalGroundTruthReport report
	) {
		Map<String, Object> detailsMap = new LinkedHashMap<>();
		detailsMap.put("missingInSettlebookOrders", capList(report.missingInSettlebookOrders()));
		detailsMap.put("extraInSettlebookOrders", capList(report.extraInSettlebookOrders()));
		detailsMap.put("platformAmountDriftOrders", capList(report.platformAmountDriftOrders()));
		detailsMap.put("missingInExternalErpVouchers", capList(report.missingInExternalErpVouchers()));
		detailsMap.put("orphanInExternalErpVouchers", capList(report.orphanInExternalErpVouchers()));
		detailsMap.put("erpAmountDriftVouchers", capList(report.erpAmountDriftVouchers()));
		boolean truncated = Stream.of(
			report.missingInSettlebookOrders(),
			report.extraInSettlebookOrders(),
			report.platformAmountDriftOrders(),
			report.missingInExternalErpVouchers(),
			report.orphanInExternalErpVouchers(),
			report.erpAmountDriftVouchers()
		).anyMatch(items -> items.size() > MAX_PERSISTED_DIFF_ITEMS);
		detailsMap.put("truncated", truncated);
		return detailsMap;
	}

	private ReconciliationService.ExternalReconciliationDiffView toExternalDiffView(ExternalReconciliationDiffEntity entity) {
		return new ReconciliationService.ExternalReconciliationDiffView(
			entity.getId(),
			entity.getBusinessDate(),
			entity.getStatus(),
			entity.isAlertable(),
			parseStringListSafely(entity.getId(), entity.getReasonCodesJson()),
			entity.getInternalRunId(),
			entity.getExternalPlatformOrderCount(),
			entity.getInternalOrderCount(),
			entity.getExternalErpVoucherCount(),
			entity.getInternalSentVoucherCount(),
			entity.getMissingInSettlebookCount(),
			entity.getExtraInSettlebookCount(),
			entity.getPlatformAmountDriftCount(),
			entity.getMissingInErpCount(),
			entity.getOrphanInErpCount(),
			entity.getErpAmountDriftCount(),
			parseJsonObjectSafely(entity.getId(), entity.getDetailsJson()),
			entity.getExecutedByEmail(),
			OffsetDateTime.ofInstant(entity.getExecutedAt(), ZoneOffset.UTC)
		);
	}

	private static List<String> capList(List<String> items) {
		if (items.size() <= MAX_PERSISTED_DIFF_ITEMS) {
			return items;
		}
		return items.subList(0, MAX_PERSISTED_DIFF_ITEMS);
	}

	@SuppressWarnings("unchecked")
	private List<String> parseStringListSafely(UUID diffId, String rawJson) {
		if (rawJson == null || rawJson.isBlank()) {
			return List.of("MATCHED");
		}
		try {
			List<Object> raw = objectMapper.readValue(rawJson, List.class);
			if (raw == null || raw.isEmpty()) {
				return List.of("MATCHED");
			}
			return raw.stream().map(String::valueOf).toList();
		} catch (JacksonException exception) {
			log.error("Corrupted external reconciliation reasonCodes JSONB diffId={}", diffId, exception);
			return List.of("CORRUPTED_REASON_CODES");
		}
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> parseJsonObjectSafely(UUID diffId, String rawJson) {
		if (rawJson == null || rawJson.isBlank()) {
			return Map.of();
		}
		try {
			Map<String, Object> parsed = objectMapper.readValue(rawJson, Map.class);
			return parsed != null ? parsed : Map.of();
		} catch (JacksonException exception) {
			log.error("Corrupted external reconciliation details JSONB diffId={}", diffId, exception);
			return Map.of("corruptedDetails", true);
		}
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> parseDetailsSafely(UUID runId, JSONB rawDetails) {
		if (rawDetails == null || rawDetails.data() == null || rawDetails.data().isBlank()) {
			return Map.of();
		}
		try {
			Map<String, Object> parsed = objectMapper.readValue(rawDetails.data(), Map.class);
			return parsed != null ? parsed : Map.of();
		} catch (JacksonException exception) {
			log.error("Corrupted reconciliation details JSONB runId={}", runId, exception);
			return Map.of("corruptedDetails", true);
		}
	}
}
