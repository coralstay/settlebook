---
title: 카오스 엔지니어링 본래 개념 · 산업 사례 · 도구 생태계 및 Settlebook 적용 경계
description: 'Principles of Chaos Engineering의 과학적 실험 본질, 결함 주입 회귀 테스트와의 구분, 2010년대~2027년 산업 진화와 규제 편입, 6대 기업 사례, 6계층 10종 도구 비교 및 Settlebook 서버리스 경계 정리'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 카오스 엔지니어링 본래 개념 · 산업 사례 · 도구 생태계 참고 가이드

<!-- [왜] 카오스 엔지니어링을 '정해진 장애 테스트 N개를 통과시키는 체크리스트'로 오해하거나 반대로 '유행이 지난 무작위 서버 종료 이벤트'로 혼동하면, 이미 아는 결함의 회귀 검증과 아직 모르는 시스템 약점 탐색 실험의 역할이 섞여 운영 신뢰성 투자가 왜곡된다. -->
<!-- [동작] 1차 공식 명세(Principles of Chaos Engineering·Google SRE·AWS Reliability Pillar·EU DORA)와 주요 산업 사례 6건(Amazon GameDay·Netflix FIT/ChAP·Google DiRT·Shopify Toxiproxy·Jepsen·EU DORA TLPT), 6계층 10종 도구 생태계를 정리하고 Settlebook의 실제 적용 경계(결함 주입 회귀 안전망 vs 실프로세스 장애 훈련 vs 카나리 대조군 비교 vs 미지 가설 탐색)를 대응시킨다. -->
<!-- [확인] python3 scripts/docs/code_doc_impact_guard.py --check-refs, python3 scripts/docs/doc_dedup_guard.py --check, ~/githubs/bin/source-header lint --strict ., ~/githubs/bin/docsync check --strict . 및 scripts/docs/build_site.py --check --strict --json으로 링크·중복·헤더 정합성을 검증한다. -->
<!-- [한계] 본 문서는 개념·사례·도구 비교 참고 기준이며, Settlebook의 실제 20종 회귀 실험 정본과 실행기 규격은 docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md 및 docs/specs/chaos/experiments.json이 단일 정본(Single Source of Truth)을 유지한다. -->

> 상위 색인: [`docs/reference/README.md`](README.md) · 전체 문서 색인: [`docs/README.md`](../README.md) · 구현 명세 정본: [`docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md`](../specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) · 1차 공식 원문 스냅샷: [`references/docs/chaos-engineering/`](../../references/docs/chaos-engineering/)

---

## 1. 본래 개념: 카오스 엔지니어링은 "고정 테스트 20개"가 아니다

### 1-1. 과학적 실험(Experimentation) 대 검증(Verification)

`Principles of Chaos Engineering` 원문([principles-of-chaos-engineering.md](../../references/docs/chaos-engineering/principles-of-chaos-engineering.md))은 카오스 엔지니어링을 **"운영 환경의 난류 조건(turbulent conditions)을 시스템이 견딜 수 있는지 신뢰를 쌓기 위해 시스템에 수행하는 실험 학문(discipline of experimenting)"** 으로 정의한다.

핵심 차이는 두 가지다.

- **테스트(Testing / Verification)** 는 이미 알고 있는 조건(`입력 A -> 기대 출력 B`)이 깨지지 않았는지 확인한다.
- **카오스 실험(Chaos Experimentation)** 은 개별 컴포넌트가 정상일 때도 상호작용에서 생기는 **아직 모르는 시스템 약점(unknown systemic weakness)** 을 가설 반증으로 찾아낸다.

```mermaid
flowchart LR
    S1["1. 정상 상태 정의 (Steady-State)"] --> S2["2. 정상 상태 가설 (Control = Experiment)"]
    S2 --> S3["3. 현실 사건 변수 주입 (Blast Radius 제한)"]
    S3 --> S4["4. 편차 관측 및 가설 반증"]
    S4 -->|"편차 발생 (약점 발견)"| S5["원인 수정 및 결함 주입 회귀 테스트 편입"]
    S4 -->|"편차 없음 (신뢰 상승)"| S6["다음 미지 가설로 실험 확장"]
    S5 --> S1
```

