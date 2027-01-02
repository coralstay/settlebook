---
title: ADR-0013 GitHub Pages 교안·코드 엄격 동기화 CI 게이트 및 docs/ 코드 연동·참고 문서 분리 규약
description: 'build_site.py --check --strict CI 차단, index.html 정적 폴백 34종 자동 동기화, 해부 교안 줄 범위·인라인 파일명 실존 감사 및 docs/specs(코드 연동)·docs/reference(프로젝트 표준)·references(외부 1차 원문) 3중 경계 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# ADR-0013: GitHub Pages 교안 · 코드 엄격 동기화 Continuous Integration (지속적 통합) 게이트 및 `docs/` 코드 연동 · 참고 문서 분리 규약

<!-- [왜] 코드·테스트·OpenAPI·기술 스택이 바뀌어도 GitHub Pages 쇼케이스(docs/data.json·index.html)와 해부 교안(docs/anatomy/*.md)이 뒤처지는 드리프트가 존재했고, docs/ 루트에 코드 연동 명세와 참고 표준 문서가 평탄하게 섞여 코드 변경 시 갱신 대상 판별 비용이 커졌다. -->
<!-- [동작] ① ci.yml과 주간 워크플로 2종에 scripts/docs/build_site.py --check --strict --json을 직접 연결하고 test_showcase_site.py의 --allow-snapshot-drift 우회를 제거한다. ② build_site.py 실행 시 docs/index.html 정적 폴백 34종을 자동 동기화하고, site_data.py가 해부 교안 #L 줄 범위 초과·인라인 소스 파일명 미존재·docs/ 루트 미분류 마크다운(UNCLASSIFIED_ROOT_DOC)을 차단한다. ③ 문서를 docs/specs/(코드 연동 명세), docs/reference/(프로젝트 표준·계약·로드맵), 루트 references/(외부 1차 원문)로 물리 분리한다. -->
<!-- [확인] PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/docs/build_site.py --check --strict --json, scripts/docs/test_showcase_site.py, scripts/reports/test_pipeline_and_reports.py, docsync check . --strict, source-header lint --strict .로 검증한다. -->
<!-- [한계] 파일 수·줄 범위·파일명·정량 지표·링크·폴더 경계의 기계적 동기화는 100% 강제하지만, 자연어 산문 해석의 의미적 최신성은 코드 리뷰 시 사람이 함께 확인한다. -->

- **상태**: 채택 (`Accepted`)
- **일자**: 2027-01-01 (PR `#107` 및 `docs/` A안 분리)
- **관련 문서**:
  - [전체 문서 색인 (`docs/README.md`)](../README.md)
  - [코드 연동 명세 허브 (`docs/specs/README.md`)](../specs/README.md)
  - [프로젝트 표준·참고 문서 허브 (`docs/reference/README.md`)](../reference/README.md)
  - [외부 1차 원문 허브 (`references/README.md`)](../../references/README.md)

---

## 1. 왜 필요한가 (`Why`)

1. **교안·코드 드리프트 방치 경로**: 기존 [ci.yml](../../.github/workflows/ci.yml)은 `build_site.py --check --strict`를 직접 호출하지 않았고, [test_showcase_site.py](../../scripts/docs/test_showcase_site.py)는 `--allow-snapshot-drift`로 `DATASET_DRIFT`를 묵인했다. 또한 [weekly-report.yml](../../.github/workflows/weekly-report.yml)과 [weekly-ops-report.yml](../../.github/workflows/weekly-ops-report.yml)이 수치를 갱신할 때 `docs/index.html` 정적 폴백과 `docs/data.{json,js}`를 갱신하지 않았다.
2. **해부 교안 심층 감사 공백**: `docs/anatomy/*.md`의 상대 링크는 파일 존재만 검사해 `#L123-L145` 줄 번호 범위 초과나 삭제·개명된 인라인 백틱 소스 파일명을 탐지하지 못했다.
3. **코드 연동 문서 vs 참고 문서 혼재**: `docs/` 루트에 GitHub Pages 웹 자산(`index.html` 등), 코드 구현과 1:1 동반 변경되는 명세(`DEPLOYMENT_STRATEGY.md`, `CACHING_STRATEGY.md`), 그리고 코드 커밋마다 바뀌지 않는 표준·계약·법령·로드맵 참고 문서(`SLA_SLO_CONTRACT.md`, `SRE_OPERATIONS_STANDARD.md`, `SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md`, `SYSTEM_STRATEGIES_ROADMAP.md`)가 한 층에 섞여 있었다.

---

## 2. 어떻게 동작하는가 (`How`)

### 2-1. GitHub Pages 엄격 동기화 게이트

- **매 Pull Request · 매 배포 강제**: [ci.yml](../../.github/workflows/ci.yml) `infra-and-security` 잡이 `PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/docs/build_site.py --check --strict --json`을 실행하며, 배포 워크플로(`deploy-cloudrun.yml`, `cd-image-release.yml`)가 `ci.yml`을 `workflow_call`로 선행 호출한다.
- **정적 HTML 폴백 34종 자동 동기화**: [site_data.py](../../scripts/docs/site_data.py) `expected_static_html_fallbacks()`와 [build_site.py](../../scripts/docs/build_site.py)가 `docs/data.json`, `docs/data.js`, `docs/index.html`의 추적 스팬 34종을 단일 실행으로 결정론적 갱신한다. 주간 워크플로 2종에도 동일 갱신·검증과 `--allowed-prefix` 경로를 연결했다.
- **해부 교안 심층 감사**: `BROKEN_ANATOMY_LINK`, `BROKEN_ANATOMY_LINE_RANGE`, `MISSING_INLINE_CODE_FILE`, `RAW_MARKDOWN_CARD_METADATA` 4종을 엄격 게이트에서 차단한다.

### 2-2. 문서 3중 물리 경계 (A안)

| 계층 | 물리 경로 | 성격 및 갱신 시점 | 기계적 강제 |
| :--- | :--- | :--- | :--- |
| **GitHub Pages 웹 루트** | `docs/` 루트 (`index.html`, `app.js`, `styles.css`, `favicon.svg`, `data.{json,js}`, `.nojekyll`, `README.md`, `GUIDE.md`) | GitHub Pages `/docs` 웹 루트 및 `docsync` 단일 색인·슬롯 | `UNCLASSIFIED_ROOT_DOC` 게이트가 허용 목록(`README.md`, `GUIDE.md`) 외 평탄 마크다운 추가 차단 |
| **코드 변경 시 동반 갱신 문서** | `docs/specs/`, `docs/adr/`, `docs/anatomy/`, `docs/runbooks/`, `docs/security/`, `docs/tech-stack/`, `docs/docsync/`, `docs/reports/`, `docs/ops-reports/`, `docs/postmortems/`, `docs/reviews/` | 코드·인프라·워크플로·테스트 변경과 같은 Pull Request 또는 주간 기계 실행에서 동반 갱신 | `build_site.py --check --strict`, `docsync check --strict`, `generate_tech_stack_docs.py --check`, `source-header lint --strict` |
| **프로젝트 표준·참고 문서** | `docs/reference/` (`SLA_SLO_CONTRACT.md`, `SRE_OPERATIONS_STANDARD.md`, `SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md`, `SYSTEM_STRATEGIES_ROADMAP.md`) | 프로젝트가 직접 집필한 계약·SRE 기준·법령 준수표·장기 로드맵(일반 기능 커밋마다 매번 수정하지 않고 정책·단계 변경 시 갱신) | `docsync check --strict` 링크 정합성 + `source-header lint --strict` + `test_pipeline_and_reports.py` 계약 단언 |
| **외부 1차 원문** | 루트 `references/` (`books/`, `docs/` 209건 스냅샷, `oss/` 미러) | 외부 표준·공식 문서·법령·KISA 원문·오픈소스 소스코드 수집 영역 | `references/sync_references.py` 동기화 · `trivy`/`docsync` 외부 수집 격리 |

---

## 3. 무엇으로 확인하는가 (`Verify`)

- `PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/docs/build_site.py --check --strict --json` (`verdict=PASS`, `findings=0`).
- [test_showcase_site.py](../../scripts/docs/test_showcase_site.py): `DATASET_DRIFT`, `STATIC_HTML_DRIFT`, `BROKEN_ANATOMY_LINE_RANGE`, `MISSING_INLINE_CODE_FILE`, `UNCLASSIFIED_ROOT_DOC` 변이 차단 단위 테스트 통과.
- [test_pipeline_and_reports.py](../../scripts/reports/test_pipeline_and_reports.py), `docsync check . --strict`, `source-header lint --strict .` 통과.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (`Limit & Trade-off`)

- **대가**: 소스 파일이 추가·삭제되거나 ADR·문서가 변경되는 모든 Pull Request는 커밋 전 `make site` 1회 실행(`docs/data.{json,js}`, `docs/index.html` 갱신)이 필수다.
- **한계**: `docs/` 루트의 GitHub Pages 필수 파일 7종은 GitHub Pages 플랫폼 제약(`/docs` 루트 서빙) 때문에 하위 폴더로 이동하지 않고 루트에 유지한다.
