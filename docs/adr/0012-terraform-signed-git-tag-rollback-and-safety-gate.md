---
title: ADR-0012 Terraform 서명 Git 태그(infra-prod-*) 격리 Worktree 롤백·안전성 게이트 및 Cloud Run /health 외부 프로브 전환
description: 'CI 최소 권한(읽기 전용 WIF)을 유지하면서 서명된 infra-prod-* 기준 태그와 격리 git worktree·파괴적 변경 안전성 게이트로 안전하게 인프라를 롤백하고, Cloud Run GFE 예약 /healthz 차단 결함을 /health 프로브로 해결한 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# ADR-0012: Terraform 서명 Git 태그(`infra-prod-*`) 격리 Worktree 롤백 · 안전성 게이트 및 Cloud Run `/health` 외부 프로브 전환

<!-- [왜] Issue #94에서 Cloud SQL PostgreSQL 18 미지원 플래그와 Cloud Run Google Frontend의 /healthz 경로 예약 차단으로 드리프트·롤아웃 점검이 실패했다. 인프라 변경 실패 시 작업 트리를 오염시키지 않고 검증된 이전 기준점으로 되돌려야 하지만, GitHub Actions에 Terraform 쓰기 권한(roles/editor·IAM)을 주면 공급망 권한 상승 위험이 크므로, 원격 읽기 전용 안전성 판정과 로컬 격리 worktree 실행을 결합한 A안을 채택한다. -->
<!-- [동작] ① 정상 apply(PLAN_RC=0) 시점마다 scripts/infra/terraform_tag_rollback.py tag-baseline으로 서명 태그 infra-prod-YYYYMMDD-N 생성. ② 원격 terraform-ref-rollback.yml은 읽기 전용 WIF로 대상 태그의 plan JSON과 scripts/infra/check_terraform_plan_safety.py(보호 자원 Cloud SQL·VPC·Secret·WIF 삭제 차단)만 평가. ③ 실제 롤백 적용은 운영자가 격리 git worktree에서 --confirm-ref 일치 확인 후 동일 .tfplan만 적용하고 사후 PLAN_RC=0을 확인. ④ 외부 프로브를 GFE 예약 /healthz에서 비예약 /health로 전환. -->
<!-- [확인] scripts/infra/test_terraform_tag_rollback.py, scripts/ops/test_check_deploy_status.py, 서명 태그 infra-prod-20261228-1 · infra-prod-20270101-1 원격 terraform-ref-rollback.yml(Run 52219766714 · 53000933115) 통과로 검증한다. -->
<!-- [한계] 실제 Terraform apply는 로컬 운영자 인증(gcloud/ADC)과 서명 키 승인이 필요하므로 완전 무인 자동 인프라 롤백은 의도적으로 지원하지 않는다. -->

