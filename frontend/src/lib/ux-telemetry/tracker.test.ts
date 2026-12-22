// ---
// title: frontend/src/lib/ux-telemetry/tracker.test.ts
// description: '퍼스트파티 UX 태깅(경로 PII 제거·뷰포트 분류·분노 클릭 탐지·스크롤 마일스톤·입력 폼 배제) 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 프론트엔드 UX 태깅 코어가 개인정보(쿼리스트링·입력 필드)를 절대 수집하지 않으면서
//   분노 클릭(600ms 내 3회)과 스크롤 도달 마일스톤(25/50/75/100%)을 정확히 판정하는지 검증해야 한다.
// [동작] normalizeRoutePath, classifyViewportBucket, extractClickTarget, computeReachedScrollMilestones,
//   RageClickDetector, sessionStorage opt-out 토글을 단위 단언한다.
// [확인] npm --prefix frontend run test -- src/lib/ux-telemetry/tracker.test.ts
// [한계] 브라우저 PerformanceObserver 실측 타이밍은 Playwright E2E가 보완한다.

import { beforeEach, describe, expect, it } from "vitest";
import {
  classifyViewportBucket,
  computeReachedScrollMilestones,
  extractClickTarget,
  normalizeRoutePath,
  RageClickDetector,
  readTelemetryEnabledPreference,
  type ScrollMilestone,
  writeTelemetryEnabledPreference,
} from "./tracker";

describe("UX telemetry tracker core", () => {
  beforeEach(() => {
    window.sessionStorage.clear();
  });

  it("strips query strings, fragments, and control chars from routes", () => {
    expect(normalizeRoutePath("/orders?email=secret@test.com#top")).toBe("/orders");
    expect(normalizeRoutePath("labs/ux-analytics\r\n")).toBe("/labs/ux-analytics");
    expect(normalizeRoutePath("")).toBe("/");
  });

  it("classifies viewport widths into MOBILE, TABLET, and DESKTOP", () => {
    expect(classifyViewportBucket(390)).toBe("MOBILE");
    expect(classifyViewportBucket(820)).toBe("TABLET");
    expect(classifyViewportBucket(1440)).toBe("DESKTOP");
  });

  it("detects rage clicks when 3 clicks occur within 600ms on the same target", () => {
    const detector = new RageClickDetector(600, 3);
    expect(detector.recordClick("btn-a", 1000)).toBe(false);
    expect(detector.recordClick("btn-a", 1200)).toBe(false);
    expect(detector.recordClick("btn-a", 1500)).toBe(true);
    // Reset after firing so 4th click starts a new window
    expect(detector.recordClick("btn-a", 1550)).toBe(false);
  });

  it("computes incremental 25/50/75/100% scroll milestones without duplicates", () => {
    const emitted = new Set<ScrollMilestone>();
    const first = computeReachedScrollMilestones(0, 500, 2000, emitted);
    expect(first).toEqual([25]);
    first.forEach((m) => emitted.add(m));

    const second = computeReachedScrollMilestones(1000, 500, 2000, emitted);
    expect(second).toEqual([50, 75]);
    second.forEach((m) => emitted.add(m));

    const third = computeReachedScrollMilestones(1500, 500, 2000, emitted);
    expect(third).toEqual([100]);
  });

  it("extracts declarative data-track attributes and ignores form input elements", () => {
    const section = document.createElement("section");
    section.setAttribute("data-track-section", "ab-insight-banner");
    const link = document.createElement("a");
    link.setAttribute("href", "/reconciliation");
    link.setAttribute("data-track-id", "ab-treatment-recon-cta");
    link.setAttribute("data-track-conversion", "dashboard_ab_cta");
    const span = document.createElement("span");
    span.textContent = "3자 대사 점검";
    link.appendChild(span);
    section.appendChild(link);

    const extracted = extractClickTarget(span);
    expect(extracted).toEqual({
      trackId: "ab-treatment-recon-cta",
      trackSection: "ab-insight-banner",
      elementRole: "link",
      conversionKey: "dashboard_ab_cta",
    });

    const input = document.createElement("input");
    input.value = "SensitivePassword!2026";
    expect(extractClickTarget(input)).toBeNull();

    // Never capture mailto:/tel: PII in href fallback; scrub UUIDs in internal paths
    const mailLink = document.createElement("a");
    mailLink.setAttribute("href", "mailto:alice@corp.com");
    expect(extractClickTarget(mailLink)?.trackId).toBe("link:workspace");

    const orderLink = document.createElement("a");
    orderLink.setAttribute("href", "/orders/00000000-0000-4000-8000-000000000001");
    expect(extractClickTarget(orderLink)?.trackId).toBe("link:/orders/:id");
  });

  it("persists opt-out preference in sessionStorage without touching localStorage", () => {
    expect(readTelemetryEnabledPreference()).toBe(true);
    writeTelemetryEnabledPreference(false);
    expect(readTelemetryEnabledPreference()).toBe(false);
    writeTelemetryEnabledPreference(true);
    expect(readTelemetryEnabledPreference()).toBe(true);
  });
});