원문이 제시하는 4단계 절차와 5대 심화 원칙은 다음과 같다.

| 구분 | 항목 | 핵심 의미 |
| :--- | :--- | :--- |
| **4단계 절차** | 1. 정상 상태 정의 | 내부 구현 속성이 아니라 외부 관측 출력(처리량·오류율·지연 백분위수·정산 대사 `0 KRW`)으로 정상 기준을 정한다. |
| **4단계 절차** | 2. 가설 수립 | 대조군(Control Group)과 실험군(Experimental Group) 모두 정상 상태를 유지한다고 가정한다. |
| **4단계 절차** | 3. 현실 사건 주입 | 서버 종료·디스크 장애·네트워크 단절·트래픽 급증 같은 현실 사건 변수를 주입한다. |
| **4단계 절차** | 4. 반증 시도 | 대조군과 실험군의 정상 상태 차이를 관측해 가설을 깨뜨릴 수 있는지 확인한다. |
| **5대 심화 원칙** | 정상 상태 중심 가설 | 시스템이 "어떻게(how)" 도는지보다 실제로 "작동하는지(does work)"에 집중한다. |
| **5대 심화 원칙** | 현실 사건 다양화 | 빈도 또는 피해 규모가 큰 하드웨어·소프트웨어·비장애(트래픽 급증·스케일링) 사건을 우선한다. |
| **5대 심화 원칙** | 운영 환경 실험 지향 | 트래픽 패턴과 의존성은 환경마다 다르므로 가능하면 실제 운영 트래픽에서 검증한다. |
| **5대 심화 원칙** | 지속 자동화 | 일회성 수동 훈련은 유지되지 않으므로 오케스트레이션과 판정을 자동화한다. |
| **5대 심화 원칙** | 폭발 반경 최소화 | 실험으로 인한 고객 피해를 최소 범위로 격리하고 임계치 초과 시 즉시 중단·복구한다. |

### 1-2. 혼동하기 쉬운 4가지 신뢰성 활동 비교

| 활동 | 목적 | 알고 있는 대상 | 실행 시점 · 환경 | 대표 산출물 |
| :--- | :--- | :--- | :--- | :--- |
| **Chaos Experimentation (카오스 실험)** | 아직 모르는 연쇄·부분 장애 약점 발굴 | 미지의 상호작용 약점 | 상용 카나리·격리 실인프라·게임 데이 | 신규 결함 가설 반증 기록, 아키텍처 개선 과제 |
| **Fault Injection Regression Testing (결함 주입 회귀 테스트)** | 과거 발견·설계된 장애 내성이 코드 변경 후에도 유지되는지 확인 | 이미 알려진 실패 패킷·타임아웃·동시성 경합 | Continuous Integration (지속적 통합) 매 커밋·주간 스위트 | 결정론적 통과/실패 게이트(`experiments.json` 등) |
| **Load / Stress Testing (부하·스트레스 테스트)** | 처리량 한계·지연 백분위수·포화 지점 계측 | 예상 트래픽 프로파일 및 임계치 | 배포 전 성능 시험(`k6` 등) | `p95`/`p99` 지연 곡선, 수용량 상한 |
| **Disaster Recovery Drill (재해 복구 훈련)** | 백업 복원·리전/데이터센터 전환·인적 대응 절차 검증 | 목표 복구 시간(`RTO`)·목표 복구 시점(`RPO`) | 정기 훈련(월간·분기·연례) | 실측 복원 시간, 런북 수정 사항 |

---

## 2. 카오스 엔지니어링의 진화: 사라졌는가, 현재도 유효한가

사라지지 않았다. 2010년대 초반의 자극적인 이미지("운영 서버를 무작위로 끄는 문화")가 정리되고, **자동 중단 조건(Stop Condition)·권한 통제·규제 증적을 갖춘 정규 복원력 공학(Resilience Engineering)** 으로 성숙해 현재도 유효하게 쓰인다.

