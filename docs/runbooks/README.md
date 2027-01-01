---
title: Settlebook 운영 런북 및 파이프라인·도구 허브
description: '장애 대응 런북, 지속적 통합·배포·주간 리뷰 가이드 및 적용 도구·명령줄 인터페이스 인벤토리 단일 진입점'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 운영 런북 · 파이프라인 · 도구 허브 (`docs/runbooks/`)

<!-- [왜] 장애 대응, CI/CD 워크플로, 로컬 검증 CLI 인벤토리가 개별 파일로만 존재해 온콜·개발자가 즉시 진입할 폴더 색인이 비어 있었다. -->
<!-- [동작] docs/runbooks/ 하위 3개 운영 문서의 역할, 핵심 시나리오 및 연계 사후 회고 절차서 링크를 요약한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict . 및 ~/githubs/bin/source-header lint --strict .로 검증한다. -->
<!-- [한계] 개별 장애 실행 절차와 워크플로 세부 계약은 각 런북 본문이 정본이다. -->

> 상위 색인: [`docs/README.md`](../README.md) · 사후 회고 절차서: [`docs/postmortems/PROCEDURE.md`](../postmortems/PROCEDURE.md) · SRE 운영 기준: [`docs/reference/SRE_OPERATIONS_STANDARD.md`](../reference/SRE_OPERATIONS_STANDARD.md)

## 운영 문서 목록

| 문서 | 역할 (`docsync`) | 핵심 내용 |
| :--- | :---: | :--- |
| [운영 장애 대응 아키텍처 및 런북](incident-response.md) | `runbook` | `SEV-1~SEV-3`·RTO/RPO, **2.5절 Valkey·Database·Web Application Server 3대 장애 유즈케이스·시퀀스 다이어그램·새벽 3시 즉답표·실측 결과표**, Cloud Run·외부 회계·3자 대사·Cloud SQL·WIF·비용 6대 장애 복구 절차 및 종료 판정 4항목 |
| [지속적 통합·배포 파이프라인 및 주간 코드 리뷰 가이드](cicd-and-code-review.md) | `cicd` | 확장형 트렁크 전략, `GitHub Actions` 워크플로 19종(`codeql.yml`, `ab-guardrail-watchdog.yml`, `weekly-adversarial-llm-chaos.yml`, `weekly-email-digest.yml` 포함), `Dependabot`, 주간 통합 리포트 및 `GitHub Copilot` 파일 기반 리뷰 절차 |
| [적용 도구 및 명령줄 인터페이스(CLI) 인벤토리](applied-tools-and-cli-inventory.md) | - | Terraform·tflint·Trivy·Checkov·Infracost·docsync·source-header·build_site·terraform_tag_rollback·run_outage_resilience_drills·ArchUnit 54규칙·jqwik·PITest 90%·Vitest·k6 실행 위치 및 로컬 명령 총정리 |
