// ---
// title: frontend/src/features/orders/components/orders-filter-bar.tsx
// description: '배달 주문 다중 필터(영업일·매장·플랫폼·상태·주문번호) 검색 바 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] orders/page.tsx에서 검색 입력 폼을 분리해 주문 기능 모듈의 컴포넌트 응집도를 높인다.
// [동작] OrderFilterInputs와 StoreView 목록을 받아 필터 변경 및 주문 검색 실행을 위임한다.
// [확인] src/app/orders/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 단일 검색 결과는 백엔드 정책에 따라 최대 200건(기본 100건)을 반환한다.

"use client";

import { RefreshCw, Search } from "lucide-react";
import type { StoreView } from "@/api/types";
import type { OrderFilterInputs } from "@/features/orders/model/order-refund-helpers";
import { DELIVERY_PLATFORM_CODES } from "@/lib/delivery-platforms";

interface OrdersFilterBarProps {
  readonly filters: OrderFilterInputs;
  readonly stores: readonly StoreView[];
  readonly loading: boolean;
  readonly onFilterChange: <Key extends keyof OrderFilterInputs>(key: Key, value: OrderFilterInputs[Key]) => void;
  readonly onSearch: () => void;
}

export function OrdersFilterBar({
  filters,
  stores,
  loading,
  onFilterChange,
  onSearch,
}: OrdersFilterBarProps) {
  return (
    <section className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs space-y-3">
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-6 gap-3 items-end">
        <div>
          <label htmlFor="orders-from" className="block text-[11px] font-semibold text-slate-500 mb-1">
            시작 영업일
          </label>
          <input
            id="orders-from"
            type="date"
            value={filters.fromDate}
            onChange={(event) => onFilterChange("fromDate", event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
          />
        </div>
        <div>
          <label htmlFor="orders-to" className="block text-[11px] font-semibold text-slate-500 mb-1">
            종료 영업일
          </label>
          <input
            id="orders-to"
            type="date"
            value={filters.toDate}
            onChange={(event) => onFilterChange("toDate", event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
          />
        </div>
        <div>
          <label htmlFor="orders-store" className="block text-[11px] font-semibold text-slate-500 mb-1">
            매장
          </label>
          <select
            id="orders-store"
            value={filters.storeId}
            onChange={(event) => onFilterChange("storeId", event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
          >
            <option value="">전체 매장</option>
            {stores.map((store) => (
              <option key={store.id} value={store.id}>
                {store.name} ({store.storeCode})
              </option>
            ))}
          </select>
        </div>
        <div>
          <label htmlFor="orders-platform" className="block text-[11px] font-semibold text-slate-500 mb-1">
            플랫폼
          </label>
          <select
            id="orders-platform"
            value={filters.platformCode}
            onChange={(event) => onFilterChange("platformCode", event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
          >
            <option value="">전체 플랫폼</option>
            {DELIVERY_PLATFORM_CODES.map((platformCode) => (
              <option key={platformCode} value={platformCode}>
                {platformCode}
              </option>
            ))}
          </select>
        </div>
        <div>
          <label htmlFor="orders-status" className="block text-[11px] font-semibold text-slate-500 mb-1">
            주문 상태
          </label>
          <select
            id="orders-status"
            value={filters.statusFilter}
            onChange={(event) => onFilterChange("statusFilter", event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800 bg-white"
          >
            <option value="">전체 상태</option>
            <option value="COMPLETED">COMPLETED</option>
            <option value="PARTIALLY_CANCELLED">PARTIALLY_CANCELLED</option>
            <option value="CANCELLED">CANCELLED</option>
          </select>
        </div>
        <div>
          <label htmlFor="orders-query" className="block text-[11px] font-semibold text-slate-500 mb-1">
            외부 주문번호 검색
          </label>
          <input
            id="orders-query"
            type="text"
            placeholder="예: BM-ORD-1001"
            value={filters.queryText}
            onChange={(event) => onFilterChange("queryText", event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs text-slate-800"
          />
        </div>
      </div>
      <div className="flex items-center justify-between gap-3">
        <p className="text-[11px] text-slate-500">
          주문 행을 클릭하면 연결된 복식부기 원장·ERP 전표 1:1 명세와 부분 환불 패널이 열립니다.
        </p>
        <button
          type="button"
          onClick={onSearch}
          disabled={loading}
          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 cursor-pointer"
        >
          {loading ? <RefreshCw className="h-3.5 w-3.5 animate-spin" /> : <Search className="h-3.5 w-3.5" />}
          주문 검색
        </button>
      </div>
    </section>
  );
}
