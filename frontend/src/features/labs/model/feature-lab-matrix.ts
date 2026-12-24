// ---
// title: frontend/src/features/labs/model/feature-lab-matrix.ts
// description: 'Settlebook 정산 서비스 핵심 기능과 엔지니어링 실험실(동시성·락·대차균형·카오스·UX A/B)을 1:1 매핑하는 정본 카탈로그'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 정산 업무 기능과 그 기능 뒤에서 발생할 수 있는 동시성 경합·락 전략·대차 균형·외부 장애·UX A/B 실험의
//   인과관계를 한눈에 이해할 수 있도록 구조화된 매핑 데이터를 UI와 분리해 유지한다.
// [동작] 4개 핵심 기능↔실험 매핑 항목과 SEO/GEO 공개 검증 경로 카탈로그를 불변 배열로 내보낸다.
// [확인] src/app/labs/page.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] 정적 아키텍처 매핑 문서이며 실시간 실험 실행은 각 실험실 링크(/labs/concurrency, /labs/simulator, /labs/ux-analytics)에서 수행한다.

export interface FeatureLabMapping {
  readonly id: string;
  readonly featureTitle: string;
  readonly featureHref: string;
  readonly featureSummary: string;
  readonly failurePhenomenon: string;
  readonly engineeringSolution: string;
  readonly balanceOrSloGuarantee: string;
  readonly labTitle: string;
  readonly labHref: string;
  readonly trackId: string;
}

