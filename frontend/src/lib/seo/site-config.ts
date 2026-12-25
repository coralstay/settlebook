// ---
// title: frontend/src/lib/seo/site-config.ts
// description: 'Settlebook 오픈 엔지니어링 프로젝트 성격에 맞춘 SEO 메타데이터·정규 URL·Schema.org JSON-LD 구조화 데이터 빌더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 과장된 상용 홍보 문구 대신 멀티테넌트 배달 정산·불변 복식부기·3자 대사·동시성 실험 오픈 아키텍처
//   프로젝트라는 실제 정체성에 맞는 검색 엔진 최적화(SEO)와 생성형 AI 검색 최적화(GEO) 메타데이터가 필요하다.
// [동작] SITE_URL 정규화, 페이지별 Next.js Metadata 생성기(buildRouteMetadata), Schema.org WebSite·
//   SoftwareApplication·FAQPage JSON-LD 생성기 및 script 탈출 방지 직렬화(serializeJsonLdSafe)를 제공한다.
// [확인] src/lib/seo/site-config.test.ts, npm --prefix frontend run build 및 Playwright SEO/GEO 라우트 E2E로 검증한다.
// [한계] 로그인 보호 운영 화면은 공개 크롤러에 로그인 셸이 노출되므로 핵심 기술 개요는 /llms.txt와 구조화 데이터에 명시한다.

import type { Metadata } from "next";

export const DEFAULT_SITE_URL = "https://settlebook.dev";

export function resolveSiteUrl(): string {
  const raw = process.env.NEXT_PUBLIC_SITE_URL?.trim();
  if (!raw) return DEFAULT_SITE_URL;
  try {
    const parsed = new URL(raw);
    if (parsed.protocol === "http:" || parsed.protocol === "https:") {
      return parsed.origin;
    }
  } catch {
    // Fall back to canonical default origin
  }
  return DEFAULT_SITE_URL;
}

export const SITE_META = {
  name: "Settlebook",
  tagline: "멀티테넌트 배달 정산 · 불변 복식부기 원장 · 동시성 실험 오픈 프로젝트",
  description:
    "외식 프랜차이즈 배달 매출 정산, PostgreSQL 18 행 수준 보안(RLS), 불변 복식부기 원장, 3자 차액 대사 및 동시성·락·카오스·OpenFeature A/B UX 실험을 구현한 Apache-2.0 오픈 아키텍처 프로젝트입니다.",
  keywords: [
    "Settlebook",
    "배달 정산",
    "복식부기 원장",
    "3자 차액 대사",
    "PostgreSQL Row-Level Security",
    "동시성 제어 실험실",
    "OpenFeature A/B 테스트",
    "Spring Boot",
    "Next.js",
  ],
  locale: "ko_KR",
  licenseUrl: "https://www.apache.org/licenses/LICENSE-2.0",
} as const;

export interface SeoRouteEntry {
  readonly path: string;
  readonly group: "product" | "labs";
  readonly title: string;
  readonly description: string;
  readonly priority: number;
  readonly changeFrequency: "daily" | "weekly" | "monthly";
}

