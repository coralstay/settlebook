// ---
// title: frontend/src/features/admin/hooks/use-admin-ops-actions.ts
// description: '관리자 콘솔의 테넌트 UI 프로필 저장·웹훅 HMAC 비밀키 회전·데이터 보존 정리 액션 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] 비밀키 회전·보존 정리·브랜드 프로필 저장의 실행 상태와 결과를 디렉토리 CRUD와 분리해
//   각 변경 영역의 책임을 독립적으로 관리한다.
// [동작] 각 작업 완료 시 capabilities 재조회 또는 loadAll을 트리거하고 1회성 평문 키/정리 결과를 보관한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 회전된 평문 비밀키는 화면 새로고침 또는 닫기 시 영구 소멸된다.

"use client";

import { type Dispatch, type SetStateAction, useCallback, useRef, useState } from "react";
import {
  apiClient,
  type RetentionPurgeSummary,
  type RotateWebhookSecretResponse,
  type TenantUiProfileView,
  type UpdateTenantUiProfileRequest,
} from "@/api/client";
import { toErrorMessage } from "@/lib/errors";

interface UseAdminOpsActionsOptions {
  readonly accessToken: string | null;
  readonly scopedTenantId: string | null;
  readonly canWrite: boolean;
  readonly setUiProfile: Dispatch<SetStateAction<TenantUiProfileView | null>>;
  readonly refreshCapabilities: () => Promise<void>;
  readonly loadAll: () => Promise<void>;
  readonly notify: (kind: "success" | "error" | "info", message: string) => void;
}

export function useAdminOpsActions({
  accessToken,
  scopedTenantId,
  canWrite,
  setUiProfile,
  refreshCapabilities,
  loadAll,
  notify,
}: UseAdminOpsActionsOptions) {
  const [savingUiProfile, setSavingUiProfile] = useState(false);
  const [lastPurge, setLastPurge] = useState<RetentionPurgeSummary | null>(null);
  const [rotatedSecretOnce, setRotatedSecretOnce] = useState<RotateWebhookSecretResponse | null>(null);
  const [rotatingPlatform, setRotatingPlatform] = useState<string | null>(null);
  const [purging, setPurging] = useState(false);

  const savingUiProfileRef = useRef(false);
  const rotatingSecretRef = useRef(false);
  const purgingRef = useRef(false);

  const saveUiProfile = useCallback(
    async (updateRequest: UpdateTenantUiProfileRequest) => {
      if (!accessToken || !canWrite || savingUiProfileRef.current) return;
      savingUiProfileRef.current = true;
      setSavingUiProfile(true);
      try {
        const updatedProfile = scopedTenantId
          ? await apiClient.updateTenantUiProfile(accessToken, updateRequest, scopedTenantId)
          : await apiClient.updateTenantUiProfile(accessToken, updateRequest);
        setUiProfile(updatedProfile);
        await refreshCapabilities();
        notify(
          "success",
          `테넌트 UI 프로필(${updatedProfile.brandAccentToken} · v${updatedProfile.version})이 저장되었습니다.`
        );
      } catch (error) {
        notify("error", toErrorMessage(error, "테넌트 UI 프로필 저장에 실패했습니다."));
      } finally {
        savingUiProfileRef.current = false;
        setSavingUiProfile(false);
      }
    },
    [accessToken, scopedTenantId, canWrite, notify, refreshCapabilities, setUiProfile]
  );

  const rotateSecret = useCallback(
    async (platformCode: string) => {
      if (!accessToken || !canWrite || rotatingSecretRef.current) return;
      rotatingSecretRef.current = true;
      setRotatingPlatform(platformCode);
      try {
        const rotatedSecret = await apiClient.rotateWebhookSecret(accessToken, platformCode);
        setRotatedSecretOnce(rotatedSecret);
        notify(
          "success",
          `${platformCode} 웹훅 HMAC 비밀키를 즉시 회전했습니다. 아래 1회성 평문 키를 안전하게 복사하세요.`
        );
        await loadAll();
      } catch (error) {
        notify("error", toErrorMessage(error, "웹훅 비밀키 회전에 실패했습니다."));
      } finally {
        rotatingSecretRef.current = false;
        setRotatingPlatform(null);
      }
    },
    [accessToken, canWrite, loadAll, notify]
  );

  const triggerRetentionPurge = useCallback(async () => {
    if (!accessToken || !canWrite || purgingRef.current) return;
    purgingRef.current = true;
    setPurging(true);
    try {
      const purgeSummary = await apiClient.triggerRetentionPurge(accessToken);
      setLastPurge(purgeSummary);
      notify(
        "success",
        `보존 정리 완료 · 만료 토큰 ${purgeSummary.purgedExpiredRefreshTokens}건, 완료 아웃박스 ${purgeSummary.purgedPublishedOutboxEvents}건, UX 텔레메트리 ${purgeSummary.purgedUxTelemetryEvents}건 정리`
      );
      await loadAll();
    } catch (error) {
      notify("error", toErrorMessage(error, "보존 정리 실행에 실패했습니다."));
    } finally {
      purgingRef.current = false;
      setPurging(false);
    }
  }, [accessToken, canWrite, loadAll, notify]);

  const dismissRotatedSecret = useCallback(() => setRotatedSecretOnce(null), []);

  return {
    savingUiProfile,
    lastPurge,
    rotatedSecretOnce,
    rotatingPlatform,
    purging,
    saveUiProfile,
    rotateSecret,
    dismissRotatedSecret,
    triggerRetentionPurge,
  };
}
