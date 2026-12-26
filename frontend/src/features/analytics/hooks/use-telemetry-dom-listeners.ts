// ---
// title: frontend/src/features/analytics/hooks/use-telemetry-dom-listeners.ts
// description: '라우트 전환 PAGE_VIEW, 전역 passive 클릭·분노 클릭·스크롤 마일스톤·Web Vitals·주기 플러시 구독 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] UxTelemetryProvider에서 DOM 전역 이벤트 리스너와 라우트 전환 효과 함수를 독립 훅으로 분리해
//   각 함수의 복잡도와 줄 수를 낮춘다.
// [동작] 인증 및 옵트인 상태일 때만 pathname 전환 PAGE_VIEW, 클릭/분노 클릭, rAF 스크롤 마일스톤,
//   visibilitychange(keepalive), Web Vitals, 6초 주기 플러시 리스너를 등록·정리한다.
// [확인] src/lib/ux-telemetry/tracker.test.ts 및 Playwright UX 태깅 E2E로 검증한다.
// [한계] 브라우저 환경(window/document)에서만 동작하며 비인증·옵트아웃 시 리스너를 등록하지 않는다.

"use client";

import { useEffect, useRef } from "react";
import type { UxTelemetryEventInput } from "@/api/types";
import type { PartialUxEventInput } from "@/features/analytics/hooks/use-telemetry-queue";
import {
  classifyViewportBucket,
  computeReachedScrollMilestones,
  extractClickTarget,
  normalizeRoutePath,
  RageClickDetector,
  type ScrollMilestone,
} from "@/lib/ux-telemetry/tracker";
import { subscribeWebVitals } from "@/features/analytics/model/web-vitals";

const FLUSH_INTERVAL_MS = 6_000;

interface UseTelemetryDomListenersParams {
  readonly isActive: boolean;
  readonly authUserId: string | null;
  readonly pathname: string;
  readonly sessionId: string;
  readonly buildBaseEvent: (partial: PartialUxEventInput) => UxTelemetryEventInput;
  readonly enqueueEvent: (event: UxTelemetryEventInput) => void;
  readonly flushBatch: (keepalive?: boolean) => Promise<number>;
}

export function useTelemetryDomListeners({
  isActive,
  authUserId,
  pathname,
  sessionId,
  buildBaseEvent,
  enqueueEvent,
  flushBatch,
}: UseTelemetryDomListenersParams): void {
  const rageDetectorRef = useRef<RageClickDetector>(new RageClickDetector());
  const emittedScrollRef = useRef<Set<ScrollMilestone>>(new Set());

  // Emit PAGE_VIEW on route transition (keyed on authUserId, never rotating accessToken)
  useEffect(() => {
    if (!isActive || !authUserId) return;
    emittedScrollRef.current = new Set();
    rageDetectorRef.current.reset();
    const width = typeof window !== "undefined" ? window.innerWidth : 1280;
    const route = normalizeRoutePath(pathname);
    const timer = window.setTimeout(() => {
      enqueueEvent({
        sessionId,
        routePath: route,
        eventType: "PAGE_VIEW",
        experimentKey: "dashboard_insight_layout",
        viewportBucket: classifyViewportBucket(width),
      });
    }, 0);
    return () => window.clearTimeout(timer);
  }, [pathname, isActive, authUserId, enqueueEvent, sessionId]);

  useEffect(() => {
    if (!isActive || !authUserId) return;

    const handleClick = (event: MouseEvent) => {
      const extracted = extractClickTarget(event.target);
      if (!extracted) return;
      if (rageDetectorRef.current.recordClick(extracted.trackId, Date.now())) {
        enqueueEvent(
          buildBaseEvent({
            eventType: "RAGE_CLICK",
            trackId: extracted.trackId,
            trackSection: extracted.trackSection,
            elementRole: extracted.elementRole,
          })
        );
      }
      enqueueEvent(
        buildBaseEvent({
          eventType: extracted.conversionKey ? "CTA_CONVERSION" : "UI_CLICK",
          trackId: extracted.trackId,
          trackSection: extracted.trackSection,
          elementRole: extracted.elementRole,
        })
      );
    };

    let scrollRafId: number | null = null;
    const evaluateScroll = () => {
      scrollRafId = null;
      const reached = computeReachedScrollMilestones(
        window.scrollY,
        window.innerHeight,
        document.documentElement.scrollHeight,
        emittedScrollRef.current
      );
      for (const depth of reached) {
        emittedScrollRef.current.add(depth);
        enqueueEvent(buildBaseEvent({ eventType: "SCROLL_DEPTH", scrollDepthPct: depth }));
      }
    };

    const handleScroll = () => {
      scrollRafId ??= window.requestAnimationFrame(evaluateScroll);
    };

    const handleVisibilityChange = () => {
      if (document.visibilityState === "hidden") {
        void flushBatch(true);
      }
    };

    document.addEventListener("click", handleClick, { passive: true, capture: true });
    window.addEventListener("scroll", handleScroll, { passive: true });
    // Register Web Vitals before visibilitychange flush so final LCP/INP/CLS samples enqueue before keepalive dispatch.
    const stopVitals = subscribeWebVitals((sample) => {
      enqueueEvent(buildBaseEvent({ eventType: "WEB_VITAL", vitalName: sample.name, vitalValueMillis: sample.valueMillis }));
    });
    document.addEventListener("visibilitychange", handleVisibilityChange);
    const flushTimer = window.setInterval(() => {
      void flushBatch(false);
    }, FLUSH_INTERVAL_MS);

    return () => {
      document.removeEventListener("click", handleClick, { capture: true });
      window.removeEventListener("scroll", handleScroll);
      document.removeEventListener("visibilitychange", handleVisibilityChange);
      if (scrollRafId !== null) {
        window.cancelAnimationFrame(scrollRafId);
      }
      stopVitals();
      window.clearInterval(flushTimer);
    };
  }, [isActive, authUserId, buildBaseEvent, enqueueEvent, flushBatch]);
}
