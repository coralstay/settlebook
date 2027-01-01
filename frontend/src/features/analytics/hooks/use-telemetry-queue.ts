// ---
// title: frontend/src/features/analytics/hooks/use-telemetry-queue.ts
// description: '퍼스트파티 UX 텔레메트리 이벤트 큐·로컬 링 버퍼·배치 플러시 전송을 캡슐화하는 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] UxTelemetryProvider(314줄)에서 큐/링버퍼/배치 전송 로직과 전역 DOM 리스너를 분리해
//   파일 길이(<=300줄)와 순환 복잡도(<=7)를 준수한다.
// [동작] 최대 200건 전송 큐와 60건 로컬 링 버퍼를 관리하고 10건 도달 또는 수동 호출 시 apiClient.ingestUxEvents로 플러시한다.
// [확인] src/lib/ux-telemetry/tracker.test.ts 및 Playwright UX 태깅 E2E로 검증한다.
// [한계] 전송 실패 시 핵심 정산 UI를 방해하지 않기 위해 해당 배치를 조용히 폐기한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { apiClient, getOrCreateStickyCohortId } from "@/api/client";
import type { UxTelemetryEventInput } from "@/api/types";
import {
  type CapturedUxEventRecord,
  classifyViewportBucket,
  getOrCreateUxSessionId,
  normalizeRoutePath,
  readTelemetryEnabledPreference,
  writeTelemetryEnabledPreference,
} from "@/lib/ux-telemetry/tracker";

const FLUSH_BATCH_THRESHOLD = 10;
const MAX_LOCAL_RING_BUFFER = 60;
const MAX_QUEUED_EVENTS = 200;

export type PartialUxEventInput = Omit<UxTelemetryEventInput, "sessionId" | "routePath" | "viewportBucket">;

export interface UxTelemetryInspectorSnapshot {
  readonly recentEvents: readonly CapturedUxEventRecord[];
  readonly pendingCount: number;
  readonly flushedCount: number;
}

export const EMPTY_TELEMETRY_INSPECTOR_SNAPSHOT: UxTelemetryInspectorSnapshot = {
  recentEvents: [],
  pendingCount: 0,
  flushedCount: 0,
};

interface UseTelemetryQueueParams {
  readonly accessToken: string | null;
  readonly hasTenant: boolean;
  readonly scopedTenantId: string | null;
  readonly tenantScopeKey: string;
  readonly pathname: string;
}

