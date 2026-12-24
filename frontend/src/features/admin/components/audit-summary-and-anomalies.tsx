// ---
// title: frontend/src/features/admin/components/audit-summary-and-anomalies.tsx
// description: 'PIPA 제8조 제2항 최근 30일 보안 감사 요약 카드 4종 및 이상행위 탐지 경보 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ComplianceAuditTab에서 요약 지표 널 폴백과 이상행위 심각도 배지 분기를 분리해
//   300줄·복잡도 8 이하 경계를 유지한다.
// [동작] SecurityAuditSummaryView를 요약 메트릭 4종과 이상행위 경고 목록으로 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 최근 30일 집계 창은 백엔드 감사 요약 API 정책을 따른다.

"use client";

import { AlertTriangle } from "lucide-react";
import type { SecurityAuditSummaryView } from "@/api/types";
import { cn, formatKstDateTime } from "@/lib/format";

const ANOMALY_SEVERITY_CLASS: Readonly<Record<string, string>> = {
  CRITICAL: "bg-rose-600 text-white",
  HIGH: "bg-rose-100 text-rose-800",
  MEDIUM: "bg-amber-100 text-amber-900",
};

function buildAuditSummaryView(summary: SecurityAuditSummaryView | null) {
  if (summary === null) {
    return {
      totalEvents: 0,
      authRiskLabel: "-",
      accessRiskLabel: "-",
      lastInspectionLabel: "미점검",
      anomalies: [],
    };
  }
  return {
    totalEvents: summary.totalEvents,
    authRiskLabel: `${summary.authFailureCount} / ${summary.accountLockoutCount} / ${summary.refreshReuseCount}`,
    accessRiskLabel: `${summary.privilegeChangeCount} / ${summary.dataExportCount} / ${summary.offHoursEventCount}`,
    lastInspectionLabel: summary.lastMonthlyInspectionAt
      ? formatKstDateTime(summary.lastMonthlyInspectionAt)
      : "미점검",
    anomalies: summary.anomalies,
  };
}

export function AuditSummaryAndAnomalies({
  summary,
}: {
  readonly summary: SecurityAuditSummaryView | null;
}) {
  const view = buildAuditSummaryView(summary);

  return (
    <>
      <section className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">최근 30일 감사 이벤트</p>
          <p className="font-bold text-slate-900 tabular-nums text-base mt-1">{view.totalEvents}건</p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">인증 실패 · 계정 잠금 · 토큰 재사용</p>
          <p className="font-bold text-rose-700 tabular-nums mt-1">{view.authRiskLabel}</p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">권한 변경 · 다운로드 · 심야(22~06시)</p>
          <p className="font-bold text-indigo-700 tabular-nums mt-1">{view.accessRiskLabel}</p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">최근 월간 접속기록 점검</p>
          <p className="font-mono font-bold text-emerald-700 text-[11px] mt-1">
            {view.lastInspectionLabel}
          </p>
        </div>
      </section>

      {view.anomalies.length > 0 && (
        <section className="rounded-2xl border border-amber-200 bg-amber-50/70 p-5 space-y-2.5 text-xs">
          <h3 className="font-bold text-amber-950 flex items-center gap-1.5">
            <AlertTriangle className="h-4 w-4 text-amber-700" />
            이상행위 탐지 결과 ({view.anomalies.length}건 — 개인정보 안전성 확보조치 기준 제8조 제2항)
          </h3>
          <div className="space-y-1.5">
            {view.anomalies.map((anomaly) => {
              const badgeClass =
                ANOMALY_SEVERITY_CLASS[anomaly.severity] ?? "bg-slate-100 text-slate-700";
              return (
                <div
                  key={`${anomaly.ruleCode}-${anomaly.subject}`}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-white/90 border border-amber-200/80 px-3 py-2"
                >
                  <div className="flex items-center gap-2">
                    <span className={cn("rounded-full px-2 py-0.5 text-[10px] font-bold", badgeClass)}>
                      {anomaly.severity}
                    </span>
                    <span className="font-mono font-semibold text-slate-800">{anomaly.ruleCode}</span>
                    <span className="text-slate-600">{anomaly.description}</span>
                  </div>
                  <span className="font-mono text-[11px] text-slate-500">
                    대상: {anomaly.subject} ({anomaly.count}건)
                  </span>
                </div>
              );
            })}
          </div>
        </section>
      )}
    </>
  );
}
