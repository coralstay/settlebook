// ---
// title: frontend/src/features/rules/components/settlement-preview-simulator.tsx
// description: '순수 정산 엔진으로 가상 주문의 차변·대변 복식부기 분개를 미리 계산하는 시뮬레이터 패널'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 규칙 페이지에서 미리보기 입력 상태와 분개 결과 표를 독립 컴포넌트로 분리해 가독성을 높인다.
// [동작] 플랫폼·매출·배달비·공동 쿠폰·당월 누적 매출을 입력받아 /api/v1/rules/preview 결과를 요약 카드와 차대변 표로 출력한다.
// [확인] npm run build(Next.js 프로덕션 빌드)로 검증한다. Vitest 회귀 테스트 src/app/rules/page.test.tsx도 실행한다.
// [한계] 백엔드에 저장된 최신 발효 규칙 기준으로만 미리보기를 실행한다.

"use client";

import { useState } from "react";
import { Calculator, CheckCircle2, Sparkles } from "lucide-react";
import { apiClient, type SettlementCalculationResult } from "@/api/client";
import { DELIVERY_PLATFORM_CODES } from "@/lib/delivery-platforms";
import { toErrorMessage } from "@/lib/errors";
import { cn, formatKrw } from "@/lib/format";

interface SettlementPreviewSimulatorProps {
  accessToken: string;
  onError: (message: string) => void;
}

