// ---
// title: settlebook-api/audit/domain/ClientIpAddressResolver
// description: '보안 감사 로그 기록 시 현재 요청의 클라이언트 접속 IP를 추출하는 아웃바운드 도메인 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] audit.application의 SecurityAuditService가 jakarta.servlet.http.HttpServletRequest와
//   RequestContextHolder에 직접 의존하지 않도록 접속지 IP 추출 계약을 audit.domain 포트로 역전시킨다.
// [동작] 현재 실행 문맥에서 클라이언트 IP 문자열을 반환하고 요청 문맥이 없으면 "internal"을 반환한다.
// [확인] ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 서블릿 요청 추출 구현은 audit.infra.ServletClientIpAddressResolver가 제공한다.

package com.settlebook.api.audit.domain;

public interface ClientIpAddressResolver {

	ClientIpAddressResolver INTERNAL = () -> "internal";

	String resolveClientIp();
}
