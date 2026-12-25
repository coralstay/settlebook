// ---
// title: frontend/src/features/orders/components/orders-table.tsx
// description: '정규화 배달 주문 목록을 표로 렌더링하고 1:1 상세 선택을 위임하는 테이블 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] orders/page.tsx에서 주문 목록 표 렌더링 책임을 분리해 페이지 컴포넌트를 얇게 유지한다.
// [동작] OrderSummaryView 목록을 영업일·주문번호·매장·플랫폼·상태·금액 열로 렌더링하고 행 클릭 시 상세 조회를 호출한다.
// [확인] src/app/orders/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 정렬 순서는 백엔드 응답 순서를 그대로 유지한다.

"use client";

import { Receipt } from "lucide-react";
import type { OrderSummaryView } from "@/api/types";
import { OrderStatusBadge } from "@/features/orders/components/order-detail-panel";
import { cn, formatKrw, formatKstDateTime } from "@/lib/format";

interface OrdersTableProps {
  readonly orders: readonly OrderSummaryView[];
  readonly selectedOrderId: string | null;
  readonly onSelectOrder: (orderId: string) => void;
}

export function OrdersTable({ orders, selectedOrderId, onSelectOrder }: OrdersTableProps) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-5 shadow-xs">
      <div className="flex items-center justify-between mb-4">
        <div className="flex items-center gap-2">
          <Receipt className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">정규화 배달 주문 목록</h2>
        </div>
        <span className="text-xs font-semibold text-slate-500">{orders.length}건</span>
      </div>

      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
              <th className="py-2.5 pr-3">영업일</th>
              <th className="py-2.5 pr-3">외부 주문번호</th>
              <th className="py-2.5 pr-3">매장</th>
              <th className="py-2.5 pr-3">플랫폼</th>
              <th className="py-2.5 pr-3">상태</th>
              <th className="py-2.5 pr-3 text-right">총매출</th>
              <th className="py-2.5 pr-3 text-right">배달비</th>
              <th className="py-2.5 pr-3 text-right">순결제액</th>
              <th className="py-2.5">주문 시각</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-xs">
            {orders.length === 0 ? (
              <tr>
                <td colSpan={9} className="py-10 text-center text-slate-400">
                  조건에 해당하는 배달 주문이 없습니다.
                </td>
              </tr>
            ) : (
              orders.map((order) => (
                <tr
                  key={order.id}
                  onClick={() => onSelectOrder(order.id)}
                  className={cn(
                    "cursor-pointer transition",
                    selectedOrderId === order.id ? "bg-indigo-50/70" : "hover:bg-slate-50/80"
                  )}
                >
                  <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{order.businessDate}</td>
                  <td className="py-3 pr-3 font-mono font-semibold text-indigo-700">{order.externalOrderId}</td>
                  <td className="py-3 pr-3 text-slate-700">{order.storeName}</td>
                  <td className="py-3 pr-3 font-mono text-[11px] text-slate-600">{order.platformCode}</td>
                  <td className="py-3 pr-3">
                    <OrderStatusBadge status={order.orderStatus} />
                  </td>
                  <td className="py-3 pr-3 text-right tabular-nums">{formatKrw(order.grossAmountKrw)}</td>
                  <td className="py-3 pr-3 text-right tabular-nums text-slate-500">{formatKrw(order.deliveryFeeKrw)}</td>
                  <td className="py-3 pr-3 text-right tabular-nums font-bold text-slate-900">
                    {formatKrw(order.netPaymentKrw)}
                  </td>
                  <td className="py-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(order.orderedAt)}</td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </section>
  );
}