export const SEO_PUBLIC_ROUTES: readonly SeoRouteEntry[] = [
  {
    path: "/",
    group: "product",
    title: "통합 대시보드",
    description: "당월 배달 매출·수수료·순정산액 KPI, 플랫폼별 비중, 최근 대사 및 OpenFeature A/B 인사이트를 확인하는 메인 화면입니다.",
    priority: 1.0,
    changeFrequency: "weekly",
  },
  {
    path: "/ledgers",
    group: "product",
    title: "일별 정산 · 복식부기 원장",
    description: "차변=대변 수학적 균형과 불변 역분개를 강제하는 일별 매장 정산 집계 및 키셋 페이지네이션 T-계정 원장 탐색기입니다.",
    priority: 0.8,
    changeFrequency: "weekly",
  },
  {
    path: "/orders",
    group: "product",
    title: "주문 검색 · 부분 환불",
    description: "배달 플랫폼 주문 상세 조회, 부가가치세 과세·면세 안분 부분 환불, 독립 환불 감사 원장 확인 화면입니다.",
    priority: 0.8,
    changeFrequency: "weekly",
  },
  {
    path: "/rules",
    group: "product",
    title: "정산 규칙 · 시뮬레이터",
    description: "테넌트 버전별 수수료·쿠폰 분담·누진 로열티·반올림 전략을 정의하고 원장 미반영으로 사전 시뮬레이션하는 규칙 스튜디오입니다.",
    priority: 0.8,
    changeFrequency: "weekly",
  },
  {
    path: "/reconciliation",
    group: "product",
    title: "3자 차액 대사 · 회계 마감",
    description: "배달 플랫폼·내부 복식부기 원장·외부 회계 ERP 3자 0원 정합성 대사와 회계 기간 마감 잠금/해제 및 수동 보정 화면입니다.",
    priority: 0.9,
    changeFrequency: "weekly",
  },
  {
    path: "/vouchers",
    group: "product",
    title: "회계 전표 · 회로 차단기",
    description: "트랜잭션 아웃박스·Resilience4j 회로 차단기·벌크헤드 기반 외부 회계 전표 발행 및 일별 합산 전표 관리 화면입니다.",
    priority: 0.7,
    changeFrequency: "weekly",
  },
  {
    path: "/admin",
    group: "product",
    title: "운영 관리 · 규제 준수 · 보안 감사",
    description: "매장·사용자·웹훅 비밀키 회전, PIPA 접속기록 월간 점검, 월간 사용량 미터링 및 테넌트 데이터 이식성 내보내기 콘솔입니다.",
    priority: 0.6,
    changeFrequency: "monthly",
  },
  {
    path: "/labs",
    group: "labs",
    title: "엔지니어링 실험실 맵 · 기능↔장애 매트릭스",
    description: "Settlebook 각 정산 기능이 직면하는 동시성 경합·락·대차 균형·외부 ERP 장애·UX A/B 실험을 매핑한 아키텍처 실험 허브입니다.",
    priority: 0.9,
    changeFrequency: "weekly",
  },
  {
    path: "/labs/concurrency",
    group: "labs",
    title: "동시성 · 락 · 균형 4축 실험실",
    description: "누진 로열티 경합, 부분 환불 동시 요청, 회계 기간 마감 레이스를 비관적 락·낙관적 잠금·어드바이저리 락으로 비교 실측하는 실험실입니다.",
    priority: 0.9,
    changeFrequency: "weekly",
  },
  {
    path: "/labs/simulator",
    group: "labs",
    title: "웹훅 · 카오스 장애 주입 실험실",
    description: "배민·쿠팡이츠·요기요 HMAC-SHA256 서명 웹훅 발송과 외부 회계 ERP 503·429·타임아웃 카오스 장애 주입 실험 콘솔입니다.",
    priority: 0.8,
    changeFrequency: "weekly",
  },
  {
    path: "/labs/ux-analytics",
    group: "labs",
    title: "UX 태깅 · OpenFeature A/B 리포트 실험실",
    description: "개인정보 미수집 클릭·스크롤·Web Vitals·분노 클릭 UX 텔레메트리와 백엔드 OpenFeature A/B 2표본 z-검정 리포트를 실시간 확인하는 실험실입니다.",
    priority: 0.9,
    changeFrequency: "weekly",
  },
  {
    path: "/labs/caching",
    group: "labs",
    title: "캐싱 전략 · 6계층 아키텍처 실험실",
    description: "브라우저·CDN·Next.js·L4a Caffeine·L4b Valkey Key-Only 풀링·L6 PostgreSQL 18 6계층 캐싱 설계, 금융 API 보안 근거, ms/2초 지연 예산 및 라이브 스탬피드 벤치마크 실험실입니다.",
    priority: 0.9,
    changeFrequency: "weekly",
  },
];

