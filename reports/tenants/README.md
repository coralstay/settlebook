---
title: Settlebook 테넌트별 UX 태깅 · OpenFeature A/B 리포트 저장소
description: '테넌트 ID별로 격리 생성되는 UX 태깅 및 OpenFeature A/B 통계 리포트(JSON·Markdown·CSV·가드레일 판정) 디렉토리 구조 및 생성 실행 가이드'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-22'
updated_date: '2027-01-02'
---

# 테넌트 ID별 UX · OpenFeature A/B 리포트 저장소 (`reports/tenants/`)

<!-- [왜] B2B 다중 테넌트 환경에서는 각 고객사(tenant_id)마다 독립된 UX 추적과 커스텀 A/B 실험 설계가
  수행되므로, 테넌트 ID 단위로 분리된 리포트 저장 디렉토리와 일괄 생성 CLI가 필요하다. -->
<!-- [동작] scripts/ops/generate_tenant_ux_ab_reports.py가 GET /api/v1/analytics/tenants와
  GET /api/v1/analytics/reports/tenant-bundle(및 .csv)을 조회해 테넌트 ID별 latest/와 snapshots/<YYYY-MM-DD>/에
  JSON·Markdown·CSV·가드레일 판정을 기록하고 최상위 index.json을 갱신한다. -->
<!-- [확인] python3 -m unittest scripts/ops/test_generate_tenant_ux_ab_reports.py 및 make tenant-ab-reports로 검증한다. -->
<!-- [한계] 공개 Git 저장소로 실고객 운영 데이터가 반출되지 않도록 reports/tenants/.gitignore는 생성 산출물을 추적 제외하며,
  내부 사설 저장소나 GCS 버킷 아카이브 시 --out-dir 옵션으로 별도 경로를 지정한다. -->

## 디렉토리 구조

```text
reports/tenants/
├── README.md
├── .gitignore
├── index.json                              # 전체 테넌트 요약 인덱스 (테넌트별 실험 수·가드레일 판정·최신 스냅샷 일자)
└── <tenant-id>/                            # PostgreSQL tenants.id (UUID) 단위 격리 디렉토리
    ├── manifest.json                       # 테넌트 메타·활성 실험 목록·스냅샷 이력 인덱스
    ├── latest/
    │   ├── ab-report.json                  # TenantUxReportBundleView 원시 JSON (전체 실험 통합)
    │   ├── ab-report.md                    # 사람 열람용 한국어 A/B 통계·가설·Web Vitals·가드레일 마크다운 리포트
    │   ├── guardrail-verdict.json          # 실험별 evaluate_ab_guardrail.py 판정 결과
    │   └── <experiment-key>.csv            # 실험별 수식 중화(CsvCellSanitizer) 적용 CSV
    └── snapshots/
        └── <YYYY-MM-DD>/                   # 일자별 스냅샷 아카이브 (latest/와 동일 4종 산출물)
```

## 리포트 생성 명령

```bash
# 1. 전체 접근 가능 테넌트 일괄 생성 (단기 JWT 로그인 자동 발급·로그아웃)
SETTLEBOOK_WATCHDOG_EMAIL="admin@settlebook.dev" \
SETTLEBOOK_WATCHDOG_PASSWORD="<password>" \
python3 scripts/ops/generate_tenant_ux_ab_reports.py \
  --api-url https://settlebook-web-nwdgfa6bwq-du.a.run.app \
  --days 14 \
  --out-dir reports/tenants

# 2. 특정 테넌트 ID만 지정 생성
python3 scripts/ops/generate_tenant_ux_ab_reports.py \
  --api-url https://settlebook-web-nwdgfa6bwq-du.a.run.app \
  --tenant-id <tenant-uuid> \
  --days 14 \
  --out-dir reports/tenants

# 3. 오프라인 번들 JSON에서 리포트 트리 생성 (CI·테스트·아카이브 재생성)
python3 scripts/ops/generate_tenant_ux_ab_reports.py \
  --input-bundle /path/to/tenant-bundle.json \
  --out-dir reports/tenants
```

## 보안 및 개인정보 경계

- 모든 리포트는 `ux_telemetry_events` 비개인정보 시맨틱 태그(`data-track-id`, 경로, 스크롤 깊이, Web Vitals, 전환율)만 집계하며 이메일·IP·주문 입력값을 포함하지 않습니다.
- 공개 저장소 오반출을 막기 위해 `reports/tenants/.gitignore`가 생성된 `<tenant-id>/`와 `index.json`을 기본 무시합니다.