1. **1세대 (2000년대 중반~2010년대 초, 인적 훈련과 무작위 종료)**:
   - Amazon의 `GameDay`로 인위적 장애 훈련 개념이 시작되었고, Netflix의 `Chaos Monkey`·`Simian Army`가 클라우드 가상 머신 무작위 종료를 대중화했다.
2. **2세대 (2010년대 중후반, 정밀 주입과 자동 카나리 실험)**:
   - 무작위 종료의 폭발 반경 한계를 해결하기 위해 Netflix가 요청 메타데이터 기반 국소 결함 주입(`FIT`)과 자동 카나리 대조군/실험군 플랫폼(`ChAP`)을 구축했고, `Principles of Chaos Engineering`과 `Chaos Toolkit` 명세가 정립되었다.
3. **3세대 (2020년대~현재, 클라우드 관리형 서비스·Kubernetes 표준·법적 규제 편입)**:
   - Amazon Web Services(`AWS Fault Injection Service`)와 Microsoft Azure(`Azure Chaos Studio`)가 Identity and Access Management (신원 및 접근 관리) 통제와 경보 연동 자동 중단 조건을 관리형 서비스로 기본 제공한다.
   - Cloud Native Computing Foundation (클라우드 네이티브 컴퓨팅 재단)에서 `Chaos Mesh`와 `LitmusChaos`가 Incubating 프로젝트로 Kubernetes 네이티브 결함 주입 표준을 담당한다.
   - `AWS Well-Architected Framework` 신뢰성 기둥(`REL12-BP04` 카오스 엔지니어링 탄력성 테스트, `REL12-BP05` 정기 게임 데이, [aws-well-architected-reliability-testing.md](../../references/docs/chaos-engineering/aws-well-architected-reliability-testing.md))과 유럽연합 금융 규제 `Digital Operational Resilience Act (디지털 운영 복원력 법안, Regulation (EU) 2022/2554)` 및 위협 기반 모의 침투 기술 표준(`Commission Delegated Regulation (EU) 2025/1190`, `TLPT`)이 반복 가능하고 감사 증적이 남는 복원력 테스트를 요구한다.

---

## 3. 대표 산업 사례 6선

