// ---
// title: frontend/src/features/vouchers/hooks/use-vouchers-console.ts
// description: '회계 전표 조회·회로 차단기 상태 관측·일별 합산 전표 생성 및 단건/일괄 재전송 상태를 관리하는 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] vouchers/page.tsx에서 비동기 조회·요청 취소·상호 배제 실행 잠금 로직을 분리해
//   페이지 컴포넌트를 선언적 레이아웃 조합으로 유지하고 순환 복잡도를 7 이하로 제어한다.
// [동작] AbortController와 요청 순번으로 전표 목록·회로 차단기 상태를 병렬 조회하고,
//   일별 합산 생성·단건 재전송·일괄 재전송을 단일 busy 가드 아래 순차 실행한다.
// [확인] src/app/vouchers/page.test.tsx 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 백엔드 전표 조회 상한(최신 200건)을 그대로 따른다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { apiClient, type CircuitBreakerStatus, type VoucherView } from "@/api/client";
import { useAuth } from "@/features/auth";
import { toErrorMessage } from "@/lib/errors";
import { todayKstIso } from "@/lib/format";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

interface DailyBatchNotification {
  readonly kind: "success" | "info";
  readonly message: string;
}

function buildDailyBatchNotification(
  businessDate: string,
  batchesCreated: number,
  entriesConsolidated: number
): DailyBatchNotification {
  if (batchesCreated > 0) {
    return {
      kind: "success",
      message: `${businessDate} 일별 합산 전표 ${batchesCreated}건 생성 (분개 ${entriesConsolidated}건 통합)`,
    };
  }
  return {
    kind: "info",
    message: `${businessDate} 기준 합산할 미전표 원본 분개가 없습니다.`,
  };
}

function fetchVouchersAndBreaker(accessToken: string, filter: string, signal: AbortSignal) {
  const statusFilter = filter.length > 0 ? filter : undefined;
  return Promise.all([
    apiClient.listVouchers(accessToken, statusFilter, signal),
    apiClient.circuitBreakerStatus(accessToken, signal),
  ]);
}

function isCurrentVoucherRequest(
  controller: AbortController,
  sequenceNumber: number,
  latestSequenceNumber: number
): boolean {
  return !controller.signal.aborted && sequenceNumber === latestSequenceNumber;
}

export function useVouchersConsole() {
  const { session, canWrite, notify } = useAuth();
  const [filter, setFilter] = useState("");
  const [vouchers, setVouchers] = useState<VoucherView[]>([]);
  const [circuitBreaker, setCircuitBreaker] = useState<CircuitBreakerStatus | null>(null);
  const [loading, setLoading] = useState(false);
  const [lastFetchedAt, setLastFetchedAt] = useState<string | null>(null);
  const [replayingId, setReplayingId] = useState<string | null>(null);
  const [replayingBatch, setReplayingBatch] = useState(false);
  const [batchDate, setBatchDate] = useState(() => todayKstIso());
  const [generatingBatch, setGeneratingBatch] = useState(false);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const abortControllerRef = useRef<AbortController | null>(null);
  const requestSeqRef = useRef(0);
  const userId = session?.userId ?? null;

  const load = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    abortControllerRef.current?.abort();
    const controller = new AbortController();
    abortControllerRef.current = controller;
    const sequenceNumber = ++requestSeqRef.current;
    setLoading(true);
    try {
      const [voucherList, breakerStatus] = await fetchVouchersAndBreaker(
        accessToken,
        filter,
        controller.signal
      );
      if (!isCurrentVoucherRequest(controller, sequenceNumber, requestSeqRef.current)) return;
      setVouchers(voucherList);
      setCircuitBreaker(breakerStatus);
      setLastFetchedAt(new Date().toISOString());
    } catch (error) {
      if (!isCurrentVoucherRequest(controller, sequenceNumber, requestSeqRef.current)) return;
      notify("error", toErrorMessage(error, "전표 목록 조회에 실패했습니다."));
    } finally {
      if (sequenceNumber === requestSeqRef.current) {
        setLoading(false);
      }
    }
  }, [accessTokenRef, filter, notify]);

  useEffect(() => {
    if (!userId) return;
    void load();
    return () => {
      abortControllerRef.current?.abort();
    };
  }, [userId, load]);

  const replayBusy = replayingBatch || replayingId !== null || generatingBatch;

  const handleGenerateDailyBatch = useCallback(async () => {
    if (!session || !canWrite || replayBusy || !batchDate) return;
    setGeneratingBatch(true);
    try {
      const result = await apiClient.generateDailyBatchVouchers(session.accessToken, batchDate);
      const notice = buildDailyBatchNotification(
        result.businessDate,
        result.batchesCreated,
        result.entriesConsolidated
      );
      notify(notice.kind, notice.message);
      await load();
    } catch (error) {
      notify("error", toErrorMessage(error, "일별 합산 전표 생성에 실패했습니다."));
    } finally {
      setGeneratingBatch(false);
    }
  }, [batchDate, canWrite, load, notify, replayBusy, session]);

  const handleReplayOne = useCallback(
    async (voucherId: string) => {
      if (!session || !canWrite || replayBusy) return;
      setReplayingId(voucherId);
      try {
        await apiClient.replayVoucher(session.accessToken, voucherId);
        notify("success", "단건 회계 전표 재전송 요청을 완료했습니다.");
        await load();
      } catch (error) {
        notify("error", toErrorMessage(error, "단건 재전송에 실패했습니다."));
      } finally {
        setReplayingId(null);
      }
    },
    [canWrite, load, notify, replayBusy, session]
  );

  const handleReplayBatch = useCallback(async () => {
    if (!session || !canWrite || replayBusy) return;
    setReplayingBatch(true);
    try {
      const outcomes = await apiClient.replayFailedVouchers(session.accessToken);
      notify("success", `미전송·실패·보관 전표 ${outcomes.length}건 일괄 재전송을 완료했습니다.`);
      await load();
    } catch (error) {
      notify("error", toErrorMessage(error, "일괄 재전송에 실패했습니다."));
    } finally {
      setReplayingBatch(false);
    }
  }, [canWrite, load, notify, replayBusy, session]);

  return {
    canWrite,
    filter,
    setFilter,
    vouchers,
    circuitBreaker,
    loading,
    lastFetchedAt,
    replayBusy,
    replayingBatch,
    batchDate,
    setBatchDate,
    generatingBatch,
    load,
    handleGenerateDailyBatch,
    handleReplayOne,
    handleReplayBatch,
  };
}
