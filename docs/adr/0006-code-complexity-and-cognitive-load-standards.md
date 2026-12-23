---
title: ADR-0006 코드 복잡도·인지 부하 상한 기준 및 영구 정적 게이트 근거
description: '백엔드(Checkstyle 10.23.1)와 프론트엔드(ESLint 10)에 영구 강제하는 순환 복잡도·중첩 깊이·불리언 식·매개변수·메서드·파일 길이 수치의 학술·표준·도구 1차 근거와 적용 경계를 기록하는 아키텍처 결정 문서'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-23'
updated_date: '2026-12-23'
---

# ADR-0006: 코드 복잡도·인지 부하 상한 기준 및 영구 정적 게이트 근거

- **상태**: 채택 (`Accepted`)
- **일자**: 2026-12-23
- **관련 설정 및 테스트**:
  - [checkstyle.xml](../../backend/config/checkstyle/checkstyle.xml)
  - [build.gradle.kts](../../backend/build.gradle.kts)
  - [eslint.config.mjs](../../frontend/eslint.config.mjs)
  - [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts)
  - [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **일회성 리팩터링의 회귀 문제**:
   - 정산 백엔드와 콘솔 프론트엔드를 수동으로 정리하더라도 빌드 게이트에 기계적 상한(Ratchet)이 없으면 신규 기능 추가 과정에서 거대 클래스(500~740줄), 위치 인자 폭발(10~22개), 깊은 중첩과 높은 순환 복잡도가 다시 누적됩니다.
2. **도메인 특성(금융·정산)에 맞는 상한 근거 필요**:
   - 도구 기본값(Checkstyle `MethodLength=150`, `FileLength=2000`, ESLint `complexity=20`)은 복식부기·부가가치세·부분 환불·회계 마감 불변식을 사람이 한 화면에서 검증해야 하는 정산 시스템에는 지나치게 느슨합니다.
   - 반대로 근거 없이 지나치게 낮은 숫자(예: 전역 `CC <= 3`)를 강제하면 의미 없는 2줄짜리 위임 메서드가 폭증해 호출 추적 인지 부하가 오히려 커집니다.
   - 따라서 학술 논문·표준 문서·도구 공식 문헌을 단일 정본(Single Source of Truth)으로 문서화하고 그 범위 안에서 정산 도메인에 맞는 기계 게이트 수치를 확정합니다.

---

## 2. 어떻게 동작하는가 (How · 1차 출처 근거 및 채택 수치)

### 2-1. 1차 출처 문헌 목록

| 약칭 | 저자 · 기관 · 연도 | 원제 및 공식 출처 | 핵심 수치 근거 |
| :--- | :--- | :--- | :--- |
| **McCabe (1976)** | Thomas J. McCabe (1976) | *"A Complexity Measure"*, IEEE Transactions on Software Engineering, Vol. SE-2, No. 4, pp. 308–320, DOI `10.1109/TSE.1976.233837` | 제어 흐름 그래프 기반 순환 복잡도(Cyclomatic Complexity) $V(G)$ 최초 정의, 모듈당 상한 **`10`** 제안 |
| **NIST SP 500-235** | Arthur H. Watson & Thomas J. McCabe (1996) | *NIST Special Publication 500-235: Structured Testing: A Testing Methodology Using the Cyclomatic Complexity Metric*, National Institute of Standards and Technology (August 1996) | 모듈당 **`10`** 상한에 대해 유지보수성·테스트 용이성의 "충분한 실증 근거(significant supporting evidence)" 재확인, **`10` 초과 시 서면 근거 필수("10 or document")**, 최대 `15`는 정형 리뷰·철저한 테스트 계획이 있을 때만 예외 허용 |
| **Code Complete 2** | Steve McConnell (2004) | *Code Complete, Second Edition* (Microsoft Press, ISBN 978-0-7356-1967-8), Ch. 7 (*High-Quality Routines*) & Ch. 19 (*General Control Issues*) | 분기점 기준 **`0~5` 대체로 양호**, **`6~10` 단순화 검토 시작**, **`10` 초과 분리 권고**; 루틴 매개변수 상한 **약 `7`개**; 중첩 깊이는 `3~4`단계 이하 유지 권고 |
| **Miller (1956)** | George A. Miller (1956) | *"The Magical Number Seven, Plus or Minus Two: Some Limits on Our Capacity for Processing Information"*, Psychological Review, 63(2), pp. 81–97 | 인간 작업 기억 용량($7 \pm 2$) — *Code Complete 2* 매개변수·의존성 상한 `7`의 심리학적 근거 |
| **Cognitive Complexity** | G. Ann Campbell · SonarSource (2017/2018) | *"Cognitive Complexity: A new way of measuring understandability"*, SonarSource Whitepaper (SonarQube Rule `S3776`) | 순환 복잡도의 가독성 한계를 보완해 중첩에 가중 패널티 부여; Java/TypeScript 기본 경고 상한 **`15`**(초기 `10` 시험 후 오픈소스 코퍼스 보정으로 `15` 확정) |
| **Checkstyle 공식** | Checkstyle 10.23.1 (`checkstyle.org`) | Official Checks: `CyclomaticComplexity`, `NestedIfDepth`, `BooleanExpressionComplexity`, `ParameterNumber`, `MethodLength`, `FileLength` | 공식 기본값: `CyclomaticComplexity=10`, `NestedIfDepth=1`, `BooleanExpressionComplexity=3`, `ParameterNumber=7`, `MethodLength=150`, `FileLength=2000` |
| **ESLint 공식** | ESLint 10 (`eslint.org`) | Official Core Rules: `complexity`, `max-depth`, `max-params`, `max-lines` | 공식 기본값: `complexity=20` (`classic`/`modified`), `max-depth=4`, `max-params=3` |

### 2-2. Settlebook 채택 상한 및 조정 이유

| 지표 | 1차 문헌 / 도구 기본값 | Settlebook 기계 게이트 | 조정 근거 |
| :--- | :--- | :--- | :--- |
| **백엔드 순환 복잡도** (`CyclomaticComplexity`) | McCabe/NIST `<= 10`, Code Complete 2 `0~5` 양호 · `6~10` 검토, Checkstyle 기본 `10` | **전역 `<= 7`** (`switchBlockAsSingleDecisionPoint=false`), 정산 순수 코어 목표 `<= 5~6` | 금융·정산 분개 및 상태 전이에서 NIST 상한(`10`)보다 보수적이고 *Code Complete 2*의 단순화 경계(`6~10`) 하단인 `7`을 전역 상한으로 고정해 과도한 미세 래퍼 없이 가독성을 확보 |
| **백엔드 `if` 중첩 깊이** (`NestedIfDepth`) | Checkstyle 기본 `1`, Code Complete 2 `<= 3` | **`<= 2`** (최대 3단 블록) | SonarSource 인지 복잡도(Cognitive Complexity)의 핵심 가중 요인인 깊은 중첩을 조기 반환(Guard Clause)으로 구조적 차단 |
| **백엔드 불리언 식** (`BooleanExpressionComplexity`) | Checkstyle 기본 `3` | **`<= 4`** | 5항 이상 복합 조건식을 명명된 불리언 술어 메서드나 값 객체 비교(`equals`)로 추출 강제 |
| **백엔드 매개변수 수** (`ParameterNumber`) | Code Complete 2 `<= 7` (Miller 1956), Checkstyle 기본 `7` | **메서드 `<= 7`** (정산 핵심 값 객체 묶음 `3~5` 목표) | 금액(`MoneyKrw`/`long`) 다중 위치 인자 뒤바뀜 사고 방지; JPA/레코드 스키마 매핑 생성자는 `METHOD_DEF` 분리로 불필요한 래퍼 남발 방지 |
| **백엔드 메서드 길이** (`MethodLength`) | Checkstyle 기본 `150` | **비공백 `<= 65줄`** (목표 `<= 50줄`) | 한 화면(40~65줄) 안에서 전체 제어 흐름과 불변식을 파악 가능하도록 제한 |
| **백엔드 파일 길이 · 의존성** (`FileLength`) | Checkstyle 기본 `2000`, Miller `7 +- 2` | **파일 `<= 480줄`** (정산 핵심 `<= 380줄`, 생성자 의존성 **`<= 7개`**) | 필수 YAML 헤더 + `[왜][동작][확인][한계]` + 하단 노트(~40줄)를 포함해도 단일 책임 클래스가 480줄을 넘지 않도록 고정 |
| **프론트엔드 순환 복잡도** (ESLint `complexity`) | ESLint 기본 `20` | **순수 TS/API/훅 `<= 7`**, **TSX 컴포넌트·페이지 `<= 8`** | ESLint `complexity`는 TypeScript/JSX의 `?.`, `??`, `&&`, `||`, 삼항 연산자를 모두 `+1`로 계산하므로 순수 로직은 백엔드와 동일한 `7`, JSX 렌더링 계층은 `8`로 설정 |
| **프론트엔드 중첩·매개변수·파일 길이** | ESLint `max-depth=4`, `max-params=3` | **`max-depth <= 2`**, **`max-params <= 5`**, **파일 `<= 300줄`** | React 19 Compiler 안전 훅과 순수 뷰모델 매퍼 분리를 강제하되, `AbortSignal`/콜백 포함 API 시그니처를 허용하기 위해 `max-params`를 `5`로 설정 (정적 카탈로그·DTO 타입 파일 제외) |
| **인지 복잡도 병행 감시** | SonarSource `S3776` 기본 `15` | GitHub Actions SonarQube Quality Gate 병행 | Checkstyle/ESLint의 순환 복잡도·중첩 게이트와 SonarQube 인지 복잡도를 이중 방어선으로 유지 |

---

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- **백엔드**: `./backend/gradlew -p backend check` 실행 시 `checkstyleMain`이 위반 `0건`으로 통과해야 빌드가 성공합니다(`isIgnoreFailures = false`, `maxWarnings = 0`).
- **프론트엔드**: `npm --prefix frontend run lint`(`eslint . --max-warnings 0`) 및 `frontend/src/test/frontend-architecture.test.ts`가 위반 `0건`으로 통과해야 빌드가 성공합니다.
- **아키텍처 무회귀**: `ArchitectureBoundaryTest`(43규칙), `pitest`(변이 사멸률 `>= 80%`), `jacocoTestCoverageVerification`(핵심 패키지 줄 `>= 90%`, 분기 `>= 80%`), Playwright 종단간(End-to-End) 테스트가 모두 통과해야 합니다.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **적용 제외 경계**:
  - 자동 생성 코드(`**/jooq/**`, `**/proto/**`, `**/codegen/**`)는 제외합니다.
  - 테스트 코드(`checkstyleTest`, `*.test.{ts,tsx}`, `frontend/src/test/**`)는 통합 시나리오와 픽스처 빌더의 선형 가독성을 위해 복잡도 상한에서 제외합니다.
  - 프론트엔드 정적 텍스트 카탈로그(`*-guides.ts`, `*-catalog.ts`) 및 순수 DTO 타입 선언(`src/api/types/**`)은 파일 줄 수 상한에서 제외합니다.
- **대가 및 한계**:
  - 거대 서비스·실험실·페이지를 단일 책임 모듈로 분리하면서 파일 수가 증가합니다.
  - 순환 복잡도와 줄 수 상한은 구조적 과밀을 막아주지만 도메인 모델링의 의미적 타당성까지 자동으로 보장하지는 못하므로 코드 리뷰와 도메인 불변식 테스트(PITest·속성 기반 테스트)를 함께 유지해야 합니다.
