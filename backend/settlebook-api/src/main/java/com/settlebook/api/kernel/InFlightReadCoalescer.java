// ---
// title: settlebook-api/kernel/InFlightReadCoalescer
// description: '응답 완료 전 맵 선제거(0ms 저장)와 타입 안전 tenantId 격리로 동시 중복 DB 조회를 1회로 병합하는 순수 커널 도구'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 열린 정산·원장 조회는 L1~L4 캐싱이 영구 금지(no-store)되어 항상 L6 PostgreSQL을 직접 조회해야 하므로,
//   동일 테넌트 운영자 여러 명이 같은 순간에 새로고침을 누를 때 결과를 저장하지 않고 인플라이트 조회만 1회로 합쳐
//   HikariCP(pool=4) 고갈을 방어해야 한다.
// [동작] 필수 UUID tenantId와 정규화 조회 조건으로 진행 중인 CompletableFuture를 공유하고,
//   팔로워 대기는 기본 1,200ms 상한(초과 시 CoalescedReadTimeoutException)으로 제한하며,
//   결과 완료 전 맵에서 선제거(finally 멱등 정리)해 응답 후 저장 엔트리 0건과 선형화 안전성을 보장한다.
// [확인] InFlightReadCoalescerTest 및 ArchitectureBoundaryTest(규칙 13·44)로 검증한다.
// [한계] 단일 JVM 인스턴스 내부의 동시 인플라이트 요청만 병합하며, 다중 인스턴스 간 병합은 수행하지 않는다.

package com.settlebook.api.kernel;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Zero-storage in-flight read coalescer (Single-Flight without caching) with bounded follower wait timeout.
 * Removes the flight entry BEFORE completing the promise so zero stale post-completion reads can ever occur.
 */
public final class InFlightReadCoalescer {

	public static final long DEFAULT_FOLLOWER_WAIT_TIMEOUT_MILLIS = 1_200L;

	private final long followerWaitTimeoutMillis;
	private final ConcurrentHashMap<String, CompletableFuture<Object>> activeFlights = new ConcurrentHashMap<>();
	private final AtomicLong coalescedRequestCount = new AtomicLong();
	private final AtomicLong followerTimeoutCount = new AtomicLong();

	public InFlightReadCoalescer() {
		this(DEFAULT_FOLLOWER_WAIT_TIMEOUT_MILLIS);
	}

	public InFlightReadCoalescer(long followerWaitTimeoutMillis) {
		if (followerWaitTimeoutMillis < 10L) {
			throw new IllegalArgumentException("followerWaitTimeoutMillis must be >= 10");
		}
		this.followerWaitTimeoutMillis = followerWaitTimeoutMillis;
	}

	public <T> T executeCoalesced(UUID tenantId, String queryKey, Supplier<T> loader) {
		Objects.requireNonNull(tenantId, "tenantId must not be null");
		Objects.requireNonNull(queryKey, "queryKey must not be null");
		if (queryKey.isBlank()) {
			throw new IllegalArgumentException("queryKey must not be blank");
		}
		return executeCoalesced(tenantId + ":" + queryKey, loader);
	}

	@SuppressWarnings("unchecked")
	public <T> T executeCoalesced(String tenantScopedFlightKey, Supplier<T> loader) {
		Objects.requireNonNull(tenantScopedFlightKey, "tenantScopedFlightKey must not be null");
		Objects.requireNonNull(loader, "loader must not be null");
		if (tenantScopedFlightKey.isBlank()) {
			throw new IllegalArgumentException("tenantScopedFlightKey must not be blank");
		}
		CompletableFuture<Object> leaderPromise = new CompletableFuture<>();
		CompletableFuture<Object> existingFlight = activeFlights.putIfAbsent(tenantScopedFlightKey, leaderPromise);
		if (existingFlight != null) {
			coalescedRequestCount.incrementAndGet();
			return (T) awaitWithTimeout(existingFlight);
		}
		try {
			T result = loader.get();
			// Remove BEFORE completing so no late arrival can observe a completed post-query snapshot.
			activeFlights.remove(tenantScopedFlightKey, leaderPromise);
			leaderPromise.complete(result);
			return result;
		} catch (Throwable failure) {
			activeFlights.remove(tenantScopedFlightKey, leaderPromise);
			leaderPromise.completeExceptionally(failure);
			throw rethrowAsRuntimeOrError(failure);
		} finally {
			activeFlights.remove(tenantScopedFlightKey, leaderPromise);
		}
	}

	public long coalescedCount() {
		return coalescedRequestCount.get();
	}

	public long followerTimeoutCount() {
		return followerTimeoutCount.get();
	}

	public long followerWaitTimeoutMillis() {
		return followerWaitTimeoutMillis;
	}

	public int activeFlightCount() {
		return activeFlights.size();
	}

	private Object awaitWithTimeout(CompletableFuture<Object> future) {
		try {
			return future.get(followerWaitTimeoutMillis, TimeUnit.MILLISECONDS);
		} catch (TimeoutException timeoutException) {
			followerTimeoutCount.incrementAndGet();
			throw new CoalescedReadTimeoutException(followerWaitTimeoutMillis, "open_financial_read");
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while awaiting coalesced read", interrupted);
		} catch (ExecutionException executionException) {
			throw rethrowAsRuntimeOrError(executionException.getCause());
		}
	}

	private static RuntimeException rethrowAsRuntimeOrError(Throwable failure) {
		if (failure instanceof RuntimeException runtimeException) {
			return runtimeException;
		}
		if (failure instanceof Error error) {
			throw error;
		}
		return new IllegalStateException("In-flight coalesced read failed", failure);
	}
}