export const FEATURE_LAB_MAPPINGS: readonly FeatureLabMapping[] = [
  {
    id: "settlement-concurrency-locks",
    featureTitle: "주문 수집 · 부분 환불 · 누진 로열티",
    featureHref: "/orders",
    featureSummary:
      "다중 배달 플랫폼 주문을 정규화해 당월 누적 매출 구간(TIERED_PROGRESSIVE)별 로열티와 부가가치세 안분 부분 환불을 계산합니다.",
    failurePhenomenon:
      "동시 주문·부분 환불 요청이 겹치면 누적 매출 갱신 손실(Lost Update), 구간 역전, 초과 환불 및 Hibernate 1차 캐시 @Version 충돌이 발생합니다.",
    engineeringSolution:
      "매장·주문 행 비관적 잠금(SELECT ... FOR UPDATE), 가변 애그리거트 8종 낙관적 잠금(@Version), jOOQ 스칼라 선조회로 L1 캐시 오염을 차단합니다.",
    balanceOrSloGuarantee:
      "단일 매장 75 RPS 누진 경합·8스레드 동시 부분 환불에서 초과 환불 0건, 3자 대사 차액 0원 유지.",
    labTitle: "동시성 · 락 · 균형 4축 실험실 열기",
    labHref: "/labs/concurrency",
    trackId: "lab-map-concurrency",
  },
  {
    id: "ledger-balance-and-recon",
    featureTitle: "복식부기 원장 · 3자 대사 · 회계 마감",
    featureHref: "/reconciliation",
    featureSummary:
      "배달 플랫폼 주문 원장·내부 복식부기 분개·외부 회계 ERP 전표의 3자 정합성을 검증하고 마감 기준일을 잠급니다.",
    failurePhenomenon:
      "마감 직전 동시 역분개 삽입, 시계 오차 기반 마감 이력 역전, 자기참조 부분 환불로 인한 대사 차액 은폐가 발생할 수 있습니다.",
    engineeringSolution:
      "PostgreSQL DEFERRABLE 대차평형 트리거(차변=대변), 불변 order_refund_events 독립 원장, 단조 sequence_no와 REPEATABLE READ 스냅숏으로 격리합니다.",
    balanceOrSloGuarantee:
      "모든 정상·취소·부분 환불 분개 SUM(DEBIT)=SUM(CREDIT) 100% 강제, k6 누적 10,084건 대사 오차 0원.",
    labTitle: "동시성 · 대사 불변식 실험실(R1~R4) 열기",
    labHref: "/labs/concurrency",
    trackId: "lab-map-balance",
  },
  {
    id: "webhook-chaos-outbox",
    featureTitle: "배달 웹훅 수집 · ERP 전표 전송",
    featureHref: "/vouchers",
    featureSummary:
      "배민·쿠팡이츠·요기요 웹훅을 HMAC-SHA256 서명 검증 후 수집하고, 회계 전표를 외부 ERP로 안전하게 전송합니다.",
    failurePhenomenon:
      "외부 ERP 503/429·타임아웃·커밋 후 타임아웃 시 중복 전표 발행, 재시도 폭주, 스레드 고갈 및 커넥션 풀 포화가 발생합니다.",
    engineeringSolution:
      "트랜잭션 아웃박스(FOR UPDATE SKIP LOCKED), 멱등 키 조회 후 재전송(Read-before-Retry), Resilience4j 회로 차단기·벌크헤드로 장애를 격리합니다.",
    balanceOrSloGuarantee:
      "외부 ERP 강제 장애 주입 후 복구 시 전표 중복 0건·유실 0건, k6 pool=4/10 전 구간 5xx 0건.",
    labTitle: "웹훅 · 카오스 장애 주입 실험실 열기",
    labHref: "/labs/simulator",
    trackId: "lab-map-simulator",
  },
  {
    id: "ux-tagging-openfeature-ab",
    featureTitle: "대시보드 A/B 배너 · 전체 UI 흐름",
    featureHref: "/",
    featureSummary:
      "통합 대시보드에서 OpenFeature A/B 변형(control vs treatment)을 노출하고 사용자의 정산·대사 탐색 흐름을 지원합니다.",
    failurePhenomenon:
      "외부 트래커는 개인정보 제3자 제공과 CSP 완화 위험을 유발하고, 단순 클릭 수 비교는 표본 부족·변형 위변조로 잘못된 결론을 냅니다.",
    engineeringSolution:
      "개인정보 미수집 퍼스트파티 UX 태깅(클릭·스크롤·분노 클릭·Web Vitals)과 서버 권위 OpenFeature 변형 귀속, 순수 Java 2표본 z-검정을 결합합니다.",
    balanceOrSloGuarantee:
      "외부 유료 SDK 0원, PII·폼 입력값 0건 수집, 행 수준 보안(RLS) 격리 + CSV 수식 주입 방어 리포트 제공.",
    labTitle: "UX 태깅 · A/B 리포트 실험실 열기",
    labHref: "/labs/ux-analytics",
    trackId: "lab-map-ux-analytics",
  },
  {
    id: "end-to-end-caching-strategy",
    featureTitle: "전 계층 캐싱 · 1초 읽기 차단 · 마감 월 요약",
    featureHref: "/rules",
    featureSummary:
      "브라우저·CDN·Next.js·L4a Caffeine·L4b Valkey Key-Only 풀링·L6 PostgreSQL 18 6계층에서 금액 보안과 ms 단위 응답을 분리 제어합니다.",
    failurePhenomenon:
      "금액 응답의 공유 캐시·브라우저 디스크 잔류 유출, 캐시 만료 시 동시 DB 폭주(Stampede), 멀티 인스턴스 페이로드 Push 역전, 느린 읽기 쿼리의 커넥션 점유가 발생합니다.",
    engineeringSolution:
      "열린 금액 API는 no-store+CDN-Cache-Control: no-store+ArchUnit 44규칙으로 차단하고, 저변동 설정·마감 월만 L4a Caffeine 단일 비행+Key-Only 무효화(0B)+1,000ms 읽기 Fail-Fast(503)를 적용합니다.",
    balanceOrSloGuarantee:
      "최선 ms 단위(L4a 0.1~2ms)·최악 Warm <= 2,000ms 강제, 20스레드 스탬피드 DB 1회, 무효화 페이로드 0바이트.",
    labTitle: "캐싱 전략 · 계층도 실험실 열기",
    labHref: "/labs/caching",
    trackId: "lab-map-caching",
  },
];

export interface SeoGeoEndpointLink {
  readonly href: string;
  readonly label: string;
  readonly purpose: string;
}

export const SEO_GEO_ENDPOINTS: readonly SeoGeoEndpointLink[] = [
  { href: "/robots.txt", label: "robots.txt", purpose: "크롤러 허용·API/시뮬레이터 차단 경계 및 사이트맵 선언" },
  { href: "/sitemap.xml", label: "sitemap.xml", purpose: "정산 기능 7종·엔지니어링 실험실 4종·llms.txt 자동 색인 맵" },
  { href: "/llms.txt", label: "llms.txt (GEO)", purpose: "생성형 AI 검색 엔진용 프로젝트 성격·기능·실험 요약 색인" },
  { href: "/llms-full.txt", label: "llms-full.txt (GEO)", purpose: "도메인 불변식·k6 용량 실측·아키텍처 상세 근거 원문" },
  { href: "/manifest.webmanifest", label: "manifest.webmanifest", purpose: "웹 앱 매니페스트 및 한국어 메타데이터" },
];
