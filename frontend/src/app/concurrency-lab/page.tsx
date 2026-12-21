// ---
// title: frontend/src/app/concurrency-lab/page.tsx
// description: '3자 대사 연결, Flyway·jOOQ·JPA 스키마 정합, 플러시·락 생명주기, PostgreSQL 18 락 지도 및 4축 A/B/C 동시성 제어 라이브 실험실 전용 페이지'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-21'
// ---
// [왜] 동시성 제어 4축 비교 실험실을 3자 차액 대사 화면과 분리된 독립 최상위 메뉴(/concurrency-lab)로 제공하되,
//   최상단에서 3자 대사와의 연결 고리를 먼저 설명하고 표준 HTTP REST로 A/B/C 비교 실험을 직접 실행할 수 있어야 한다.
// [동작] ConcurrencyLabConsole 클라이언트 컴포넌트를 렌더링해 1~5장 순서와 순수 HTTP 키셋 무한 스크롤을 제공한다.
// [확인] src/app/concurrency-lab/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 라이브 PostgreSQL 실험 실행은 관리자(TENANT_ADMIN) 및 chaos_simulator 권한이 활성화된 비운영 환경에서 수행한다.

"use client";

import { ConcurrencyLabConsole } from "@/components/concurrency-lab/concurrency-lab-console";

export default function ConcurrencyLabPage() {
  return <ConcurrencyLabConsole />;
}
