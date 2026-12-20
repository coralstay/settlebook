// ---
// title: frontend/src/components/rules/rule-version-create-form.tsx
// description: '신규 정산 규칙 불변 버전을 생성·즉시 발효하는 입력 폼 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-20'
// ---
// [왜] 규칙 페이지에서 신규 버전 입력 상태와 조립 로직을 분리해 페이지 가독성과 단일 책임을 지킨다.
// [동작] 최신 규칙 값을 초기값으로 받아 마감 시각·배민/쿠팡/요기요 수수료·로열티·부가세·절사·전표 묶음 전략(PER_ORDER/DAILY_STORE_BATCH)을
//   편집하고 제출 시 SettlementRuleSpec을 구성해 전달한다.
// [확인] npm run build(Next.js 프로덕션 빌드)로 검증한다.
// [한계] 계정과목 코드는 최신 규칙 스냅샷 또는 한국 표준 기본값을 그대로 승계한다.

"use client";

import { SubmitEvent, useState } from "react";
import type { AccountCodeMapping, SettlementRuleSpec } from "@/api/client";

const KOREAN_STANDARD_ACCOUNTS: AccountCodeMapping = {
  platformReceivable: "1080",
  taxableSales: "4010",
  exemptSales: "4020",
  vatPayable: "2550",
  deliveryFeePayable: "2530",
  platformCommissionExpense: "8310",
  royaltyExpense: "8320",
  royaltyPayable: "2540",
  hqCouponExpense: "8150",
  storeCouponExpense: "8151",
};

interface RuleVersionCreateFormProps {
  latestRule?: SettlementRuleSpec | undefined;
  submitting: boolean;
  onSubmit: (spec: SettlementRuleSpec) => Promise<void>;
  onCancel: () => void;
}

