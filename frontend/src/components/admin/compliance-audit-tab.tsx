// ---
// title: frontend/src/components/admin/compliance-audit-tab.tsx
// description: 'B2B 월간 사용량 미터링·PIPA 제8조 월간 접속기록 점검·이상행위 요약·CSV/이식성 내보내기·오프보딩 탭'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-22'
// ---
// [왜] 개인정보 보호법 제8조 제2항, 클라우드컴퓨팅법 제26~27조, B2B 월간 사용량 미터링을 한 화면에서 관리하되,
//   비동기 상태 조율(useComplianceAudit)과 미터링 카드(UsageMeterCard)를 분리해 가독성과 유지보수성을 높인다.
// [동작] useComplianceAudit 훅 상태를 받아 사용량 미터링 카드, 30일 이상행위 요약, 월간 점검 서명 폼,
//   데이터 이식성/감사 CSV 다운로드, 불변 감사 로그 테이블, 확인 문구 보호 오프보딩 폼을 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 오프보딩은 되돌릴 수 없는 ARCHIVED 전이이므로 정확한 확인 문구(OFFBOARD-<테넌트코드>) 입력이 필수이다.

"use client";

import { SubmitEvent, useState } from "react";
import { AlertTriangle, CheckCircle2, Download, FileJson, ShieldAlert, ShieldCheck } from "lucide-react";
import { UsageMeterCard } from "@/components/admin/usage-meter-card";
import { useComplianceAudit } from "@/components/admin/use-compliance-audit";
import { cn, formatKstDateTime, todayKstIso } from "@/lib/format";

interface ComplianceAuditTabProps {
  readonly accessToken: string;
  readonly onNotify: (kind: "success" | "error" | "info", message: string) => void;
}

const AUDIT_CATEGORIES = [
  "",
  "AUTH",
  "ACCESS_CONTROL",
  "SECRET_MANAGEMENT",
  "DATA_EXPORT",
  "ACCOUNTING_CONTROL",
] as const;