export function useTelemetryQueue({
  accessToken,
  hasTenant,
  scopedTenantId,
  tenantScopeKey,
  pathname,
}: UseTelemetryQueueParams) {
  const [enabled, setEnabledState] = useState<boolean>(() => readTelemetryEnabledPreference());
  const [sessionId] = useState<string>(() => getOrCreateUxSessionId());
  const [cohortId] = useState<string | null>(() => getOrCreateStickyCohortId());

  const queueRef = useRef<UxTelemetryEventInput[]>([]);
  const enabledRef = useRef(enabled);
  const tokenRef = useRef<string | null>(accessToken);
  const hasTenantRef = useRef<boolean>(hasTenant);
  const scopedTenantIdRef = useRef<string | null>(scopedTenantId);
  const tenantScopeKeyRef = useRef<string>(tenantScopeKey);
  const mountedRef = useRef(true);
  const pathnameRef = useRef<string>(normalizeRoutePath(pathname));
  const eventSeqRef = useRef(0);
  const flushingRef = useRef(false);
  const snapshotRef = useRef<UxTelemetryInspectorSnapshot>(EMPTY_TELEMETRY_INSPECTOR_SNAPSHOT);
  const listenersRef = useRef<Set<() => void>>(new Set());

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const emitSnapshot = useCallback((nextSnapshot: UxTelemetryInspectorSnapshot) => {
    if (!mountedRef.current) {
      return;
    }
    snapshotRef.current = nextSnapshot;
    listenersRef.current.forEach((listener) => listener());
  }, []);

  const subscribeSnapshot = useCallback((listener: () => void) => {
    listenersRef.current.add(listener);
    return () => {
      listenersRef.current.delete(listener);
    };
  }, []);

  const getSnapshot = useCallback(() => snapshotRef.current, []);

  useEffect(() => {
    enabledRef.current = enabled;
    tokenRef.current = accessToken;
    hasTenantRef.current = hasTenant;
    scopedTenantIdRef.current = scopedTenantId;
    pathnameRef.current = normalizeRoutePath(pathname);
  }, [enabled, accessToken, hasTenant, scopedTenantId, pathname]);

  // Discard queued events whenever principal or active tenant scope changes so Tenant A events never flush under Tenant B.
  useEffect(() => {
    tenantScopeKeyRef.current = tenantScopeKey;
    queueRef.current = [];
    emitSnapshot(EMPTY_TELEMETRY_INSPECTOR_SNAPSHOT);
  }, [tenantScopeKey, emitSnapshot]);

  const canFlushNow = useCallback((keepalive: boolean): string | null => {
    const token = tokenRef.current;
    const isBlocked = !enabledRef.current || !hasTenantRef.current || (!keepalive && flushingRef.current);
    if (isBlocked || !token || queueRef.current.length === 0) {
      return null;
    }
    return token;
  }, []);

  const recordFlushedCount = useCallback(
    (capturedTenantScopeKey: string, acceptedCount: number) => {
      if (tenantScopeKeyRef.current !== capturedTenantScopeKey) {
        return;
      }
      emitSnapshot({
        ...snapshotRef.current,
        flushedCount: snapshotRef.current.flushedCount + acceptedCount,
      });
    },
    [emitSnapshot]
  );

  const flushBatch = useCallback(
    async (keepalive = false): Promise<number> => {
      const token = canFlushNow(keepalive);
      if (!token) {
        return 0;
      }
      const capturedTenantScopeKey = tenantScopeKeyRef.current;
      const batch = queueRef.current.splice(0, 50);
      emitSnapshot({ ...snapshotRef.current, pendingCount: queueRef.current.length });
      if (!keepalive) {
        flushingRef.current = true;
      }
      try {
        const tenantId = scopedTenantIdRef.current;
        const tenantOption = tenantId ? { keepalive, tenantId } : { keepalive };
        const response = await apiClient.ingestUxEvents(token, { events: batch }, tenantOption);
        recordFlushedCount(capturedTenantScopeKey, response.acceptedCount);
        return response.acceptedCount;
      } catch {
        // Drop silently if telemetry endpoint fails so core settlement workflows stay unaffected
        return 0;
      } finally {
        if (!keepalive) {
          flushingRef.current = false;
        }
      }
    },
    [canFlushNow, emitSnapshot, recordFlushedCount]
  );

  const enqueueEvent = useCallback(
    (event: UxTelemetryEventInput) => {
      if (!enabledRef.current) return;
      queueRef.current.push(event);
      if (queueRef.current.length > MAX_QUEUED_EVENTS) {
        queueRef.current.splice(0, queueRef.current.length - MAX_QUEUED_EVENTS);
      }
      eventSeqRef.current += 1;
      const record: CapturedUxEventRecord = {
        id: `${sessionId}-${eventSeqRef.current}`,
        capturedAtIso: new Date().toISOString(),
        event,
      };
      emitSnapshot({
        recentEvents: [record, ...snapshotRef.current.recentEvents].slice(0, MAX_LOCAL_RING_BUFFER),
        pendingCount: queueRef.current.length,
        flushedCount: snapshotRef.current.flushedCount,
      });
      if (queueRef.current.length >= FLUSH_BATCH_THRESHOLD) {
        void flushBatch(false);
      }
    },
    [emitSnapshot, flushBatch, sessionId]
  );

  const buildBaseEvent = useCallback(
    (partial: PartialUxEventInput): UxTelemetryEventInput => {
      const viewportWidth = typeof window !== "undefined" ? window.innerWidth : 1280;
      return {
        sessionId,
        routePath: pathnameRef.current,
        viewportBucket: classifyViewportBucket(viewportWidth),
        experimentKey: partial.experimentKey ?? "dashboard_insight_layout",
        ...partial,
      };
    },
    [sessionId]
  );

  const setEnabled = useCallback(
    (next: boolean) => {
      enabledRef.current = next;
      setEnabledState(next);
      writeTelemetryEnabledPreference(next);
      if (!next) {
        queueRef.current = [];
        emitSnapshot({ ...snapshotRef.current, pendingCount: 0 });
      }
    },
    [emitSnapshot]
  );

  return {
    enabled,
    sessionId,
    cohortId,
    setEnabled,
    enqueueEvent,
    buildBaseEvent,
    flushBatch,
    subscribeSnapshot,
    getSnapshot,
  };
}