| 사례 | 주체 | 대상 계층 | 핵심 원리 및 동작 방식 | 남긴 교훈 |
| :--- | :--- | :--- | :--- | :--- |
| **GameDay** | Amazon (`Jesse Robbins`) | 조직 · 런북 · 운영 전반 | 실제 장애에 준하는 시나리오를 예고 또는 비예고로 발생시켜 온콜 엔지니어의 탐지·분류·복구·의사소통 역량을 훈련한다. | 코드 탄력성만큼 런북, 경보 가독성, 팀 간 에스컬레이션 경로가 복구 시간을 좌우한다. |
| **Chaos Monkey → FIT → ChAP** | Netflix | 가상 머신 → Remote Procedure Call (원격 프로시저 호출) → 카나리 클러스터 | `Chaos Monkey`의 인스턴스 종료에서 발전해, `Failure Injection Testing (FIT)`이 엣지 게이트웨이에서 요청 헤더 메타데이터를 전파해 특정 하위 서비스에만 지연·오류를 주입한다. 상위 `Chaos Automation Platform (ChAP)`은 Spinnaker와 연동해 대조군·실험군 클러스터에 소량 실트래픽을 분배하고 정상 상태가 깨지면 즉시 중단한다. | 폭발 반경을 단일 요청·소수 비율 카나리로 좁혀야 상용 환경에서도 안전하게 자동 반복할 수 있다. |
| **DiRT (Disaster Recovery Testing)** | Google | 데이터센터 · 전력 · 전역 라우팅 | 연례 대규모 재해 복구 훈련으로 전체 데이터센터 단절, 전력망 상실, 전역 백본 장애 같은 극단적 사건을 가정해 전역 페일오버, 데이터 복제 일관성, 조직 대응을 검증한다. | 단일 서비스 장애 내성만으로는 광역 인프라·의존성 동시 상실을 막을 수 없다. |
| **Toxiproxy** | Shopify | 애플리케이션 ↔ 데이터베이스·캐시 TCP 연결 | 개발·Continuous Integration (지속적 통합) 환경에서 앱과 MySQL·Redis 등 저장소 사이에 경량 TCP 프록시를 배치해 지연, 대역폭 제한, 패킷 절단, 연결 강제 종료(`toxic`)를 결정론적으로 주입한다. | 상용 주입이 부담스러운 팀도 CI 단계에서 네트워크 열화와 타임아웃·재시도 폭풍을 상시 검증할 수 있다. |
| **Jepsen** | `Kyle Kingsbury (Aphyr)` | 분산 데이터베이스 · 합의 알고리즘 · 큐 | 실제 분산 클러스터에 `iptables` 네트워크 분할, 프로세스 일시정지(`SIGSTOP`), 노드 종료, 클록 스큐를 주입하면서 클라이언트 연산 이력을 기록하고 선형성(Linearizability)·직렬성 같은 형식 불변식 위반을 수학적으로 반증한다. | "정상 동작처럼 보이는 로그"가 아니라 불변식 검사기(Checker)가 없으면 침묵 데이터 손실·분할 뇌(Split-Brain)를 놓친다. |
| **EU DORA / TIBER-EU `TLPT` 연계** | 유럽 금융권 · 핵심 인프라 | 금융 원장 · 결제 · 외부 제3자 연계 | `Digital Operational Resilience Act (DORA)`와 `Threat-Led Penetration Testing (TLPT)` 요건에 대응하기 위해 자동 중단 가드레일을 둔 정기 결함 주입·복구 증적 파이프라인을 운용한다. | 카오스 엔지니어링의 산출물은 일회성 로그가 아니라 감사·추적 가능한 봉인 증적이어야 한다. |

---

## 4. 카오스 엔지니어링 도구 생태계 비교 (6개 계층 · 10종)

