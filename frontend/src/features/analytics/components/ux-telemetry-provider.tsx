// ---
// title: frontend/src/features/analytics/components/ux-telemetry-provider.tsx
// description: '인증 세션 내에서 페이지뷰·클릭·분노 클릭·스크롤 깊이·Web Vitals를 무PII 배치 수집해 백엔드 OpenFeature A/B 엔진으로 전송하는 프로바이더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 클릭·스크롤·성능 UX 태깅을 개별 페이지에 중복 부착하지 않고 셸 수준 단일 프로바이더에서 수집·배치 전송하되,
//   큐 전송(useTelemetryQueue)과 DOM 리스너(useTelemetryDomListeners)를 분리해 가독성과 복잡도를 유지한다.
// [동작] 인증 및 옵트인 상태일 때 이벤트를 수집·배치 전송하고 컨텍스트로 실시간 링 버퍼·수동 플러시·옵트아웃 제어를 제공한다.
// [확인] src/lib/ux-telemetry/tracker.test.ts 및 Playwright UX 태깅·A/B 리포트 E2E로 검증한다.
// [한계] 로그인 전 화면에서는 인증 없는 401 노이즈를 막기 위해 전송하지 않으며, SUPER_ADMIN(tenantId=null) 계정은 로컬 버퍼에만 기록한다.

"use client";

import { usePathname } from "next/navigation";
import { createContext, type ReactNode, useCallback, useContext, useMemo, useSyncExternalStore } from "react";
import type { UxTelemetryEventInput } from "@/api/types";
import { useTelemetryDomListeners } from "@/features/analytics/hooks/use-telemetry-dom-listeners";
import {
  EMPTY_TELEMETRY_INSPECTOR_SNAPSHOT,
  type PartialUxEventInput,
  useTelemetryQueue,
  type UxTelemetryInspectorSnapshot,
} from "@/features/analytics/hooks/use-telemetry-queue";
import { useAuth } from "@/features/auth";
import type { CapturedUxEventRecord } from "@/lib/ux-telemetry/tracker";

export interface UxTelemetryActionsValue {
  readonly enabled: boolean;
  readonly sessionId: string;
  readonly cohortId: string | null;
  readonly setEnabled: (next: boolean) => void;
  readonly trackCustomEvent: (partial: Omit<UxTelemetryEventInput, "sessionId" | "routePath" | "viewportBucket">) => void;
  readonly flushNow: () => Promise<number>;
}

export interface UxTelemetryContextValue extends UxTelemetryActionsValue {
  readonly recentEvents: readonly CapturedUxEventRecord[];
  readonly pendingCount: number;
  readonly flushedCount: number;
}

interface UxTelemetryStoreValue {
  readonly subscribe: (listener: () => void) => () => void;
  readonly getSnapshot: () => UxTelemetryInspectorSnapshot;
}

const noop = (): void => undefined;
const noopUnsubscribe = (): (() => void) => noop;

const DEFAULT_ACTIONS_CONTEXT: UxTelemetryActionsValue = {
  enabled: true,
  sessionId: "ux-ssr",
  cohortId: null,
  setEnabled: noop,
  trackCustomEvent: noop,
  flushNow: () => Promise.resolve(0),
};

const DEFAULT_STORE_CONTEXT: UxTelemetryStoreValue = {
  subscribe: noopUnsubscribe,
  getSnapshot: () => EMPTY_TELEMETRY_INSPECTOR_SNAPSHOT,
};

const UxTelemetryActionsContext = createContext<UxTelemetryActionsValue>(DEFAULT_ACTIONS_CONTEXT);
const UxTelemetryStoreContext = createContext<UxTelemetryStoreValue>(DEFAULT_STORE_CONTEXT);

export function useUxTelemetryActions(): UxTelemetryActionsValue {
  return useContext(UxTelemetryActionsContext);
}

export function useUxTelemetry(): UxTelemetryContextValue {
  const actions = useContext(UxTelemetryActionsContext);
  const store = useContext(UxTelemetryStoreContext);
  const snapshot = useSyncExternalStore(store.subscribe, store.getSnapshot, store.getSnapshot);
  return useMemo<UxTelemetryContextValue>(
    () => ({
      ...actions,
      recentEvents: snapshot.recentEvents,
      pendingCount: snapshot.pendingCount,
      flushedCount: snapshot.flushedCount,
    }),
    [actions, snapshot]
  );
}

function resolveTelemetryPrincipalScope(
  session: ReturnType<typeof useAuth>["session"],
  activeTenantId: string | null
) {
  if (!session) {
    return {
      accessToken: null,
      authUserId: null,
      scopedTenantId: null,
      hasTenant: false,
      tenantScopeKey: "anon:none",
    };
  }
  const scopedTenantId = session.role === "SUPER_ADMIN" ? activeTenantId : null;
  const effectiveTenantId = activeTenantId ?? session.tenantId;
  return {
    accessToken: session.accessToken,
    authUserId: session.userId,
    scopedTenantId,
    hasTenant: Boolean(effectiveTenantId),
    tenantScopeKey: `${session.userId}:${effectiveTenantId ?? "none"}`,
  };
}

export function UxTelemetryProvider({ children }: { children: ReactNode }) {
  const { session, activeTenantId } = useAuth();
  const pathname = usePathname();
  const scope = resolveTelemetryPrincipalScope(session, activeTenantId);

  const {
    enabled,
    sessionId,
    cohortId,
    setEnabled,
    enqueueEvent,
    buildBaseEvent,
    flushBatch,
    subscribeSnapshot,
    getSnapshot,
  } = useTelemetryQueue({
    accessToken: scope.accessToken,
    hasTenant: scope.hasTenant,
    scopedTenantId: scope.scopedTenantId,
    tenantScopeKey: scope.tenantScopeKey,
    pathname,
  });

  useTelemetryDomListeners({
    isActive: Boolean(scope.accessToken) && enabled,
    authUserId: scope.authUserId,
    pathname,
    sessionId,
    buildBaseEvent,
    enqueueEvent,
    flushBatch,
  });

  const trackCustomEvent = useCallback(
    (partial: PartialUxEventInput) => {
      enqueueEvent(buildBaseEvent(partial));
    },
    [buildBaseEvent, enqueueEvent]
  );

  const flushNow = useCallback(() => flushBatch(false), [flushBatch]);

  const actionsValue = useMemo<UxTelemetryActionsValue>(
    () => ({
      enabled,
      sessionId,
      cohortId,
      setEnabled,
      trackCustomEvent,
      flushNow,
    }),
    [enabled, sessionId, cohortId, setEnabled, trackCustomEvent, flushNow]
  );

  const storeValue = useMemo<UxTelemetryStoreValue>(
    () => ({
      subscribe: subscribeSnapshot,
      getSnapshot,
    }),
    [subscribeSnapshot, getSnapshot]
  );

  return (
    <UxTelemetryActionsContext.Provider value={actionsValue}>
      <UxTelemetryStoreContext.Provider value={storeValue}>{children}</UxTelemetryStoreContext.Provider>
    </UxTelemetryActionsContext.Provider>
  );
}
