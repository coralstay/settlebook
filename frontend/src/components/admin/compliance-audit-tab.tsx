// ---
// title: frontend/src/components/admin/compliance-audit-tab.tsx
// description: '개인정보 안전성 확보조치 제8조 접속기록 월간 점검·이상행위 요약·CSV 다운로드 및 클라우드컴퓨팅법 데이터 이식성 반환·오프보딩 탭'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 개인정보 보호법 제8조 제2항(월간 접속기록 점검·이상행위 탐지·증적 보관)과 클라우드컴퓨팅법 제26~27조
//   (데이터 저장 리전 고지·계약 종료 이식성 반환·오프보딩 파기)를 관리자가 콘솔에서 직접 실행·증빙할 수 있어야 한다.
// [동작] 최근 30일 이상행위 요약, 월간 점검 서명 폼, 카테고리/결과 필터링 불변 감사 로그 테이블, 감사 CSV 및
//   테넌트 이식성 JSON 다운로드, 확인 문구 보호 테넌트 오프보딩 패널을 제공한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 오프보딩은 되돌릴 수 없는 ARCHIVED 전이이므로 정확한 확인 문구(OFFBOARD-<테넌트코드>) 입력이 필수이다.

"use client";

import { SubmitEvent, useCallback, useEffect, useState } from "react";
import { AlertTriangle, CheckCircle2, Download, FileJson, ShieldAlert, ShieldCheck } from "lucide-react";
import { apiClient } from "@/api/client";
import type {
  SecurityAuditLogView,
  SecurityAuditSummaryView,
  TenantOffboardingReceiptView,
} from "@/api/types";
import { cn, formatKstDateTime } from "@/lib/format";

interface ComplianceAuditTabProps {
  accessToken: string;
  onNotify: (kind: "success" | "error" | "info", message: string) => void;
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
  const [summary, setSummary] = useState<SecurityAuditSummaryView | null>(null);
  const [logs, setLogs] = useState<SecurityAuditLogView[]>([]);
  const [category, setCategory] = useState<string>("");
  const [loading, setLoading] = useState(false);

  const [inspectionPeriod, setInspectionPeriod] = useState(() => new Date().toISOString().slice(0, 7));
  const [reviewerNote, setReviewerNote] = useState("");
  const [recordingInspection, setRecordingInspection] = useState(false);

  const [exportingCsv, setExportingCsv] = useState(false);
  const [exportingBundle, setExportingBundle] = useState(false);

  const [offboardPhrase, setOffboardPhrase] = useState("");
  const [anonymizePii, setAnonymizePii] = useState(true);
  const [offboardReason, setOffboardReason] = useState("");
  const [offboarding, setOffboarding] = useState(false);
  const [offboardReceipt, setOffboardReceipt] = useState<TenantOffboardingReceiptView | null>(null);

  const loadComplianceData = useCallback(async () => {
    setLoading(true);
    try {
      const [auditSummary, auditLogs] = await Promise.all([
        apiClient.summarizeSecurityAuditLogs(accessToken),
        apiClient.listSecurityAuditLogs(accessToken, {
          ...(category ? { category } : {}),
          limit: 100,
        }),
      ]);
      setSummary(auditSummary);
      setLogs(auditLogs);
    } catch (err) {
      onNotify("error", err instanceof Error ? err.message : "보안 감사 로그 조회에 실패했습니다.");
    } finally {
      setLoading(false);
    }
  }, [accessToken, category, onNotify]);

