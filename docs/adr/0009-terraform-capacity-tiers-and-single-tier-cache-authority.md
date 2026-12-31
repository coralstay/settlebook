---
title: ADR-0009 Terraform 3단계 용량 사다리(Tier 0/1/2)·비용 기반 양방향 스케일링·단일 권위 캐시 전환
description: '월 실부담 $10 예산 가드레일(Tier 0)에서 상용 고가용성(Tier 1/2)으로 비용·지표 근거에 따라 양방향 전환하는 Terraform 용량 계층, 단일 권위 캐시(A안) 및 Cloud SQL 6432 풀링/5432 마이그레이션 분리 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# ADR-0009: Terraform 3단계 용량 사다리(`Tier 0 / Tier 1 / Tier 2`) · 비용 기반 양방향 스케일링 · 단일 권위 캐시 전환

<!-- [왜] 데모·포트폴리오 운영($0~$10/월)과 상용 다중 인스턴스 트래픽(HA·Valkey·Cloud SQL 풀링·읽기 풀) 요구사항을 단일 고정 인프라로 동시에 만족시킬 수 없으므로, 단일 변수(capacity_tier)로 안전하게 상향·하향 전환되는 Terraform 용량 계층과 스탬피드 시 L4a/L4b 이중 캐시 오염을 막는 단일 권위 캐시 경계가 필요하다. -->
<!-- [동작] Tier 0(Cloud Run min=0·db-f1-micro·로컬 Caffeine 단독) -> Tier 1(Cloud Run min>=2·HA Cloud SQL·중앙 Memorystore Valkey 8 단독·WAF LB 인그레스) -> Tier 2(Managed Connection Pooling 6432 + Flyway 5432 분리·Valkey 클러스터·Read Pool)를 Terraform locals·변수·가드레일과 evaluate_capacity_tier.py로 제어한다. -->
<!-- [확인] terraform fmt/validate/test(16/16), tflint, infra/terraform/check_cost_guardrails.py, RuntimeResilienceAndValkeyHardeningIntegrationTest, InfrastructureAndScaleCycle3IntegrationTest로 검증한다. -->
<!-- [한계] Tier 0은 단일 존 db-f1-micro 및 min=0 콜드 스타트를 감수하며, 상용 Tier 1/2 전환 시 유료 과금이 발생하므로 운영자 명시 승인 및 check_prod_cutover_readiness.py 통과가 선행되어야 한다. -->

- **상태**: 채택 (`Accepted`)
- **일자**: 2026-12-26 (PR `#91`, `#92`, `#93`, `#97`)
- **관련 문서**:
  - [전 계층(L1~L6) 캐싱 전략 명세서](../specs/CACHING_STRATEGY.md)
  - [ADR-0007: 전 계층 6계층 캐싱 전략·Key-Only 풀링·1초 Fail-Fast](0007-end-to-end-caching-strategy.md)
  - [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](../reference/SLA_SLO_CONTRACT.md)

---

## 1. 왜 필요한가 (`Why`)

1. **저비용 가드레일과 상용 고가용성의 상충**: 데모 운영은 월 실부담 `$10 USD` 이하를 강제(`db-f1-micro`, `min_instance_count=0`, `cpu_idle=true`, 상시 Valkey/NAT 미생성)해야 하지만, 다중 인스턴스 상용 트래픽은 `min>=2`, 중앙 `Memorystore for Valkey 8`, `Cloud Armor WAF` 전용 인그레스, `Cloud SQL Managed Connection Pooling`(`6432`)과 읽기 풀을 요구한다.
2. **이중 캐시(L4a + L4b 동시 운용)의 복잡도와 오염 위험**: 다중 인스턴스에서 로컬 `Caffeine`(L4a)과 중앙 `Valkey`(L4b)를 동시에 쓰면 무효화 전파 지연·재기동 세대 초기화(`0 -> 1`)·회로 차단기 오발(`50 ms` 타임아웃에서 `22,657`건) 문제가 발생한다.
3. **포트 `6432` 커넥션 풀러와 Flyway 충돌**: `Tier 2` Managed Connection Pooling(`6432`)은 `PgJDBC StartupMessage options`(`FATAL: unsupported startup parameter: options`)와 세션 잠금을 지원하지 않아 애플리케이션 연결과 마이그레이션 연결을 물리적으로 분리해야 한다.

