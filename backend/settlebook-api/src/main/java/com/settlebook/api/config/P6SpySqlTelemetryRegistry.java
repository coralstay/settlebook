// ---
// title: settlebook-api/config/P6SpySqlTelemetryRegistry
// description: 'P6Spy 4대 SQL 이상 탐지(슬로우·N+1·위험 패턴·오류)·Micrometer 계측·구조화 JSONL 출력 및 인메모리 링 버퍼 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-02'
// ---
// [왜] 모든 SQL을 운영 로그에 무차별 기록하면 Cloud Run 1 vCPU 지연과 Cloud Logging 비용이 급증하므로,
//   운영에서는 4대 이상 징후만 구조화 JSONL과 Micrometer 지표로 출력하고, 테스트·리포팅 모드에서만 전체 템플릿을 JSONL 파일로 집계해야 한다.
// [동작] ThreadLocal 요청 범위 N+1 카운터, 슬로우 쿼리 임계치, 위험 패턴, SQLException sqlState를 종합 판정해
//   이상 발생 시 WARN P6SPY_SQL_ANOMALY 로그를 출력하고, 리포트 출력 경로 지정 시 파라미터 비노출 JSONL을 파일에 추가 기록한다.
// [확인] P6SpySqlObservabilityIntegrationTest 및 scripts/reports/generate_sql_telemetry_report.py로 검증한다.
// [한계] 인메모리 링 버퍼는 진단·테스트용 유한 크기(기본 500건)로 제한되며 장기 집계는 JSONL 리포트·Cloud Logging이 담당한다.

package com.settlebook.api.config;

import com.settlebook.api.kernel.LogSanitizer;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Thread-safe registry for parameter-free P6Spy SQL telemetry, 4-class anomaly detection, and JSONL export.
 */
@Slf4j
public class P6SpySqlTelemetryRegistry {

	private static final ThreadLocal<Map<String, Integer>> REQUEST_TEMPLATE_COUNTS = new ThreadLocal<>();

	private final P6SpyObservabilityProperties properties;
	private final Supplier<@Nullable MeterRegistry> meterRegistrySupplier;
	private final ConcurrentLinkedDeque<P6SpySqlRecord> recentRecords = new ConcurrentLinkedDeque<>();
	private final Object fileWriteLock = new Object();

	public P6SpySqlTelemetryRegistry(P6SpyObservabilityProperties properties, MeterRegistry meterRegistry) {
		this.properties = properties;
		this.meterRegistrySupplier = () -> meterRegistry;
	}

	public P6SpySqlTelemetryRegistry(
		P6SpyObservabilityProperties properties,
		ObjectProvider<MeterRegistry> meterRegistryProvider
	) {
		this.properties = properties;
		this.meterRegistrySupplier = meterRegistryProvider::getIfAvailable;
	}

	public void beginRequestScope() {
		REQUEST_TEMPLATE_COUNTS.set(new HashMap<>());
	}

	public void clearRequestScope() {
		REQUEST_TEMPLATE_COUNTS.remove();
	}

	public void recordExecution(String rawPreparedSql, long elapsedMillis, @Nullable SQLException sqlException) {
		if (!properties.isEnabled()) {
			return;
		}
		String normalizedSql = P6SpySqlNormalizer.sanitizePreparedSql(rawPreparedSql);
		if (P6SpySqlNormalizer.isIgnorableHeartbeatSql(normalizedSql)) {
			return;
		}
		String queryType = P6SpySqlNormalizer.classifyQueryType(normalizedSql);
		List<String> tables = P6SpySqlNormalizer.extractTableNames(normalizedSql);
		String sqlHash = P6SpySqlNormalizer.sha256Short(normalizedSql);
		int repeatCount = incrementRequestRepeatCount(sqlHash, queryType);
		String sqlState = extractSqlState(sqlException);
		List<String> anomalies = evaluateAnomalies(normalizedSql, queryType, tables, elapsedMillis, repeatCount, sqlException);

		recordMicrometerCounters(queryType, anomalies);

		boolean shouldCapture = !anomalies.isEmpty() || properties.isCaptureAllForReport() || !properties.getTelemetryJsonlPath().isEmpty();
		if (!shouldCapture) {
			return;
		}
		P6SpySqlRecord record = new P6SpySqlRecord(
			Instant.now().toString(),
			sanitizeMdcValue("traceId", "SYSTEM_OR_BACKGROUND"),
			sanitizeMdcValue("tenantId", "NONE"),
			queryType,
			sqlHash,
			Math.max(0L, elapsedMillis),
			repeatCount,
			sqlState,
			tables,
			anomalies,
			normalizedSql
		);
		appendToRingBuffer(record);
		String jsonLine = P6SpySqlNormalizer.toJsonLine(record);
		if (!anomalies.isEmpty()) {
			log.warn("P6SPY_SQL_ANOMALY {}", jsonLine);
		}
		appendToJsonlFileIfConfigured(jsonLine);
	}

