// ---
// title: frontend/src/features/simulator/components/custom-webhook-form.tsx
// description: '배달 플랫폼·점포·이벤트 유형·금액·중복 횟수를 지정해 HMAC-SHA256 서명 웹훅을 발송하는 폼 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] simulator/page.tsx에서 커스텀 웹훅 입력 폼 상태를 독립 컴포넌트로 분리해 페이지의 책임을 단순화한다.
// [동작] 입력값으로 WebhookDispatchParams를 구성해 상위 onDispatch 콜백을 호출한다.
// [확인] src/app/labs/simulator/page.test.tsx 및 e2e/operations.spec.ts로 검증한다.
// [한계] 데모 가맹점(CK-GANGNAM·CK-HONGDAE) 선택지를 기본 제공한다.

"use client";

import { useState } from "react";
import { Send } from "lucide-react";
import type { SimPlatform, WebhookDispatchParams } from "@/features/simulator/hooks/use-simulator-deck";

interface CustomWebhookFormProps {
  readonly canWrite: boolean;
  readonly sending: boolean;
  readonly onDispatch: (params: WebhookDispatchParams) => Promise<void>;
}

export function CustomWebhookForm({ canWrite, sending, onDispatch }: CustomWebhookFormProps) {
  const [platform, setPlatform] = useState<SimPlatform>("BAEMIN_SIM");
  const [storeCode, setStoreCode] = useState("CK-GANGNAM");
  const [eventType, setEventType] = useState<"ORDER_COMPLETED" | "ORDER_CANCELLED">("ORDER_COMPLETED");
  const [orderId, setOrderId] = useState("");
  const [grossAmount, setGrossAmount] = useState(32000);
  const [duplicateCount, setDuplicateCount] = useState(1);

  return (
    <section className="xl:col-span-7 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
      <div className="flex items-center gap-2">
        <Send className="h-4 w-4 text-indigo-600" />
        <h2 className="text-sm font-bold text-slate-900">커스텀 서명 웹훅 발송기</h2>
      </div>

      <div className="grid grid-cols-2 sm:grid-cols-3 gap-3 text-xs">
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">배달 플랫폼</span>
          <select
            value={platform}
            onChange={(event) => setPlatform(event.target.value as SimPlatform)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2"
          >
            <option value="BAEMIN_SIM">BAEMIN_SIM</option>
            <option value="COUPANG_EATS_SIM">COUPANG_EATS_SIM</option>
            <option value="YOGIYO_SIM">YOGIYO_SIM</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">대상 가맹점</span>
          <select
            value={storeCode}
            onChange={(event) => setStoreCode(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2"
          >
            <option value="CK-GANGNAM">CK-GANGNAM (강남직영점)</option>
            <option value="CK-HONGDAE">CK-HONGDAE (홍대점)</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">이벤트 유형</span>
          <select
            value={eventType}
            onChange={(event) =>
              setEventType(event.target.value as "ORDER_COMPLETED" | "ORDER_CANCELLED")
            }
            className="w-full rounded-xl border border-slate-200 px-3 py-2"
          >
            <option value="ORDER_COMPLETED">ORDER_COMPLETED</option>
            <option value="ORDER_CANCELLED">ORDER_CANCELLED</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">음식 금액 (원)</span>
          <input
            type="number"
            min={1000}
            value={grossAmount}
            onChange={(event) => setGrossAmount(Number(event.target.value))}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">중복 발송 횟수</span>
          <input
            type="number"
            min={1}
            max={5}
            value={duplicateCount}
            onChange={(event) => setDuplicateCount(Number(event.target.value))}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">주문 번호 (비우면 자동)</span>
          <input
            type="text"
            placeholder="ORD-..."
            value={orderId}
            onChange={(event) => setOrderId(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
          />
        </label>
      </div>

      <button
        type="button"
        disabled={!canWrite || sending}
        onClick={() =>
          void onDispatch({
            title: `${platform} 커스텀 ${eventType}`,
            platformCode: platform,
            store: storeCode,
            type: eventType,
            targetOrderId: orderId,
            amount: grossAmount,
            dups: duplicateCount,
          })
        }
        className="inline-flex items-center gap-2 rounded-xl bg-indigo-600 px-4 py-2.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
      >
        <Send className="h-3.5 w-3.5" />
        {sending ? "전송 중..." : "HMAC-SHA256 서명 웹훅 발송"}
      </button>
    </section>
  );
}