export function SettlementPreviewSimulator({ accessToken, onError }: SettlementPreviewSimulatorProps) {
  const [platform, setPlatform] = useState("BAEMIN_SIM");
  const [grossAmount, setGrossAmount] = useState(32000);
  const [deliveryFee, setDeliveryFee] = useState(3000);
  const [sharedCoupon, setSharedCoupon] = useState(2000);
  const [monthToDateSalesKrw, setMonthToDateSalesKrw] = useState(29990000);
  const [preview, setPreview] = useState<SettlementCalculationResult | null>(null);
  const [previewing, setPreviewing] = useState(false);

  async function runPreview() {
    setPreviewing(true);
    try {
      const calculationResult = await apiClient.previewSettlement(accessToken, {
        platformCode: platform,
        externalOrderId: `PREVIEW-${Date.now()}`,
        orderedAt: new Date().toISOString(),
        grossAmountKrw: grossAmount,
        deliveryFeeKrw: deliveryFee,
        platformCouponKrw: 1000,
        hqCouponKrw: 0,
        storeCouponKrw: 0,
        sharedPromoCouponKrw: sharedCoupon,
        vatExemptKrw: 0,
        monthToDateSalesKrw,
      });
      setPreview(calculationResult);
    } catch (error) {
      onError(toErrorMessage(error, "미리보기 계산에 실패했습니다."));
    } finally {
      setPreviewing(false);
    }
  }

  return (
    <section className="xl:col-span-6 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-5">
      <div className="flex items-center gap-2">
        <Calculator className="h-4 w-4 text-indigo-600" />
        <div>
          <h2 className="text-sm font-bold text-slate-900">정산 규칙 · 복식부기 분개 미리보기 시뮬레이터</h2>
          <p className="text-xs text-slate-500">
            순수 함수형 정산 엔진(SettlementCalculationEngine)으로 차변·대변 전표를 즉시 미리봅니다.
          </p>
        </div>
      </div>

      <div className="grid grid-cols-2 sm:grid-cols-3 gap-3 text-xs">
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">배달 플랫폼</span>
          <select
            value={platform}
            onChange={(event) => setPlatform(event.target.value)}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 bg-slate-50/50"
          >
            {DELIVERY_PLATFORM_CODES.map((platformCode) => (
              <option key={platformCode} value={platformCode}>
                {platformCode}
              </option>
            ))}
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">음식 매출 (원)</span>
          <input
            type="number"
            value={grossAmount}
            onChange={(event) => setGrossAmount(Number(event.target.value))}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">고객 배달비 (원)</span>
          <input
            type="number"
            value={deliveryFee}
            onChange={(event) => setDeliveryFee(Number(event.target.value))}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-600">공동 프로모션 쿠폰</span>
          <input
            type="number"
            value={sharedCoupon}
            onChange={(event) => setSharedCoupon(Number(event.target.value))}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
          />
        </label>
        <label className="space-y-1 col-span-2">
          <span className="font-semibold text-slate-600">당월 누적 매출 (구간 누진 경계 테스트)</span>
          <input
            type="number"
            value={monthToDateSalesKrw}
            onChange={(event) => setMonthToDateSalesKrw(Number(event.target.value))}
            className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
          />
        </label>
      </div>

      <button
        type="button"
        onClick={() => void runPreview()}
        disabled={previewing}
        className="w-full inline-flex items-center justify-center gap-2 rounded-xl bg-slate-900 px-4 py-2.5 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-60 transition cursor-pointer"
      >
        <Sparkles className="h-3.5 w-3.5 text-indigo-300" />
        {previewing ? "계산 중..." : "복식부기 분개 미리보기 계산"}
      </button>

      {preview && (
        <div className="space-y-4 pt-2 border-t border-slate-100">
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5 text-xs">
            <div className="rounded-xl bg-slate-50 p-3">
              <p className="text-[11px] text-slate-500">적용 규칙</p>
              <p className="font-bold text-slate-900 mt-0.5">v{preview.ruleVersion}</p>
            </div>
            <div className="rounded-xl bg-slate-50 p-3">
              <p className="text-[11px] text-slate-500">중개수수료</p>
              <p className="font-bold text-slate-900 tabular-nums mt-0.5">{formatKrw(preview.platformFeeKrw)}</p>
            </div>
            <div className="rounded-xl bg-slate-50 p-3">
              <p className="text-[11px] text-slate-500">로열티</p>
              <p className="font-bold text-slate-900 tabular-nums mt-0.5">{formatKrw(preview.royaltyFeeKrw)}</p>
            </div>
            <div className="rounded-xl bg-emerald-50 p-3">
              <p className="text-[11px] text-emerald-700">가맹점 순정산</p>
              <p className="font-bold text-emerald-800 tabular-nums mt-0.5">
                {formatKrw(preview.netStoreSettlementKrw)}
              </p>
            </div>
          </div>

          <div className="rounded-xl border border-slate-200 overflow-hidden">
            <div className="bg-slate-50 px-4 py-2.5 flex items-center justify-between text-xs border-b border-slate-200">
              <span className="font-bold text-slate-800">자동 생성 분개 전표</span>
              <span className="inline-flex items-center gap-1 font-semibold text-emerald-700 tabular-nums">
                <CheckCircle2 className="h-3.5 w-3.5" />
                차변 {formatKrw(preview.ledgerDraft.totalDebitKrw)} = 대변{" "}
                {formatKrw(preview.ledgerDraft.totalCreditKrw)}
              </span>
            </div>
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-slate-100 text-[11px] text-slate-500">
                  <th className="py-2 px-4">구분</th>
                  <th className="py-2 px-4">계정과목</th>
                  <th className="py-2 px-4 text-right">금액</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {preview.ledgerDraft.lines.map((line) => (
                  <tr key={line.lineNo}>
                    <td className="py-2.5 px-4">
                      <span
                        className={cn(
                          "inline-flex rounded-md px-2 py-0.5 text-[10px] font-bold",
                          line.entrySide === "DEBIT"
                            ? "bg-indigo-50 text-indigo-700"
                            : "bg-emerald-50 text-emerald-700"
                        )}
                      >
                        {line.entrySide === "DEBIT" ? "차변" : "대변"}
                      </span>
                    </td>
                    <td className="py-2.5 px-4">
                      <span className="font-mono text-slate-400 mr-1.5">{line.accountCode}</span>
                      <span className="font-medium text-slate-800">{line.accountName}</span>
                    </td>
                    <td className="py-2.5 px-4 text-right tabular-nums font-semibold text-slate-900">
                      {formatKrw(line.amountKrw)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </section>
  );
}
