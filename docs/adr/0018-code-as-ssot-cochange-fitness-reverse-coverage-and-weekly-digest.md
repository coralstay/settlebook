---
title: 'ADR-0018: 코드 단일 정본(SSOT) 동반 갱신·피트니스 역방향 커버리지 및 단일 파일 주간 통합 메일 리포트'
description: 'Code-as-SSOT 동반 갱신 가드, 리빙 문서 중복 차단, 유즈케이스·피트니스 함수 100% 역방향 커버리지, START_HERE 업무별 가이드 및 단일 파일 주간 이메일 리포트 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# ADR-0018: 코드 단일 정본(SSOT) 동반 갱신·피트니스 역방향 커버리지 및 단일 파일 주간 통합 메일 리포트

<!-- [왜] ADR-0013이 GitHub Pages 동기화와 docs/ 3중 분리를 확립한 이후에도, 코드 변경 시 연동 문서 미갱신·파일 간 중복 문단·신규 피트니스 게이트 미등록·여러 리포트 분산 문제를 CI와 주간 통합 발송으로 근본 차단해야 한다. -->
<!-- [동작] code_doc_impact_guard.py(경로 실존 + PR 동반 갱신), doc_dedup_guard.py(중복·폐기 용어 차단), sync_use_cases.py(4대 자산 100% 역방향), sync_fitness_functions.py(6대 검증 자산 100% 역방향 + 5중 근거 링크), START_HERE.md 업무별 안내서, 그리고 build_weekly_digest_report.py/weekly-email-digest.yml 단일 파일 주간 메일 발송을 도입한다. -->
<!-- [확인] ci.yml의 infra-and-security 잡에서 5종 SSOT 게이트를 매 PR마다 강제하고, weekly-email-digest.yml로 매주 월요일 09:45 KST 단일 통합 리포트를 생성·발송한다. -->
<!-- [한계] 동반 갱신 가드는 영향 도메인의 문서 변경 여부와 경로 실존을 기계 검증하며, 문장의 의미적 최신성은 PR 리뷰어와 주간 코드 리뷰가 보완한다. -->

- **상태**: 채택 (Accepted)
- **결정 일자**: `2027-01-01`
- **관련 문서**: [`docs/adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md`](0013-strict-github-pages-sync-and-living-reference-doc-separation.md) · [`docs/specs/fitness-functions/README.md`](../specs/fitness-functions/README.md) · [`START_HERE.md`](../../START_HERE.md)

## 1. 왜 필요한가 (Why · 문제와 배경)

- 코드가 단일 정본(Single Source of Truth)이더라도, 코드 변경 PR에서 관련 리빙 문서를 함께 갱신하지 않거나 신규 검증 스크립트·테스트를 문서에 누락하면 리포트 신뢰도와 신규 개발자 온보딩 효율이 급격히 하락한다.
- 운영 리포트(`OPS_REPORT`), 검증 리포트(`VERIFICATION_REPORT`), 4대 영역 카오스 20시나리오, 주간 LLM 적대적 분석('이 시스템이 고장나는 순간'), 3대 장애 훈련, 피트니스 함수 근거 매트릭스, 오픈 이슈가 여러 경로에 흩어져 있어 매주 단일 파일로 받아보는 통합 창구가 필요했다.

## 2. 어떻게 동작하는가 (How · 원리와 입출력)

