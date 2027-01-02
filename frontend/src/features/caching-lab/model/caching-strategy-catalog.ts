// ---
// title: frontend/src/features/caching-lab/model/caching-strategy-catalog.ts
// description: '전 계층(L1 브라우저~L6 PostgreSQL 18) 캐싱 계층도·금융 API 실측 근거·10항목 검증 매트릭스·스케일아웃 임계치 정본 카탈로그'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2027-01-02'
// ---
// [왜] Settlebook의 6계층 캐싱 설계, 실제 글로벌 재무 API 헤더 실측, 설계↔구현 10항목 검증 방법,
//   그리고 Tier 0($0~$10/월)에서 Tier 1 스케일아웃 임계치를 UI 컴포넌트와 분리된 정본 카탈로그로 관리한다.
// [동작] CACHING_LAYER_SPECS, GLOBAL_FINANCIAL_API_EVIDENCE, VERIFICATION_MATRIX_ITEMS, SCALE_OUT_THRESHOLDS 상수를 내보낸다.
// [확인] src/app/labs/caching/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 정적 설계 근거 카탈로그이며 실시간 적중률·버퍼 통계·벤치마크는 /api/v1/labs/caching/*에서 조회한다.

export interface CachingLayerSpec {
  readonly layerCode: string;
  readonly layerTitle: string;
  readonly scopeTag: string;
  readonly financialPolicy: "FORBIDDEN_NO_STORE" | "CONFIG_AND_CLOSED_ONLY" | "PUBLIC_NON_SENSITIVE" | "ALWAYS_AUTHORITATIVE";
  readonly bestLatencyTarget: string;
  readonly worstWarmCeiling: string;
  readonly invalidationMechanism: string;
  readonly concreteImplementation: string;
  readonly standardReference: string;
}

export interface FinancialApiEvidenceRow {
  readonly provider: string;
  readonly endpointOrStandard: string;
  readonly observedPolicy: string;
  readonly designImplication: string;
}

export interface VerificationMatrixItem {
  readonly checkId: string;
  readonly requirement: string;
  readonly verificationMethod: string;
  readonly passCriterion: string;
}

export interface ScaleOutThresholdRow {
  readonly metric: string;
  readonly tier0Baseline: string;
  readonly tier1Trigger: string;
  readonly actionTaken: string;
}

