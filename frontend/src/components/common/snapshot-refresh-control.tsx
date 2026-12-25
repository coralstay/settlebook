// ---
// title: frontend/src/components/common/snapshot-refresh-control.tsx
// description: '정산 화면 공통 수동 조회 스냅샷 기준 시각(Asia/Seoul) 표시 및 명시적 새로고침 제어 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 정산·원장·대사·전표 데이터는 백그라운드 자동 폴링이나 실시간 스트림이 아닌 조회 시점 스냅샷이므로,
//   운영자가 현재 화면의 기준 시각(Asia/Seoul)을 명확히 확인하고 원할 때 수동으로 재조회할 수 있어야 한다.
// [동작] lastFetchedAt ISO 문자열을 YYYY-MM-DD HH:mm:ss(Asia/Seoul)로 표시하고, 수동 조회 스냅샷 배지와
//   로딩 중 비활성화되는 명시적 새로고침 버튼을 렌더링한다.
// [확인] src/components/common/snapshot-refresh-control.test.tsx 및 e2e/settlement-snapshot-refresh.spec.ts로 검증한다.
// [한계] 자동 주기 폴링이나 서버 푸시 구독은 의도적으로 포함하지 않는다.

"use client";

import { Clock, RefreshCw } from "lucide-react";
import { cn, formatKstDateTime } from "@/lib/format";

export interface SnapshotRefreshControlProps {
  readonly lastFetchedAt: string | null;
  readonly loading: boolean;
  readonly onRefresh: () => void;
  readonly trackId?: string;
  readonly buttonVariant?: "primary" | "secondary";
}

export function SnapshotRefreshControl({
  lastFetchedAt,
  loading,
  onRefresh,
  trackId,
  buttonVariant = "secondary",
}: SnapshotRefreshControlProps) {
  const formattedTimestamp = lastFetchedAt ? formatKstDateTime(lastFetchedAt) : "조회 대기";
  const buttonStyleClass =
    buttonVariant === "primary"
      ? "bg-indigo-600 text-white hover:bg-indigo-700"
      : "border border-slate-200 bg-white text-slate-700 hover:bg-slate-50";

  return (
    <div
      data-testid="snapshot-refresh-control"
      className="inline-flex flex-wrap items-center gap-2 text-xs"
    >
      <span
        data-testid="snapshot-manual-badge"
        className="inline-flex items-center rounded-full border border-slate-200 bg-slate-100 px-2.5 py-1 text-[10px] font-semibold text-slate-600"
      >
        수동 조회 스냅샷
      </span>
      <span className="inline-flex items-center gap-1 text-[11px] text-slate-500 font-mono tabular-nums">
        <Clock className="h-3 w-3 text-slate-400" />
        <span>조회 기준</span>
        <time dateTime={lastFetchedAt ?? undefined} data-testid="snapshot-fetched-at">
          {formattedTimestamp}
        </time>
      </span>
      <button
        type="button"
        data-track-id={trackId}
        onClick={onRefresh}
        disabled={loading}
        className={cn(
          "inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold disabled:opacity-60 transition cursor-pointer",
          buttonStyleClass
        )}
      >
        <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
        새로고침
      </button>
    </div>
  );
}
