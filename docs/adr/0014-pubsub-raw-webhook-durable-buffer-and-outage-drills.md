---
title: ADR-0014 Google Cloud Pub/Sub 원시 웹훅 내구 버퍼(A안) 및 Valkey·Database·WAS 3대 장애 무유실 아키텍처
description: '배달 플랫폼 웹훅 수신 시점에 DB·WAS 의존 없는 경량 엣지가 원문 바이트를 Google Cloud Pub/Sub에 먼저 내구 적재(월 10 GiB 무료 구간 $0.00)하고, 3대 장애 실스택 강제 종료 훈련으로 유실 0건·3자 대사 0원을 증명한 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# ADR-0014: Google Cloud Pub/Sub 원시 웹훅 내구 버퍼(A안) 및 Valkey · Database · Web Application Server 3대 장애 무유실 아키텍처

<!-- [왜] 기존 동기 웹훅 경로(settlebook-web -> settlebook-api -> PostgreSQL)에서는 Database 또는 Web Application Server(settlebook-api)가 중단되면 즉시 HTTP 502/503을 반환해 외부 플랫폼 재시도 창을 넘는 장애 시 원시 주문 페이로드가 유실될 수 있다. 월 $0.00 예산 안에서 평상시와 장애 시 동일한 단일 내구 수신 경로가 필요하다. -->
<!-- [동작] ① settlebook-web 엣지 라우트(/webhooks/{platform}/events)가 DB·비밀키 없이 형식·크기만 검사하고 원문 바이트·헤더·수신 시각을 Google Cloud Pub/Sub 토픽(settlebook.webhooks.raw)에 발행 후 HTTP 202 BUFFERED 반환(Pub/Sub 장애 시 503 Retry-After: 2). ② settlebook-api가 OIDC 인증 Push(/internal/pubsub/webhooks/raw) 또는 로컬 Pull 구독으로 소비해 HMAC 검증·원장 기장·ACK/NACK/DLT(5회 실패 격리, 7일 보존) 판정을 수행한다. ③ scripts/verification/run_outage_resilience_drills.py가 실제 Docker Valkey·PostgreSQL·API 프로세스를 강제 종료해 복구 후 0건 유실·0원 대사를 실측한다. -->
<!-- [확인] OutageResilienceAndPubSubRawBufferIntegrationTest, webhook-pubsub-edge.test.ts, route.test.ts, gcp_stack.tftest.hcl, scripts/verification/test_run_outage_resilience_drills.py 및 실스택 훈련 docs/reports/outage-drills/latest.json(verdict=PASS 3/3)으로 검증한다. -->
<!-- [한계] 202 응답 직후 원장 반영까지 수백 ms 비동기 지연이 생기며, 엣지 수신기와 Pub/Sub이 동시 불능일 때는 D+1 외부 정본 2계층 대사(verify-external)가 최종 안전망을 담당한다. -->

- **상태**: 채택 (`Accepted`)
- **일자**: 2026-12-28 (PR `#108`, 운영 `terraform apply` 완료, 기준 태그 `infra-prod-20270101-1`)
- **관련 문서**:
  - [운영 장애 대응 아키텍처 및 런북 (2.5절 3대 장애 유즈케이스·시퀀스 다이어그램·실측 결과)](../runbooks/incident-response.md)
  - [1원 오차 불허의 집합론적·정수 보존 증명 명세서](../specs/ZERO_ONE_KRW_PROOF.md)
  - [3대 장애 실측 훈련 결과 (`latest.json`)](../reports/outage-drills/latest.json)

---

## 1. 왜 필요한가 (`Why`)

3대 컴포넌트 장애 진단 결과 Valkey 중단 시에는 `150 ms` 타임아웃 + Fail-Open + 20초 회로 차단기로 무중단 생존했지만, **Database (`Cloud SQL PostgreSQL 18`) 또는 Web Application Server (`settlebook-api`) 사망 시에는 원시 웹훅을 영속 보관할 독립 완충 계층이 없어** 장애가 배달 플랫폼 재시도 창을 넘기면 원시 주문이 유실될 수 있었다.

### 검토 대안 비교

| 후보 | 동작 원리 | 월 추가 비용 | 채택 여부 및 사유 |
| :--- | :--- | :--- | :--- |
| **A안 (채택)** | 경량 엣지 → **항상 `Google Cloud Pub/Sub`** → `settlebook-api` 소비 (평상시=장애 시 단일 경로) | **`$0.00/월`** (월 `10 GiB` 무료 구간, 첫 24시간 보관 무료) | **채택**: 비상 분기 부식(bit-rot) 없음, 기존 `pubsub.tf` 일관 확장, 7일 보관·지수 백오프·DLT 내장 |
| **B안 (기각)** | 경량 엣지 → `Cloud Storage` 불변 객체 + `Cloud Tasks` 큐 | `~$0.00~$0.05/월` | 기각: 건당 소형 파일 생성으로 트래픽 증가 시 Class A 쓰기 연산비 선행 증가 |
| **C안 (기각)** | 정상 시 직통 동기 + `502/503` 감지 시에만 비상 `Pub/Sub` 우회(Spillover) | `$0.00/월` | 기각: 평상시 미실행 비상 분기가 실장애 날 때 처음 동작하는 부식 위험 + 타임스탬프 창 우회 경계 추가 필요 |

