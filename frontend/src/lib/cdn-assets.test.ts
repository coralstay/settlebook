// ---
// title: frontend/src/lib/cdn-assets.test.ts
// description: '정적 CDN assetPrefix 정규화·CSP 출처 추출·오픈 리다이렉트 방어 순수 유틸리티 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2027-01-02'
// ---
// [왜] 잘못된 CDN URL이나 오픈 리다이렉트 페이로드(?next=//evil.com 등)가 빌드·CSP·로그인 흐름에
//   유입되지 않도록 경계 조건을 단위 테스트로 고정한다.
// [동작] resolveCdnAssetPrefix, resolveCdnOrigin, resolveSafePostLoginPath의 정상·악성 입력을 단언한다.
// [확인] npm --prefix frontend run test -- src/lib/cdn-assets.test.ts
// [한계] 실제 Cloud CDN TLS 및 캐시 헤더는 배포 검증 및 scripts/ops/sync_frontend_cdn_assets.py가 담당한다.

import { describe, expect, it } from "vitest";
import { resolveCdnAssetPrefix, resolveCdnOrigin, resolveSafePostLoginPath } from "./cdn-assets";

describe("cdn-assets", () => {
  it("normalizes valid http(s) asset prefixes and extracts origin for CSP", () => {
    expect(resolveCdnAssetPrefix("https://cdn.settlebook.dev/")).toBe("https://cdn.settlebook.dev");
    expect(resolveCdnAssetPrefix("https://cdn.settlebook.dev/assets///")).toBe(
      "https://cdn.settlebook.dev/assets"
    );
    expect(resolveCdnOrigin("https://cdn.settlebook.dev/assets/")).toBe("https://cdn.settlebook.dev");
  });

  it("rejects empty, relative, credential-bearing, query-bearing, or non-http(s) prefixes", () => {
    expect(resolveCdnAssetPrefix("")).toBeUndefined();
    expect(resolveCdnAssetPrefix(undefined)).toBeUndefined();
    expect(resolveCdnAssetPrefix("/relative/path")).toBeUndefined();
    expect(resolveCdnAssetPrefix("javascript:alert(1)")).toBeUndefined();
    expect(resolveCdnAssetPrefix("https://user:pass@cdn.settlebook.dev")).toBeUndefined();
    expect(resolveCdnAssetPrefix("https://cdn.settlebook.dev?foo=bar")).toBeUndefined();
    expect(resolveCdnOrigin("javascript:alert(1)")).toBeNull();
  });

  it("allows safe internal console paths and blocks open redirects or loop routes", () => {
    expect(resolveSafePostLoginPath("/orders")).toBe("/orders");
    expect(resolveSafePostLoginPath("/ledgers?from=2026-12-01")).toBe("/ledgers?from=2026-12-01");
    expect(resolveSafePostLoginPath(null)).toBe("/");
    expect(resolveSafePostLoginPath("https://evil.example.com/phish")).toBe("/");
    expect(resolveSafePostLoginPath("//evil.example.com/phish")).toBe("/");
    expect(resolveSafePostLoginPath("/\\evil.example.com")).toBe("/");
    expect(resolveSafePostLoginPath("/login")).toBe("/");
    expect(resolveSafePostLoginPath("/login?next=/orders")).toBe("/");
    expect(resolveSafePostLoginPath("/api/v1/orders")).toBe("/");
    expect(resolveSafePostLoginPath("/sim/chaos")).toBe("/");
    expect(resolveSafePostLoginPath("/health")).toBe("/");
    expect(resolveSafePostLoginPath("/healthz")).toBe("/");
  });
});
