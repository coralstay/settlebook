// ---
// title: frontend/src/features/simulator/hooks/use-simulator-deck.ts
// description: '배달앱 웹훅 발송·직전 주문 기억·회계 ERP 장애 주입 상태와 응답 로그를 관리하는 시뮬레이터 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 시뮬레이터 페이지에서 비동기 상태 조회·HMAC 웹훅 발송·카오스 주입·순번 로그 누적 로직을 분리해
//   페이지 컴포넌트를 선언적 레이아웃 조합에 집중시킨다.
// [동작] useAsyncResource로 /sim/chaos 초기 상태를 로드하고, useAsyncAction으로 서명 웹훅 발송과
//   외부 ERP 장애 모드 전환을 중복 클릭 없이 실행한다.
// [확인] src/app/labs/simulator/page.test.tsx 및 e2e/operations.spec.ts로 검증한다.
// [한계] 데모 프랜차이즈(CHICKEN_KING) 개발 비밀키 기준으로 시뮬레이터 요청을 구성한다.

"use client";

import { useRef, useState } from "react";
import { apiClient, type ChaosSnapshot, type DispatchResult } from "@/api/client";
import { useAuth } from "@/features/auth";
import { useAsyncAction } from "@/hooks/use-async-action";
import { useAsyncResource } from "@/hooks/use-async-resource";
import type { DeliveryPlatformCode } from "@/lib/delivery-platforms";

export type SimPlatform = DeliveryPlatformCode;

const PLATFORM_ORDER_PREFIX: Record<SimPlatform, string> = {
  BAEMIN_SIM: "BM",
  COUPANG_EATS_SIM: "CE",
  YOGIYO_SIM: "YG",
};

const PLATFORM_DEMO_SECRET: Record<SimPlatform, string> = {
  BAEMIN_SIM: "dev-baemin-hmac-secret",
  COUPANG_EATS_SIM: "dev-coupang-hmac-secret",
  YOGIYO_SIM: "dev-yogiyo-hmac-secret",
};

export interface SimulatorLogEntry {
  readonly id: string;
  readonly at: string;
  readonly title: string;
  readonly result: DispatchResult;
}

export interface LastOrderSnapshot {
  readonly platform: SimPlatform;
  readonly store: string;
  readonly orderId: string;
  readonly amount: number;
}

export interface WebhookDispatchParams {
  readonly title: string;
  readonly platformCode: SimPlatform;
  readonly store: string;
  readonly type: "ORDER_COMPLETED" | "ORDER_CANCELLED";
  readonly targetOrderId?: string;
  readonly amount: number;
  readonly dups: number;
}

export function useSimulatorDeck() {
  const { session, canWrite, hasFeature, notify } = useAuth();
  const canExecuteSimulator = canWrite && hasFeature("chaos_simulator");
  const [lastOrder, setLastOrder] = useState<LastOrderSnapshot | null>(null);
  const [logs, setLogs] = useState<SimulatorLogEntry[]>([]);
  const logSeqRef = useRef(0);

  const chaosResource = useAsyncResource<ChaosSnapshot>({
    enabled: true,
    queryKey: "simulator-chaos",
    load: () => apiClient.getChaosState(),
    fallbackError: "시뮬레이터 상태 조회에 실패했습니다.",
    onError: (errorMessage) => notify("error", errorMessage),
  });

  const sendWebhookAction = useAsyncAction(
    async (params: WebhookDispatchParams) => {
      const safeDuplicateCount = Math.max(1, Math.min(5, Math.round(params.dups || 1)));
      const timestampMillis = Date.now();
      const requestedOrderId = params.targetOrderId?.trim() ?? "";
      const resolvedOrderId =
        requestedOrderId !== ""
          ? requestedOrderId
          : `ORD-${PLATFORM_ORDER_PREFIX[params.platformCode]}-${timestampMillis}`;

      const dispatchResult = await apiClient.dispatchSimulatedWebhook(
        {
          platformCode: params.platformCode,
          tenantCode: "CHICKEN_KING",
          webhookSecret: PLATFORM_DEMO_SECRET[params.platformCode],
          storeCode: params.store,
          eventId: `evt-${timestampMillis}-${crypto.randomUUID().slice(0, 8)}`,
          orderId: resolvedOrderId,
          eventType: params.type,
          orderedAt: new Date().toISOString(),
          grossAmountKrw: Math.round(params.amount),
          deliveryFeeKrw: 3000,
          platformCouponKrw: 1000,
          hqCouponKrw: 500,
          storeCouponKrw: 500,
          sharedPromoCouponKrw: 1000,
          vatExemptKrw: 0,
          duplicateCount: safeDuplicateCount,
        },
        session?.accessToken
      );

      if (params.type === "ORDER_COMPLETED") {
        setLastOrder({
          platform: params.platformCode,
          store: params.store,
          orderId: resolvedOrderId,
          amount: Math.round(params.amount),
        });
      }
      const kstTime = new Date().toLocaleTimeString("ko-KR", { timeZone: "Asia/Seoul" });
      logSeqRef.current += 1;
      const logId = `${logSeqRef.current}-${resolvedOrderId}`;
      setLogs((previousLogs) => [
        { id: logId, at: kstTime, title: params.title, result: dispatchResult },
        ...previousLogs.slice(0, 7),
      ]);
      notify("success", `${params.title} 완료 (HTTP ${dispatchResult.statusCodes.join(", ")})`);
    },
    { fallbackError: "웹훅 발송에 실패했습니다.", onError: (errorMessage) => notify("error", errorMessage) }
  );

  const applyChaosAction = useAsyncAction(
    async (mode: ChaosSnapshot["erpFailureMode"], latencyMs: number) => {
      const updated = await apiClient.setChaosState(
        mode,
        mode === "NONE" ? 0 : -1,
        latencyMs,
        session?.accessToken
      );
      chaosResource.mutate(() => updated);
      notify(mode === "NONE" ? "success" : "info", `외부 회계 ERP 시뮬레이터 모드: ${updated.erpFailureMode}`);
    },
    { fallbackError: "장애 모드 변경에 실패했습니다.", onError: (errorMessage) => notify("error", errorMessage) }
  );

  function sendWebhook(params: WebhookDispatchParams): Promise<void> {
    if (!canExecuteSimulator) {
      notify("error", "시뮬레이터 웹훅 발송은 관리자 권한과 chaos_simulator 기능 권한이 필요합니다.");
      return Promise.resolve();
    }
    if (!Number.isFinite(params.amount) || params.amount < 1000) {
      notify("error", "음식 금액은 1,000원 이상의 정수여야 합니다.");
      return Promise.resolve();
    }
    return sendWebhookAction.run(params).then(() => undefined);
  }

  function applyChaos(mode: ChaosSnapshot["erpFailureMode"], latencyMs = 0): Promise<void> {
    if (!canExecuteSimulator) {
      notify("error", "장애 주입 제어는 관리자 권한과 chaos_simulator 기능 권한이 필요합니다.");
      return Promise.resolve();
    }
    return applyChaosAction.run(mode, latencyMs).then(() => undefined);
  }

  return {
    canWrite: canExecuteSimulator,
    chaos: chaosResource.data,
    lastOrder,
    logs,
    sending: sendWebhookAction.isRunning,
    updatingChaos: applyChaosAction.isRunning,
    sendWebhook,
    applyChaos,
  };
}