export const CACHING_LAYER_SPECS: readonly CachingLayerSpec[] = [
  {
    layerCode: "L1",
    layerTitle: "브라우저 HTTP 캐시 · 메모리 상태",
    scopeTag: "Client",
    financialPolicy: "FORBIDDEN_NO_STORE",
    bestLatencyTarget: "0 ~ 5 ms (정적 번들)",
    worstWarmCeiling: "금액 API 디스크 저장 0바이트",
    invalidationMechanism: "정적 청크 콘텐츠 해시(immutable) · 인증/금액 no-store, private",
    concreteImplementation:
      "SecurityConfig defaultPrivateNoStoreWriter() + next.config.ts 해시 정적 자산 + 레거시 307 no-store 리다이렉트",
    standardReference: "RFC 9111 §5.2, OWASP WSTG-ATHN-06, RFC 6749 §5.1",
  },
  {
    layerCode: "L2",
    layerTitle: "CDN · 엣지 공유 캐시 (Key-Only Cache-Tag)",
    scopeTag: "Edge",
    financialPolicy: "PUBLIC_NON_SENSITIVE",
    bestLatencyTarget: "10 ~ 30 ms (공개 포털/SEO)",
    worstWarmCeiling: "인증/금액 CDN-Cache-Control: no-store",
    invalidationMechanism: "Cache-Tag 키만 Purge (페이로드 0B) -> 다음 요청 Origin Pull 1회",
    concreteImplementation:
      "CDN-Cache-Control + Cache-Tag (/api/v1/public/tenants/*, /.well-known/jwks.json, /llms.txt) + CloudCdnTagPurgeAdapter / RecordingCdnTagPurgeAdapter",
    standardReference: "RFC 9213, RFC 5861 (SWR/SIE), Google Cloud CDN · Fastly · Cloudflare Cache-Tag",
  },
  {
    layerCode: "L3",
    layerTitle: "Next.js 16 Standalone 프록시 · Route Handler",
    scopeTag: "Web SSR/Proxy",
    financialPolicy: "FORBIDDEN_NO_STORE",
    bestLatencyTarget: "1 ~ 5 ms (패스스루)",
    worstWarmCeiling: "동적 HTML/API 프록시 캐시 금지",
    invalidationMechanism: "proxy.ts 요청별 CSP nonce 발급 + /api·/sim 캐시 우회 + /concurrency-lab 307 no-store",
    concreteImplementation: "frontend/src/proxy.ts, runtime-proxy.ts, /llms.txt·/llms-full.txt Route Handler",
    standardReference: "Next.js 16 Caching Guide, RFC 7538 / RFC 9110 §15.4.8",
  },
  {
    layerCode: "L4a",
    layerTitle: "JVM 로컬 인메모리 캐시 (Caffeine W-TinyLFU)",
    scopeTag: "API Process",
    financialPolicy: "CONFIG_AND_CLOSED_ONLY",
    bestLatencyTarget: "0.1 ~ 2 ms (E2E 15 ~ 50 ms)",
    worstWarmCeiling: "허용 4종만 적재 · 열린 금액 ArchUnit 차단",
    invalidationMechanism: "±15% TTL 지터 · 2초 Negative Cache · Single-Flight · afterCommit 무효화",
    concreteImplementation:
      "TwoTierCacheService (TENANT_UI_PROFILE, AB_ROLLOUT_OVERRIDE, RULE_VERSION_SNAPSHOT, CLOSED_MONTH_SUMMARY)",
    standardReference: "Caffeine W-TinyLFU, ArchUnit 규칙 #44·#45",
  },
  {
    layerCode: "L4b",
    layerTitle: "분산 공유 캐시 · Key-Only 무효화 (Valkey 8 / V21 Epoch)",
    scopeTag: "Shared VPC / Tier 0",
    financialPolicy: "CONFIG_AND_CLOSED_ONLY",
    bestLatencyTarget: "1 ~ 3 ms (Valkey) / 8B Epoch",
    worstWarmCeiling: "50 ms 타임아웃 + Resilience4j Fail-Open -> L6",
    invalidationMechanism: "페이로드 0B 키만 Pub/Sub 전파(NOLOOP) + O(1) 세대 카운터 와일드카드 무효화 -> 수신 인스턴스 L4a 삭제 후 Lazy Pull · MGET 배치",
    concreteImplementation:
      "ValkeySharedKeyValueCacheAdapter(Lettuce RESP3) + V21 cache_versions(8바이트 에포크) + RFC 9211 Cache-Status",
    standardReference: "Valkey/Redis Client-Side Caching, RFC 9211 Cache-Status",
  },
  {
    layerCode: "L6",
    layerTitle: "PostgreSQL 18 Shared Buffers · 파티션 프루닝 · 1초 Fail-Fast",
    scopeTag: "Authoritative DB",
    financialPolicy: "ALWAYS_AUTHORITATIVE",
    bestLatencyTarget: "2 ~ 20 ms (E2E 30 ~ 120 ms)",
    worstWarmCeiling: "<= 1,000 ms 읽기 차단 -> HTTP 503 Retry-After: 2 (Warm <= 2,000 ms)",
    invalidationMechanism: "MVCC + 월별 RANGE 파티션 프루닝 + 키셋 인덱스 + RLS 단일 진실 원천",
    concreteImplementation:
      "TenantTransactionExecutor SET LOCAL statement_timeout='1000ms' + pg_stat_database 버퍼 히트율 계측",
    standardReference: "PostgreSQL 18 Buffer Management, Stripe Ledger, Square Books",
  },
];

