---
title: Settlebook P6Spy SQL 쿼리 · 이상 징후 실측 리포트
description: '단일 P6DataSource(JPA CUD + jOOQ 조회 + RLS 배관) 바인딩 파라미터 비노출 SQL 실행 통계, 테이블 접근 분포, 4대 이상 징후 및 SHA-256 봉인 리포트'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# Settlebook P6Spy SQL 쿼리 · 이상 징후 실측 리포트

<!-- [왜] Flyway DDL(분리 관리자 연결)·JPA(상태 변경 CUD)·jOOQ(복잡 정산 집계 SELECT)가 단일 P6DataSource에서 바인딩 값 유출 없이 관측되는지 수치로 증명하고, 주간 LLM SQL 감사관과 운영 리포트에 일관된 근거를 제공한다. -->
<!-- [동작] P6SpySqlObservabilityIntegrationTest가 생성한 파라미터 비노출 JSONL을 scripts/reports/generate_sql_telemetry_report.py가 집계해 latest.json과 본 마크다운을 SHA-256 봉인 생성한다. -->
<!-- [확인] python3 scripts/reports/generate_sql_telemetry_report.py --check 및 scripts/reports/test_generate_sql_telemetry_report.py로 무결성과 개인정보 비노출을 검증한다. -->
<!-- [한계] Testcontainers PostgreSQL 18 통합 시나리오 실측 스냅샷이며, 운영 환경 실시간 슬로우·N+1 이상 징후는 Micrometer 지표와 P6SPY_SQL_ANOMALY JSONL 로그가 병행 감시한다. -->

- **기준 커밋 (`HEAD`)**: `632f26976770` · **수집 스위트**: `P6SpySqlObservabilityIntegrationTest`
- **생성 시각 (UTC)**: `2027-01-01T09:18:25Z` · **입력 JSONL SHA-256**: `7fe530a50e898f07` · **리포트 SHA-256**: `7ec53367ffeb53bf`
- **개인정보 보호 불변식**: `bound_values_excluded=True`, `string_literals_redacted=True`, `sensitive_leak_count=0`

## 1. 실행량 · 지연 시간 · 쿼리 유형 분포

| 지표 | 수치 |
| :--- | ---: |
| 총 캡처 SQL 실행 수 | `51` |
| 고유 SQL 템플릿 (`sqlHash`) | `35` |
| 평균 / P95 / 최대 실행 시간 (ms) | `118.67` / `616` / `2034` |
| `SELECT` (jOOQ 집계·조회 및 JPA 단건 조회) | `19` |
| `CUD` (JPA 원장·전표·아웃박스 쓰기) | `19` |
| `RLS_PLUMBING` (`set_config` · 권고 락) | `13` |
| `DDL` (Flyway 별도 admin 격리 확인용) | `0` |
| 탐지된 4대 이상 징후 총 건수 (`anomalous_query_count`) | `13` (`13`건) |

## 2. 4대 SQL 이상 징후 집계

| 이상 징후 유형 | 탐지 건수 |
| :--- | ---: |
| `SLOW_QUERY` | `13` |

## 3. 상위 지연 SQL 템플릿 (Top Slow, 파라미터 비노출 원형)

