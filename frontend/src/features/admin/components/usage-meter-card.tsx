// ---
// title: frontend/src/features/admin/components/usage-meter-card.tsx
// description: 'B2B SaaS 월간 과금·SLA 크레딧 산정 근거(주문·부분환불·전표·원장·저장 리전)를 표시하는 사용량 미터링 카드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] B2B 납품 환경에서 테넌트별 월간 주문·전표·부분환불·감사 로그량과 데이터 상주 리전을 투명하게 확인해
//   정산 SaaS 이용 요금과 서비스 수준 계약(SLA) 크레딧 산정의 객관적 근거로 제공해야 한다.
// [동작] TenantUsageMeterView를 받아 6개 계측 타일과 기간·리전 배지를 순수 프레젠테이션으로 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 월간 실시간 집계 표시 전용이며 인보이스 PDF 발행이나 결제 연동은 포함하지 않는다.

"use client";

import { Activity } from "lucide-react";
import type { TenantUsageMeterView } from "@/api/types";
import { formatKrw } from "@/lib/format";

interface UsageMeterCardProps {
  readonly meter: TenantUsageMeterView | null;
}

export function UsageMeterCard({ meter }: UsageMeterCardProps) {
  if (!meter) {
    return null;
  }

  return (
    <section
      data-testid="b2b-usage-meter-card"
      className="bg-white rounded-2xl border border-indigo-200/80 p-5 shadow-xs space-y-3 text-xs"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-sm font-bold text-slate-900 flex items-center gap-1.5">
          <Activity className="h-4 w-4 text-indigo-600" />
          B2B 월간 사용량 미터링 · 데이터 상주 리전 ({meter.billingMonth})
        </h2>
        <div className="flex flex-wrap items-center gap-1.5 font-mono text-[11px]">
          <span className="rounded-full bg-indigo-50 border border-indigo-200 px-2.5 py-0.5 font-semibold text-indigo-700">
            리전: {meter.dataResidencyRegion}
          </span>
          <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-slate-600">
            {meter.periodStart} ~ {meter.periodEnd}
          </span>
        </div>
      </div>

      <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-2.5">
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500">월간 주문 · 부분환불</p>
          <p className="font-bold text-slate-900 tabular-nums mt-0.5">
            {meter.monthlyOrderCount}건 / {meter.monthlyPartialRefundCount}건
          </p>
        </div>
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500">월간 총 매출 처리액</p>
          <p className="font-bold text-indigo-700 tabular-nums mt-0.5">
            {formatKrw(meter.monthlyGrossSalesKrw)}
          </p>
        </div>
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500">전송 전표 (SENT)</p>
          <p className="font-bold text-emerald-700 tabular-nums mt-0.5">
            {meter.monthlySentVoucherCount}건
          </p>
        </div>
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500">대기·실패 / DLQ 전표</p>
          <p className="font-bold text-amber-800 tabular-nums mt-0.5">
            {meter.monthlyPendingOrFailedVoucherCount} / {meter.monthlyDeadLetterVoucherCount}건
          </p>
        </div>
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500">불변 원장 · 감사 로그</p>
          <p className="font-bold text-slate-900 tabular-nums mt-0.5">
            {meter.monthlyLedgerEntryCount} / {meter.monthlySecurityAuditLogCount}건
          </p>
        </div>
        <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3">
          <p className="text-[11px] text-slate-500">활성 매장 · 사용자</p>
          <p className="font-bold text-slate-900 tabular-nums mt-0.5">
            {meter.activeStoreCount}개 / {meter.activeUserCount}명
          </p>
        </div>
      </div>
    </section>
  );
}