export const GLOBAL_FINANCIAL_API_EVIDENCE: readonly FinancialApiEvidenceRow[] = [
  {
    provider: "Stripe (2026-12-24 직접 실측)",
    endpointOrStandard: "GET https://api.stripe.com/v1/balance",
    observedPolicy: "Cache-Control: no-cache, no-store | Vary: Origin",
    designImplication: "잔액·정산 API는 브라우저·중간 프록시 디스크 저장을 전면 금지한다.",
  },
  {
    provider: "PayPal (2026-12-24 직접 실측)",
    endpointOrStandard: "POST https://api-m.paypal.com/v1/oauth2/token",
    observedPolicy: "Cache-Control: max-age=0, no-cache, no-store, must-revalidate",
    designImplication: "토큰·결제 응답에 RFC 6749 §5.1 no-store를 강제한다.",
  },
  {
    provider: "Coinbase (2026-12-24 직접 실측)",
    endpointOrStandard: "GET https://api.coinbase.com/v2/accounts",
    observedPolicy: "Cache-Control: no-store",
    designImplication: "계좌·원장 조회는 공유 캐시 잔류 위험을 원천 차단한다.",
  },
  {
    provider: "Wise (2026-12-24 직접 실측)",
    endpointOrStandard: "GET https://api.transferwise.com/v1/profiles",
    observedPolicy: "Cache-Control: private, no-cache, no-store, max-age=0 | Pragma: no-cache",
    designImplication: "금융 계정·프로필 API에 private + no-store 이중 헤더를 부여한다.",
  },
  {
    provider: "OpenID FAPI 2.0 · UK Open Banking",
    endpointOrStandard: "FAPI 2.0 Security Profile / UK OB v3.1.10",
    observedPolicy: "Bearer 리소스 no-store 필수 · 100건 조회 평균 TTLB <= 750 ms 권고",
    designImplication: "Settlebook의 no-store + 1,000 ms 읽기 Fail-Fast(Warm <= 2,000 ms) 기준과 일치한다.",
  },
  {
    provider: "Stripe Ledger · Square Books",
    endpointOrStandard: "Immutable Double-Entry Ledger Architecture",
    observedPolicy: "열린 원장은 DB 직접 단일 진실 원천 · 마감된 회계 기간 요약만 불변 캐싱",
    designImplication: "CLOSED_MONTH_SUMMARY만 L4 허용하고 기간 재개방 시 즉시 무효화한다.",
  },
];