| `sqlHash` | 유형 | 호출 | 평균(ms) | P95(ms) | 최대(ms) | 대상 테이블 | 이상 징후 | 준비된 SQL 템플릿 |
| :--- | :---: | ---: | ---: | ---: | ---: | :--- | :--- | :--- |
| `602d3cf2351d873b` | `CUD` | `7` | `304.86` | `2034` | `2034` | `ledger_lines` | `SLOW_QUERY:1` | `insert into ledger_lines (account_code,account_name,amount_krw,created_at,entry_side,ledger_entry_id,line_no,memo,tenant_id,business_date,id` |
| `d838d93f003bf41f` | `CUD` | `1` | `630.0` | `630` | `630` | `tenants` | `SLOW_QUERY:1` | `insert into tenants (code,created_at,name,status,updated_at,version,id) values (?,?,?,?,?,?,?)` |
| `f68e75580272c008` | `CUD` | `1` | `616.0` | `616` | `616` | `stores` | `SLOW_QUERY:1` | `insert into stores (business_registration_no,created_at,name,status,store_code,tenant_id,updated_at,version,id) values (?,?,?,?,?,?,?,?,?)` |
| `3ab74970e08a5132` | `CUD` | `1` | `515.0` | `515` | `515` | `raw_delivery_events` | `SLOW_QUERY:1` | `insert into "public"."raw_delivery_events" ("id", "tenant_id", "business_date", "platform_code", "external_event_id", "event_type", "signatu` |
| `8544deb221062b55` | `SELECT` | `1` | `258.0` | `258` | `258` | `tenant_settlement_rules` | `SLOW_QUERY:1` | `select exists (select 1 as "one" from "public"."tenant_settlement_rules" where ("public"."tenant_settlement_rules"."tenant_id" = cast(? as u` |
| `b2533e9b01f34ae4` | `CUD` | `1` | `253.0` | `253` | `253` | `tenant_settlement_rules` | `SLOW_QUERY:1` | `insert into tenant_settlement_rules (created_at,created_by,effective_from,rule_spec,tenant_id,version,id) values (?,?,?,?,?,?,?)` |
| `cd7940fd9fae3b18` | `RLS_PLUMBING` | `5` | `54.2` | `252` | `252` | `-` | `SLOW_QUERY:1` | `SELECT set_config('app.current_tenant_id', ?, true) \|\| '[REDACTED]' \|\| set_config('statement_timeout', ?, true) \|\| '[REDACTED]' \|\| s` |
| `9bdf5bf2a14f9062` | `CUD` | `1` | `202.0` | `202` | `202` | `normalized_orders` | `SLOW_QUERY:1` | `insert into "public"."normalized_orders" ("id", "tenant_id", "store_id", "raw_event_id", "business_date", "platform_code", "external_order_i` |
| `8efde691259fd99c` | `CUD` | `1` | `173.0` | `173` | `173` | `ledger_entries` | `SLOW_QUERY:1` | `insert into ledger_entries (description,entry_type,idempotency_key,order_id,posted_at,reversed_entry_id,rule_version,store_id,tenant_id,tota` |
| `ee17ac4fe1107ac2` | `SELECT` | `1` | `144.0` | `144` | `144` | `-` | `SLOW_QUERY:1` | `SELECT pg_sleep(0.12)` |
| `4833ed54a01369ea` | `CUD` | `1` | `132.0` | `132` | `132` | `cache_versions, set` | `SLOW_QUERY:1` | `insert into "public"."cache_versions" ("tenant_id", "namespace", "version_epoch", "updated_at") values (cast(? as uuid), ?, ?, cast(? as tim` |
| `98d256423678b04e` | `CUD` | `1` | `121.0` | `121` | `121` | `security_audit_logs` | `SLOW_QUERY:1` | `insert into security_audit_logs (action,actor_email_masked,actor_role,actor_user_id,client_ip,created_at,detail,event_category,outcome,targe` |
| `158dfb6b63b8c285` | `SELECT` | `2` | `63.0` | `118` | `118` | `accounting_periods` | `SLOW_QUERY:1` | `select ape1_0.id,ape1_0.action,ape1_0.actor_email,ape1_0.actor_user_id,ape1_0.approval_mode,ape1_0.approver_user_id,ape1_0.closed_through_da` |
| `06eb5547424ae601` | `CUD` | `1` | `63.0` | `63` | `63` | `daily_store_settlements, set` | `NONE` | `insert into "public"."daily_store_settlements" ("id", "tenant_id", "store_id", "business_date", "platform_code", "order_count", "cancelled_c` |
| `7dd2a06bf7e06b6c` | `RLS_PLUMBING` | `5` | `16.0` | `51` | `51` | `-` | `NONE` | `SET LOCAL ROLE settlebook_app` |

## 4. 테이블별 접근 분포 (JPA CUD · jOOQ SELECT 통합 관측)

| 테이블 | 실행 횟수 | 관측된 쿼리 유형 |
| :--- | ---: | :--- |
| `ledger_lines` | `9` | `CUD, SELECT` |
| `tenant_settlement_rules` | `6` | `CUD, SELECT` |
| `ledger_entries` | `5` | `CUD, SELECT` |
| `accounting_vouchers` | `3` | `CUD, SELECT` |
| `daily_store_settlements` | `3` | `CUD, SELECT` |
| `stores` | `3` | `CUD, SELECT` |
| `accounting_periods` | `2` | `SELECT` |
| `normalized_orders` | `2` | `CUD, SELECT` |
| `outbox_events` | `2` | `CUD, SELECT` |
| `set` | `2` | `CUD` |
| `cache_versions` | `1` | `CUD` |
| `order_cancellation_events` | `1` | `SELECT` |
| `order_refund_events` | `1` | `SELECT` |
| `raw_delivery_events` | `1` | `CUD` |
| `reconciliation_runs` | `1` | `CUD` |
| `security_audit_logs` | `1` | `CUD` |
| `tenants` | `1` | `CUD` |
| `voucher_ledger_links` | `1` | `SELECT` |
