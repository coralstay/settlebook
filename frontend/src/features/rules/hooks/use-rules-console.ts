// ---
// title: frontend/src/features/rules/hooks/use-rules-console.ts
// description: '정산 규칙 버전 스냅샷 조회 및 신규 불변 버전 생성 상태를 관리하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] rules/page.tsx에 중복돼 있던 초기 로딩과 수동 재로딩 로직을 단일 훅으로 통합해
//   페이지 컴포넌트의 복잡도를 낮춘다.
// [동작] /api/v1/rules 조회와 신규 버전 POST 생성 후 이력 갱신·알림을 조율한다.
// [확인] src/app/rules/page.test.tsx로 검증한다.
// [한계] 신규 버전의 발효 시각은 현재 브라우저 ISO 시각(즉시 발효)으로 고정된다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { apiClient, type RuleSnapshot, type SettlementRuleSpec } from "@/api/client";
import { useAuth } from "@/features/auth";
import { toErrorMessage } from "@/lib/errors";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

function isActiveRequest(
  mountedRef: { readonly current: boolean },
  requestSequenceRef: { readonly current: number },
  requestSequence: number
): boolean {
  return mountedRef.current && requestSequence === requestSequenceRef.current;
}

export function useRulesConsole() {
  const { session, canWrite, notify } = useAuth();
  const [rules, setRules] = useState<RuleSnapshot[]>([]);
  const [loading, setLoading] = useState(false);
  const [lastFetchedAt, setLastFetchedAt] = useState<string | null>(null);
  const [showCreate, setShowCreate] = useState(false);
  const [creating, setCreating] = useState(false);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const mountedRef = useRef(true);
  const requestSequenceRef = useRef(0);
  const createInFlightRef = useRef(false);
  const principalKey = session ? `${session.userId}:${session.tenantId ?? ""}` : null;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const loadRules = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    const requestSequence = requestSequenceRef.current + 1;
    requestSequenceRef.current = requestSequence;
    setLoading(true);
    try {
      const snapshots = await apiClient.listRules(accessToken);
      if (isActiveRequest(mountedRef, requestSequenceRef, requestSequence)) {
        setRules(snapshots);
        setLastFetchedAt(new Date().toISOString());
      }
    } catch (error) {
      if (isActiveRequest(mountedRef, requestSequenceRef, requestSequence)) {
        notify("error", toErrorMessage(error, "정산 규칙 조회에 실패했습니다."));
      }
    } finally {
      if (isActiveRequest(mountedRef, requestSequenceRef, requestSequence)) {
        setLoading(false);
      }
    }
  }, [accessTokenRef, notify]);

  useEffect(() => {
    const accessToken = accessTokenRef.current;
    if (!principalKey || !accessToken) return;
    const requestSequence = requestSequenceRef.current + 1;
    requestSequenceRef.current = requestSequence;
    let cancelled = false;
    const isStillCurrent = () =>
      !cancelled && isActiveRequest(mountedRef, requestSequenceRef, requestSequence);
    void apiClient
      .listRules(accessToken)
      .then((snapshots) => {
        if (isStillCurrent()) {
          setRules(snapshots);
          setLastFetchedAt(new Date().toISOString());
        }
      })
      .catch((error: unknown) => {
        if (isStillCurrent()) {
          notify("error", toErrorMessage(error, "정산 규칙 조회에 실패했습니다."));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [accessTokenRef, principalKey, notify]);

  const resolveWritableToken = useCallback(
    () => (canWrite && !createInFlightRef.current ? (session?.accessToken ?? null) : null),
    [canWrite, session]
  );

  const handleCreateVersion = useCallback(
    async (spec: SettlementRuleSpec) => {
      const accessToken = resolveWritableToken();
      if (!accessToken) return;
      createInFlightRef.current = true;
      setCreating(true);
      try {
        const created = await apiClient.createRuleVersion(accessToken, new Date().toISOString(), spec);
        if (mountedRef.current) {
          notify("success", `신규 정산 규칙 v${created.version}이(가) 즉시 발효되었습니다.`);
          setShowCreate(false);
        }
        await loadRules();
      } catch (error) {
        if (mountedRef.current) notify("error", toErrorMessage(error, "규칙 버전 생성에 실패했습니다."));
      } finally {
        createInFlightRef.current = false;
        if (mountedRef.current) setCreating(false);
      }
    },
    [loadRules, notify, resolveWritableToken]
  );

  return {
    accessToken: session?.accessToken ?? null,
    canWrite,
    rules,
    loading,
    lastFetchedAt,
    loadRules,
    showCreate,
    setShowCreate,
    creating,
    handleCreateVersion,
    notifyError: (message: string) => notify("error", message),
  };
}