1. **코드-문서 동반 갱신 및 중복 차단**: [`scripts/docs/code_doc_impact_guard.py`](../../scripts/docs/code_doc_impact_guard.py)가 리빙 문서 7개 루트의 모든 코드 경로·상대 링크 실존을 검증하고, 10개 코드 도메인 변경 PR에서 대응 문서 동반 갱신 또는 `Doc-Impact: none (<사유>)`가 없으면 차단한다. [`scripts/docs/doc_dedup_guard.py`](../../scripts/docs/doc_dedup_guard.py)는 폐기 용어와 파일 간 `>= 6줄`/`>= 260자` 중복 문단을 차단한다.
2. **이중 100% 역방향 커버리지**: [`scripts/docs/sync_use_cases.py`](../../scripts/docs/sync_use_cases.py)(API 76 · DB 27 · 워크플로 19 · 라우트 14)와 [`scripts/docs/sync_fitness_functions.py`](../../scripts/docs/sync_fitness_functions.py)(실행 스크립트/훅 · 워크플로 · 백엔드 ArchUnit/핵심 회귀/검증 · k6 · Terraform · 프론트엔드 게이트 6대 영역 전수)가 100% 역방향 커버리지·워크플로 명령 바인딩·5중 근거 링크(코드 줄 범위 · 워크플로 · 1차 표준/ADR · 봉인 증거 · 검증 명령)를 강제한다.
3. **업무별 진입 안내서 및 공개 경계 분리**: 저장소 최상위 [`START_HERE.md`](../../START_HERE.md)에 업무 유형별 착수·구현·검증·완료 체크리스트를 고정하고, 공개 GitHub Pages에는 시스템 지도·66종 기술 `Why · Where · How · Limit`·요약 지표를, 저장소 내부에는 원시 로그·운영 런북·시크릿 경계를 두는 공개/내부 경계를 명시한다.
4. **파라미터 비노출 P6Spy SQL 관측 및 LLM SQL 감사 연계**: 기본 `dataSource`(`settlebook_app`, JPA CUD + jOOQ 집계 조회 공유)만 `P6DataSource` + `SimpleJdbcEventListener`로 래핑(Flyway `settlebook_admin` 격리 유지)해 플레이스홀더(`?`) 템플릿과 4대 이상 징후(`SLOW_QUERY >= 100ms`, `N_PLUS_ONE_SUSPECT >= 15/req`, `OFFSET`/`SELECT *`/불변 테이블 변조, SQL 오류)만 계측·봉인 리포팅([`scripts/reports/generate_sql_telemetry_report.py`](../../scripts/reports/generate_sql_telemetry_report.py))하고, 주간 LLM 적대적 분석의 6번째 페르소나(`p6spy-sql-auditor`)가 근거 실존을 대조한 고위험 항목만 중복 제거 이슈(`sql-p6spy-anomaly`)로 발행한다.
5. **단일 파일 주간 통합 메일 리포트**: [`scripts/reports/build_weekly_digest_report.py`](../../scripts/reports/build_weekly_digest_report.py)와 [`.github/workflows/weekly-email-digest.yml`](../../.github/workflows/weekly-email-digest.yml)이 매주 월요일 `09:45 KST`에 운영·검증·카오스 20시나리오·LLM 적대적 분석·P6Spy SQL 리포트·3대 장애 훈련·피트니스 함수 근거 요약·오픈 이슈를 단일 파일(`settlebook 주간 운영 리포트 및 이슈`)로 조립해 TLS SMTP로 발송한다(미설정 시 아티팩트 업로드 후 정상 종료).

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- `python3 scripts/docs/sync_fitness_functions.py --check --strict --json` (`findings=0`, 6대 영역 미매핑 `0건`).
- `python3 scripts/reports/generate_sql_telemetry_report.py --check` (`sensitive_leak_count=0`, SHA-256 1:1 일치) 및 `P6SpySqlObservabilityIntegrationTest`.
- `python3 scripts/docs/sync_use_cases.py --check --strict`, `python3 scripts/docs/code_doc_impact_guard.py --check-refs`, `python3 scripts/docs/doc_dedup_guard.py --check` 모두 종료 코드 `0`.
- `python3 -m unittest scripts/reports/test_weekly_email_digest.py -v` 모의 TLS SMTP 종단 테스트 통과.

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- 신규 검증 스크립트나 워크플로를 추가할 때 `catalog.json`(유즈케이스·피트니스)과 관련 문서를 함께 갱신하는 초기 작업 비용이 발생하지만, 장기적인 문서 표류와 사각지대 누락을 CI 시점에서 영구 차단한다.
- 외부 메일 발송은 GitHub Secrets(`SMTP_HOST`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`, `REPORT_MAIL_TO`) 등록을 전제로 하며, 미등록 상태에서는 GitHub Actions 아티팩트(`settlebook-weekly-digest`)로 동일 단일 파일을 제공한다.
