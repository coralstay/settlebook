// ---
// title: frontend/src/components/analytics/ux-telemetry-provider.tsx
// description: '인증 세션 내에서 페이지뷰·클릭·분노 클릭·스크롤 깊이·Web Vitals를 무PII 배치 수집해 백엔드 OpenFeature A/B 엔진으로 전송하는 프로바이더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 클릭·스크롤·성능 UX 태깅을 개별 페이지에 중복 부착하지 않고 셸 수준 단일 프로바이더에서 수집·배치 전송하되,
//   Do Not Track과 사용자 Opt-out 스위치를 존중하고 전송 실패가 정산 업무 UI를 방해하지 않도록 격리해야 한다.
// [동작] pathname 전환 시 PAGE_VIEW와 스크롤 마일스톤(25/50/75/100%)을 초기화하고, passive click/scroll 리스너와
//   subscribeWebVitals로 이벤트를 큐에 적재해 6초·10건·visibility hidden 시점에 apiClient.ingestUxEvents로 플러시한다.
// [확인] src/lib/ux-telemetry/tracker.test.ts 및 Playwright UX 태깅·A/B 리포트 E2E로 검증한다.
// [한계] 로그인 전 화면에서는 인증 없는 401 노이즈를 막기 위해 전송하지 않으며, SUPER_ADMIN(tenantId=null) 계정은 로컬 버퍼에만 기록한다.

"use client";

