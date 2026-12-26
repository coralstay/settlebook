// ---
// title: frontend/src/features/reconciliation/hooks/use-external-recon.ts
// description: '2계층 외부 정본 대사(플랫폼 정산서·외부 ERP 차집합) 입력 파싱·실행·영속 이력 조회 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] ExternalReconPanel에서 JSON 파싱 검증과 비동기 API 수명 주기를 분리해
//   프레젠테이션 패널을 200줄 이하로 유지하고 순환 복잡도를 낮춘다.
// [동작] 외부 플랫폼 정산서 JSON 배열을 검증한 뒤 verifyExternalReconciliation을 호출하고
//   불변 감사 이력 목록을 갱신한다.
// [확인] src/app/reconciliation/page.test.tsx 및 npm run verify로 검증한다.
// [한계] 대용량 CSV 파일 업로드 파서는 포함하지 않으며 JSON 배열 직접 입력을 사용한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import {
  apiClient,
  type ExternalGroundTruthReport,
  type ExternalPlatformOrderItem,
  type ExternalReconciliationDiffView,
} from "@/api/client";
import { useAuth } from "@/features/auth";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";
import { toErrorMessage } from "@/lib/errors";
import { todayKstIso } from "@/lib/format";

type ParseExternalOrdersResult =
  | { readonly ok: true; readonly items: ExternalPlatformOrderItem[] }
  | { readonly ok: false; readonly errorMessage: string };

function parseExternalOrdersJson(rawJson: string): ParseExternalOrdersResult {
  let parsed: unknown;
  try {
    parsed = JSON.parse(rawJson);
  } catch {
    return { ok: false, errorMessage: "외부 플랫폼 정산서 JSON 형식이 올바르지 않습니다." };
  }
  if (!Array.isArray(parsed)) {
    return { ok: false, errorMessage: "외부 플랫폼 정산서는 JSON 배열([])이어야 합니다." };
  }
  return { ok: true, items: parsed as ExternalPlatformOrderItem[] };
}

function isCurrentMountedRequest(mounted: boolean, seq: number, latestSeq: number): boolean {
  return mounted && seq === latestSeq;
}

function formatExternalVerifyNotice(report: ExternalGroundTruthReport): {
  readonly kind: "success" | "error";
  readonly message: string;
} {
  return {
    kind: report.status === "MATCHED" ? "success" : "error",
    message: `${report.businessDate} 2계층 외부 정본 대사: ${report.status} (${report.reasonCodes.join(", ")})`,
  };
}

function canStartExternalVerify(
  token: string | null,
  canWrite: boolean,
  isVerifying: boolean
): token is string {
  return Boolean(token && canWrite && !isVerifying);
}

export function useExternalRecon() {
  const { session, canWrite, notify } = useAuth();
  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const userId = session?.userId ?? null;
  const [businessDate, setBusinessDate] = useState(todayKstIso());
  const [ordersJson, setOrdersJson] = useState("[]");
  const [latestReport, setLatestReport] = useState<ExternalGroundTruthReport | null>(null);
  const [history, setHistory] = useState<ExternalReconciliationDiffView[]>([]);
  const [loading, setLoading] = useState(false);
  const [running, setRunning] = useState(false);

  const loadSeqRef = useRef(0);
  const mountedRef = useRef(true);
  const verifyingRef = useRef(false);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      loadSeqRef.current += 1;
    };
  }, []);

  const loadHistory = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token) return;
    const seq = ++loadSeqRef.current;
    setLoading(true);
    try {
      const rows = await apiClient.listExternalReconciliations(token);
      if (isCurrentMountedRequest(mountedRef.current, seq, loadSeqRef.current)) {
        setHistory(rows);
      }
    } catch (error) {
      if (isCurrentMountedRequest(mountedRef.current, seq, loadSeqRef.current)) {
        notify("error", toErrorMessage(error, "외부 정본 대사 이력 조회에 실패했습니다."));
      }
    } finally {
      if (isCurrentMountedRequest(mountedRef.current, seq, loadSeqRef.current)) {
        setLoading(false);
      }
    }
  }, [accessTokenRef, notify]);

  useEffect(() => {
    if (!userId || !accessTokenRef.current) return;
    void loadHistory();
  }, [accessTokenRef, userId, loadHistory]);

  const handleVerify = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!canStartExternalVerify(token, canWrite, verifyingRef.current)) return;
    const parsed = parseExternalOrdersJson(ordersJson);
    if (!parsed.ok) {
      notify("error", parsed.errorMessage);
      return;
    }
    verifyingRef.current = true;
    setRunning(true);
    try {
      const report = await apiClient.verifyExternalReconciliation(token, businessDate, parsed.items);
      if (!mountedRef.current) return;
      setLatestReport(report);
      const notice = formatExternalVerifyNotice(report);
      notify(notice.kind, notice.message);
      await loadHistory();
    } catch (error) {
      if (mountedRef.current) {
        notify("error", toErrorMessage(error, "2계층 외부 정본 대사 실행에 실패했습니다."));
      }
    } finally {
      verifyingRef.current = false;
      if (mountedRef.current) setRunning(false);
    }
  }, [accessTokenRef, businessDate, canWrite, loadHistory, notify, ordersJson]);

  return {
    canWrite,
    businessDate,
    setBusinessDate,
    ordersJson,
    setOrdersJson,
    latestReport,
    history,
    loading,
    running,
    loadHistory,
    handleVerify,
  };
}