---

## 2. 어떻게 동작하는가 (`How`)

| 계층 | 데이터베이스 · 풀링 | 캐시 권위 계층 (단일 권위 A안) | Cloud Run · 인그레스 · 네트워크 | 비용 가드레일 |
| :--- | :--- | :--- | :--- | :--- |
| **Tier 0** *(기본)* | `db-f1-micro` 단일 존 (`5432`) · `HikariCP pool=4` | 로컬 `Caffeine` 단독 (`V21` 8B 세대 에포크) | `min=0, max=2`, `cpu_idle=true`, Direct VPC Egress (`$0`) | 월 정가 `<= $20`, 크레딧 실부담 `<= $10` (`check_cost_guardrails.py`) |
| **Tier 1** | `REGIONAL` HA Cloud SQL (`db-custom-2-7680`) | 중앙 `Memorystore Valkey 8` 단독 (`MGET` 단일 RTT · 사설 CA TLS · `150 ms` 타임아웃) | `min>=2`, `INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER` (Cloud Armor WAF 우회 차단), 조건부 Cloud NAT | 운영자 명시 승인 + `check_prod_cutover_readiness.py` |
| **Tier 2** | 앱 `6432?prepareThreshold=0` + `SPRING_FLYWAY_URL` `5432` 분리 + Read Pool | `Valkey 8` 클러스터 (`{tenantId}` 해시 태그 슬롯별 `MGET`) | 다중 인스턴스 확장 + `monitoring.tf` 계층별 DB 연결 상한 동적 연동 | `evaluate_capacity_tier.py` 상향·하향 양방향 판정 |

- **단일 권위 캐시 전환**: [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java)와 [CentralValkeyGenerationCoordinator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java)가 Valkey 미연결(`Tier 0`) 시 로컬 Caffeine만, Valkey 연결(`Tier 1/2`) 시 중앙 Valkey만 단독 권위로 사용한다.
- **커넥션 풀 보호**: `HikariCP connection-timeout=1,000 ms` + `DatabaseSaturationDetector`가 풀 고갈 시 미처리 `HTTP 500` 대신 `HTTP 503 Retry-After: 2`로 즉시 부하를 차단한다.

---

## 3. 무엇으로 확인하는가 (`Verify`)

- **Terraform 오프라인 계약**: [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) `16/16` 통과(`Tier 0/1/2` 분기, `6432`/`5432` 분리, WAF 인그레스, 조건부 Cloud NAT, 사설 CA PEM), [check_cost_guardrails.py](../../infra/terraform/check_cost_guardrails.py) 및 `tflint` 통과.
- **실컨테이너·부하 실측**: [RuntimeResilienceAndValkeyHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/RuntimeResilienceAndValkeyHardeningIntegrationTest.java) (실 `valkey:8-alpine` TLS·재기동 `0->1` 오염 차단·Fail-Open 바닥값 복구), [InfrastructureAndScaleCycle3IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/InfrastructureAndScaleCycle3IntegrationTest.java), `k6` `1,000 req/s` `p50 0.88 ms · p95 4.38 ms · CB 오발 0건`, `pool=4` 쓰기 폭주 `HTTP 500 209 -> 0건`.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (`Limit & Trade-off`)

- **적용 경계**: 현재 운영 프로젝트(`settlebook-coralstay`)는 `$10` 예산 가드레일 유지를 위해 `Tier 0`으로 배포되어 있으며, `Tier 1`/`Tier 2`는 Terraform 테스트와 로컬 Docker/Valkey 통합 테스트로 검증된 확장 경로다.
- **대가**: 단일 권위 중앙 Valkey(`Tier 1/2`)는 로컬 힙 조회 대비 네트워크 1 RTT(`MGET`) 비용을 지불하는 대신, 다중 인스턴스 간 로컬 힙 불일치와 세대 역전 오염을 원천 제거한다.