- **상태**: 채택 (`Accepted`)
- **일자**: 2026-12-28 (PR `#101`, PR `#102`, PR `#106`)
- **관련 문서**:
  - [Issue #94 사후 회고 수행서](../postmortems/2026-12-27-issue-94-terraform-drift-and-gfe-healthz-probe.md)
  - [표준 비난 없는 사후 회고 절차서](../postmortems/PROCEDURE.md)
  - [운영 장애 대응 아키텍처 및 런북](../runbooks/incident-response.md)

---

## 1. 왜 필요한가 (`Why`)

1. **Issue `#94` 재발 방지 및 인프라 롤백 수단 부재**: 애플리케이션 컨테이너는 `rollout-control.yml`로 10초 내 `prev-stable` 롤백이 가능했으나, `infra/terraform/` 설정은 검증된 기준 커밋 태깅과 파괴적 변경 사전 차단 장치 없이 수동 `git revert`에 의존하고 있었다.
2. **Continuous Integration (지속적 통합) 최소 권한 원칙 보존**: GitHub Actions 서비스 계정(`settlebook-ci-drift-ro`)에 Terraform 쓰기·IAM 변경 권한을 부여하면 워크플로 침해 시 Cloud SQL·VPC·시크릿 전체가 노출된다.
3. **Cloud Run Google Frontend `/healthz` 예약 경로 차단**: Cloud Run 외부 로드밸런서(GFE)는 `/healthz` 경로를 내부 예약 처리해 애플리케이션 라우트 도달 전 `HTTP 404`를 반환한다(Issue `#94` 핵심 원인).

---

## 2. 어떻게 동작하는가 (`How`)

1. **기준점 서명 태그 (`infra-prod-YYYYMMDD-N`)**:
   - [terraform_tag_rollback.py](../../scripts/infra/terraform_tag_rollback.py)의 `tag-baseline` 명령이 깨끗한 `main` 작업 트리 + 실시간 `terraform plan -detailed-exitcode -lock=false` `PLAN_RC=0`을 검증한 뒤 서명 주석 태그(`git tag -s`)를 생성한다(예: `infra-prod-20261228-1`, `infra-prod-20270101-1`).
   - 태그 명명 규칙이 `infra-prod-*`와 `app-prod-*`를 엄격히 분리해 애플리케이션 태그 오입력을 차단한다.
2. **3단계 파괴적 변경 안전성 게이트 ([check_terraform_plan_safety.py](../../scripts/infra/check_terraform_plan_safety.py))**:
   - **보호 자원 삭제/교체 절대 차단**: `google_sql_database_instance`, `google_compute_network`, `google_secret_manager_secret`, `google_iam_workload_identity_pool*` 등 데이터·신원 보호 자원의 `delete`/`replace`는 기본 차단한다.
   - **비보호 자원 삭제 명시 허용**: 경보·IAM 멤버 등 비보호 자원 삭제는 `--allow-destructive` 또는 워크플로 입력 `allow_non_protected_destroy=true`가 있어야 통과한다.
   - **원격 읽기 전용 + 로컬 격리 Worktree 적용**: [.github/workflows/terraform-ref-rollback.yml](../../.github/workflows/terraform-ref-rollback.yml)은 읽기 전용 WIF(`settlebook-ci-drift-ro`)로 대상 태그를 격리 디렉터리에 체크아웃해 플랜과 안전성 게이트만 평가한다. 실제 적용은 운영자가 로컬에서 `terraform_tag_rollback.py apply --ref <tag> --confirm-ref <tag>`로 임시 `git worktree`를 생성해 동일 `.tfplan`을 적용하고 `finally`에서 임시 worktree를 무조건 정리한다.
3. **비예약 `/health` 외부 프로브 전환**:
   - [health/route.ts](../../frontend/src/app/health/route.ts)를 신설하고 [rollout.json](../../deploy/rollout.json), [check_deploy_status.py](../../scripts/ops/check_deploy_status.py), [drift-check.yml](../../.github/workflows/drift-check.yml), [rollout-control.yml](../../.github/workflows/rollout-control.yml)의 외부 프로브를 `/health` + `/.well-known/jwks.json`으로 통일했다.

---

## 3. 무엇으로 확인하는가 (`Verify`)

- 단위 테스트: [test_terraform_tag_rollback.py](../../scripts/infra/test_terraform_tag_rollback.py), [test_check_deploy_status.py](../../scripts/ops/test_check_deploy_status.py) 통과.
- 원격 실측: `infra-prod-20261228-1` (`terraform-ref-rollback.yml` Run `52219766714` `success`) 및 `infra-prod-20270101-1` (Run `53000933115` `success`), `drift-check.yml` `PLAN_RC=0`, `check_deploy_status.py` `web_health 200` 통과.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (`Limit & Trade-off`)

- **대가**: 모든 인프라 변경을 `main` 병합·`terraform apply`한 직후 운영자가 로컬에서 `tag-baseline` 서명 태그를 생성·푸시하는 1단계 운영 습관이 필요하다.
- **한계**: Google Cloud 리소스 수준에서 이미 삭제된 영속 데이터(예: Cloud SQL 테이블 데이터)는 Terraform 태그 롤백이 아니라 Cloud SQL 시점 복구(`PITR`, [run_cloudsql_restore_drill.py](../../scripts/infra/run_cloudsql_restore_drill.py))로 복구해야 한다.
