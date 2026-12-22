// ---
// title: frontend/src/lib/ux-telemetry/acquisition.test.ts
// description: '익명 방문자 ID 생성·UTM 정규화·개인정보 이메일 차단·외부 Referrer 호스트 추출 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 공개 유입 매개변수 추출 시 이메일 주소나 동일 출처·로컬호스트·IPv4 Referrer가 서버로 유출되지 않음을
//   단위 테스트로 고정해야 한다.
// [동작] extractAcquisitionFromLocation, extractSafeReferrerHost, getOrCreateAnonymousVisitorId의 경계 케이스를 검증한다.
// [확인] npm --prefix frontend run test -- src/lib/ux-telemetry/acquisition.test.ts
// [한계] 실제 로그인 헤더 첨부는 auth-api 및 Playwright 유입 E2E가 검증한다.

import { beforeEach, describe, expect, it } from "vitest";
import {
  extractAcquisitionFromLocation,
  extractSafeReferrerHost,
  getOrCreateAnonymousVisitorId,
  readStoredAnonymousVisitorId,
} from "./acquisition";

describe("acquisition attribution parser", () => {
  beforeEach(() => {
    window.sessionStorage.clear();
  });

  it("extracts allowlisted UTM parameters and strips email addresses and query secrets", () => {
    const extracted = extractAcquisitionFromLocation(
      "/tenants/chicken-king",
      "?utm_source=Naver_Blog&utm_medium=Organic&utm_campaign=Launch_2026&utm_term=user@secret.com&token=dropme",
      "https://velog.io/@writer/post?secret=1",
      "https://settlebook.dev"
    );

    expect(extracted).toEqual({
      landingRoute: "/tenants/chicken-king",
      utmSource: "naver_blog",
      utmMedium: "organic",
      utmCampaign: "launch_2026",
      utmContent: null,
      utmTerm: null,
      referrerHost: "velog.io",
    });
  });

  it("ignores same-origin, localhost, IPv4, and non-HTTP referrers", () => {
    expect(extractSafeReferrerHost("https://settlebook.dev/orders", "https://settlebook.dev")).toBeNull();
    expect(extractSafeReferrerHost("http://localhost:3000/", "https://settlebook.dev")).toBeNull();
    expect(extractSafeReferrerHost("http://127.0.0.1:8080/x", "https://settlebook.dev")).toBeNull();
    expect(extractSafeReferrerHost("javascript:alert(1)", "https://settlebook.dev")).toBeNull();
  });

  it("persists anonymous visitor ID in sessionStorage", () => {
    expect(readStoredAnonymousVisitorId()).toBeNull();
    const firstId = getOrCreateAnonymousVisitorId();
    expect(firstId.startsWith("vis-")).toBe(true);
    expect(getOrCreateAnonymousVisitorId()).toBe(firstId);
  });
});
