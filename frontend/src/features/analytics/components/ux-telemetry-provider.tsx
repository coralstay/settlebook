// ---
// title: frontend/src/features/analytics/components/ux-telemetry-provider.tsx
// description: '인증 세션 내에서 페이지뷰·클릭·분노 클릭·스크롤 깊이·Web Vitals를 무PII 배치 수집해 백엔드 OpenFeature A/B 엔진으로 전송하는 프로바이더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 클릭·스크롤·성능 UX 태깅을 개별 페이지에 중복 부착하지 않고 셸 수준 단일 프로바이더에서 수집·배치 전송하되,
//   큐 전송(useTelemetryQueue)과 DOM 리스너(useTelemetryDomListeners)를 분리해 가독성과 복잡도를 유지한다.
// [동작] 인증 및 옵트인 상태일 때 이벤트를 수집·배치 전송하고 컨텍스트로 실시간 링 버퍼·수동 플러시·옵트아웃 제어를 제공한다.
// [확인] src/lib/ux-telemetry/tracker.test.ts 및 Playwright UX 태깅·A/B 리포트 E2E로 검증한다.
// [한계] 로그인 전 화면에서는 인증 없는 401 노이즈를 막기 위해 전송하지 않으며, SUPER_ADMIN(tenantId=null) 계정은 로컬 버퍼에만 기록한다.

"use client";

import { usePathname } from "next/navigation";
import { createContext, type ReactNode, useCallback, useContext, useMemo } from "react";
import type { UxTelemetryEventInput } from "@/api/types";
import { useTelemetryDomListeners } from "@/features/analytics/hooks/use-telemetry-dom-listeners";
import { type PartialUxEventInput, useTelemetryQueue } from "@/features/analytics/hooks/use-telemetry-queue";
import { useAuth } from "@/features/auth";
import type { CapturedUxEventRecord } from "@/lib/ux-telemetry/tracker";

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
  const accessToken = session?.accessToken ?? null;
  const authUserId = session?.userId ?? null;

  const queue = useTelemetryQueue({
    accessToken,
    hasTenant: Boolean(session?.tenantId),
    pathname,
  });

  useTelemetryDomListeners({
    isActive: Boolean(accessToken) && queue.enabled,
    authUserId,
    pathname,
    sessionId: queue.sessionId,
    buildBaseEvent: queue.buildBaseEvent,
    enqueueEvent: queue.enqueueEvent,
    flushBatch: queue.flushBatch,
  });

  const trackCustomEvent = useCallback(
    (partial: PartialUxEventInput) => {
      queue.enqueueEvent(queue.buildBaseEvent(partial));
    },
    [queue]
  );

  const flushNow = useCallback(() => queue.flushBatch(false), [queue]);

  const contextValue = useMemo<UxTelemetryContextValue>(
    () => ({
      enabled: queue.enabled,
      sessionId: queue.sessionId,
      cohortId: queue.cohortId,
      recentEvents: queue.recentEvents,
      pendingCount: queue.pendingCount,
      flushedCount: queue.flushedCount,
      setEnabled: queue.setEnabled,
      trackCustomEvent,
      flushNow,
    }),
    [
      queue.enabled,
      queue.sessionId,
      queue.cohortId,
      queue.recentEvents,
      queue.pendingCount,
      queue.flushedCount,
      queue.setEnabled,
      trackCustomEvent,
      flushNow,
    ]
  );

  return <UxTelemetryContext.Provider value={contextValue}>{children}</UxTelemetryContext.Provider>;
}
