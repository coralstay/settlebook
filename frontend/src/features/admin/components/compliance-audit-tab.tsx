// ---
// title: frontend/src/features/admin/components/compliance-audit-tab.tsx
// description: 'B2B 월간 사용량 미터링·PIPA 제8조 월간 접속기록 점검·이상행위 요약·CSV/이식성 내보내기·오프보딩 탭'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 규제 준수 탭의 요약·이상행위·감사 로그·오프보딩 영역을 독립 컴포넌트로 분리해
//   조합 컴포넌트의 복잡도를 5 이하로 낮추고 각 규제 영역의 책임을 명확히 한다.
// [동작] useComplianceAudit 훅 상태를 받아 UsageMeterCard·AuditSummaryAndAnomalies·월간 점검/내보내기·
//   ImmutableAuditLogTable·TenantOffboardingForm을 조합 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 오프보딩은 되돌릴 수 없는 ARCHIVED 전이이므로 정확한 확인 문구(OFFBOARD-<테넌트코드>) 입력이 필수이다.

"use client";

import { type SubmitEvent, useState } from "react";
import { CheckCircle2, Download, FileJson, ShieldCheck } from "lucide-react";
import { AuditSummaryAndAnomalies } from "@/features/admin/components/audit-summary-and-anomalies";
import { ImmutableAuditLogTable } from "@/features/admin/components/immutable-audit-log-table";
import { TenantOffboardingForm } from "@/features/admin/components/tenant-offboarding-form";
import { UsageMeterCard } from "@/features/admin/components/usage-meter-card";
import { useComplianceAudit } from "@/features/admin/hooks/use-compliance-audit";
import { todayKstIso } from "@/lib/format";

interface ComplianceAuditTabProps {
  readonly accessToken: string;
  readonly onNotify: (kind: "success" | "error" | "info", message: string) => void;
}

export function ComplianceAuditTab({ accessToken, onNotify }: ComplianceAuditTabProps) {
  const compliance = useComplianceAudit(accessToken, onNotify);
  const [inspectionPeriod, setInspectionPeriod] = useState(() => todayKstIso().slice(0, 7));
  const [reviewerNote, setReviewerNote] = useState("");

  async function handleRecordInspection(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const succeeded = await compliance.recordInspection(inspectionPeriod, reviewerNote);
    if (succeeded) {
      setReviewerNote("");
    }
  }

  return (
    <div className="space-y-6">
      <UsageMeterCard meter={compliance.usageMeter} />

      <AuditSummaryAndAnomalies summary={compliance.summary} />

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <form
          onSubmit={(event) => void handleRecordInspection(event)}
          className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-3 text-xs"
        >
          <h2 className="text-sm font-bold text-slate-900 flex items-center gap-1.5">
            <ShieldCheck className="h-4 w-4 text-emerald-600" />
            월간 접속기록 점검 서명 (PIPA 제8조 제2항)
          </h2>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <label className="space-y-1">
              <span className="font-semibold text-slate-700">점검 대상 월</span>
              <input
                type="text"
                required
                value={inspectionPeriod}
                onChange={(event) => setInspectionPeriod(event.target.value)}
                placeholder="2026-12"
                className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
              />
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-700">점검 소견</span>
              <input
                type="text"
                value={reviewerNote}
                onChange={(event) => setReviewerNote(event.target.value)}
                placeholder="이상행위 확인 및 조치 완료"
                className="w-full rounded-xl border border-slate-200 px-3 py-2"
              />
            </label>
          </div>
          <button
            type="submit"
            disabled={compliance.recordingInspection}
            className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-4 py-2 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50 cursor-pointer"
          >
            <CheckCircle2 className="h-3.5 w-3.5" />
            {compliance.recordingInspection ? "기록 중..." : "월간 점검 완료 서명 기록"}
          </button>
        </form>

        <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-3 text-xs">
          <h2 className="text-sm font-bold text-slate-900 flex items-center gap-1.5">
            <FileJson className="h-4 w-4 text-indigo-600" />
            클라우드컴퓨팅법 데이터 이식성 반환 · 감사 CSV 내보내기
          </h2>
          <p className="text-slate-600 leading-relaxed">
            제26조(저장 리전 공개) 및 제27조 제3항(계약 종료 시 이용자 정보 반환)에 따라 비밀번호 해시·원문 비밀키를 제외한
            고객사 전체 스냅샷 JSON과 수식 주입 방어 처리된 보안 감사 CSV를 내려받습니다.
          </p>
          <div className="flex flex-wrap gap-2 pt-1">
            <button
              type="button"
              disabled={compliance.exportingBundle}
              onClick={() => void compliance.exportTenantBundle()}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
            >
              <Download className="h-3.5 w-3.5" />
              {compliance.exportingBundle ? "생성 중..." : "테넌트 이식성 번들(JSON) 다운로드"}
            </button>
            <button
              type="button"
              disabled={compliance.exportingCsv}
              onClick={() => void compliance.exportAuditCsv()}
              className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-slate-900 px-3.5 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-50 cursor-pointer"
            >
              <Download className="h-3.5 w-3.5" />
              {compliance.exportingCsv ? "생성 중..." : "감사 로그 CSV 다운로드"}
            </button>
          </div>
        </section>
      </div>

      <ImmutableAuditLogTable
        category={compliance.category}
        isLoading={compliance.isLoading}
        logs={compliance.logs}
        onCategoryChange={compliance.setCategory}
      />

      <TenantOffboardingForm
        offboarding={compliance.offboarding}
        offboardReceipt={compliance.offboardReceipt}
        onOffboard={compliance.offboardTenant}
      />
    </div>
  );
}
