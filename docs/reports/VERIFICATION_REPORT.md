---
title: verification-report
description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON)을 자동 파싱해 생성한 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-14'
updated_date: '2026-12-14'
---

# Settlebook 기계 생성 실측 검증 리포트 (Machine-Generated Verification Report)

> 이 문서는 수작업 전사 없이 [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.

- **기준 커밋 (`HEAD`)**: `ae45de29c9dd4f4e70b9fbf40210e356e0902441`
- **생성 시각 (`UTC`)**: `2026-12-14T16:22:59Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 89/89 통과 (20 스위트, ArchUnit 16/16, 99.42s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `5eb1f4964588c971...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 86.06% (2526/2935) · 분기 68.29% (534/782) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `a2c28265893f767c...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 91.14% (288/316 사멸, 미커버 0) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `16e38f8ce8ae8b54...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 11/11 통과 (8 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `31ace3cb1dcef923...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 309건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `a1db27b68fcc5420...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `06fea0cad99e4896...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`20`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `ArchitectureBoundaryTest` | `16/16` | `4.016s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `abb346455aa6acfd...` |
| `ConcurrencyStressIntegrationTest` | `9/9` | `19.581s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `0a0a5df966583a4e...` |
| `DomainModelInvariantTest` | `8/8` | `0.03s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `54b7fce7bc0ba9ee...` |
| `FeatureFlagServiceTest` | `2/2` | `0.126s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `bb3331255e0ea9a2...` |
| `M1FoundationIntegrationTest` | `3/3` | `5.873s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `9f10c7d4fefe193d...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `6.501s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `38af3d9d82bffbcc...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `6.38s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `07a7271960a7359f...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `5.979s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `ce9a34f6c7ad5bed...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `27.65s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `3c7e3879c2b63b01...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `10.145s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `8957f422eb3e56b6...` |
| `OpenApiContractSnapshotTest` | `1/1` | `0.227s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `559f1ce1785aa239...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `7.981s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `7e09c83b617972f7...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.015s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `bae951344c77b695...` |
| `WebMvcSliceTest` | `4/4` | `0.676s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `58752a116adf3968...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.257s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `5b8c4c8e24a50e5e...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.072s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `b618850928c8485a...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `bb38e52dea10f9c7...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.187s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `3d3189d8b1491331...` |
| `AccountingErpSimulatorTests` | `4/4` | `3.387s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `af08816701be6b90...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.336s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `096845fa86b3d866...` |