export function RuleVersionCreateForm({
  latestRule,
  submitting,
  onSubmit,
  onCancel,
}: RuleVersionCreateFormProps) {
  const [cutoffHour, setCutoffHour] = useState(latestRule?.businessDayCutoffHour ?? 4);
  const [baeminBps, setBaeminBps] = useState(latestRule?.platformCommissionBps.BAEMIN_SIM ?? 680);
  const [coupangBps, setCoupangBps] = useState(latestRule?.platformCommissionBps.COUPANG_EATS_SIM ?? 980);
  const [yogiyoBps, setYogiyoBps] = useState(latestRule?.platformCommissionBps.YOGIYO_SIM ?? 1250);
  const [royaltyType, setRoyaltyType] = useState<SettlementRuleSpec["royaltyPolicy"]["type"]>(
    latestRule?.royaltyPolicy.type ?? "TIERED_PROGRESSIVE"
  );
  const [flatRateBps, setFlatRateBps] = useState(latestRule?.royaltyPolicy.flatRateBps ?? 300);
  const [fixedPerOrder, setFixedPerOrder] = useState(latestRule?.royaltyPolicy.fixedFeePerOrderKrw ?? 500);
  const [vatTreatment, setVatTreatment] = useState<SettlementRuleSpec["couponPolicy"]["vatTreatment"]>(
    latestRule?.couponPolicy.vatTreatment ?? "REDUCE_SUPPLY"
  );
  const [roundingMode, setRoundingMode] = useState<SettlementRuleSpec["roundingMode"]>(
    latestRule?.roundingMode ?? "HALF_UP"
  );
  const [voucherGrouping, setVoucherGrouping] = useState<SettlementRuleSpec["voucherGrouping"]>(
    latestRule?.voucherGrouping ?? "PER_ORDER"
  );

  async function handleSubmit(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    const existingTiers =
      latestRule?.royaltyPolicy.tiers && latestRule.royaltyPolicy.tiers.length > 0
        ? latestRule.royaltyPolicy.tiers
        : [{ upToMonthlySalesKrw: 30_000_000, rateBps: 300 }];
    const existingTopTier = latestRule?.royaltyPolicy.topTierRateBps ?? 400;
    const spec: SettlementRuleSpec = {
      businessDayCutoffHour: cutoffHour,
      platformCommissionBps: {
        ...(latestRule?.platformCommissionBps ?? {}),
        BAEMIN_SIM: baeminBps,
        COUPANG_EATS_SIM: coupangBps,
        YOGIYO_SIM: yogiyoBps,
      },
      includeDeliveryFeeInCommissionBase: latestRule?.includeDeliveryFeeInCommissionBase ?? false,
      couponPolicy: {
        hqShareBps: latestRule?.couponPolicy.hqShareBps ?? 5000,
        storeShareBps: latestRule?.couponPolicy.storeShareBps ?? 5000,
        platformShareBps: latestRule?.couponPolicy.platformShareBps ?? 0,
        vatTreatment,
      },
      royaltyPolicy: {
        type: royaltyType,
        flatRateBps: royaltyType === "FLAT_RATE" ? flatRateBps : 0,
        fixedFeePerOrderKrw: royaltyType === "FIXED_PER_ORDER" ? fixedPerOrder : 0,
        excludeDeliveryFee: latestRule?.royaltyPolicy.excludeDeliveryFee ?? true,
        tiers: royaltyType === "TIERED_PROGRESSIVE" ? existingTiers : [],
        topTierRateBps: royaltyType === "TIERED_PROGRESSIVE" ? existingTopTier : 0,
      },
      roundingMode,
      voucherGrouping,
      accounts: latestRule?.accounts ?? KOREAN_STANDARD_ACCOUNTS,
    };
    await onSubmit(spec);
  }

  return (
    <form
      onSubmit={(e) => void handleSubmit(e)}
      className="mb-5 rounded-xl border border-indigo-200 bg-indigo-50/40 p-4 space-y-3"
    >
      <p className="text-xs font-bold text-indigo-900">새 규칙 버전 즉시 발효</p>
      <div className="grid grid-cols-2 sm:grid-cols-3 gap-3 text-xs">
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">영업일 마감 (시)</span>
          <input
            type="number"
            min={0}
            max={12}
            value={cutoffHour}
            onChange={(e) => setCutoffHour(Number(e.target.value))}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">배민 수수료 (bps)</span>
          <input
            type="number"
            min={0}
            max={5000}
            value={baeminBps}
            onChange={(e) => setBaeminBps(Number(e.target.value))}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">쿠팡이츠 (bps)</span>
          <input
            type="number"
            min={0}
            max={5000}
            value={coupangBps}
            onChange={(e) => setCoupangBps(Number(e.target.value))}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">요기요 (bps)</span>
          <input
            type="number"
            min={0}
            max={5000}
            value={yogiyoBps}
            onChange={(e) => setYogiyoBps(Number(e.target.value))}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">로열티 전략</span>
          <select
            value={royaltyType}
            onChange={(e) => setRoyaltyType(e.target.value as SettlementRuleSpec["royaltyPolicy"]["type"])}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          >
            <option value="TIERED_PROGRESSIVE">구간 누진 (3%→4%)</option>
            <option value="FLAT_RATE">정률 (FLAT_RATE)</option>
            <option value="FIXED_PER_ORDER">건당 정액</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">쿠폰 부가세 처리</span>
          <select
            value={vatTreatment}
            onChange={(e) => setVatTreatment(e.target.value as SettlementRuleSpec["couponPolicy"]["vatTreatment"])}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          >
            <option value="REDUCE_SUPPLY">에누리 차감</option>
            <option value="PROMOTION_EXPENSE">판촉비 비용 처리</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">원 단위 절사</span>
          <select
            value={roundingMode}
            onChange={(e) => setRoundingMode(e.target.value as SettlementRuleSpec["roundingMode"])}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          >
            <option value="HALF_UP">반올림 (HALF_UP)</option>
            <option value="FLOOR_KRW">원 단위 절사</option>
            <option value="CEIL_KRW">원 단위 올림</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="font-semibold text-slate-700">전표 묶음 전략</span>
          <select
            value={voucherGrouping}
            onChange={(e) => setVoucherGrouping(e.target.value as SettlementRuleSpec["voucherGrouping"])}
            className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          >
            <option value="PER_ORDER">건별 발행 (PER_ORDER)</option>
            <option value="DAILY_STORE_BATCH">일별 매장 합산 (DAILY_STORE_BATCH)</option>
          </select>
        </label>
      </div>

      {royaltyType === "FLAT_RATE" && (
        <label className="block text-xs space-y-1">
          <span className="font-semibold text-slate-700">정률 로열티율 (bps, 예: 300 = 3.00%)</span>
          <input
            type="number"
            min={0}
            max={3000}
            value={flatRateBps}
            onChange={(e) => setFlatRateBps(Number(e.target.value))}
            className="w-40 rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
      )}

      {royaltyType === "FIXED_PER_ORDER" && (
        <label className="block text-xs space-y-1">
          <span className="font-semibold text-slate-700">주문 건당 정액 로열티 (원)</span>
          <input
            type="number"
            min={0}
            value={fixedPerOrder}
            onChange={(e) => setFixedPerOrder(Number(e.target.value))}
            className="w-40 rounded-lg border border-slate-200 bg-white px-2.5 py-1.5"
          />
        </label>
      )}

      <div className="flex items-center justify-end gap-2 pt-1">
        <button
          type="button"
          onClick={onCancel}
          className="rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-semibold text-slate-600 cursor-pointer"
        >
          취소
        </button>
        <button
          type="submit"
          disabled={submitting}
          className="rounded-lg bg-indigo-600 px-4 py-1.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 cursor-pointer"
        >
          {submitting ? "저장 중..." : "버전 저장 및 발효"}
        </button>
      </div>
    </form>
  );
}
