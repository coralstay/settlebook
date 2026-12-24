// ---
// title: frontend/src/features/caching-lab/components/latency-budget-and-evidence.tsx
// description: '글로벌 재무 API 실측 헤더 근거·설계↔구현 10항목 검증 매트릭스·Tier 0→Tier 1 스케일아웃 임계치 패널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 브라우저 금액 캐싱 금지 근거(Stripe·PayPal·Coinbase·Wise 직접 실측 및 금융 표준)와
//   설계대로 구현되었는지 검증하는 10개 기준, 그리고 Tier 1 유료 자원 전환 시점을 명확히 제시해야 한다.
// [동작] 글로벌 금융 API 근거 표, 10항목 검증 매트릭스 표, Tier 0→Tier 1 스케일아웃 임계치 표를 렌더링한다.
// [확인] src/app/labs/caching/page.test.tsx로 검증한다.
// [한계] 실측 수치는 2026-12-24 기준 직접 프로브 및 Testcontainers 자동 검증 기준선이다.

"use client";

import { CheckCircle2, Scale, ShieldCheck, TrendingUp } from "lucide-react";
import {
  GLOBAL_FINANCIAL_API_EVIDENCE,
  SCALE_OUT_THRESHOLDS,
  VERIFICATION_MATRIX_ITEMS,
} from "@/features/caching-lab/model/caching-strategy-catalog";

export function LatencyBudgetAndEvidence() {
  return (
    <div className="space-y-5">
      <section className="rounded-2xl border border-slate-200 bg-white p-5 space-y-3" aria-label="실제 재무 API 보안 근거">
        <div className="flex items-center gap-2">
          <ShieldCheck className="h-4 w-4 text-rose-600" />
          <h3 className="text-sm font-bold text-slate-900">
            왜 금융·정산 금액 API는 브라우저·공유 캐시 no-store가 산업 표준인가? (직접 실측 + 표준 근거)
          </h3>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-slate-500">
                <th className="py-2 pr-3 font-semibold">제공자 · 표준</th>
                <th className="py-2 pr-3 font-semibold">엔드포인트 · 문서</th>
                <th className="py-2 pr-3 font-semibold">관측 헤더 · 규정</th>
                <th className="py-2 font-semibold">Settlebook 설계 반영</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {GLOBAL_FINANCIAL_API_EVIDENCE.map((row) => (
                <tr key={row.provider}>
                  <td className="py-2 pr-3 font-semibold text-slate-900 whitespace-nowrap">{row.provider}</td>
                  <td className="py-2 pr-3 font-mono text-[11px] text-indigo-700">{row.endpointOrStandard}</td>
                  <td className="py-2 pr-3 font-mono text-[11px] text-rose-800">{row.observedPolicy}</td>
                  <td className="py-2 text-slate-600">{row.designImplication}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      <section className="rounded-2xl border border-slate-200 bg-white p-5 space-y-3" aria-label="설계 대 구현 10항목 검증 매트릭스">
        <div className="flex items-center gap-2">
          <CheckCircle2 className="h-4 w-4 text-emerald-600" />
          <h3 className="text-sm font-bold text-slate-900">
            설계 ↔ 구현 10항목 자동 · 실스택 검증 매트릭스 (V1 ~ V10)
          </h3>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-slate-500">
                <th className="py-2 pr-3 font-semibold">ID</th>
                <th className="py-2 pr-3 font-semibold">설계 불변식</th>
                <th className="py-2 pr-3 font-semibold">검증 방법</th>
                <th className="py-2 font-semibold">통과 판정 기준</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {VERIFICATION_MATRIX_ITEMS.map((item) => (
                <tr key={item.checkId}>
                  <td className="py-2 pr-3 font-mono font-bold text-emerald-700">{item.checkId}</td>
                  <td className="py-2 pr-3 font-medium text-slate-900">{item.requirement}</td>
                  <td className="py-2 pr-3 text-slate-600">{item.verificationMethod}</td>
                  <td className="py-2 text-slate-700">{item.passCriterion}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      <section className="rounded-2xl border border-slate-200 bg-white p-5 space-y-3" aria-label="Tier 0에서 Tier 1 스케일아웃 임계치">
        <div className="flex items-center gap-2">
          <TrendingUp className="h-4 w-4 text-indigo-600" />
          <h3 className="text-sm font-bold text-slate-900">
            Tier 0 ($0~$10/월 무과금 가드레일) → Tier 1 스케일아웃 정량 전환 기준
          </h3>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-slate-500">
                <th className="py-2 pr-3 font-semibold">지표 · 병목</th>
                <th className="py-2 pr-3 font-semibold">Tier 0 현행 구성</th>
                <th className="py-2 pr-3 font-semibold">Tier 1 전환 임계치</th>
                <th className="py-2 font-semibold">전환 조치 (코드 변경 0줄)</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {SCALE_OUT_THRESHOLDS.map((row) => (
                <tr key={row.metric}>
                  <td className="py-2 pr-3 font-semibold text-slate-900">{row.metric}</td>
                  <td className="py-2 pr-3 text-slate-600">{row.tier0Baseline}</td>
                  <td className="py-2 pr-3 font-medium text-amber-800">{row.tier1Trigger}</td>
                  <td className="py-2 text-slate-700">{row.actionTaken}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <p className="text-[11px] text-slate-500 inline-flex items-center gap-1">
          <Scale className="h-3.5 w-3.5" />
          Tier 0 Cloud Run min_instances=0 콜드 스타트(11~18초)는 스케일 투 제로 비용 경계로 분리하며,
          Warm 인스턴스 최악 상한은 읽기 1,000 ms statement_timeout Fail-Fast(503 Retry-After: 2)로 &lt;= 2,000 ms를 물리 강제합니다.
        </p>
      </section>
    </div>
  );
}
