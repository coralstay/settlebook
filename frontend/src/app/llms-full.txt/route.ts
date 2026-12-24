// ---
// title: frontend/src/app/llms-full.txt/route.ts
// description: '생성형 AI 검색 엔진용 /llms-full.txt 전체 기술 명세를 standalone 컨테이너에서도 서빙하는 Next.js Route Handler'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] AI 검색기 및 코드 분석기가 Settlebook의 도메인 불변식·실측 용량·분리된 실험실 구조를 환각 없이 참조할 수 있도록
//   /llms-full.txt를 App Router Route Handler로 안정적으로 서빙한다.
// [동작] GET /llms-full.txt 요청에 LLMS_TXT_FULL 본문과 text/markdown; charset=utf-8 헤더를 반환한다.
// [확인] e2e/labs-ux-and-seo.spec.ts 및 src/lib/seo/site-config.test.ts로 검증한다.
// [한계] 정적 문서 정본을 반환하며 실시간 데이터베이스 메트릭 조회는 수행하지 않는다.

import { NextResponse } from "next/server";
import { LLMS_TXT_FULL } from "@/lib/seo/llms-content";

export const dynamic = "force-dynamic";

export function GET() {
  return new NextResponse(LLMS_TXT_FULL, {
    status: 200,
    headers: {
      "Content-Type": "text/markdown; charset=utf-8",
      "Cache-Control": "public, max-age=3600, stale-while-revalidate=300",
      "CDN-Cache-Control": "public, max-age=300, stale-while-revalidate=60, stale-if-error=300",
      "Cache-Tag": "public-seo, public-geo",
      "Content-Security-Policy": "default-src 'none'; frame-ancestors 'none'",
    },
  });
}
