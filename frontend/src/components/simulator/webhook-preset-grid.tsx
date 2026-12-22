// ---
// title: frontend/src/components/simulator/webhook-preset-grid.tsx
// description: '배민·쿠팡이츠·요기요 정상 주문, 3회 중복 멱등성, 직전 주문 취소 역분개 원클릭 시나리오 프리셋 그리드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 시뮬레이터 상단 5종 원클릭 프리셋 버튼을 순수 프레젠테이션 컴포넌트로 분리해 페이지 가독성을 높인다.
// [동작] 각 프리셋 클릭 시 표준 WebhookDispatchParams를 구성해 onDispatch 콜백으로 전달한다.
// [확인] src/app/simulator/page.test.tsx 및 e2e/operations.spec.ts로 검증한다.
// [한계] 직전 주문 취소 버튼은 완료 주문을 최소 1회 발송한 뒤에만 활성화된다.

"use client";

import { Copy, RotateCcw, Zap } from "lucide-react";
import type { LastOrderSnapshot, WebhookDispatchParams } from "@/components/simulator/use-simulator-deck";

interface WebhookPresetGridProps {
  readonly canWrite: boolean;
  readonly sending: boolean;
  readonly lastOrder: LastOrderSnapshot | null;
  readonly onDispatch: (params: WebhookDispatchParams) => Promise<void>;
}

export function WebhookPresetGrid({
  canWrite,
  sending,
  lastOrder,
  onDispatch,
}: WebhookPresetGridProps) {
  return (
    <section className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-5 gap-3">
      <button
        type="button"
        disabled={!canWrite || sending}
        onClick={() =>
          void onDispatch({
            title: "배민 정상 주문 완료 (중첩 camelCase)",
            platformCode: "BAEMIN_SIM",
            store: "CK-GANGNAM",
            type: "ORDER_COMPLETED",
            amount: 32000,
            dups: 1,
          })
        }
        className="text-left rounded-2xl border border-slate-200 bg-white hover:border-indigo-300 hover:bg-indigo-50/40 p-4 shadow-xs transition cursor-pointer"
      >
        <Zap className="h-4 w-4 text-indigo-600 mb-2" />
        <p className="text-xs font-bold text-slate-900">배민 정상 주문 발송</p>
        <p className="text-[11px] text-slate-500 mt-1">강남직영점 32,000원 · 중첩 camelCase HMAC</p>
      </button>

      <button
        type="button"
        disabled={!canWrite || sending}
        onClick={() =>
          void onDispatch({
            title: "쿠팡이츠 정상 주문 완료 (평면 snake_case)",
            platformCode: "COUPANG_EATS_SIM",
            store: "CK-HONGDAE",
            type: "ORDER_COMPLETED",
            amount: 27000,
            dups: 1,
          })
        }
        className="text-left rounded-2xl border border-slate-200 bg-white hover:border-emerald-300 hover:bg-emerald-50/40 disabled:opacity-50 p-4 shadow-xs transition cursor-pointer"
      >
        <Zap className="h-4 w-4 text-emerald-600 mb-2" />
        <p className="text-xs font-bold text-slate-900">쿠팡이츠 주문 발송</p>
        <p className="text-[11px] text-slate-500 mt-1">홍대점 27,000원 · 평면 snake_case HMAC</p>
      </button>

      <button
        type="button"
        disabled={!canWrite || sending}
        onClick={() =>
          void onDispatch({
            title: "요기요 정상 주문 완료 (봉투형 meta/shop/order)",
            platformCode: "YOGIYO_SIM",
            store: "CK-GANGNAM",
            type: "ORDER_COMPLETED",
            amount: 29000,
            dups: 1,
          })
        }
        className="text-left rounded-2xl border border-slate-200 bg-white hover:border-rose-300 hover:bg-rose-50/40 disabled:opacity-50 p-4 shadow-xs transition cursor-pointer"
      >
        <Zap className="h-4 w-4 text-rose-600 mb-2" />
        <p className="text-xs font-bold text-slate-900">요기요 주문 발송</p>
        <p className="text-[11px] text-slate-500 mt-1">강남직영점 29,000원 · 봉투형 meta/shop/order HMAC</p>
      </button>

      <button
        type="button"
        disabled={!canWrite || sending}
        onClick={() =>
          void onDispatch({
            title: "3회 중복 웹훅 멱등성 테스트",
            platformCode: "BAEMIN_SIM",
            store: "CK-GANGNAM",
            type: "ORDER_COMPLETED",
            amount: 35000,
            dups: 3,
          })
        }
        className="text-left rounded-2xl border border-slate-200 bg-white hover:border-indigo-300 hover:bg-indigo-50/40 disabled:opacity-50 p-4 shadow-xs transition cursor-pointer"
      >
        <Copy className="h-4 w-4 text-indigo-600 mb-2" />
        <p className="text-xs font-bold text-slate-900">3회 중복 웹훅 멱등 검증</p>
        <p className="text-[11px] text-slate-500 mt-1">동일 eventId 3회 연속 발송 → 1건 처리 + 2건 무시</p>
      </button>

      <button
        type="button"
        disabled={!canWrite || sending || !lastOrder}
        onClick={() =>
          lastOrder &&
          void onDispatch({
            title: `직전 주문 취소 역분개 (${lastOrder.orderId})`,
            platformCode: lastOrder.platform,
            store: lastOrder.store,
            type: "ORDER_CANCELLED",
            targetOrderId: lastOrder.orderId,
            amount: lastOrder.amount,
            dups: 1,
          })
        }
        className="text-left rounded-2xl border border-slate-200 bg-white hover:border-rose-300 hover:bg-rose-50/40 disabled:opacity-50 p-4 shadow-xs transition cursor-pointer"
      >
        <RotateCcw className="h-4 w-4 text-rose-600 mb-2" />
        <p className="text-xs font-bold text-slate-900">직전 주문 취소 역분개</p>
        <p className="text-[11px] text-slate-500 mt-1 truncate">
          {lastOrder ? `대상: ${lastOrder.orderId}` : "먼저 완료 주문을 1건 발송하세요"}
        </p>
      </button>
    </section>
  );
}
