// ---
// title: settlebook-api/kernel/CoalescedReadTimeoutException
// description: '단일 비행(Single-Flight) 팔로워가 리더 조회 대기를 제한 시간(기본 1,200ms) 안에 마치지 못했을 때 발생하는 순수 커널 예외'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 리더 스레드가 JDBC 소켓 지연 등으로 1,000ms 읽기 타임아웃보다 길게 묶였을 때
//   뒤따르는 팔로워 스레드들이 무기한 대기하지 않고 1,200ms 상한에서 빠르게 실패(HTTP 503 Retry-After: 2)해야 한다.
// [동작] 대기 제한 시간(밀리초)과 병합 범위를 보유하는 순수 자바 RuntimeException으로, GlobalExceptionHandler가
//   HTTP 503 Service Unavailable 및 Retry-After: 2 응답으로 변환한다.
// [확인] InFlightReadCoalescerTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 공유 커널 규칙(ArchUnit 규칙 13)을 준수하기 위해 Spring·HTTP 의존성을 일절 갖지 않는다.

package com.settlebook.api.kernel;

/**
 * Pure-kernel exception thrown when a single-flight follower exceeds its bounded wait timeout.
 */
public final class CoalescedReadTimeoutException extends RuntimeException {

	private final long waitedMillis;
	private final String flightScope;

	public CoalescedReadTimeoutException(long waitedMillis, String flightScope) {
		super("Coalesced read timed out after " + waitedMillis + "ms in scope " + flightScope);
		this.waitedMillis = waitedMillis;
		this.flightScope = flightScope;
	}

	public long waitedMillis() {
		return waitedMillis;
	}

	public String flightScope() {
		return flightScope;
	}
}
