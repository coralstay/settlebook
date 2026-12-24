// ---
// title: settlebook-api/feature/infra/AuditTelemetryHook
// description: 'CNCF OpenFeature 평가 생명주기 4단계(before/after/error/finallyAfter)를 SLF4J·Micrometer 감사 지표로 연결하는 Hook'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 도메인 서비스마다 플래그 평가 로그와 메트릭 코드를 중복 삽입하면 관심사가 뒤섞인다.
//   OpenFeature 공식 Hook 인터페이스를 통해 평가 결과·이유·오류를 일관된 횡단 관심사로 기록한다.
// [동작] after/error/finallyAfter 단계에서 SLF4J 구조화 로그, 선택적 Micrometer Counter,
//   스레드 안전 유한 감사 링 버퍼와 오류·완료 카운터를 갱신한다.
// [확인] OpenFeatureOopTest에서 OpenFeature Client 호출 시 훅 실행·Micrometer 카운터 증가를 단언한다.
// [한계] 인메모리 링 버퍼(최대 256건)는 최근 진단 용도이며 장기 보관 감사는 Prometheus/Cloud Logging이 담당한다.

package com.settlebook.api.feature.infra;

import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.Hook;
import dev.openfeature.sdk.HookContext;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AuditTelemetryHook implements Hook<Object> {

	public record AuditRecord(
		String flagKey,
		Object value,
		String variant,
		String reason,
		String errorCode,
		String targetingKey
	) {
	}

	public static final String METRIC_EVALUATIONS_TOTAL = "settlebook_feature_flag_evaluations_total";

	private static final Logger log = LoggerFactory.getLogger(AuditTelemetryHook.class);
	private static final int MAX_RECORDS = 256;

	private final MeterRegistry meterRegistry;
	private final ConcurrentLinkedDeque<AuditRecord> records = new ConcurrentLinkedDeque<>();
	private final AtomicLong afterCount = new AtomicLong();
	private final AtomicLong errorCount = new AtomicLong();
	private final AtomicLong finallyCount = new AtomicLong();

	public AuditTelemetryHook() {
		this(null);
	}

	public AuditTelemetryHook(MeterRegistry meterRegistry) {
		this.meterRegistry = meterRegistry;
	}

	@Override
	public Optional<EvaluationContext> before(HookContext<Object> hookContext, Map<String, Object> hints) {
		return Optional.empty();
	}

	@Override
	public void after(HookContext<Object> hookContext, FlagEvaluationDetails<Object> details, Map<String, Object> hints) {
		String reason = details.getReason() == null ? "UNKNOWN" : details.getReason();
		String variant = details.getVariant() == null ? "none" : details.getVariant();
		String errorCode = details.getErrorCode() == null ? null : details.getErrorCode().name();
		String targetingKey = hookContext.getCtx() == null ? null : hookContext.getCtx().getTargetingKey();

		AuditRecord record = new AuditRecord(
			details.getFlagKey(),
			details.getValue(),
			variant,
			reason,
			errorCode,
			targetingKey
		);
		records.addLast(record);
		while (records.size() > MAX_RECORDS) {
			records.pollFirst();
		}
		afterCount.incrementAndGet();

		if (meterRegistry != null) {
			meterRegistry.counter(
				METRIC_EVALUATIONS_TOTAL,
				"flag", details.getFlagKey(),
				"reason", reason,
				"variant", variant
			).increment();
		}
		log.debug(
			"OpenFeature evaluated flag={} value={} variant={} reason={} targetingKey={}",
			record.flagKey(),
			record.value(),
			record.variant(),
			record.reason(),
			record.targetingKey()
		);
	}

	@Override
	public void error(HookContext<Object> hookContext, Exception error, Map<String, Object> hints) {
		errorCount.incrementAndGet();
		log.warn("OpenFeature evaluation error flag={} message={}", hookContext.getFlagKey(), error.getMessage());
	}

	@Override
	public void finallyAfter(HookContext<Object> hookContext, FlagEvaluationDetails<Object> details, Map<String, Object> hints) {
		finallyCount.incrementAndGet();
	}

	public List<AuditRecord> recentRecords() {
		return List.copyOf(records);
	}

	public long afterCount() {
		return afterCount.get();
	}

	public long errorCount() {
		return errorCount.get();
	}

	public long finallyCount() {
		return finallyCount.get();
	}
}