  useEffect(() => {
    let cancelled = false;
    const controller = new AbortController();
    void Promise.all([
      apiClient.summarizeSecurityAuditLogs(accessToken, {}, controller.signal),
      apiClient.listSecurityAuditLogs(
        accessToken,
        {
          ...(category ? { category } : {}),
          limit: 100,
        },
        controller.signal
      ),
    ])
      .then(([auditSummary, auditLogs]) => {
        if (cancelled) return;
        setSummary(auditSummary);
        setLogs(auditLogs);
      })
      .catch((err: unknown) => {
        if (cancelled || controller.signal.aborted) return;
        onNotify("error", err instanceof Error ? err.message : "보안 감사 로그 조회에 실패했습니다.");
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [accessToken, category, onNotify]);

  async function handleRecordInspection(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    if (recordingInspection) return;
    setRecordingInspection(true);
    try {
      await apiClient.recordMonthlyAuditInspection(accessToken, {
        inspectionPeriod: inspectionPeriod.trim(),
        ...(reviewerNote.trim() ? { reviewerNote: reviewerNote.trim() } : {}),
      });
      setReviewerNote("");
      onNotify("success", `${inspectionPeriod} 월간 접속기록 점검 증적을 불변 감사 로그에 기록했습니다.`);
      await loadComplianceData();
    } catch (err) {
      onNotify("error", err instanceof Error ? err.message : "월간 점검 기록에 실패했습니다.");
    } finally {
      setRecordingInspection(false);
    }
  }

  async function handleExportAuditCsv() {
    if (exportingCsv) return;
    setExportingCsv(true);
    try {
      const csv = await apiClient.exportSecurityAuditLogsCsv(accessToken, {
        ...(category ? { category } : {}),
        limit: 500,
      });
      triggerBrowserDownload("settlebook-security-audit-logs.csv", csv, "text/csv;charset=utf-8");
      onNotify("success", "보안 감사 로그 CSV를 내려받았습니다.");
      await loadComplianceData();
    } catch (err) {
      onNotify("error", err instanceof Error ? err.message : "감사 로그 CSV 다운로드에 실패했습니다.");
    } finally {
      setExportingCsv(false);
    }
  }

  async function handleExportTenantBundle() {
    if (exportingBundle) return;
    setExportingBundle(true);
    try {
      const bundle = await apiClient.exportTenantComplianceBundle(accessToken);
      triggerBrowserDownload(
        `settlebook-tenant-export-${bundle.tenantCode}.json`,
        JSON.stringify(bundle, null, 2),
        "application/json;charset=utf-8"
      );
      onNotify(
        "success",
        `테넌트 이식성 번들(${bundle.dataResidencyRegion}, 원장 ${bundle.recordCounts.ledgerEntryCount}건)을 내려받았습니다.`
      );
      await loadComplianceData();
    } catch (err) {
      onNotify("error", err instanceof Error ? err.message : "테넌트 이식성 번들 다운로드에 실패했습니다.");
    } finally {
      setExportingBundle(false);
    }
  }

  async function handleOffboard(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    if (offboarding) return;
    setOffboarding(true);
    try {
      const receipt = await apiClient.offboardTenant(accessToken, {
        confirmationPhrase: offboardPhrase.trim(),
        anonymizeUserPii: anonymizePii,
        ...(offboardReason.trim() ? { reason: offboardReason.trim() } : {}),
      });
      setOffboardReceipt(receipt);
      setOffboardPhrase("");
      onNotify("info", `테넌트 ${receipt.tenantCode} 오프보딩(ARCHIVED)을 완료했습니다.`);
    } catch (err) {
      onNotify("error", err instanceof Error ? err.message : "테넌트 오프보딩 처리에 실패했습니다.");
    } finally {
      setOffboarding(false);
    }
  }

  return (
    <div className="space-y-6">
      {/* PIPA Art. 8(2) Monthly Inspection Summary Cards */}
      <section className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">최근 30일 감사 이벤트</p>
          <p className="font-bold text-slate-900 tabular-nums text-base mt-1">{summary?.totalEvents ?? 0}건</p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">인증 실패 · 계정 잠금 · 토큰 재사용</p>
          <p className="font-bold text-rose-700 tabular-nums mt-1">
            {summary
              ? `${summary.authFailureCount} / ${summary.accountLockoutCount} / ${summary.refreshReuseCount}`
              : "-"}
          </p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">권한 변경 · 다운로드 · 심야(22~06시)</p>
          <p className="font-bold text-indigo-700 tabular-nums mt-1">
            {summary
              ? `${summary.privilegeChangeCount} / ${summary.dataExportCount} / ${summary.offHoursEventCount}`
              : "-"}
          </p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">최근 월간 접속기록 점검</p>
          <p className="font-mono font-bold text-emerald-700 text-[11px] mt-1">
            {summary?.lastMonthlyInspectionAt ? formatKstDateTime(summary.lastMonthlyInspectionAt) : "미점검"}
          </p>
        </div>
      </section>

      {/* Detected Anomalies */}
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
            disabled={recordingInspection}
            className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-4 py-2 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50 cursor-pointer"
          >
            <CheckCircle2 className="h-3.5 w-3.5" />
            {recordingInspection ? "기록 중..." : "월간 점검 완료 서명 기록"}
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
              disabled={exportingBundle}
              onClick={() => void handleExportTenantBundle()}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
            >
              <Download className="h-3.5 w-3.5" />
              {exportingBundle ? "생성 중..." : "테넌트 이식성 번들(JSON) 다운로드"}
            </button>
            <button
              type="button"
              disabled={exportingCsv}
              onClick={() => void handleExportAuditCsv()}
              className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-slate-900 px-3.5 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-50 cursor-pointer"
            >
              <Download className="h-3.5 w-3.5" />
              {exportingCsv ? "생성 중..." : "감사 로그 CSV 다운로드"}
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
              value={category}
              onChange={(e) => setCategory(e.target.value)}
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
              {loading && logs.length === 0 ? (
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

      {/* Confirmed Tenant Offboarding (Cloud Computing Act Art. 27(3)-(4), PIPA Art. 21) */}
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
          disabled={offboarding}
          className="inline-flex items-center gap-1.5 rounded-xl bg-rose-700 px-4 py-2 text-xs font-semibold text-white hover:bg-rose-800 disabled:opacity-50 cursor-pointer"
        >
          {offboarding ? "오프보딩 처리 중..." : "테넌트 오프보딩 확정 실행"}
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

function triggerBrowserDownload(filename: string, content: string, mimeType: string) {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  URL.revokeObjectURL(url);
}
