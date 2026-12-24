// ---
// title: settlebook-api/caching/domain/CacheInvalidationSignal
// description: '페이로드 없이 키·네임스페이스·에포크만 전파하는 초경량 Key-Only 캐시 무효화 신호 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 다중 인스턴스 간 전체 JSON 페이로드를 Push하면 순서 역전 덮어쓰기와 Cold Tenant 메모리 낭비가 발생하므로,
//   페이로드 0바이트의 무효화 키만 전파하고 다음 실제 읽기 시 1회 Pull하는 프로토콜을 타입으로 고정해야 한다.
// [동작] schemaVersion·namespace·tenantId·cacheKey·versionEpoch·sourceInstanceId·channel·emittedAt을 불변 레코드로 보관한다.
// [확인] CacheKeyPolicyTest 및 CachingStrategyIntegrationTest(Valkey 2인스턴스 Key-Only 전파)로 검증한다.
// [한계] 무효화 키 직렬화는 UTF-8 파이프 구분자 형식을 사용하며 cacheKey에 제어 문자나 '|'가 포함될 수 없다.

package com.settlebook.api.caching.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Lightweight key-only cache invalidation signal (0 payload bytes; < 120 bytes on the wire).
 */
public record CacheInvalidationSignal(
	String schemaVersion,
	CacheNamespace namespace,
	UUID tenantId,
	String cacheKey,
	long versionEpoch,
	String sourceInstanceId,
	String channel,
	Instant emittedAt
) {

	public static final int PAYLOAD_BYTES = 0;

	public int payloadBytes() {
		return PAYLOAD_BYTES;
	}

	public String toWireMessage() {
		return schemaVersion
			+ "|" + namespace.namespaceKey()
			+ "|" + tenantId
			+ "|" + cacheKey
			+ "|" + versionEpoch
			+ "|" + sourceInstanceId
			+ "|" + emittedAt.toEpochMilli();
	}

	public static CacheInvalidationSignal fromWireMessage(String wireMessage, String channel) {
		if (wireMessage == null || wireMessage.isBlank()) {
			throw new IllegalArgumentException("Wire invalidation message must not be blank");
		}
		String[] segments = wireMessage.split("\\|", -1);
		if (segments.length != 7) {
			throw new IllegalArgumentException("Malformed key-only invalidation wire message");
		}
		CacheNamespace resolvedNamespace = resolveNamespace(segments[1]);
		return new CacheInvalidationSignal(
			segments[0],
			resolvedNamespace,
			UUID.fromString(segments[2]),
			segments[3],
			Long.parseLong(segments[4]),
			segments[5],
			channel,
			Instant.ofEpochMilli(Long.parseLong(segments[6]))
		);
	}

	private static CacheNamespace resolveNamespace(String namespaceKey) {
		for (CacheNamespace candidate : CacheNamespace.values()) {
			if (candidate.namespaceKey().equals(namespaceKey)) {
				return candidate;
			}
		}
		throw new IllegalArgumentException("Unknown cache namespace key: " + namespaceKey);
	}
}
