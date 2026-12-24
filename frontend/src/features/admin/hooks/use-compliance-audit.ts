// ---
// title: frontend/src/features/admin/hooks/use-compliance-audit.ts
// description: '보안 감사 요약·불변 로그·월간 B2B 사용량 미터링 조회와 점검 서명·내보내기·오프보딩 명령을 캡슐화하는 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] ComplianceAuditTab의 비동기 상태·내보내기 다운로드·오프보딩 명령을 캡슐화하고
//   공통 CSV 다운로드(triggerCsvDownload)를 재사용해 중복과 순환 복잡도를 낮춘다.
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
import { triggerCsvDownload } from "@/lib/csv-download";

interface ComplianceBundle {
  readonly summary: SecurityAuditSummaryView;
  readonly logs: SecurityAuditLogView[];
  readonly usageMeter: TenantUsageMeterView | null;
}

function triggerJsonDownload(filename: string, payload: unknown) {
  const blob = new Blob([JSON.stringify(payload, null, 2)], { type: "application/json;charset=utf-8" });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  URL.revokeObjectURL(url);
}

function buildCategoryFilter(category: string, limit: number) {
  return category ? { category, limit } : { limit };
}

function unwrapComplianceBundle(bundle: ComplianceBundle | null) {
  if (bundle === null) {
    return {
      summary: null,
      logs: [] as SecurityAuditLogView[],
      usageMeter: null,
    };
  }
  return bundle;
}

export function useComplianceAudit(
  accessToken: string,
  onNotify: (kind: "success" | "error" | "info", message: string) => void
) {
  const [category, setCategory] = useState<string>("");
  const [offboardReceipt, setOffboardReceipt] = useState<TenantOffboardingReceiptView | null>(null);
  const onError = (message: string) => onNotify("error", message);

  const resource = useAsyncResource<ComplianceBundle>({
    enabled: Boolean(accessToken),
    queryKey: `${accessToken}|${category}`,
    load: async (signal) => {
      const [summary, logs, usageMeter] = await Promise.all([
        apiClient.summarizeSecurityAuditLogs(accessToken, {}, signal),
        apiClient.listSecurityAuditLogs(accessToken, buildCategoryFilter(category, 100), signal),
        apiClient.getTenantUsageMeter(accessToken, undefined, signal).catch(() => null),
      ]);
      return { summary, logs, usageMeter };
    },
    fallbackError: "보안 감사 로그 조회에 실패했습니다.",
    onError,
  });

  const recordInspectionAction = useAsyncAction(
    async (inspectionPeriod: string, reviewerNote: string) => {
      const trimmedNote = reviewerNote.trim();
      await apiClient.recordMonthlyAuditInspection(accessToken, {
        inspectionPeriod: inspectionPeriod.trim(),
        ...(trimmedNote ? { reviewerNote: trimmedNote } : {}),
      });
      onNotify("success", `${inspectionPeriod} 월간 접속기록 점검 증적을 불변 감사 로그에 기록했습니다.`);
      resource.reload();
      return true;
    },
    { fallbackError: "월간 점검 기록에 실패했습니다.", onError }
  );

  const exportCsvAction = useAsyncAction(
    async () => {
      const csv = await apiClient.exportSecurityAuditLogsCsv(
        accessToken,
        buildCategoryFilter(category, 500)
      );
      triggerCsvDownload("settlebook-security-audit-logs.csv", csv);
      onNotify("success", "보안 감사 로그 CSV를 내려받았습니다.");
      resource.reload();
    },
    { fallbackError: "감사 로그 CSV 다운로드에 실패했습니다.", onError }
  );

  const exportBundleAction = useAsyncAction(
    async () => {
      const bundle = await apiClient.exportTenantComplianceBundle(accessToken);
      triggerJsonDownload(`settlebook-tenant-export-${bundle.tenantCode}.json`, bundle);
      onNotify(
        "success",
        `테넌트 이식성 번들(${bundle.dataResidencyRegion}, 원장 ${bundle.recordCounts.ledgerEntryCount}건)을 내려받았습니다.`
      );
      resource.reload();
    },
    { fallbackError: "테넌트 이식성 번들 다운로드에 실패했습니다.", onError }
  );

  const offboardAction = useAsyncAction(
    async (confirmationPhrase: string, anonymizeUserPii: boolean, reason: string) => {
      const trimmedReason = reason.trim();
      const receipt = await apiClient.offboardTenant(accessToken, {
        confirmationPhrase: confirmationPhrase.trim(),
        anonymizeUserPii,
        ...(trimmedReason ? { reason: trimmedReason } : {}),
      });
      setOffboardReceipt(receipt);
      onNotify("info", `테넌트 ${receipt.tenantCode} 오프보딩(ARCHIVED)을 완료했습니다.`);
      return true;
    },
    { fallbackError: "테넌트 오프보딩 처리에 실패했습니다.", onError }
  );

  const bundleView = unwrapComplianceBundle(resource.data);

  return {
    ...bundleView,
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