export function ComplianceAuditTab({ accessToken, onNotify }: ComplianceAuditTabProps) {
  const compliance = useComplianceAudit(accessToken, onNotify);
  const [inspectionPeriod, setInspectionPeriod] = useState(() => todayKstIso().slice(0, 7));
  const [reviewerNote, setReviewerNote] = useState("");
  const [offboardPhrase, setOffboardPhrase] = useState("");
  const [anonymizePii, setAnonymizePii] = useState(true);
  const [offboardReason, setOffboardReason] = useState("");

  async function handleRecordInspection(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    const ok = await compliance.recordInspection(inspectionPeriod, reviewerNote);
    if (ok) {
      setReviewerNote("");
    }
  }

  async function handleOffboard(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    const ok = await compliance.offboardTenant(offboardPhrase, anonymizePii, offboardReason);
    if (ok) {
      setOffboardPhrase("");
    }
  }

  const { summary, logs, offboardReceipt } = compliance;

  return (
    <div className="space-y-6">
      <UsageMeterCard meter={compliance.usageMeter} />

      {/* PIPA Art. 8(2) Monthly Inspection Summary Cards */}
      <section className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">최근 30일 감사 이벤트</p>
          <p className="font-bold text-slate-900 tabular-nums text-base mt-1">{summary?.totalEvents ?? 0}건</p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">인증 실패 · 계정 잠금 · 토큰 재사용</p>
          <p className="font-bold text-rose-700 tabular-nums mt-1">
            {summary ? `${summary.authFailureCount} / ${summary.accountLockoutCount} / ${summary.refreshReuseCount}` : "-"}
          </p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">권한 변경 · 다운로드 · 심야(22~06시)</p>
          <p className="font-bold text-indigo-700 tabular-nums mt-1">
            {summary ? `${summary.privilegeChangeCount} / ${summary.dataExportCount} / ${summary.offHoursEventCount}` : "-"}
          </p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">최근 월간 접속기록 점검</p>
          <p className="font-mono font-bold text-emerald-700 text-[11px] mt-1">
            {summary?.lastMonthlyInspectionAt ? formatKstDateTime(summary.lastMonthlyInspectionAt) : "미점검"}
          </p>
        </div>
      </section>

      {summary && summary.anomalies.length > 0 && (
        <section className="rounded-2xl border border-amber-200 bg-amber-50/70 p-5 space-y-2.5 text-xs">
          <h3 className="font-bold text-amber-950 flex items-center gap-1.5">
            <AlertTriangle className="h-4 w-4 text-amber-700" />
            이상행위 탐지 결과 ({summary.anomalies.length}건 — 개인정보 안전성 확보조치 기준 제8조 제2항)
          </h3>
          <div className="space-y-1.5">
            {summary.anomalies.map((anomaly) => (
              <div
                key={`${anomaly.ruleCode}-${anomaly.subject}`}
                className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-white/90 border border-amber-200/80 px-3 py-2"
              >
                <div className="flex items-center gap-2">
                  <span
                    className={cn(
                      "rounded-full px-2 py-0.5 text-[10px] font-bold",
                      anomaly.severity === "CRITICAL" && "bg-rose-600 text-white",
                      anomaly.severity === "HIGH" && "bg-rose-100 text-rose-800",
                      anomaly.severity === "MEDIUM" && "bg-amber-100 text-amber-900"
                    )}
                  >
                    {anomaly.severity}
                  </span>
                  <span className="font-mono font-semibold text-slate-800">{anomaly.ruleCode}</span>
                  <span className="text-slate-600">{anomaly.description}</span>
                </div>
                <span className="font-mono text-[11px] text-slate-500">
                  대상: {anomaly.subject} ({anomaly.count}건)
                </span>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Monthly Inspection Sign-off & Data Portability Exports */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <form
          onSubmit={(e) => void handleRecordInspection(e)}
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
                onChange={(e) => setInspectionPeriod(e.target.value)}
                placeholder="2026-12"
                className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
              />
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-700">점검 소견</span>
              <input
                type="text"
                value={reviewerNote}
                onChange={(e) => setReviewerNote(e.target.value)}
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

      {/* Immutable Security Audit Log Table */}
      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="text-sm font-bold text-slate-900">불변 보안 감사 로그 (V10 RLS · 위변조 차단)</h2>
          <label className="inline-flex items-center gap-2 text-xs">
            <span className="font-semibold text-slate-600">감사 분류</span>
            <select
              value={compliance.category}
              onChange={(e) => compliance.setCategory(e.target.value)}
              className="rounded-xl border border-slate-200 bg-white px-3 py-1.5 text-xs"
            >
              {AUDIT_CATEGORIES.map((cat) => (
                <option key={cat || "ALL"} value={cat}>
                  {cat || "전체 분류"}
                </option>
              ))}
            </select>
          </label>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs border-collapse">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2 pr-3">시각 (KST)</th>
                <th className="py-2 pr-3">분류 · 행위</th>
                <th className="py-2 pr-3">수행자 (마스킹)</th>
                <th className="py-2 pr-3">접속 IP</th>
                <th className="py-2 pr-3">결과</th>
                <th className="py-2">상세</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {compliance.isLoading && logs.length === 0 ? (
                <tr>
                  <td colSpan={6} className="py-6 text-center text-slate-400">
                    불변 감사 로그를 불러오는 중...
                  </td>
                </tr>
              ) : logs.length === 0 ? (
                <tr>
                  <td colSpan={6} className="py-6 text-center text-slate-400">
                    조회된 감사 로그가 없습니다.
                  </td>
                </tr>
              ) : (
                logs.map((row) => (
                  <tr key={row.id}>
                    <td className="py-2.5 pr-3 font-mono text-[11px] text-slate-500 whitespace-nowrap">
                      {formatKstDateTime(row.createdAt)}
                    </td>
                    <td className="py-2.5 pr-3">
                      <span className="font-mono text-[10px] text-indigo-700 font-semibold block">
                        {row.eventCategory}
                      </span>
                      <span className="font-mono text-slate-800">{row.action}</span>
                    </td>
                    <td className="py-2.5 pr-3 font-mono text-slate-700">
                      {row.actorEmailMasked} <span className="text-slate-400">({row.actorRole})</span>
                    </td>
                    <td className="py-2.5 pr-3 font-mono text-[11px] text-slate-500">{row.clientIp}</td>
                    <td className="py-2.5 pr-3">
                      <span
                        className={cn(
                          "rounded-full px-2 py-0.5 text-[10px] font-bold",
                          row.outcome === "SUCCESS" && "bg-emerald-100 text-emerald-700",
                          row.outcome === "FAILURE" && "bg-amber-100 text-amber-800",
                          (row.outcome === "LOCKED" || row.outcome === "DENIED") && "bg-rose-100 text-rose-700"
                        )}
                      >
                        {row.outcome}
                      </span>
                    </td>
                    <td className="py-2.5 font-mono text-[11px] text-slate-600 break-all">{row.detail ?? "-"}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>

      {/* Confirmed Tenant Offboarding */}
      <form
        onSubmit={(e) => void handleOffboard(e)}
        className="rounded-2xl border border-rose-200 bg-rose-50/40 p-6 space-y-3 text-xs"
      >
        <h2 className="text-sm font-bold text-rose-950 flex items-center gap-1.5">
          <ShieldAlert className="h-4 w-4 text-rose-600" />
          계약 종료 테넌트 오프보딩 · 개인정보 비식별 파기 (클라우드컴퓨팅법 제27조 · 개인정보 보호법 제21조)
        </h2>
        <p className="text-rose-900/80 leading-relaxed">
          테넌트를 ARCHIVED 상태로 전환하고 모든 사용자 로그인·활성 세션·웹훅 비밀키를 즉시 차단합니다. 상법(10년)·세법(5년)·
          권한 감사(3년) 법정 불변 원장은 관계 법령에 따라 보존됩니다.
        </p>
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <label className="space-y-1">
            <span className="font-semibold text-rose-900">확인 문구 (OFFBOARD-테넌트코드)</span>
            <input
              type="text"
              required
              value={offboardPhrase}
              onChange={(e) => setOffboardPhrase(e.target.value)}
              placeholder="OFFBOARD-CHICKEN_KING"
              className="w-full rounded-xl border border-rose-200 bg-white px-3 py-2 font-mono"
            />
          </label>
          <label className="space-y-1">
            <span className="font-semibold text-rose-900">종료 사유</span>
            <input
              type="text"
              value={offboardReason}
              onChange={(e) => setOffboardReason(e.target.value)}
              placeholder="계약 기간 만료 및 데이터 반환 완료"
              className="w-full rounded-xl border border-rose-200 bg-white px-3 py-2"
            />
          </label>
          <label className="flex items-center gap-2 pt-5 font-semibold text-rose-900">
            <input
              type="checkbox"
              checked={anonymizePii}
              onChange={(e) => setAnonymizePii(e.target.checked)}
              className="rounded border-rose-300"
            />
            사용자 이메일 비식별 파기 병행
          </label>
        </div>
        <button
          type="submit"
          disabled={compliance.offboarding}
          className="inline-flex items-center gap-1.5 rounded-xl bg-rose-700 px-4 py-2 text-xs font-semibold text-white hover:bg-rose-800 disabled:opacity-50 cursor-pointer"
        >
          {compliance.offboarding ? "오프보딩 처리 중..." : "테넌트 오프보딩 확정 실행"}
        </button>
        {offboardReceipt && (
          <div className="rounded-xl border border-rose-300 bg-white p-3 font-mono text-[11px] text-rose-950">
            오프보딩 영수증: {offboardReceipt.tenantCode} → {offboardReceipt.newTenantStatus} · 비활성 계정{" "}
            {offboardReceipt.disabledUserCount}명 · 세션 폐기 {offboardReceipt.revokedSessionCount}건 · 비밀키 비활성{" "}
            {offboardReceipt.deactivatedWebhookSecretCount}건 · 법정 보존 정책{" "}
            {offboardReceipt.preservedStatutoryRecords.length}종 유지
          </div>
        )}
      </form>
    </div>
  );
}