---

## 2. 어떻게 동작하는가 (`How`)

1. **프론트엔드 엣지 수신 ([route.ts](../../frontend/src/app/webhooks/[platform]/events/route.ts), [webhook-pubsub-edge.ts](../../frontend/src/lib/webhook-pubsub-edge.ts))**:
   - Database 연결 `0개`·HMAC 비밀키 `0개` 상태에서 요청 형식·크기만 검증하고 원시 바이트·서명 헤더·수신 시각을 봉투로 직렬화해 `settlebook.webhooks.raw` 토픽에 발행 후 `HTTP 202 BUFFERED`를 반환한다. Pub/Sub 장애 시에는 `HTTP 503 Retry-After: 2`로 거절한다.
2. **백엔드 인증·소비·판정**:
   - [PubSubPushAuthenticationFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java): 운영에서 Google OIDC 토큰(발급자·대상 `audience`·기대 서비스 계정 `settlebook-pubsub-push`)을 기본 차단(Fail-Closed)으로 검증한다.
   - [PubSubWebhookPushController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java) (OpenAPI 비노출) 및 [PubSubRawWebhookSubscriber.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/PubSubRawWebhookSubscriber.java) (로컬 Pull 어댑터)가 [BufferedWebhookConsumerService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java)에 위임해 서명 검증(`WebhookSignatureVerifier`)·멱등 기장·`ACK`(성공/중복/영구 위조)/`NACK`(DB·일시 장애 재시도)/`DLT`(5회 초과 격리)를 결정한다.
3. **Terraform 인프라 ([pubsub.tf](../../infra/terraform/pubsub.tf), [cloudrun.tf](../../infra/terraform/cloudrun.tf), [iam_wif.tf](../../infra/terraform/iam_wif.tf))**:
   - `settlebook.webhooks.raw` 토픽, `settlebook.webhooks.raw.dlt` 실패 보관 토픽, OIDC Push 구독(7일 보존, 10~600초 지수 백오프, 최대 5회 전달), `settlebook-pubsub-push` 최소 권한 서비스 계정을 `serverless` 모드에 프로비저닝한다.

---

## 3. 무엇으로 확인하는가 (`Verify`)

- **실장애 강제 종료 훈련 (`make outage-drills`, [run_outage_resilience_drills.py](../../scripts/verification/run_outage_resilience_drills.py), [latest.json](../reports/outage-drills/latest.json))**:
  - **Valkey 강제 종료**: 읽기 요청 `5xx 0건`, Fail-Open 유지, 3자 대사 `MATCHED` (`0원`).
  - **PostgreSQL 18 강제 종료 중 웹훅 5건 투입**: 엣지 `5/5 HTTP 202 BUFFERED` → DB 재기동 → 자동 소비 `5/5` 복구·중복 `0건`·3자 대사 `MATCHED` (`discrepancyKrw=0`).
  - **`settlebook-api` 프로세스 강제 종료 중 웹훅 5건 투입**: 엣지 `5/5 HTTP 202 BUFFERED` → WAS 재기동 → 자동 소비 `5/5` 복구·중복 `0건`·3자 대사 `MATCHED` (`discrepancyKrw=0`).
- **자동 테스트**: [OutageResilienceAndPubSubRawBufferIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/OutageResilienceAndPubSubRawBufferIntegrationTest.java), [webhook-pubsub-edge.test.ts](../../frontend/src/lib/webhook-pubsub-edge.test.ts), [route.test.ts](../../frontend/src/app/webhooks/[platform]/events/route.test.ts), [test_run_outage_resilience_drills.py](../../scripts/verification/test_run_outage_resilience_drills.py), [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl).
- **운영 반영**: `settlebook-coralstay` `terraform apply` 완료(`POST_APPLY_PLAN_RC=0`), `drift-check.yml` `PLAN_RC=0`, 서명 기준 태그 `infra-prod-20270101-1` 검증 완료.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (`Limit & Trade-off`)

- **대가**: 웹훅 `HTTP 202` 응답 직후 원장 반영까지 수백 ms 비동기 지연이 존재하며, 위조 요청은 소비 시점 HMAC 검증에서 폐기된다(따라서 엣지 앞단 본문 크기 제한·형식 검사·속도 제한 유지가 필수다).
- **한계**: 실장애 강제 종료 훈련은 로컬 Docker 스택 기준이며, Cloud Run OIDC Push 경로는 Terraform 테스트·통합 테스트·운영 프로비저닝으로 검증했다. `1ddd05c` 애플리케이션 코드의 라이브 Cloud Run 이미지 배포는 별도 `deploy-cloudrun.yml` 실행으로 완료한다.