| 계층 | 도구 | 운영 주체 · 성격 | 주요 주입 대상 | 핵심 안전장치(중단·롤백) | 적합 환경 및 한계 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **클라우드 관리형** | **AWS Fault Injection Service (FIS)** | Amazon Web Services (관리형) | EC2, EKS, ECS, RDS, 가용 영역(AZ)·리전 장애 시나리오 | Identity and Access Management (신원 및 접근 관리) 정책 + CloudWatch 경보 연동 자동 중단(Stop Condition) | AWS 네이티브 워크로드 표준. 타 클라우드·온프레미스 직접 제어는 불가. |
| **클라우드 관리형** | **Azure Chaos Studio** | Microsoft Azure (관리형) | Azure 서비스 직접 장애(DB 페일오버·DNS) + 가상 머신 에이전트 + AKS `Chaos Mesh` 연동 | 대상 리소스 온보딩(Target Opt-in) + 역할 기반 접근 제어(RBAC) + 실험 단위 롤백 | Azure 워크로드 및 하이브리드 AKS 환경에 최적화. |
| **Kubernetes 네이티브** | **Chaos Mesh** | Cloud Native Computing Foundation (Incubating, 오픈소스) | Pod 종료, 네트워크 지연/손실/분할, I/O·커널·시간(Clock)·HTTP·DNS 결함 | Custom Resource Definition (사용자 정의 리소스 정의) 네임스페이스·라벨 셀렉터 격리, 스케줄·지속시간 만료 자동 복구 | Kubernetes(GKE·EKS·AKS) 표준([cncf-chaos-mesh-overview.md](../../references/docs/chaos-engineering/cncf-chaos-mesh-overview.md)). 서버리스(Cloud Run)에는 직접 설치 불가. |
| **Kubernetes 네이티브** | **LitmusChaos** | Cloud Native Computing Foundation (Incubating, 오픈소스) | Kubernetes 파드·노드·네트워크·스토리지 + 클라우드 API 실험 허브(`ChaosHub`) | `Probe`(HTTP/CMD/Prometheus) 정상 상태 사전·사후 검증 및 워크플로 자동 중단 | GitOps·Argo 워크플로 통합과 팀 단위 실험 허브 운영에 강점. |
| **오케스트레이션 명세** | **Chaos Toolkit** | 오픈소스 (Open API Experiment Spec) | 드라이버 플러그인을 통한 Kubernetes·AWS·GCP·HTTP·커스텀 스크립트 조합 | `steady-state-hypothesis` 사전·사후 `tolerance` 검사, `controls` 가드, 개별 실패에도 계속 실행되는 `rollbacks` 규약 | 선언형 JSON 실험 명세 표준([chaos-toolkit-experiment-spec.md](../../references/docs/chaos-engineering/chaos-toolkit-experiment-spec.md)). 인프라별 실제 주입기는 별도 드라이버 필요. |
| **TCP 프록시 · CI** | **Toxiproxy** | Shopify (오픈소스) | 애플리케이션과 DB·캐시·외부 API 간 TCP 스트림(지연·단절·대역폭·지터) | 로컬·CI 격리 프로세스 전용, API로 `toxic` 즉시 추가/제거 | 커널 권한 없이 CI/Testcontainers에서 네트워크 열화를 결정론적으로 재현. 호스트·커널 장애는 범위 외. |
| **앱 · 모의 서버** | **Testcontainers · WireMock · Resilience4j** | 오픈소스 생태계 | 컨테이너 중지, 외부 HTTP `503`/`504`·지연·절단 응답, 서킷 브레이커·벌크헤드·재시도 경계 | 단위·통합 테스트 수명주기 격리 | 애플리케이션 계층 결함 주입 회귀 테스트의 기본 축. 실운영 트래픽 편향은 대변하지 못함. |
| **분산 저장소 반증** | **Jepsen** | 오픈소스 (Clojure) | 분산 데이터베이스·합의 노드(네트워크 분할·프로세스 정지·클록 스큐) | 전용 격리 테스트 클러스터 + 선형성·일관성 수학적 검사기 | 데이터베이스·분산 락·합의 계층의 깊은 정합성 버그 발견에 최강. 운영 비용과 전문성 요구가 높음. |
| **상용 통합 플랫폼** | **Gremlin** | Gremlin (상용) | 리소스(CPU/메모리/디스크)·네트워크(지연/블랙홀)·상태(프로세스/컨테이너) + 신뢰성 점수 | 중앙 Halt 버튼, 폭발 반경 태그 제한, 헬스 체크 기반 자동 중단 | 멀티 클라우드·가상 머신·Kubernetes 혼합 조직의 거버넌스·감사 기능 풍부. 유료 라이선스 필요. |
| **상용 통합 플랫폼** | **Steadybit** | Steadybit (상용) | Kubernetes·클라우드·애플리케이션 자동 토폴로지 탐색 기반 실험 설계 | 실시간 모니터링 지표 기반 자동 중단, CI/CD 게이트 연동 | 서비스 의존성 자동 발견과 개발자 친화적 실험 작성에 강점. 유료 라이선스 필요. |

---

## 5. Settlebook 적용 경계 및 진화 기준 (`Why · How · Verify · Limit`)

### 5-1. 현재 `Tier 0` (Cloud Run 서버리스 · 월 `$10` 상한)에서의 4축 역할 분담

