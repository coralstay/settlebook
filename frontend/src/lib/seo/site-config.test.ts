// ---
// title: frontend/src/lib/seo/site-config.test.ts
// description: 'SEO 메타데이터·Schema.org JSON-LD XSS 이스케이프·robots.ts·sitemap.ts·manifest.ts 단위 검증 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] SEO/GEO 라우트(robots·sitemap·manifest)와 JSON-LD 직렬화가 script 탈출 없이 모든 분리 경로를
//   정확히 노출하는지 빌드 전 단위 테스트로 보증해야 한다.
// [동작] buildRouteMetadata, buildRootStructuredData, serializeJsonLdSafe, robots(), sitemap(), manifest()를 검증한다.
// [확인] npm --prefix frontend run test -- src/lib/seo/site-config.test.ts
// [한계] 실제 HTTP Content-Type과 HTML head 렌더링은 Playwright E2E가 검증한다.

import { describe, expect, it } from "vitest";
import manifest from "@/app/manifest";
import robots from "@/app/robots";
import sitemap from "@/app/sitemap";
import {
  buildRootStructuredData,
  buildRouteMetadata,
  SEO_PUBLIC_ROUTES,
  serializeJsonLdSafe,
} from "./site-config";

describe("SEO and GEO metadata routes", () => {
  it("builds route-specific metadata with canonical URL and OpenGraph", () => {
    const meta = buildRouteMetadata("/labs/ux-analytics");
    expect(meta.title).toContain("UX 태깅");
    expect(meta.alternates?.canonical).toBe("/labs/ux-analytics");
    expect(meta.openGraph?.title).toContain("Settlebook");
  });

  it("serializes Schema.org JSON-LD while escaping script-breaking characters", () => {
    const graph = buildRootStructuredData();
    const serialized = serializeJsonLdSafe(graph);
    expect(serialized).toContain("SoftwareApplication");
    expect(serialized).toContain("FAQPage");
    expect(serializeJsonLdSafe({ evil: "</script><img onerror=1>" })).not.toContain("</script>");
    expect(serializeJsonLdSafe({ evil: "</script>" })).toContain("\\u003c/script\\u003e");
  });

  it("exposes robots, sitemap covering both product and labs routes, and web manifest", () => {
    const robotsDoc = robots();
    expect(robotsDoc.sitemap).toContain("/sitemap.xml");

    const sitemapEntries = sitemap();
    expect(sitemapEntries.length).toBe(SEO_PUBLIC_ROUTES.length + 1);
    expect(sitemapEntries.some((e) => e.url.endsWith("/labs"))).toBe(true);
    expect(sitemapEntries.some((e) => e.url.endsWith("/labs/ux-analytics"))).toBe(true);
    expect(sitemapEntries.some((e) => e.url.endsWith("/llms.txt"))).toBe(true);

    const manifestDoc = manifest();
    expect(manifestDoc.short_name).toBe("Settlebook");
    expect(manifestDoc.lang).toBe("ko");
  });
});
