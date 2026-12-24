// ---
// title: frontend/src/app/llms.txt/route.ts
// description: '생성형 AI 검색 엔진용 /llms.txt 마크다운 색인을 standalone 컨테이너에서도 안전하게 서빙하는 Next.js Route Handler'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] Next.js standalone 배포에서 public/ 정적 파일 복사 누락과 무관하게 /llms.txt가 항상 HTTP 200 UTF-8로 응답해야 한다.
// [동작] GET /llms.txt 요청에 LLMS_TXT_SUMMARY 본문과 text/markdown; charset=utf-8 헤더를 반환한다.
// [확인] e2e/labs-ux-and-seo.spec.ts 및 src/lib/seo/site-config.test.ts로 검증한다.
// [한계] 정적 요약본이며 상세 기술 명세는 /llms-full.txt에 분리되어 있다.

import { NextResponse } from "next/server";
import { LLMS_TXT_SUMMARY } from "@/lib/seo/llms-content";

export const dynamic = "force-dynamic";

export function GET() {
  return new NextResponse(LLMS_TXT_SUMMARY, {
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
