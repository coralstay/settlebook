// ---
// title: frontend/src/components/admin/use-compliance-audit.ts
// description: '보안 감사 요약·불변 로그·월간 B2B 사용량 미터링 조회와 점검 서명·내보내기·오프보딩 명령을 캡슐화하는 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] ComplianceAuditTab의 5종 비동기 상태·Abort 취소·중복 제출 방지 로직을 피처 훅으로 분리해
//   UI 컴포넌트를 읽기 쉬운 선언적 조합으로 축소한다.
// [동작] useAsyncResource로 감사 요약·필터링된 감사 로그·월간 사용량 미터링을 병렬 조회하고,
//   useAsyncAction으로 월간 점검 기록·CSV/JSON 이식성 내보내기·오프보딩을 안전하게 실행한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 브라우저 Blob 다운로드는 DOM 환경에서만 동작한다.

"use client";

import { useState } from "react";
import { apiClient } from "@/api/client";
import type {
  SecurityAuditLogView,
  SecurityAuditSummaryView,
  TenantOffboardingReceiptView,
  TenantUsageMeterView,
} from "@/api/types";
import { useAsyncAction } from "@/hooks/use-async-action";
import { useAsyncResource } from "@/hooks/use-async-resource";

interface ComplianceBundle {
  readonly summary: SecurityAuditSummaryView;
  readonly logs: SecurityAuditLogView[];
  readonly usageMeter: TenantUsageMeterView | null;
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

export function useComplianceAudit(
  accessToken: string,
  onNotify: (kind: "success" | "error" | "info", message: string) => void
) {
  const [category, setCategory] = useState<string>("");
  const [offboardReceipt, setOffboardReceipt] = useState<TenantOffboardingReceiptView | null>(null);

  const resource = useAsyncResource<ComplianceBundle>({
    enabled: Boolean(accessToken),
    queryKey: `${accessToken}|${category}`,
    load: async (signal) => {
      const [summary, logs, usageMeter] = await Promise.all([
        apiClient.summarizeSecurityAuditLogs(accessToken, {}, signal),
        apiClient.listSecurityAuditLogs(
          accessToken,
          { ...(category ? { category } : {}), limit: 100 },
          signal
        ),
        apiClient.getTenantUsageMeter(accessToken, undefined, signal).catch(() => null),
      ]);
      return { summary, logs, usageMeter };
    },
    fallbackError: "보안 감사 로그 조회에 실패했습니다.",
    onError: (msg) => onNotify("error", msg),
  });

  const recordInspectionAction = useAsyncAction(
    async (inspectionPeriod: string, reviewerNote: string) => {
      await apiClient.recordMonthlyAuditInspection(accessToken, {
        inspectionPeriod: inspectionPeriod.trim(),
        ...(reviewerNote.trim() ? { reviewerNote: reviewerNote.trim() } : {}),
      });
      onNotify("success", `${inspectionPeriod} 월간 접속기록 점검 증적을 불변 감사 로그에 기록했습니다.`);
      resource.reload();
      return true;
    },
    { fallbackError: "월간 점검 기록에 실패했습니다.", onError: (msg) => onNotify("error", msg) }
  );

  const exportCsvAction = useAsyncAction(
    async () => {
      const csv = await apiClient.exportSecurityAuditLogsCsv(accessToken, {
        ...(category ? { category } : {}),
        limit: 500,
      });
      triggerBrowserDownload("settlebook-security-audit-logs.csv", csv, "text/csv;charset=utf-8");
      onNotify("success", "보안 감사 로그 CSV를 내려받았습니다.");
      resource.reload();
    },
    { fallbackError: "감사 로그 CSV 다운로드에 실패했습니다.", onError: (msg) => onNotify("error", msg) }
  );

  const exportBundleAction = useAsyncAction(
    async () => {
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
      resource.reload();
    },
    { fallbackError: "테넌트 이식성 번들 다운로드에 실패했습니다.", onError: (msg) => onNotify("error", msg) }
  );

  const offboardAction = useAsyncAction(
    async (confirmationPhrase: string, anonymizeUserPii: boolean, reason: string) => {
      const receipt = await apiClient.offboardTenant(accessToken, {
        confirmationPhrase: confirmationPhrase.trim(),
        anonymizeUserPii,
        ...(reason.trim() ? { reason: reason.trim() } : {}),
      });
      setOffboardReceipt(receipt);
      onNotify("info", `테넌트 ${receipt.tenantCode} 오프보딩(ARCHIVED)을 완료했습니다.`);
      return true;
    },
    { fallbackError: "테넌트 오프보딩 처리에 실패했습니다.", onError: (msg) => onNotify("error", msg) }
  );

  return {
    summary: resource.data?.summary ?? null,
    logs: resource.data?.logs ?? [],
    usageMeter: resource.data?.usageMeter ?? null,
    isLoading: resource.isLoading,
    category,
    setCategory,
    offboardReceipt,
    recordingInspection: recordInspectionAction.isRunning,
    exportingCsv: exportCsvAction.isRunning,
    exportingBundle: exportBundleAction.isRunning,
    offboarding: offboardAction.isRunning,
    recordInspection: recordInspectionAction.run,
    exportAuditCsv: exportCsvAction.run,
    exportTenantBundle: exportBundleAction.run,
    offboardTenant: offboardAction.run,
  };
}
