// ---
// title: frontend/src/features/admin/components/stores-tab.tsx
// description: '운영 관리 콘솔(/admin) 매장 등록 및 상태 전환 탭 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 647줄 단일 관리자 페이지에서 매장 등록 폼과 목록 상태 전환 로직을 독립 컴포넌트로 분리해
//   사람이 읽고 타이핑하기 쉬운 단일 책임 구조(굿 코드 배드 코드 8장)로 정리한다.
// [동작] 매장 목록과 생성·상태 전환 콜백을 받아 신규 매장 등록 폼과 매장 상태 테이블을 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 매장 삭제 대신 ACTIVE·INACTIVE·CLOSED 상태 전이만 지원한다.

"use client";

import { SubmitEvent, useState } from "react";
import type { AdminStoreView } from "@/api/types";
import { cn } from "@/lib/format";

interface StoresTabProps {
  stores: AdminStoreView[];
  onCreateStore: (payload: { storeCode: string; name: string; businessRegistrationNo: string }) => Promise<void>;
  onToggleStoreStatus: (store: AdminStoreView, nextStatus: "ACTIVE" | "INACTIVE" | "CLOSED") => Promise<void>;
}

export function StoresTab({ stores, onCreateStore, onToggleStoreStatus }: StoresTabProps) {
  const [storeCode, setStoreCode] = useState("");
  const [storeName, setStoreName] = useState("");
  const [businessRegistrationNumber, setBusinessRegistrationNumber] = useState("");
  const [saving, setSaving] = useState(false);

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (saving) return;
    setSaving(true);
    try {
      await onCreateStore({
        storeCode: storeCode.trim(),
        name: storeName.trim(),
        businessRegistrationNo: businessRegistrationNumber.trim(),
      });
      setStoreCode("");
      setStoreName("");
      setBusinessRegistrationNumber("");
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="space-y-6">
      <form
        onSubmit={(event) => void handleSubmit(event)}
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4"
      >
        <h2 className="text-sm font-bold text-slate-900">신규 매장 등록</h2>
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 text-xs">
          <label className="space-y-1">
            <span className="font-semibold text-slate-700">매장 코드</span>
            <input
              type="text"
              required
              placeholder="CK-SEONGSU"
              value={storeCode}
              onChange={(event) => setStoreCode(event.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
            />
          </label>
          <label className="space-y-1">
            <span className="font-semibold text-slate-700">매장명</span>
            <input
              type="text"
              required
              placeholder="성수직영점"
              value={storeName}
              onChange={(event) => setStoreName(event.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2"
            />
          </label>
          <label className="space-y-1">
            <span className="font-semibold text-slate-700">사업자등록번호</span>
            <input
              type="text"
              required
              placeholder="123-45-67890"
              value={businessRegistrationNumber}
              onChange={(event) => setBusinessRegistrationNumber(event.target.value)}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
            />
          </label>
        </div>
        <button
          type="submit"
          disabled={saving}
          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
        >
          {saving ? "등록 중..." : "매장 등록"}
        </button>
      </form>

      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs overflow-x-auto">
        <table className="w-full text-left text-xs border-collapse">
          <thead>
            <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
              <th className="py-2 pr-3">매장 코드</th>
              <th className="py-2 pr-3">매장명</th>
              <th className="py-2 pr-3">사업자등록번호</th>
              <th className="py-2 pr-3">상태</th>
              <th className="py-2 text-right">상태 전환</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {stores.map((store) => (
              <tr key={store.id}>
                <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{store.storeCode}</td>
                <td className="py-3 pr-3 font-medium text-slate-900">{store.name}</td>
                <td className="py-3 pr-3 font-mono text-slate-600">{store.businessRegistrationNo}</td>
                <td className="py-3 pr-3">
                  <span
                    className={cn(
                      "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                      store.status === "ACTIVE" && "bg-emerald-100 text-emerald-700",
                      store.status === "INACTIVE" && "bg-amber-100 text-amber-800",
                      store.status === "CLOSED" && "bg-rose-100 text-rose-700"
                    )}
                  >
                    {store.status}
                  </span>
                </td>
                <td className="py-3 text-right space-x-1.5">
                  {store.status !== "ACTIVE" && (
                    <button
                      type="button"
                      onClick={() => void onToggleStoreStatus(store, "ACTIVE")}
                      className="rounded-lg border border-emerald-200 bg-emerald-50 px-2.5 py-1 text-[11px] font-semibold text-emerald-700 hover:bg-emerald-100 cursor-pointer"
                    >
                      활성 전환
                    </button>
                  )}
                  {store.status === "ACTIVE" && (
                    <button
                      type="button"
                      onClick={() => void onToggleStoreStatus(store, "INACTIVE")}
                      className="rounded-lg border border-amber-200 bg-amber-50 px-2.5 py-1 text-[11px] font-semibold text-amber-800 hover:bg-amber-100 cursor-pointer"
                    >
                      비활성 전환
                    </button>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
    </div>
  );
}
