// ---
// title: frontend/src/app/manifest.ts
// description: 'Settlebook 웹 앱 메타데이터(이름·설명·색상·표시 모드)를 제공하는 Web App Manifest 라우트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 브라우저와 검색 엔진에 프로젝트의 한국어 이름·설명·테마 색상을 표준 manifest.webmanifest로 제공한다.
// [동작] SITE_META 정본으로 Web App Manifest JSON 객체를 반환한다.
// [확인] npm --prefix frontend run build 및 Playwright /manifest.webmanifest HTTP 200 검증으로 확인한다.
// [한계] 오프라인 Service Worker 캐싱(PWA)은 의도적으로 포함하지 않는다.

import type { MetadataRoute } from "next";
import { SITE_META } from "@/lib/seo/site-config";

export default function manifest(): MetadataRoute.Manifest {
  return {
    name: `${SITE_META.name} — ${SITE_META.tagline}`,
    short_name: SITE_META.name,
    description: SITE_META.description,
    start_url: "/",
    display: "standalone",
    background_color: "#f8fafc",
    theme_color: "#4f46e5",
    lang: "ko",
  };
}
