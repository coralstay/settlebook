// ---
// title: frontend/src/features/analytics/model/web-vitals.ts
// description: '외부 유료 라이브러리 없이 브라우저 네이티브 PerformanceObserver로 LCP·FCP·CLS·INP·TTFB를 수집하는 0원 Web Vitals 계측기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 페이지 전환·클릭 UX 성능(Core Web Vitals)을 외부 SaaS SDK 의존 없이 브라우저 표준 PerformanceObserver만으로
//   계측해 백엔드 A/B 실험 변형별 p95 LCP·INP·CLS 지표와 직접 결합해야 한다.
// [동작] navigation(TTFB), paint(FCP), largest-contentful-paint(LCP), layout-shift(CLS milli-unit),
//   event(INP)를 안전하게 구독하고 지원하지 않는 브라우저/테스트 환경에서는 예외 없이 무시하며 해제 함수를 반환한다.
// [확인] src/lib/ux-telemetry/tracker.test.ts 및 Playwright E2E로 검증한다.
// [한계] 단일 세션 내 근사 INP·CLS 측정이며 Google CrUX 필드 데이터와 세부 세션 윈도우 집계 규칙이 다를 수 있다.

import type { UxVitalName } from "@/api/types";

export interface WebVitalSample {
  readonly name: UxVitalName;
  readonly valueMillis: number;
}

interface LayoutShiftEntry extends PerformanceEntry {
  readonly value: number;
  readonly hadRecentInput: boolean;
}

const noopCleanup = (): void => undefined;

export function subscribeWebVitals(onVital: (sample: WebVitalSample) => void): () => void {
  if (typeof window === "undefined" || typeof PerformanceObserver === "undefined") {
    return noopCleanup;
  }

  const observers: PerformanceObserver[] = [];
  let reportedLcp = -1;
  let maxInp = 0;
  let cumulativeCls = 0;
  let clsSupported = false;
  let flushedHidden = false;

  const tryObserve = (
    options: PerformanceObserverInit,
    handler: (entries: PerformanceEntryList) => void
  ): boolean => {
    try {
      const obs = new PerformanceObserver((list) => handler(list.getEntries()));
      obs.observe(options);
      observers.push(obs);
      return true;
    } catch {
      return false;
    }
  };

  // TTFB from Navigation Timing Level 2
  try {
    const navEntries = performance.getEntriesByType("navigation");
    const nav = navEntries[0] as PerformanceNavigationTiming | undefined;
    if (nav && Number.isFinite(nav.responseStart) && nav.responseStart >= 0) {
      onVital({ name: "TTFB", valueMillis: Math.round(nav.responseStart) });
    }
  } catch {
    // Ignore restricted timing environments
  }

  tryObserve({ type: "paint", buffered: true }, (entries) => {
    for (const entry of entries) {
      if (entry.name === "first-contentful-paint" && Number.isFinite(entry.startTime)) {
        onVital({ name: "FCP", valueMillis: Math.round(entry.startTime) });
      }
    }
  });

  tryObserve({ type: "largest-contentful-paint", buffered: true }, (entries) => {
    const last = entries[entries.length - 1];
    if (last && Number.isFinite(last.startTime)) {
      reportedLcp = Math.round(last.startTime);
    }
  });

  clsSupported = tryObserve({ type: "layout-shift", buffered: true }, (entries) => {
    for (const entry of entries) {
      const ls = entry as LayoutShiftEntry;
      if (!ls.hadRecentInput && Number.isFinite(ls.value)) {
        cumulativeCls += ls.value;
      }
    }
  });

  tryObserve({ type: "event", buffered: true }, (entries) => {
    for (const entry of entries) {
      if (Number.isFinite(entry.duration) && entry.duration > maxInp) {
        maxInp = Math.round(entry.duration);
      }
    }
  });

  const emitFinalVitals = () => {
    if (flushedHidden) return;
    flushedHidden = true;
    if (reportedLcp >= 0) {
      onVital({ name: "LCP", valueMillis: reportedLcp });
    }
    if (maxInp > 0) {
      onVital({ name: "INP", valueMillis: maxInp });
    }
    if (clsSupported && cumulativeCls >= 0) {
      onVital({ name: "CLS", valueMillis: Math.round(cumulativeCls * 1000) });
    }
  };

  const onVisibilityChange = () => {
    if (document.visibilityState === "hidden") {
      emitFinalVitals();
    }
  };
  document.addEventListener("visibilitychange", onVisibilityChange);

  return () => {
    document.removeEventListener("visibilitychange", onVisibilityChange);
    emitFinalVitals();
    for (const obs of observers) {
      obs.disconnect();
    }
  };
}
