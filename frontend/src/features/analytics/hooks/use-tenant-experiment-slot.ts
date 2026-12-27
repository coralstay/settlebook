// ---
// title: frontend/src/features/analytics/hooks/use-tenant-experiment-slot.ts
// description: '다중 화면 안전 슬롯에서 OpenFeature A/B 변형을 조회하고 2단계 노출(ASSIGNED·VIEWED)과 전환 이벤트를 자동 기록하는 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 여러 화면(/, /orders, /reconciliation)에서 테넌트 하드코딩 분기 없이 일관된 방식으로 A/B 실험 변형을
//   렌더링하고, 노출 희석을 막는 2단계 EXPERIMENT_EXPOSURE(ASSIGNED/VIEWED)를 중복 없이 기록해야 한다.
// [동작] useAuth().experimentVariant로 서버 권위 변형을 읽고, 마운트 시 세션당 1회 ASSIGNED 노출을,
//   slotRef에 연결된 IntersectionObserver 가시성 충족 시 1회 VIEWED 노출을 UxTelemetryProvider로 전송한다.
// [확인] src/features/analytics/hooks/use-tenant-experiment-slot.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] IntersectionObserver를 지원하지 않는 구형 환경에서는 ASSIGNED 노출만 기록하며 렌더링은 정상 동작한다.

"use client";

import { useCallback, useEffect, useRef } from "react";
import { useUxTelemetryActions } from "@/features/analytics/components/ux-telemetry-provider";
import { useAuth } from "@/features/auth";

export interface TenantExperimentSlotState {
  readonly experimentKey: string;
  readonly variant: string;
  readonly isTreatment: boolean;
  readonly observeVisibility: (elementNode: HTMLElement | null) => void;
  readonly trackSlotConversion: (trackId: string, trackSection: string) => void;
}

function resolveSlotExposureContext(
  session: ReturnType<typeof useAuth>["session"],
  activeTenantId: string | null,
  sessionId: string,
  experimentKey: string,
  assignedVariant: string
) {
  const effectiveTenantId = activeTenantId ?? session?.tenantId ?? null;
  return {
    exposureSessionKey: `${sessionId}:${effectiveTenantId ?? "none"}:${experimentKey}:${assignedVariant}`,
    isAuthenticatedWithTenant: Boolean(session?.accessToken && effectiveTenantId),
  };
}

export function useTenantExperimentSlot(
  experimentKey: string,
  fallbackVariant = "control"
): TenantExperimentSlotState {
  const { session, activeTenantId, experimentVariant } = useAuth();
  const telemetry = useUxTelemetryActions();
  const assignedVariant = experimentVariant(experimentKey, fallbackVariant);
  const assignedLoggedKeyRef = useRef<string | null>(null);
  const viewedLoggedKeyRef = useRef<string | null>(null);
  const observerRef = useRef<IntersectionObserver | null>(null);

  const { exposureSessionKey, isAuthenticatedWithTenant } = resolveSlotExposureContext(
    session,
    activeTenantId,
    telemetry.sessionId,
    experimentKey,
    assignedVariant
  );

  useEffect(() => {
    if (!isAuthenticatedWithTenant || !telemetry.enabled) {
      return;
    }
    if (assignedLoggedKeyRef.current === exposureSessionKey) {
      return;
    }
    assignedLoggedKeyRef.current = exposureSessionKey;
    telemetry.trackCustomEvent({
      eventType: "EXPERIMENT_EXPOSURE",
      exposureStage: "ASSIGNED",
      experimentKey,
    });
  }, [isAuthenticatedWithTenant, telemetry, experimentKey, exposureSessionKey]);

  const observeVisibility = useCallback(
    (elementNode: HTMLElement | null) => {
      if (observerRef.current) {
        observerRef.current.disconnect();
        observerRef.current = null;
      }
      if (!elementNode || !isAuthenticatedWithTenant || !telemetry.enabled) {
        return;
      }
      if (viewedLoggedKeyRef.current === exposureSessionKey) {
        return;
      }
      if (typeof IntersectionObserver === "undefined") {
        return;
      }
      const intersectionObserver = new IntersectionObserver(
        (entries) => {
          const isVisible = entries.some((entry) => entry.isIntersecting);
          if (!isVisible || viewedLoggedKeyRef.current === exposureSessionKey) {
            return;
          }
          viewedLoggedKeyRef.current = exposureSessionKey;
          telemetry.trackCustomEvent({
            eventType: "EXPERIMENT_EXPOSURE",
            exposureStage: "VIEWED",
            experimentKey,
          });
          intersectionObserver.disconnect();
        },
        { threshold: 0.25 }
      );
      intersectionObserver.observe(elementNode);
      observerRef.current = intersectionObserver;
    },
    [isAuthenticatedWithTenant, telemetry, experimentKey, exposureSessionKey]
  );

  useEffect(() => {
    return () => {
      observerRef.current?.disconnect();
    };
  }, []);

  const trackSlotConversion = useCallback(
    (trackId: string, trackSection: string) => {
      telemetry.trackCustomEvent({
        eventType: "CTA_CONVERSION",
        trackId,
        trackSection,
        elementRole: "button",
        experimentKey,
      });
    },
    [telemetry, experimentKey]
  );

  return {
    experimentKey,
    variant: assignedVariant,
    isTreatment: assignedVariant !== fallbackVariant,
    observeVisibility,
    trackSlotConversion,
  };
}