export function buildRouteMetadata(routePath: string): Metadata {
  const entry =
    SEO_PUBLIC_ROUTES.find((routeEntry) => routeEntry.path === routePath) ?? SEO_PUBLIC_ROUTES[0];
  const siteUrl = resolveSiteUrl();
  const title = entry ? entry.title : SITE_META.name;
  const description = entry ? entry.description : SITE_META.description;
  const canonical = entry ? entry.path : "/";

  return {
    title,
    description,
    alternates: { canonical },
    openGraph: {
      type: "website",
      locale: SITE_META.locale,
      url: new URL(canonical, siteUrl).toString(),
      siteName: SITE_META.name,
      title: `${title} | ${SITE_META.name}`,
      description,
    },
    twitter: {
      card: "summary",
      title: `${title} | ${SITE_META.name}`,
      description,
    },
  };
}

export function buildRootStructuredData(): Record<string, unknown> {
  const siteUrl = resolveSiteUrl();
  return {
    "@context": "https://schema.org",
    "@graph": [
      {
        "@type": "WebSite",
        "@id": `${siteUrl}/#website`,
        url: siteUrl,
        name: SITE_META.name,
        description: SITE_META.description,
        inLanguage: "ko-KR",
      },
      {
        "@type": "SoftwareApplication",
        "@id": `${siteUrl}/#software`,
        name: SITE_META.name,
        applicationCategory: "FinanceApplication",
        operatingSystem: "Web",
        description: SITE_META.description,
        url: siteUrl,
        license: SITE_META.licenseUrl,
        isAccessibleForFree: true,
        offers: {
          "@type": "Offer",
          price: "0",
          priceCurrency: "KRW",
        },
        featureList: [
          "멀티테넌트 PostgreSQL 18 행 수준 보안(Row-Level Security) 격리",
          "불변 복식부기 원장 및 COMMIT 지연 대차평형 트리거",
          "플랫폼·원장·외부 회계 ERP 3자 0원 차액 대사",
          "동시성 제어 4축 실험실 및 외부 ERP 카오스 장애 시뮬레이터",
          "퍼스트파티 UX 태깅(클릭·스크롤·Web Vitals) 및 OpenFeature A/B z-검정 리포트",
        ],
      },
      {
        "@type": "FAQPage",
        "@id": `${siteUrl}/#faq`,
        mainEntity: [
          {
            "@type": "Question",
            name: "Settlebook은 어떤 성격의 프로젝트인가요?",
            acceptedAnswer: {
              "@type": "Answer",
              text: "외식 프랜차이즈 배달 정산, 불변 복식부기 원장, 3자 차액 대사, 동시성 락 제어와 퍼스트파티 A/B UX 분석을 직접 설계하고 검증하기 위해 제작한 Apache-2.0 오픈 엔지니어링 프로젝트입니다.",
            },
          },
          {
            "@type": "Question",
            name: "정산 서비스 기능과 엔지니어링 실험실은 어떻게 분리되어 있나요?",
            acceptedAnswer: {
              "@type": "Answer",
              text: "좌측 내비게이션이 정산 서비스 기능(대시보드·원장·주문·규칙·대사·전표·운영관리)과 엔지니어링 실험실(실험실 맵·동시성 4축 실험실·웹훅 카오스 시뮬레이터·UX A/B 리포트) 두 구역으로 분리되어 있습니다.",
            },
          },
          {
            "@type": "Question",
            name: "프론트엔드 UX 태깅과 A/B 테스트 리포트는 어디에서 확인하나요?",
            acceptedAnswer: {
              "@type": "Answer",
              text: "외부 유료 SaaS 없이 자체 백엔드 API(/api/v1/analytics/reports/ab-summary)와 엔지니어링 실험실 내 UX 태깅·A/B 리포트 화면(/labs/ux-analytics)에서 OpenFeature 변형별 전환율·스크롤 퍼널·p95 Web Vitals·z-검정 p-value와 CSV 리포트를 확인할 수 있습니다.",
            },
          },
        ],
      },
    ],
  };
}

/**
 * Serializes JSON-LD safely for inline <script type="application/ld+json"> by escaping HTML-significant characters.
 */
export function serializeJsonLdSafe(data: Record<string, unknown>): string {
  return JSON.stringify(data)
    .replace(/</g, "\\u003c")
    .replace(/>/g, "\\u003e")
    .replace(/&/g, "\\u0026")
    .replace(/\u2028/g, "\\u2028")
    .replace(/\u2029/g, "\\u2029");
}
