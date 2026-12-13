# `~/githubs/freeride` 보유 도서·논문·법령 선별 목록 (`togi-backend` 실무 적용 매핑)

> 본 목록은 `/Users/flynn_macpro/githubs/freeride` 각 트랙의 `contents/` 및 `.book-sources/`에서 **배달 매출 통합 정산 및 회계 자동 전표화 플랫폼(`togi-backend`)** 설계·구현·최적화·운영 배포에 직접 도움이 되는 자료만 선별해 마일스톤(M1~M7)과 연결한 색인입니다.

---

## 1. Java · Spring · 영속성 · 동시성 · 장애 진단 (`handcrafted-java`, `.book-sources`)

| 우선순위 | 도서 · 자료명 | 적용 마일스톤 | `togi-backend` 활용 포인트 | 로컬 경로 |
| :--- | :--- | :--- | :--- | :--- |
| 1순위 | **Pro Spring 7 (공식 예제 코드)** | M1~M3 | `Spring Framework 7`·`Spring Boot 4` 선언형 클라이언트, 내장 회복 탄력성, 트랜잭션 설정 참조 | [Pro-Spring-7](file:///Users/flynn_macpro/githubs/freeride/.book-sources/Pro-Spring-7/current) |
| 1순위 | **Java Persistence with Spring Data and Hibernate** | M1~M2 | `Spring Data JPA` + `Hibernate 7` 쓰기 모델, 연관 매핑, 영속성 컨텍스트·트랜잭션 경계 설계 | [Java-Persistence-with-Spring-Data-and-Hibernate](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/Java-Persistence-with-Spring-Data-and-Hibernate) |
| 1순위 | **Persistence Best Practice for Java Application** | M1, M4 | 배치 삽입, `N+1` 쿼리 차단, `HikariCP` 연결 풀 튜닝, 읽기 전용 트랜잭션 최적화 | [Persistence-Best-Practice-for-Java-Application](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/Persistence-Best-Practice-for-Java-Application) |
| 1순위 | **모던 자바 동시성 프로그래밍** | M2~M3, M6 | `Java 25` 가상 스레드(`Virtual Threads`) 핀닝 회피, 동시성 안전 구조 설계 | [모던-자바-동시성-프로그래밍](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/모던-자바-동시성-프로그래밍) |
| 1순위 | **JAVA CONCURRENCY IN PRACTICE** | M2~M3 | 다중 워커·캐시·멱등 처리 동시성 불변식 검증 | [JAVA-CONCURRENCY-IN-PRACTICE](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/JAVA-CONCURRENCY-IN-PRACTICE) |
| 1순위 | **이펙티브 자바 3판** | M1~M4 | 불변 값 객체(금액·통화·원장 항목), 열거형·전략 패턴, 예외 계층 설계 | [이펙티브-자바-3편](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/이펙티브-자바-3편) |
| 2순위 | **Trouble shooting java** | M6~M7 | 운영 장애 시 스레드 덤프·힙 분석·지연 원인 추적 절차 | [Trouble-shooting-java](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/Trouble-shooting-java) |
| 2순위 | **JVM 밑바닥까지 파헤치기** | M6~M7 | 컨테이너 메모리 한도(`Pod` 리소스 제한) 대비 `Java` 가상 머신 힙·가비지 컬렉션 튜닝 | [JVM-밑바닥까지-파헤치기](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/JVM-밑바닥까지-파헤치기) |
| 2순위 | **스프링으로 하는 마이크로서비스 구축** | M3, M6~M7 | `Resilience4j` 회로 차단기·재시도, 서비스 간 통신, 쿠버네티스·분산 추적 구성 참조 | [스프링으로-하는-마이크로서비스-구축](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/스프링으로-하는-마이크로서비스-구축) |
| 2순위 | **토비의 스프링 1 · 2** | M1~M2 | 추상화 경계, 선언적 트랜잭션 전파(`PROPAGATION`), 테스트 가능한 포트·어댑터 구조 | [토비의-스프링-1](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/토비의-스프링-1), [토비의-스프링-2](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/토비의-스프링-2) |
| 2순위 | **모던 자바 인 액션** | M2 | 순수 함수형 고객사 규칙 평가기 파이프라인 설계 | [모던-자바-인-액션](file:///Users/flynn_macpro/githubs/freeride/handcrafted-java/contents/모던-자바-인-액션) |

---

## 2. 데이터베이스 · 구조화 질의 언어 · 쿼리 튜닝 · 파티셔닝 (`databases`)

| 우선순위 | 도서 · 자료명 | 적용 마일스톤 | `togi-backend` 활용 포인트 | 로컬 경로 |
| :--- | :--- | :--- | :--- | :--- |
| 1순위 | **친절한 SQL 튜닝** | M1, M4 | 복합 인덱스 선두 열 순서(`tenant_id, business_date`), 인덱스 스캔 vs 테이블 랜덤 액세스 최적화 | [친절한-SQL-튜닝](file:///Users/flynn_macpro/githubs/freeride/databases/contents/친절한-SQL-튜닝) |
| 1순위 | **오라클 성능 고도화 원리와 해법 — 소트 튜닝과 파티션·병렬처리** | M1, M4 | 월별 범위 파티셔닝(`RANGE`), 파티션 프루닝, 대용량 정산 정렬 제거 및 키셋 페이지네이션 원리 | [소트튜닝과-파티션-병렬처리](file:///Users/flynn_macpro/githubs/freeride/databases/contents/오라클-성능-고도화-원리와-해법-소트튜닝과-파티션-병렬처리) |
| 1순위 | **오라클 성능 고도화 원리와 해법 — 아키텍처 및 트랜잭션·동시성 제어** | M1, M3 | 다중 버전 동시성 제어, 격리 수준, 잠금 경합 회피(`FOR UPDATE SKIP LOCKED`) 원리 | [아키텍처-및-트랜잭션-동시성제어](file:///Users/flynn_macpro/githubs/freeride/databases/contents/오라클-성능-고도화-원리와-해법-아키텍처-및-트랜잭션-동시성제어) |
| 1순위 | **오라클 성능 고도화 해법 — 인덱스와 조인** | M4 | 원장-주문-전표 3자 차액 대사 조인 전략(중첩 루프 vs 해시 조인) 및 실행 계획 판독 | [인덱스와-조인](file:///Users/flynn_macpro/githubs/freeride/databases/contents/오라클-성능-고도화-해법-인덱스와-조인) |
| 1순위 | **SQL 안티패턴** | M1 | 불변 원장·다중 고객사 스키마·부동소수점 금액 오류(반드시 정수 원 단위/`NUMERIC` 사용) 회피 | [SQL-안티패턴](file:///Users/flynn_macpro/githubs/freeride/databases/contents/SQL-안티패턴) |
| 1순위 | **데이터 분석을 위한 SQL 레시피** | M4 | 점포·영업일·플랫폼별 매출 집계, 윈도우 함수, 시계열 증감·누적 합계 질의 패턴 | [데이터-분석을-위한-SQL-레시피](file:///Users/flynn_macpro/githubs/freeride/databases/contents/데이터-분석을-위한-SQL-레시피) |
| 2순위 | **오라클 성능 고도화 — 옵티마이저와 쿼리 변환** | M4 | 공통 테이블 식(`CTE`)·서브쿼리 변환과 `PostgreSQL` 실행 계획(`EXPLAIN ANALYZE`) 비교 검증 | [옵티마이저와-쿼리변환](file:///Users/flynn_macpro/githubs/freeride/databases/contents/오라클-성능-고도화-원리와-해법-옵티마이저와-쿼리변환) |
| 2순위 | **sql-cookbook** / **실용 SQL** | M4 | `PostgreSQL` 집계·피벗·기간 경계(새벽 4시 마감 영업일 산정) 질의 레시피 | [sql-cookbook](file:///Users/flynn_macpro/githubs/freeride/databases/contents/sql-cookbook), [실용-SQL](file:///Users/flynn_macpro/githubs/freeride/databases/contents/실용-SQL) |

---

## 3. 분산 시스템 · 데이터 파이프라인 · 아키텍처 · 네트워크 (`software-architecture`, `networking`, `research`)

| 우선순위 | 도서 · 자료명 | 적용 마일스톤 | `togi-backend` 활용 포인트 | 로컬 경로 |
| :--- | :--- | :--- | :--- | :--- |
| 1순위 | **데이터 중심 애플리케이션 설계** | M1, M3~M4 | 트랜잭션 격리, 멱등성, 트랜잭션 아웃박스·이벤트 스트림, 파티셔닝, 파생 데이터 집계 파이프라인 핵심 바이블 | [데이터-중심-어플리케이션-설계](file:///Users/flynn_macpro/githubs/freeride/software-architecture/contents/데이터-중심-어플리케이션-설계) |
| 1순위 | **On Double-Entry Bookkeeping: A Mathematical Treatment (2014 논문)** | M1~M2 | 복식부기 원장의 수학적 불변식(차변-대변 균형, 역분개 군 구조) 정식화 근거 | [On-Double-Entry-Bookkeeping](file:///Users/flynn_macpro/githubs/freeride/research/contents/On-Double-Entry-Bookkeeping-Mathematical-Treatment-2014) |
| 1순위 | **Design Patterns for Cloud Native Application** | M3, M7 | 회로 차단기, 재시도, 아웃박스, 이벤트 기반 비동기 연동 패턴 | [Design-Patterns-for-Cloud-Native-Application](file:///Users/flynn_macpro/githubs/freeride/software-architecture/contents/Design-Patterns-for-Cloud-Native-Application) |
| 1순위 | **모던 API 아키텍처 설계 전략** / **restful-api** | M2~M3 | 버전 관리, 멱등 키 헤더, 오류 응답 규격(`Problem Details RFC 9457`), 웹훅 계약 설계 | [모던-API-아키텍처-설계-전략](file:///Users/flynn_macpro/githubs/freeride/software-architecture/contents/모던-API-아키텍처-설계-전략), [restful-api](file:///Users/flynn_macpro/githubs/freeride/software-architecture/contents/restful-api) |
| 1순위 | **HTTP 완벽 가이드** | M2~M3, M5 | `HTTP 429`/`503` 재시도 헤더(`Retry-After`), `Cross-Origin Resource Sharing`, 커넥션 풀·Keep-Alive | [HTTP-완벽-가이드](file:///Users/flynn_macpro/githubs/freeride/networking/contents/HTTP-완벽-가이드) |
| 2순위 | **소프트웨어 아키텍처 The Hard Parts** | M2~M3 | 모놀리스 vs 모듈 경계, 분산 트랜잭션 최종 일관성 트레이드오프 정리(아키텍처 결정 기록 근거) | [소프트웨어-아키텍처-The-Hard-Parts](file:///Users/flynn_macpro/githubs/freeride/software-architecture/contents/소프트웨어-아키텍처-The-Hard-Parts) |
| 2순위 | **Time, Clocks, and the Ordering of Events in a Distributed System (논문)** | M3 | 배달 플랫폼 콜백의 지연·역순 도착(취소가 주문보다 먼저 도착 등) 상태 전이 설계 | [Time-Clocks-Ordering](file:///Users/flynn_macpro/githubs/freeride/research/contents/Time,%20clocks,%20and%20the%20ordering%20of%20events%20in%20a%20distributed%20system) |
| 2순위 | **The Art of Scalability** / **대규모 서비스를 지탱하는 기술** | M4, M6 | 수평 확장, 대용량 데이터 분할, 부하 병목 분석 기준 | [The-Art-Of-Scalability](file:///Users/flynn_macpro/githubs/freeride/software-architecture/contents/The-Art-Of-Scalability), [웹-개발자를-위한-대규모-서비스를-지탱하는-기술](file:///Users/flynn_macpro/githubs/freeride/software-architecture/contents/웹-개발자를-위한-대규모-서비스를-지탱하는-기술) |

---

## 4. 클라우드 · 컨테이너 · 쿠버네티스 · 관찰 가능성 · 보안 (`cloud-devops`)

| 우선순위 | 도서 · 자료명 | 적용 마일스톤 | `togi-backend` 활용 포인트 | 로컬 경로 |
| :--- | :--- | :--- | :--- | :--- |
| 1순위 | **Building Secure and Reliable Systems** | M2, M6~M7 | 최소 권한 원칙, 워크로드 신원 연합, 다중 고객사 격리 방어 심층화, 장애 대응 런북 설계 | [Building-Secuire-And-Reliable-System](file:///Users/flynn_macpro/githubs/freeride/cloud-devops/contents/Building-Secuire-And-Reliable-System) |
| 1순위 | **데브옵스 엔지니어를 위한 실전 관찰 가능성 엔지니어링** | M6~M7 | `OpenTelemetry` 구조화 이벤트, 분산 추적(`trace_id`), 서비스 수준 목표 기반 경보 설계 | [실전-관찰-가능성-엔지니어링](file:///Users/flynn_macpro/githubs/freeride/cloud-devops/contents/데브옵스-엔지니어를-위한-실전-관찰-가능성-엔지니어링) |
| 1순위 | **프로메테우스 오픈소스 모니터링 시스템** | M6~M7 | `Micrometer`·`Prometheus` 히스토그램·카운터 설계(상위 95백분위 지연, 회로 차단기, 아웃박스 적체 지표) | [프로메테우스-오픈소스-모니터링-시스템](file:///Users/flynn_macpro/githubs/freeride/cloud-devops/contents/프로메테우스-오픈소스-모니터링-시스템) |
| 1순위 | **The Kubernetes Book (2023)** & **Docker Deep Dive** | M7 | 다단계 경량 컨테이너 이미지, `Readiness`/`Liveness` 프로브, `Helm`·`Argo CD` 무중단 롤링 업데이트 | [The-Kubernetes-book-2023-Edition](file:///Users/flynn_macpro/githubs/freeride/cloud-devops/contents/The-Kubernetes-book-2023-Edition), [Docker-Deep-Dive](file:///Users/flynn_macpro/githubs/freeride/cloud-devops/contents/Docker-Deep-Dive) |
| 2순위 | **Cloud Native** / **이펙티브 데브옵스 2판** | M6~M7 | 지속적 통합·배포 문화, 코드형 인프라(`Terraform`) 운영 규율 | [Cloud-Native](file:///Users/flynn_macpro/githubs/freeride/cloud-devops/contents/Cloud-Native), [이펙티브-데브옵스-2nd](file:///Users/flynn_macpro/githubs/freeride/cloud-devops/contents/이펙티브-데브옵스-2nd) |
| 2순위 | **aws 비용 최적화** | M7 | 클라우드 비용 통제 사고방식(예산 경보, 유휴 자원 제거, 관리형 무료 구간 활용 — 구글 클라우드에도 동일 적용) | [aws-비용-최적화](file:///Users/flynn_macpro/githubs/freeride/cloud-devops/contents/aws-비용-최적화) |

---

## 5. 도메인 설계 · 클린 아키텍처 · 테스트 · 성능 검증 (`coding-style-refactoring-principles`)

| 우선순위 | 도서 · 자료명 | 적용 마일스톤 | `togi-backend` 활용 포인트 | 로컬 경로 |
| :--- | :--- | :--- | :--- | :--- |
| 1순위 | **도메인 주도 개발 시작하기** | M1~M3 | 정산·원장 애그리거트 경계, 도메인 서비스, 도메인 이벤트와 아웃박스 연결 | [도메인-주도-개발-시작하기](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/도메인-주도-개발-시작하기) |
| 1순위 | **만들면서 배우는 클린 아키텍처** | M1~M3 | 배달 플랫폼·회계 시스템·`Google Cloud Pub/Sub` 어댑터와 순수 정산 도메인 분리(육각형 아키텍처) | [만들면서-배우는-클린아키텍처](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/만들면서-배우는-클린아키텍처) |
| 1순위 | **유닛 테스팅 (단위 테스트)** / **JUnit in Action 3판** | M1~M6 | 과도한 모킹을 피하고 `Testcontainers` 실제 `PostgreSQL` + 순수 함수형 규칙 평가기 단위 테스트 균형 | [유닛-테스팅-단위-테스트](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/유닛-테스팅-단위-테스트), [Junit-In-Action-3th](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/Junit-In-Action-3th) |
| 1순위 | **엔터프라이즈 애플리케이션 아키텍처 패턴** | M1~M2 | 작업 단위(`Unit of Work`), 화폐(`Money`) 패턴, 도메인 모델, 서비스 계층 설계 | [엔터프라이즈-애플리케이션-아키텍처-패턴](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/엔터프라이즈-애플리케이션-아키텍처-패턴) |
| 2순위 | **Apache JMeter 오픈소스로 대용량 웹 서비스 성능 테스트하기** | M6 | 부하 프로파일 설계, 램프업·스파이크·지속 부하 시나리오 및 병목 판정 방법(`k6` 스크립트에 적용) | [Apache-Jmenter-성능-테스트](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/Apache-Jmenter-오픈소스로-대용량-웹-서비스-성능-테스트하기) |
| 2순위 | **오브젝트** / **리팩터링 2판** / **켄트 벡의 Tidy First** | M2~M4 | 전략 레지스트리 다형성 설계, 점진적 구조 정리와 병합 요청 단위 관리 | [오브젝트](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/오브젝트), [리팩터링-2판](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/리팩터링-2판), [켄트-벡의-Tidy-First](file:///Users/flynn_macpro/githubs/freeride/coding-style-refactoring-principles/contents/켄트-벡의-Tidy-First) |

---

## 6. 회계·세무·정산 도메인 기준 및 법령 (`business`, `law`)

> 배달 매출·쿠폰 분담·수수료·부가가치세·복식부기 분개 규칙을 "가짜 숫자"가 아닌 **한국 기업회계기준과 부가가치세법 근거**로 설계하기 위한 핵심 자료입니다.

| 우선순위 | 도서 · 법령명 | 적용 마일스톤 | `togi-backend` 활용 포인트 | 로컬 경로 |
| :--- | :--- | :--- | :--- | :--- |
| 1순위 | **재경관리사 재무 · 세무회계 · 원가관리** | M1~M2 | 복식부기 분개 계정과목(외상매출금·미수금·지급수수료·부가세예수금·매출에누리), 반품/취소 역분개 | [재경관리사-재무](file:///Users/flynn_macpro/githubs/freeride/business/contents/재경관리사-재무), [재경관리사-세무회계](file:///Users/flynn_macpro/githubs/freeride/business/contents/재경관리사-세무회계) |
| 1순위 | **한국회계기준원 K-IFRS 개념체계 및 세무회계 핵심용어·산식** | M2 | 총액 인식 vs 순액 인식(배달 플랫폼 중개 수수료·배달비·쿠폰 부담 주체별 수익 인식) | [K-IFRS-개념체계-산식](file:///Users/flynn_macpro/githubs/freeride/business/contents/한국회계기준원-K-IFRS-개념체계-및-세무회계-핵심용어-산식) |
| 1순위 | **부가가치세법 · 시행령 · 시행규칙 · 사무처리규정** | M2 | 과세·면세 매출 분리, 본사/플랫폼 쿠폰의 에누리(공급가액 차감) vs 판매장려금 처리 근거 | [부가가치세법](file:///Users/flynn_macpro/githubs/freeride/law/contents/부가가치세법), [부가가치세법-시행령](file:///Users/flynn_macpro/githubs/freeride/law/contents/부가가치세법-시행령) |
| 1순위 | **기업회계기준 전문 (2025.02.14 개정)** | M2 | 전표 분개 기준, 회계 추정·오류 수정(후속 정산 보정 전표) 원칙 | [기업회계기준-전문](file:///Users/flynn_macpro/githubs/freeride/law/contents/회계기준전문-기업회계기준-전문-2025.02.14개정) |
| 2순위 | **핀테크 규제와 실무 1 · 2** & **전자금융거래법** | M2~M3 | 결제대행·정산 대사 주기, 정산금 분리, 거래 기록 보존 기간·감사 로그 요구사항 | [핀테크-규제와-실무-1](file:///Users/flynn_macpro/githubs/freeride/business/contents/핀테크-규제와-실무-1), [전자금융거래법](file:///Users/flynn_macpro/githubs/freeride/law/contents/전자금융거래법) |
| 2순위 | **개인정보 보호법** & **안전성 확보조치 기준** | M2, M6 | 다중 고객사 접근 통제, 로그 내 개인정보(주문자 연락처·주소) 마스킹 및 최소 수집 원칙 | [개인정보-보호법](file:///Users/flynn_macpro/githubs/freeride/law/contents/개인정보-보호법), [안전성-확보조치-기준](file:///Users/flynn_macpro/githubs/freeride/law/contents/개인정보의-안전성-확보조치-기준) |

---

## 7. 프론트엔드 · AI 협업 · 기술 문서화 (`handcrafted-ts`, `handcrafted-python`, `learning`)

| 우선순위 | 도서 · 자료명 | 적용 마일스톤 | `togi-backend` 활용 포인트 | 로컬 경로 |
| :--- | :--- | :--- | :--- | :--- |
| 1순위 | **이펙티브 타입스크립트** | M5 | 백엔드 `OpenAPI` 스키마와 일치하는 엄격한 `TypeScript` 타입 모델링 | [이펙티브-타입스크립트](file:///Users/flynn_macpro/githubs/freeride/handcrafted-ts/contents/이펙티브-타입스크립트) |
| 1순위 | **타입스크립트·React·Next.js로 배우는 실전 웹 애플리케이션 개발** | M5 | `React` 컴포넌트 설계, 표·필터 상태 관리, 종단 간 테스트 패턴(`Vite + React` 적용) | [타입스크립트-React-실전](file:///Users/flynn_macpro/githubs/freeride/handcrafted-ts/contents/타입스크립트-React-Nextjs-로-배우는-실전-웹-애플리케이션-개발) |
| 2순위 | **클로드 코드 제대로 시작하기** | M1~M7 | 채용 공고 자격요건(AI 코딩 도구 협업·검증 게이트) 워크플로 정리 | [클로드-코드-제대로-시작하기](file:///Users/flynn_macpro/githubs/freeride/handcrafted-python/contents/클로드-코드-제대로-시작하기) |
| 2순위 | **Docs for Developers** / **개발자를 위한 글쓰기 가이드** | M4, M6~M7 | 아키텍처 결정 기록(`docs/adr/`), 장애 대응 런북, API 사용 문서 품질 향상 | [Docs-for-Developers](file:///Users/flynn_macpro/githubs/freeride/learning/contents/Docs-for-Developers), [개발자를-위한-글쓰기-가이드](file:///Users/flynn_macpro/githubs/freeride/learning/contents/개발자를-위한-글쓰기-가이드) |
