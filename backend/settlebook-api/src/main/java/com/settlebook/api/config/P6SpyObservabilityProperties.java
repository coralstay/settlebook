// ---
// title: settlebook-api/config/P6SpyObservabilityProperties
// description: '파라미터 비노출 P6Spy SQL 이상 탐지·텔레메트리 리포팅 설정 프로퍼티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] 운영(Tier 0)에서는 정상 고속 쿼리 로그 폭발을 막고 4대 이상 징후만 구조화 기록하며,
//   개발·CI 테스트에서는 전체 SQL 리포팅 JSONL을 선택 수집할 수 있도록 임계치와 모드를 외부 설정으로 분리해야 한다.
// [동작] settlebook.sql-observability.p6spy.* 프로퍼티를 바인딩해 활성화 여부, 슬로우 쿼리 임계치(ms),
//   요청당 N+1 임계치, 전체 캡처 여부, JSONL 출력 경로, 인메모리 링 버퍼 크기를 제공한다.
// [확인] P6SpySqlObservabilityIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 바인딩 파라미터 실제 값을 기록하는 옵션은 보안 정책(PIPA·OWASP A09)상 의도적으로 제공하지 않는다.

package com.settlebook.api.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for parameter-free P6Spy SQL anomaly detection and JSONL telemetry export.
 */
@ConfigurationProperties(prefix = "settlebook.sql-observability.p6spy")
public class P6SpyObservabilityProperties {

	private boolean enabled = true;
	private long slowQueryThresholdMs = 100L;
	private int nPlusOneThresholdPerRequest = 15;
	private boolean captureAllForReport = false;
	private String telemetryJsonlPath = "";
	private boolean telemetryPathExplicitlyCleared = false;
	private int maxInMemoryRecords = 500;

	public boolean isEnabled() {
		return enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public long getSlowQueryThresholdMs() {
		return Math.max(1L, slowQueryThresholdMs);
	}

	public void setSlowQueryThresholdMs(long slowQueryThresholdMs) {
		this.slowQueryThresholdMs = slowQueryThresholdMs;
	}

	public int getNPlusOneThresholdPerRequest() {
		return Math.max(2, nPlusOneThresholdPerRequest);
	}

	public void setNPlusOneThresholdPerRequest(int nPlusOneThresholdPerRequest) {
		this.nPlusOneThresholdPerRequest = nPlusOneThresholdPerRequest;
	}

	public boolean isCaptureAllForReport() {
		return captureAllForReport;
	}

	public void setCaptureAllForReport(boolean captureAllForReport) {
		this.captureAllForReport = captureAllForReport;
	}

	public String getTelemetryJsonlPath() {
		if (!telemetryPathExplicitlyCleared) {
			String sysOverride = System.getProperty("settlebook.p6spy.telemetryPath");
			if (sysOverride != null && !sysOverride.isBlank()) {
				return sysOverride.trim();
			}
		}
		return telemetryJsonlPath == null ? "" : telemetryJsonlPath.trim();
	}

	public void setTelemetryJsonlPath(String telemetryJsonlPath) {
		this.telemetryJsonlPath = telemetryJsonlPath;
		this.telemetryPathExplicitlyCleared = false;
	}

	public void disableTelemetryFileExport() {
		this.telemetryJsonlPath = "";
		this.telemetryPathExplicitlyCleared = true;
	}

	public int getMaxInMemoryRecords() {
		return Math.clamp(maxInMemoryRecords, 50, 5000);
	}

	public void setMaxInMemoryRecords(int maxInMemoryRecords) {
		this.maxInMemoryRecords = maxInMemoryRecords;
	}
}