	public List<P6SpySqlRecord> snapshotRecentRecords() {
		return List.copyOf(recentRecords);
	}

	public void clearRecentRecords() {
		recentRecords.clear();
	}

	private void recordMicrometerCounters(String queryType, List<String> anomalies) {
		MeterRegistry meterRegistry = meterRegistrySupplier.get();
		if (meterRegistry == null) {
			return;
		}
		meterRegistry.counter("settlebook.sql.p6spy.queries.total", "type", queryType).increment();
		for (String anomalyKind : anomalies) {
			meterRegistry.counter("settlebook.sql.p6spy.anomalies.total", "kind", anomalyKind).increment();
		}
	}

	private int incrementRequestRepeatCount(String sqlHash, String queryType) {
		if ("RLS_PLUMBING".equals(queryType)) {
			return 1;
		}
		Map<String, Integer> counts = REQUEST_TEMPLATE_COUNTS.get();
		if (counts == null) {
			return 1;
		}
		return counts.merge(sqlHash, 1, Integer::sum);
	}

	private List<String> evaluateAnomalies(
		String normalizedSql,
		String queryType,
		List<String> tables,
		long elapsedMillis,
		int repeatCount,
		@Nullable SQLException sqlException
	) {
		List<String> anomalies = new ArrayList<>();
		if (elapsedMillis >= properties.getSlowQueryThresholdMs()) {
			anomalies.add("SLOW_QUERY");
		}
		if (repeatCount >= properties.getNPlusOneThresholdPerRequest()) {
			anomalies.add("N_PLUS_ONE_SUSPECT");
		}
		anomalies.addAll(P6SpySqlNormalizer.detectUnsafePatterns(normalizedSql, queryType, tables));
		if (sqlException != null) {
			anomalies.add("SQL_EXECUTION_ERROR");
		}
		return List.copyOf(anomalies);
	}

	private static String extractSqlState(@Nullable SQLException sqlException) {
		if (sqlException == null) {
			return "";
		}
		String state = sqlException.getSQLState();
		return state == null ? "UNKNOWN" : LogSanitizer.sanitize(state);
	}

	private static String sanitizeMdcValue(String key, String fallback) {
		String raw = MDC.get(key);
		if (raw == null || raw.isBlank()) {
			return fallback;
		}
		return LogSanitizer.sanitize(raw);
	}

	private void appendToRingBuffer(P6SpySqlRecord record) {
		recentRecords.addLast(record);
		int limit = properties.getMaxInMemoryRecords();
		while (recentRecords.size() > limit) {
			recentRecords.pollFirst();
		}
	}

	private void appendToJsonlFileIfConfigured(String jsonLine) {
		String rawPath = properties.getTelemetryJsonlPath();
		if (rawPath.isEmpty()) {
			return;
		}
		Path outputPath = Path.of(rawPath);
		synchronized (fileWriteLock) {
			try {
				Path parent = outputPath.getParent();
				if (parent != null) {
					Files.createDirectories(parent);
				}
				Files.writeString(
					outputPath,
					jsonLine + "\n",
					StandardCharsets.UTF_8,
					StandardOpenOption.CREATE,
					StandardOpenOption.APPEND
				);
			} catch (IOException writeFailure) {
				log.debug("Failed to append P6Spy JSONL telemetry: {}", LogSanitizer.sanitize(writeFailure.getMessage()));
			}
		}
	}

	public record P6SpySqlRecord(
		String timestampUtc,
		String traceId,
		String tenantId,
		String queryType,
		String sqlHash,
		long elapsedMillis,
		int requestRepeatCount,
		String sqlState,
		List<String> tables,
		List<String> anomalies,
		String preparedSql
	) {
		public boolean hasAnomalies() {
			return !anomalies.isEmpty();
		}
	}
}
