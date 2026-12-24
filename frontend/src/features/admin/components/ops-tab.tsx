// ---
// title: frontend/src/features/admin/components/ops-tab.tsx
// description: '운영 관리 콘솔(/admin) 실시간 운영 상태 지표 및 데이터 보존 정리·월별 파티션 점검 탭 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 실시간 리비전·마감 기준일·전표 적체 현황의 널 폴백 분기를 단일 뷰 모델 함수로 투영해
//   OpsTab 컴포넌트의 순환 복잡도를 낮춘다.
// [동작] OpsStatusView 카드 4종과 보존 정리 실행 버튼 및 직전 실행 결과 요약(RetentionPurgeSummary)을 표시한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 보존 정리는 임시 데이터(만료 리프레시 토큰·전송 완료 아웃박스)만 정리하며 법정 불변 원장은 건드리지 않는다.

"use client";

import { Trash2 } from "lucide-react";
import type { OpsStatusView, RetentionPurgeSummary } from "@/api/types";
import { formatKstDateTime } from "@/lib/format";

interface OpsTabProps {
  opsStatus: OpsStatusView | null;
  lastPurge: RetentionPurgeSummary | null;
  purging: boolean;
  onTriggerRetentionPurge: () => Promise<void>;
}

function buildOpsStatusDisplay(opsStatus: OpsStatusView | null) {
  if (opsStatus === null) {
    return {
      revision: "-",
      closedThroughDate: "미마감 (전체 개방)",
      activeResources: "-",
      backlogSummary: "-",
    };
  }
  return {
    revision: opsStatus.revision,
    closedThroughDate: opsStatus.accountingClosedThroughDate ?? "미마감 (전체 개방)",
    activeResources: `${opsStatus.activeStoreCount} / ${opsStatus.activeUserCount} / ${opsStatus.activeWebhookSecretCount}`,
    backlogSummary: `${opsStatus.pendingVoucherCount} · ${opsStatus.failedVoucherCount} · ${opsStatus.deadLetterVoucherCount} / ${opsStatus.pendingOutboxCount}`,
  };
}

export function OpsTab({ opsStatus, lastPurge, purging, onTriggerRetentionPurge }: OpsTabProps) {
  const statusDisplay = buildOpsStatusDisplay(opsStatus);

  return (
    <div className="space-y-6">
      <section className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">활성 리비전</p>
          <p className="font-mono font-bold text-slate-900 mt-1 truncate">{statusDisplay.revision}</p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">회계 기간 마감 기준일</p>
          <p className="font-mono font-bold text-indigo-700 mt-1">{statusDisplay.closedThroughDate}</p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">활성 매장 · 사용자 · 비밀키</p>
          <p className="font-bold text-slate-900 tabular-nums mt-1">{statusDisplay.activeResources}</p>
        </div>
        <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
          <p className="text-[11px] text-slate-500">전표 대기 · 실패 · 격리 / 아웃박스</p>
          <p className="font-bold text-slate-900 tabular-nums mt-1">{statusDisplay.backlogSummary}</p>
        </div>
      </section>

      <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-sm font-bold text-slate-900">데이터 보존 정리 · 월별 파티션 점검</h2>
            <p className="text-xs text-slate-500 mt-0.5">
              만료 리프레시 토큰(30일)·전송 완료 아웃박스(14일)·UX 텔레메트리(90일)를 제한된 배치로 정리하고 향후 월별 파티션 존재 여부를 점검합니다.
            </p>
          </div>
          <button
            type="button"
            disabled={purging}
            onClick={() => void onTriggerRetentionPurge()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-4 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-50 cursor-pointer"
          >
            <Trash2 className="h-3.5 w-3.5" />
            {purging ? "실행 중..." : "보존 정리 · 파티션 점검 실행"}
          </button>
        </div>
        {lastPurge && (
          <div className="rounded-xl bg-emerald-50 border border-emerald-200 p-4 text-xs text-emerald-900 space-y-1">
            <p className="font-bold">보존 정리 완료 ({formatKstDateTime(lastPurge.executedAt)})</p>
            <p className="tabular-nums">
              만료 토큰 {lastPurge.purgedExpiredRefreshTokens}건 · 완료 아웃박스{" "}
              {lastPurge.purgedPublishedOutboxEvents}건 · UX 텔레메트리(90일) {lastPurge.purgedUxTelemetryEvents}건 정리 · 누락 파티션{" "}
              {lastPurge.missingUpcomingPartitions.length}건 · 단계 오류 {lastPurge.stepErrors.length}건
            </p>
          </div>
        )}
      </section>
    </div>
  );
}
