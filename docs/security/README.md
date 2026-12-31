---
title: Settlebook 보안 감사 및 규제 추적 허브
description: 'OWASP Top 10·API Security·STRIDE 보안 감사 리포트와 실시간 JWT 회수·SaaS B2B 개인정보·KISA 규제 준수 문서 연계 색인'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# 보안 감사 허브 (`docs/security/`)

<!-- [왜] 보안 감사 디렉터리(docs/security/)의 단일 진입점을 제공하고, 코드 연동 보안 감사(owasp-audit-report.md)와 프로젝트 규제 준수 표준(docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)·보안 결정 기록(ADR-0010)을 연결한다. -->
<!-- [동작] 보안 감사 리포트, 관련 ADR, 규제 추적표, 자동 보안 워크플로(security.yml) 링크를 정리한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict . 및 ~/githubs/bin/source-header lint --strict .로 검증한다. -->
<!-- [한계] 개별 취약점 조치 이력과 증빙 테스트 경로는 owasp-audit-report.md가 정본이다. -->

> 상위 색인: [`docs/README.md`](../README.md) · 보안 결정 기록: [`ADR-0010`](../adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md) · 규제 준수 명세: [`docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md`](../reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)

## 보안 문서 및 자동 감사 연계

| 항목 | 경로 | 핵심 내용 |
| :--- | :--- | :--- |
| **OWASP · API Security · STRIDE 감사 리포트** | [owasp-audit-report.md](owasp-audit-report.md) | `OWASP Top 10:2021` · `API Security Top 10:2023` · `STRIDE` 취약점 F1~F6 조치, RS256 다중 키 회전, TOTP MFA, Nonce CSP, 행 수준 보안 격리 검증 |
| **실시간 JWT 회수·Fail-Closed 프록시 결정** | [ADR-0010](../adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md) | Cycle 2·Cycle 4 보안 경계 견고화(`sid`/`pwd_ver` 0ms 회수, `PathContainer` 정규화, `/sim/*` 자격 증명 제거) |
| **SaaS B2B 개인정보·KISA 규제 추적표** | [SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md](../reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | 개인정보 보호법·안전성 확보조치 기준(제2026-9호)·클라우드컴퓨팅법·KISA 가이드라인·ISMS-P·CSAP 1:1 추적 |
| **자동 보안·공급망 워크플로** | [`.github/workflows/security.yml`](../../.github/workflows/security.yml) | 매일 03:00 KST 및 매 Pull Request: Gitleaks, `npm audit`, Checkov, Trivy(`HIGH/CRITICAL` 차단), SARIF, CycloneDX SBOM |