export const VERIFICATION_MATRIX_ITEMS: readonly VerificationMatrixItem[] = [
  {
    checkId: "V1",
    requirement: "인증·금액 API no-store, private + CDN-Cache-Control: no-store",
    verificationMethod: "WebMvcSliceTest + CachingStrategyIntegrationTest + 실서버 HTTP 헤더 프로브",
    passCriterion: "모든 인증·금액 응답에 no-store·private·CDN-Cache-Control: no-store 확인",
  },
  {
    checkId: "V2",
    requirement: "공개 자원 CDN-Cache-Control + Cache-Tag + JWKS ETag 304",
    verificationMethod: "CachingStrategyIntegrationTest + Playwright labs-ux-and-seo.spec.ts + 실서버 프로브",
    passCriterion: "JWKS 304 Not Modified, /api/v1/public/tenants/*·/llms.txt Cache-Tag 일치",
  },
  {
    checkId: "V3",
    requirement: "열린 금액 L4 캐시 금지 vs 마감 월 불변 스냅샷 L4a 히트 + 재개방 무효화",
    verificationMethod: "ArchUnit 규칙 #44·#45 + CachingStrategyIntegrationTest",
    passCriterion: "미마감 구간 BYPASS_OPEN_FINANCIAL, 마감 후 L4a Hit, 재개방 즉시 Bypass 복귀",
  },
  {
    checkId: "V4",
    requirement: "Valkey 8 2인스턴스 Key-Only 무효화(0B) + Lazy Pull + MGET 배치",
    verificationMethod: "Testcontainers valkey/valkey:8-alpine 실구동 통합 테스트",
    passCriterion: "payloadBytes == 0, NOLOOP 자가 무시, Node B 무효화 후 L6 Lazy Pull 1회 갱신",
  },
  {
    checkId: "V5",
    requirement: "20스레드 동시 캐시 미스 폭주(Stampede) 단일 비행(Single-Flight) + 1,200ms 팔로워 제한",
    verificationMethod: "CacheKeyPolicyTest + InFlightReadCoalescerTest + /api/v1/labs/caching/benchmark 실스레드 실행",
    passCriterion: "20 동시 요청에서 databaseLoaderCalls == 1, 단일 계층 캐시 히트(L4a 또는 L4b) == 19, worst <= 2,000 ms",
  },
  {
    checkId: "V6",
    requirement: "Valkey 장애 시 50 ms 차단 + Resilience4j Fail-Open -> L6 자동 폴백",
    verificationMethod: "Valkey 컨테이너 강제 중지 후 조회 통합 테스트",
    passCriterion: "예외 미전파, hitLayer == L4B_FALLBACK_L6, 정상 데이터 반환",
  },
  {
    checkId: "V7",
    requirement: "읽기 전용 트랜잭션 1,000 ms statement_timeout Fail-Fast (503 Retry-After: 2)",
    verificationMethod: "실제 PostgreSQL 18 pg_sleep(2) 통합 테스트",
    passCriterion: "800 ~ 1,850 ms 내 QueryTimeoutException 발생 -> Warm 최악 2,000 ms 상한 보장",
  },
  {
    checkId: "V8",
    requirement: "TransactionSynchronization.afterCommit 롤백 보호 + V21 8B 에포크",
    verificationMethod: "강제 롤백 vs 정상 커밋 통합 테스트",
    passCriterion: "롤백 시 V21 에포크 불변(0 증가), 커밋 시 +1 원자 증가 및 캐시 무효화",
  },
  {
    checkId: "V9",
    requirement: "테넌트 공개 포털 수정 시 CDN Cache-Tag Key-Only(0B) 무효화 발행",
    verificationMethod: "PUT /api/v1/admin/ui-profile 후 CdnTagPurgePort 검증",
    passCriterion: "tenant-portal-{code} 태그 발행 및 payloadBytes == 0 확인",
  },
  {
    checkId: "V10",
    requirement: "다중 테넌트 Fail-Closed 키 격리 + 레거시 307 no-store + 실스택 프로브",
    verificationMethod: "CacheKeyPolicyTest + Playwright + scripts/ops/verify_caching_strategy_live.py",
    passCriterion: "tenantId=null 예외 차단, /concurrency-lab 307 no-store, 실스택 8/8 PASS",
  },
];

export const SCALE_OUT_THRESHOLDS: readonly ScaleOutThresholdRow[] = [
  {
    metric: "Cloud Run API Cold Start (min_instances=0)",
    tier0Baseline: "0원 대기 · 콜드 스타트 11 ~ 18초",
    tier1Trigger: "외부 고객 납품 또는 Warm 2초 SLO 계약 적용 시",
    actionTaken: "Cloud Run min_instances >= 2 활성화 (Warm 상시 유지)",
  },
  {
    metric: "API 동시 인스턴스 수 & 다중 노드 일관성",
    tier0Baseline: "L4a Caffeine + V21 8B Epoch (추가 비용 $0)",
    tier1Trigger: "상시 인스턴스 >= 3대 또는 L4a 미스율 > 25% 지속",
    actionTaken: "settlebook.cache.l2.provider=valkey 전환 (Memorystore for Valkey VPC)",
  },
  {
    metric: "공개 포털·SEO 트래픽 (/tenants/*, /llms.txt)",
    tier0Baseline: "Cloud Run 직접 서빙 + Cache-Tag 헤더 선반영",
    tier1Trigger: "공개 유입 > 100 RPS 또는 글로벌 엣지 30 ms 미만 요구",
    actionTaken: "Google Cloud CDN / Cloudflare 앞단 연결 + CdnTagPurgePort HTTP 어댑터 활성화",
  },
  {
    metric: "PostgreSQL 18 읽기 부하 & 버퍼 히트율",
    tier0Baseline: "pg_stat_database buffer hit >= 99%, HikariCP pool=4",
    tier1Trigger: "버퍼 히트율 < 98% 또는 읽기 p95 > 400 ms / HikariCP pending > 0 지속",
    actionTaken: "Cloud SQL 메모리 증설 + 읽기 전용 복제본(Read Replica) 분리",
  },
];
