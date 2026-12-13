// ---
// title: frontend/src/app/rules/page.tsx
// description: '버전 관리 고객사 정산 규칙 이력 조회, 신규 버전 생성 및 실시간 복식부기 미리보기 시뮬레이터 페이지'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 고객사별 상이한 영업일 마감 시각, 플랫폼 중개수수료, 구간 누진 로열티, 부가가치세 쿠폰 처리
//   정책을 코드 배포 없이 버전 스냅샷으로 등록하고 발효 전 분개 결과를 시뮬레이션해야 한다.
// [동작] /api/v1/rules로 버전 이력을 불러오고, TENANT_ADMIN 권한에서는 신규 규칙 버전 생성 폼으로
//   POST /api/v1/rules를 호출하며, 우측 시뮬레이터가 POST /api/v1/rules/preview 결과를 차변·대변 표로 출력한다.
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 배포 규칙 미리보기·버전 생성 검증으로 확인한다.
// [한계] 계정과목 매핑 코드(AccountCodeMapping)는 최신 규칙 스냅샷의 한국 표준 기본값을 그대로 승계한다.

"use client";

import { FormEvent, useCallback, useEffect, useState } from "react";
import { Calculator, CheckCircle2, Lock, Plus, Sparkles } from "lucide-react";
import {
  apiClient,
  RuleSnapshot,
  SettlementCalculationResult,
  SettlementRuleSpec,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { cn, formatBps, formatKrw, formatKstDateTime } from "@/lib/format";

export default function RulesPage() {
  const { session, canWrite, notify } = useAuth();
  const [rules, setRules] = useState<RuleSnapshot[]>([]);
  const [showCreate, setShowCreate] = useState(false);

  // Preview inputs
  const [platform, setPlatform] = useState("BAEMIN_SIM");
  const [grossAmount, setGrossAmount] = useState(32000);
  const [deliveryFee, setDeliveryFee] = useState(3000);
  const [sharedCoupon, setSharedCoupon] = useState(2000);
  const [mtdSales, setMtdSales] = useState(29990000);
  const [preview, setPreview] = useState<SettlementCalculationResult | null>(null);
  const [previewing, setPreviewing] = useState(false);

  // New Rule Version form state
  const [cutoffHour, setCutoffHour] = useState(4);
  const [baeminBps, setBaeminBps] = useState(680);
  const [coupangBps, setCoupangBps] = useState(980);
  const [royaltyType, setRoyaltyType] =
    useState<SettlementRuleSpec["royaltyPolicy"]["type"]>("TIERED_PROGRESSIVE");
  const [flatRateBps, setFlatRateBps] = useState(300);
  const [fixedPerOrder, setFixedPerOrder] = useState(500);
  const [vatTreatment, setVatTreatment] =
    useState<SettlementRuleSpec["couponPolicy"]["vatTreatment"]>("REDUCE_SUPPLY");
  const [roundingMode, setRoundingMode] = useState<SettlementRuleSpec["roundingMode"]>("HALF_UP");
  const [creating, setCreating] = useState(false);

  const loadRules = useCallback(async () => {
    if (!session) return;
    try {
      const list = await apiClient.listRules(session.accessToken);
      setRules(list);
      if (list[0]) {
        const latest = list[0].ruleSpec;
        setCutoffHour(latest.businessDayCutoffHour);
        setBaeminBps(latest.platformCommissionBps.BAEMIN_SIM ?? 680);
        setCoupangBps(latest.platformCommissionBps.COUPANG_EATS_SIM ?? 980);
        setRoyaltyType(latest.royaltyPolicy.type);
        setFlatRateBps(latest.royaltyPolicy.flatRateBps || 300);
        setFixedPerOrder(latest.royaltyPolicy.fixedFeePerOrderKrw || 500);
        setVatTreatment(latest.couponPolicy.vatTreatment);
        setRoundingMode(latest.roundingMode);
      }
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "정산 규칙 조회에 실패했습니다.");
    }
  }, [session, notify]);

  useEffect(() => {
    void loadRules();
  }, [loadRules]);

  async function runPreview() {
    if (!session) return;
    setPreviewing(true);
    try {
      const res = await apiClient.previewSettlement(session.accessToken, {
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
        monthToDateSalesKrw: mtdSales,
      });
      setPreview(res);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "미리보기 계산에 실패했습니다.");
    } finally {
      setPreviewing(false);
    }
  }

  async function handleCreateVersion(e: FormEvent) {
    e.preventDefault();
    if (!session || !canWrite) return;
    setCreating(true);
    try {
      const baseAccounts = rules[0]?.ruleSpec.accounts ?? {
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

      const spec: SettlementRuleSpec = {
        businessDayCutoffHour: cutoffHour,
        platformCommissionBps: {
          BAEMIN_SIM: baeminBps,
          COUPANG_EATS_SIM: coupangBps,
        },
        includeDeliveryFeeInCommissionBase: false,
        couponPolicy: {
          hqShareBps: 5000,
          storeShareBps: 5000,
          platformShareBps: 0,
          vatTreatment,
        },
        royaltyPolicy: {
          type: royaltyType,
          flatRateBps: royaltyType === "FLAT_RATE" ? flatRateBps : 0,
          fixedFeePerOrderKrw: royaltyType === "FIXED_PER_ORDER" ? fixedPerOrder : 0,
          excludeDeliveryFee: true,
          tiers:
            royaltyType === "TIERED_PROGRESSIVE"
              ? [{ upToMonthlySalesKrw: 30_000_000, rateBps: 300 }]
              : [],
          topTierRateBps: royaltyType === "TIERED_PROGRESSIVE" ? 400 : 0,
        },
        roundingMode,
        voucherGrouping: "PER_ORDER",
        accounts: baseAccounts,
      };

      const created = await apiClient.createRuleVersion(
        session.accessToken,
        new Date().toISOString(),
        spec
      );
      notify("success", `신규 정산 규칙 v${created.version}이(가) 즉시 발효되었습니다.`);
      setShowCreate(false);
      await loadRules();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "규칙 버전 생성에 실패했습니다.");
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="space-y-6">
      <div className="grid grid-cols-1 xl:grid-cols-12 gap-6">
        {/* Left: Rule Version History + New Version Creator */}
        <section className="xl:col-span-6 space-y-4">
          <div className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs">
            <div className="flex items-center justify-between mb-4">
              <div>
                <h2 className="text-sm font-bold text-slate-900">고객사 정산 규칙 스냅샷 이력</h2>
                <p className="text-xs text-slate-500 mt-0.5">
                  모든 규칙 변경은 불변 버전(JSONB)으로 누적되어 과거 주문 재계산·역분개 정합성을 보장합니다.
                </p>
              </div>
              <button
                type="button"
                disabled={!canWrite}
                onClick={() => setShowCreate((v) => !v)}
                className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer shrink-0"
              >
                {canWrite ? <Plus className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
                신규 버전
              </button>
            </div>

            {showCreate && canWrite && (
              <form
                onSubmit={handleCreateVersion}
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
                    <span className="font-semibold text-slate-700">로열티 전략</span>
                    <select
                      value={royaltyType}
                      onChange={(e) =>
                        setRoyaltyType(e.target.value as SettlementRuleSpec["royaltyPolicy"]["type"])
                      }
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
                      onChange={(e) =>
                        setVatTreatment(e.target.value as SettlementRuleSpec["couponPolicy"]["vatTreatment"])
                      }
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
                    onClick={() => setShowCreate(false)}
                    className="rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-semibold text-slate-600 cursor-pointer"
                  >
                    취소
                  </button>
                  <button
                    type="submit"
                    disabled={creating}
                    className="rounded-lg bg-indigo-600 px-4 py-1.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-60 cursor-pointer"
                  >
                    {creating ? "저장 중..." : "버전 저장 및 발효"}
                  </button>
                </div>
              </form>
            )}

            <div className="space-y-3">
              {rules.map((r, idx) => (
                <div
                  key={r.id}
                  className={cn(
                    "rounded-xl border p-4 transition",
                    idx === 0 ? "border-indigo-200 bg-indigo-50/30" : "border-slate-200/80 bg-white"
                  )}
                >
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-2">
                      <span className="font-mono text-sm font-bold text-slate-900">v{r.version}</span>
                      {idx === 0 && (
                        <span className="rounded-full bg-indigo-600 px-2 py-0.5 text-[10px] font-bold text-white">
                          ACTIVE
                        </span>
                      )}
                    </div>
                    <span className="text-[11px] font-mono text-slate-500">
                      발효 {formatKstDateTime(r.effectiveFrom)}
                    </span>
                  </div>
                  <div className="mt-3 grid grid-cols-2 sm:grid-cols-4 gap-2 text-[11px]">
                    <div className="rounded-lg bg-white border border-slate-100 p-2">
                      <p className="text-slate-400">배민 / 쿠팡</p>
                      <p className="font-semibold text-slate-800 tabular-nums mt-0.5">
                        {formatBps(r.ruleSpec.platformCommissionBps.BAEMIN_SIM ?? 0)} /{" "}
                        {formatBps(r.ruleSpec.platformCommissionBps.COUPANG_EATS_SIM ?? 0)}
                      </p>
                    </div>
                    <div className="rounded-lg bg-white border border-slate-100 p-2">
                      <p className="text-slate-400">영업일 마감</p>
                      <p className="font-semibold text-slate-800 mt-0.5">
                        익일 {r.ruleSpec.businessDayCutoffHour}시
                      </p>
                    </div>
                    <div className="rounded-lg bg-white border border-slate-100 p-2">
                      <p className="text-slate-400">로열티</p>
                      <p className="font-semibold text-slate-800 mt-0.5 truncate">
                        {r.ruleSpec.royaltyPolicy.type}
                      </p>
                    </div>
                    <div className="rounded-lg bg-white border border-slate-100 p-2">
                      <p className="text-slate-400">부가세 · 절사</p>
                      <p className="font-semibold text-slate-800 mt-0.5 truncate">
                        {r.ruleSpec.roundingMode}
                      </p>
                    </div>
                  </div>
                </div>
              ))}
            </div>
          </div>
        </section>

        {/* Right: Interactive Preview Simulator */}
        <section className="xl:col-span-6 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-5">
          <div className="flex items-center gap-2">
            <Calculator className="h-4 w-4 text-indigo-600" />
            <div>
              <h2 className="text-sm font-bold text-slate-900">실시간 정산 · 복식부기 분개 시뮬레이터</h2>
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
                onChange={(e) => setPlatform(e.target.value)}
                className="w-full rounded-xl border border-slate-200 px-3 py-2 bg-slate-50/50"
              >
                <option value="BAEMIN_SIM">BAEMIN_SIM</option>
                <option value="COUPANG_EATS_SIM">COUPANG_EATS_SIM</option>
              </select>
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">음식 매출 (원)</span>
              <input
                type="number"
                value={grossAmount}
                onChange={(e) => setGrossAmount(Number(e.target.value))}
                className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
              />
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">고객 배달비 (원)</span>
              <input
                type="number"
                value={deliveryFee}
                onChange={(e) => setDeliveryFee(Number(e.target.value))}
                className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
              />
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">공동 프로모션 쿠폰</span>
              <input
                type="number"
                value={sharedCoupon}
                onChange={(e) => setSharedCoupon(Number(e.target.value))}
                className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
              />
            </label>
            <label className="space-y-1 col-span-2">
              <span className="font-semibold text-slate-600">당월 누적 매출 (구간 누진 경계 테스트)</span>
              <input
                type="number"
                value={mtdSales}
                onChange={(e) => setMtdSales(Number(e.target.value))}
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
      </div>
    </div>
  );
}