| 축 | Settlebook 구현 자산 | 본래 개념에서의 정확한 위치 | 현재 상태 및 근거 |
| :--- | :--- | :--- | :--- |
| **1. 결함 주입 회귀 안전망** | [`docs/specs/chaos/experiments.json`](../specs/chaos/experiments.json), [`scripts/verification/run_chaos_suite.py`](../../scripts/verification/run_chaos_suite.py) | **Fault Injection Regression Testing (결함 주입 회귀 테스트)** — Chaos Toolkit 명세 구조로 20종 핵심 실패 경로의 재발을 차단한다. | 매 PR `--check`·`--mode fast`, 주간 통합 리포트 반영 |
| **2. 격리 실프로세스 장애 훈련** | [`scripts/verification/run_outage_resilience_drills.py`](../../scripts/verification/run_outage_resilience_drills.py), [`docs/reports/outage-drills/latest.json`](../reports/outage-drills/latest.json) | **Controlled Outage Chaos Experiment (제어된 실장애 실험)** — 실제 기동 중인 `Valkey 8`·`PostgreSQL 18`·`settlebook-api`를 `docker stop`·`SIGKILL`로 중단하고 `0 KRW` 복구를 실측한다. | 로컬 Docker 3/3 `PASS` 실측 기록 보유 |
| **3. 상용 대조군/실험군 비교** | [`.github/workflows/canary-watchdog.yml`](../../.github/workflows/canary-watchdog.yml), [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | **Production Control vs Experiment Canary (상용 대조군·실험군 비교)** — 안정 리비전과 카나리 `1%` 리비전의 오류율·`p95` 지연을 대조해 자동 롤백한다(장애 미주입). | 상용 배포 파이프라인 연동 완료 |
| **4. 미지 고장 지점 탐색 루프** | [`scripts/verification/run_llm_adversarial_chaos.py`](../../scripts/verification/run_llm_adversarial_chaos.py), [`docs/reports/chaos-engineering/adversarial-llm/ADVERSARIAL_REPORT.md`](../reports/chaos-engineering/adversarial-llm/ADVERSARIAL_REPORT.md) | **Unknown-Weakness Hypothesis Discovery (미지 약점 가설 탐색)** — 매주 변경 코드에서 기존 20종 회귀가 놓친 고장 가설을 발굴·실증 수정 후 회귀화한다. | `BREAK-01`·`03`·`05`·`06` 4건 발굴·수정·회귀화 완료, 3건(`BREAK-02`·`04`·`08`) 후속 추적 |

### 5-2. 의도적으로 채택하지 않은 범위와 `Tier 2` 전환 시 도입 기준

1. **상용 정산 원장 대상 직접 쓰기 장애 주입 금지 (`prod_write_forbidden=true`)**:
   - **이유**: 정산 원장은 금전 데이터이므로 상용 Cloud SQL·Cloud Run에 인위적 파괴 쓰기를 가하면 고객 정산 손상 위험이 편익을 초과한다.
   - **대체 검증**: 격리 Docker 실프로세스 강제 종료(`run_outage_resilience_drills.py`), Cloud SQL Point-in-Time Recovery (특정 시점 복구) 클론 복원 훈련([`scripts/infra/run_cloudsql_restore_drill.py`](../../scripts/infra/run_cloudsql_restore_drill.py)), 상용 카나리 `1%` 자동 롤백으로 등가 위험을 검증한다.
2. **Kubernetes 네이티브 도구(`Chaos Mesh`·`LitmusChaos`) 현재 미도입**:
   - **이유**: `Tier 0`/`Tier 1`은 Google Cloud Run 서버리스이며 Kubernetes 클러스터가 없고 컨테이너 커널 `tc netem`·`eBPF` 접근도 불가하다.
   - **전환 기준**: [`ADR-0009`](../adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md)의 `Tier 2`(Google Kubernetes Engine 전환) 도달 시 `Chaos Mesh`의 `PodChaos`·`NetworkChaos`·`IOChaos`를 스테이징 클러스터에 도입하고, CI 네트워크 열화 정밀화가 필요하면 `Toxiproxy` 컨테이너를 Testcontainers 테스트 계층에 추가한다.
3. **지속적 진화 원칙**:
   - `experiments.json`의 항목 수("20종") 자체를 목표로 삼지 않는다.
   - 주간 탐색([`weekly-adversarial-llm-chaos.yml`](../../.github/workflows/weekly-adversarial-llm-chaos.yml))이나 실제 장애·사후 회고([`docs/postmortems/`](../postmortems/README.md))에서 **새로운 약점이 반증될 때만** 원인을 수정하고 회귀 항목을 추가한다.