import { usePathname } from "next/navigation";
import {
  createContext,
  type ReactNode,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { apiClient, getOrCreateStickyCohortId } from "@/api/client";
import type { UxTelemetryEventInput } from "@/api/types";
import { useAuth } from "@/components/auth-provider";
import {
  type CapturedUxEventRecord,
  classifyViewportBucket,
  computeReachedScrollMilestones,
  extractClickTarget,
  getOrCreateUxSessionId,
  normalizeRoutePath,
  RageClickDetector,
  readTelemetryEnabledPreference,
  type ScrollMilestone,
  writeTelemetryEnabledPreference,
} from "@/lib/ux-telemetry/tracker";
import { subscribeWebVitals } from "@/lib/ux-telemetry/web-vitals";

const FLUSH_INTERVAL_MS = 6_000;
const FLUSH_BATCH_THRESHOLD = 10;
const MAX_LOCAL_RING_BUFFER = 60;

export interface UxTelemetryContextValue {
  readonly enabled: boolean;
  readonly sessionId: string;
  readonly cohortId: string | null;
  readonly recentEvents: readonly CapturedUxEventRecord[];
  readonly pendingCount: number;
  readonly flushedCount: number;
  readonly setEnabled: (next: boolean) => void;
  readonly trackCustomEvent: (partial: Omit<UxTelemetryEventInput, "sessionId" | "routePath" | "viewportBucket">) => void;
  readonly flushNow: () => Promise<number>;
}

const noop = (): void => undefined;

const DEFAULT_CONTEXT: UxTelemetryContextValue = {
  enabled: true,
  sessionId: "ux-ssr",
  cohortId: null,
  recentEvents: [],
  pendingCount: 0,
  flushedCount: 0,
  setEnabled: noop,
  trackCustomEvent: noop,
  flushNow: () => Promise.resolve(0),
};

const UxTelemetryContext = createContext<UxTelemetryContextValue>(DEFAULT_CONTEXT);

export function useUxTelemetry(): UxTelemetryContextValue {
  return useContext(UxTelemetryContext);
}

export function UxTelemetryProvider({ children }: { children: ReactNode }) {
  const { session } = useAuth();
  const pathname = usePathname();
  const [enabled, setEnabledState] = useState<boolean>(() => readTelemetryEnabledPreference());
  const [sessionId] = useState<string>(() => getOrCreateUxSessionId());
  const [cohortId] = useState<string | null>(() => getOrCreateStickyCohortId());
  const [recentEvents, setRecentEvents] = useState<CapturedUxEventRecord[]>([]);
  const [pendingCount, setPendingCount] = useState(0);
  const [flushedCount, setFlushedCount] = useState(0);

  const queueRef = useRef<UxTelemetryEventInput[]>([]);
  const enabledRef = useRef(enabled);
  const tokenRef = useRef<string | null>(session?.accessToken ?? null);
  const hasTenantRef = useRef<boolean>(Boolean(session?.tenantId));
  const pathnameRef = useRef<string>(normalizeRoutePath(pathname));
  const rageDetectorRef = useRef<RageClickDetector>(new RageClickDetector());
  const emittedScrollRef = useRef<Set<ScrollMilestone>>(new Set());
  const eventSeqRef = useRef(0);
  const flushingRef = useRef(false);

  const isAuthenticated = Boolean(session?.accessToken);
  const authUserId = session?.userId ?? null;

  useEffect(() => {
    enabledRef.current = enabled;
    tokenRef.current = session?.accessToken ?? null;
    hasTenantRef.current = Boolean(session?.tenantId);
    pathnameRef.current = normalizeRoutePath(pathname);
  }, [enabled, session?.accessToken, session?.tenantId, pathname]);

  const flushBatch = useCallback(async (keepalive = false): Promise<number> => {
    const token = tokenRef.current;
    if (!enabledRef.current || !token || !hasTenantRef.current || flushingRef.current || queueRef.current.length === 0) {
      return 0;
    }
    const batch = queueRef.current.splice(0, 50);
    setPendingCount(queueRef.current.length);
    flushingRef.current = true;
    try {
      const res = await apiClient.ingestUxEvents(token, { events: batch }, { keepalive });
      setFlushedCount((prev) => prev + res.acceptedCount);
      return res.acceptedCount;
    } catch {
      // Drop silently if telemetry endpoint fails so core settlement workflows stay unaffected
      return 0;
    } finally {
      flushingRef.current = false;
    }
  }, []);

  const enqueueEvent = useCallback(
    (event: UxTelemetryEventInput) => {
      if (!enabledRef.current) return;
      queueRef.current.push(event);
      if (queueRef.current.length > 200) {
        queueRef.current.splice(0, queueRef.current.length - 200);
      }
      setPendingCount(queueRef.current.length);
      eventSeqRef.current += 1;
      const record: CapturedUxEventRecord = {
        id: `${sessionId}-${eventSeqRef.current}`,
        capturedAtIso: new Date().toISOString(),
        event,
      };
      setRecentEvents((prev) => [record, ...prev].slice(0, MAX_LOCAL_RING_BUFFER));

      if (queueRef.current.length >= FLUSH_BATCH_THRESHOLD) {
        void flushBatch(false);
      }
    },
    [flushBatch, sessionId]
  );

  const buildBaseEvent = useCallback(
    (
      partial: Omit<UxTelemetryEventInput, "sessionId" | "routePath" | "viewportBucket">
    ): UxTelemetryEventInput => {
      const width = typeof window !== "undefined" ? window.innerWidth : 1280;
      return {
        sessionId,
        routePath: pathnameRef.current,
        viewportBucket: classifyViewportBucket(width),
        experimentKey: partial.experimentKey ?? "dashboard_insight_layout",
        ...partial,
      };
    },
    [sessionId]
  );

  const trackCustomEvent = useCallback(
    (partial: Omit<UxTelemetryEventInput, "sessionId" | "routePath" | "viewportBucket">) => {
      enqueueEvent(buildBaseEvent(partial));
    },
    [buildBaseEvent, enqueueEvent]
  );

  const setEnabled = useCallback((next: boolean) => {
    enabledRef.current = next;
    setEnabledState(next);
    writeTelemetryEnabledPreference(next);
    if (!next) {
      queueRef.current = [];
      setPendingCount(0);
    }
  }, []);

  // Emit PAGE_VIEW on route transition (keyed on authUserId, never rotating accessToken)
  useEffect(() => {
    if (!isAuthenticated || !authUserId || !enabled) return;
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
  }, [pathname, isAuthenticated, authUserId, enabled, enqueueEvent, sessionId]);

  // Global passive click, rage-click, scroll-depth, Web Vitals, and periodic flush listeners
  useEffect(() => {
    if (!isAuthenticated || !authUserId || !enabled) return;

    const handleClick = (ev: MouseEvent) => {
      const extracted = extractClickTarget(ev.target);
      if (!extracted) return;

      const isRage = rageDetectorRef.current.recordClick(extracted.trackId, Date.now());
      if (isRage) {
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
        enqueueEvent(
          buildBaseEvent({
            eventType: "SCROLL_DEPTH",
            scrollDepthPct: depth,
          })
        );
      }
    };

    const handleScroll = () => {
      if (scrollRafId !== null) return;
      scrollRafId = window.requestAnimationFrame(evaluateScroll);
    };

    const handleVisibilityChange = () => {
      if (document.visibilityState === "hidden") {
        void flushBatch(true);
      }
    };

    document.addEventListener("click", handleClick, { passive: true, capture: true });
    window.addEventListener("scroll", handleScroll, { passive: true });
    document.addEventListener("visibilitychange", handleVisibilityChange);
    const stopVitals = subscribeWebVitals((sample) => {
      enqueueEvent(
        buildBaseEvent({
          eventType: "WEB_VITAL",
          vitalName: sample.name,
          vitalValueMillis: sample.valueMillis,
        })
      );
    });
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
      // Do not transmit after explicit opt-out (enabledRef=false); visibilitychange already flushes live tabs
    };
  }, [isAuthenticated, authUserId, enabled, buildBaseEvent, enqueueEvent, flushBatch]);

  const contextValue = useMemo<UxTelemetryContextValue>(
    () => ({
      enabled,
      sessionId,
      cohortId,
      recentEvents,
      pendingCount,
      flushedCount,
      setEnabled,
      trackCustomEvent,
      flushNow: () => flushBatch(false),
    }),
    [enabled, sessionId, cohortId, recentEvents, pendingCount, flushedCount, setEnabled, trackCustomEvent, flushBatch]
  );

  return <UxTelemetryContext.Provider value={contextValue}>{children}</UxTelemetryContext.Provider>;
}
