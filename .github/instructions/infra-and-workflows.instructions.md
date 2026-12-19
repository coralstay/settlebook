---
applyTo: "infra/**,deploy/**,.github/workflows/**"
---

# Settlebook 인프라 · 지속적 통합 워크플로 리뷰 기준

- 모든 외부 GitHub Actions 참조가 40자리 불변 커밋 해시(`SHA`)로 고정되어 있는지, 워크플로 최상위 권한이 최소 권한(`contents: read`)인지 확인합니다.
- `infra/terraform/` 및 `deploy/helm/` 변경이 월간 실부담 비용 가드(`~$10 USD`, `min_instance_count=0`, `cpu_idle=true`)와 비루트 컨테이너 보안 설정을 위반하지 않는지 점검합니다.
- 비밀 키·토큰 노출 및 셸 인젝션 가능성을 `High` 이상으로 지적합니다.
