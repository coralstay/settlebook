// ---
// title: frontend/src/components/common/snapshot-refresh-control.tsx
// description: '정산 화면 공통 수동 조회 스냅샷 기준 시각(Asia/Seoul) 표시 및 동기 뮤텍스·로딩 완료 후 3초 쿨다운 새로고침 제어 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 정산·원장·대사·전표 데이터는 백그라운드 자동 폴링이 아닌 조회 시점 스냅샷이며,
//   열린 금융 조회가 L6 PostgreSQL로 직행하므로 동일 틱 연타와 느린 응답 직후 재연타를 모두 차단해야 한다.
// [동작] lastFetchedAt ISO 문자열을 YYYY-MM-DD HH:mm:ss(Asia/Seoul)로 표시하고, 수동 조회 스냅샷 배지와
//   동기 Ref 뮤텍스·로딩 중 일시 정지 후 완료 시점부터 3초 쿨다운이 적용된 명시적 새로고침 버튼을 렌더링한다.
// [확인] src/components/common/snapshot-refresh-control.test.tsx 및 e2e/settlement-snapshot-refresh.spec.ts로 검증한다.
// [한계] 자동 주기 폴링이나 서버 푸시 구독은 의도적으로 포함하지 않는다.

"use client";

import { useEffect, useRef, useState } from "react";
import { Clock, RefreshCw } from "lucide-react";
import { cn, formatKstDateTime } from "@/lib/format";

const DEFAULT_REFRESH_COOLDOWN_MILLIS = 3_000;

export interface SnapshotRefreshControlProps {
  readonly lastFetchedAt: string | null;
  readonly loading: boolean;
  readonly onRefresh: () => void;
  readonly trackId?: string;
  readonly buttonVariant?: "primary" | "secondary";
  readonly cooldownMillis?: number;
}

function useRefreshCooldown(loading: boolean, cooldownMillis: number) {
  const cooldownSeconds = Math.ceil(Math.max(0, cooldownMillis) / 1_000);
  const [remainingSeconds, setRemainingSeconds] = useState(0);
  const [pendingAfterLoad, setPendingAfterLoad] = useState(false);
  const [previousLoading, setPreviousLoading] = useState(loading);
  const clickGuardRef = useRef(false);

  if (previousLoading !== loading) {
    setPreviousLoading(loading);
    if (previousLoading && !loading && pendingAfterLoad) {
      setPendingAfterLoad(false);
      setRemainingSeconds(cooldownSeconds);
    }
  }

  useEffect(() => {
    if (loading || remainingSeconds <= 0) {
      return;
    }
    const timerId = window.setTimeout(() => {
      const nextSeconds = Math.max(0, remainingSeconds - 1);
      setRemainingSeconds(nextSeconds);
      if (nextSeconds === 0) {
        clickGuardRef.current = false;
        setPendingAfterLoad(false);
      }
    }, 1_000);
    return () => window.clearTimeout(timerId);
  }, [loading, remainingSeconds]);

  function tryBeginRefresh(): boolean {
    if (loading || remainingSeconds > 0 || clickGuardRef.current) {
      return false;
    }
    if (cooldownSeconds > 0) {
      clickGuardRef.current = true;
      setPendingAfterLoad(true);
      setRemainingSeconds(cooldownSeconds);
    }
    return true;
  }

  return { remainingSeconds, tryBeginRefresh };
}

function resolveRefreshButtonLabel(loading: boolean, remainingSeconds: number): string {
  if (remainingSeconds > 0 && !loading) {
    return `새로고침 (${remainingSeconds}s)`;
  }
  return "새로고침";
}

function resolveButtonStyleClass(buttonVariant: "primary" | "secondary"): string {
  return buttonVariant === "primary"
    ? "bg-indigo-600 text-white hover:bg-indigo-700"
    : "border border-slate-200 bg-white text-slate-700 hover:bg-slate-50";
}

export function SnapshotRefreshControl({
  lastFetchedAt,
  loading,
  onRefresh,
  trackId,
  buttonVariant = "secondary",
  cooldownMillis = DEFAULT_REFRESH_COOLDOWN_MILLIS,
}: SnapshotRefreshControlProps) {
  const { remainingSeconds, tryBeginRefresh } = useRefreshCooldown(loading, cooldownMillis);
  const formattedTimestamp = lastFetchedAt ? formatKstDateTime(lastFetchedAt) : "조회 대기";
  const isDisabled = loading || remainingSeconds > 0;
  const buttonStyleClass = resolveButtonStyleClass(buttonVariant);
  const buttonLabel = resolveRefreshButtonLabel(loading, remainingSeconds);

  function handleRefreshClick() {
    if (!tryBeginRefresh()) {
      return;
    }
    onRefresh();
  }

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
        <Clock aria-hidden="true" className="h-3 w-3 text-slate-400" />
        <span>조회 기준</span>
        <time dateTime={lastFetchedAt ?? undefined} data-testid="snapshot-fetched-at">
          {formattedTimestamp}
        </time>
      </span>
      <button
        type="button"
        aria-label="새로고침"
        aria-busy={loading}
        title={buttonLabel}
        data-track-id={trackId}
        onClick={handleRefreshClick}
        disabled={isDisabled}
        className={cn(
          "inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold disabled:opacity-60 disabled:cursor-not-allowed transition cursor-pointer",
          buttonStyleClass
        )}
      >
        <RefreshCw aria-hidden="true" className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
        {buttonLabel}
      </button>
    </div>
  );
}
