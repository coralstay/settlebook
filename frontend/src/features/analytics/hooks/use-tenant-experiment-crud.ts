// ---
// title: frontend/src/features/analytics/hooks/use-tenant-experiment-crud.ts
// description: '테넌트별 커스텀 A/B 실험 생성·메타 수정·보관·복구 변경 명령을 캡슐화하는 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-27'
// ---
// [왜] useUxAbMutations(255줄)에서 테넌트 실험 레지스트리 CRUD 명령을 분리해 각 훅을 단일 책임(<=140줄)으로 유지한다.
// [동작] create/update/archive/restore API를 useAsyncAction으로 감싸고 성공 시 실험 목록·리포트·capabilities를 갱신한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 테넌트당 커스텀 실험 최대 50건 제한과 내장 실험 메타 불변 규칙은 백엔드가 강제한다.

"use client";

import {
  apiClient,
  type CreateTenantExperimentRequest,
  type UpdateTenantExperimentRequest,
} from "@/api/client";
import { useAsyncAction } from "@/hooks/use-async-action";

interface UseTenantExperimentCrudOptions {
  readonly accessToken: string | null;
  readonly hasTenant: boolean;
  readonly scopedTenantId: string | null;
  readonly setExperimentKey: (nextKey: string) => void;
  readonly reloadExperiments: () => void;
  readonly reloadReport: () => void;
  readonly reloadControl: () => void;
  readonly refreshCapabilities: () => Promise<void>;
  readonly notify: (kind: "success" | "error" | "info", message: string) => void;
}

export function useTenantExperimentCrud({
  accessToken,
  hasTenant,
  scopedTenantId,
  setExperimentKey,
  reloadExperiments,
  reloadReport,
  reloadControl,
  refreshCapabilities,
  notify,
}: UseTenantExperimentCrudOptions) {
  const onError = (message: string) => notify("error", message);
  const canCallTenantApi = Boolean(accessToken) && hasTenant;

  const createExperimentAction = useAsyncAction(
    async (createRequest: CreateTenantExperimentRequest) => {
      if (!canCallTenantApi || !accessToken) return false;
      const created = scopedTenantId
        ? await apiClient.createTenantExperiment(accessToken, createRequest, scopedTenantId)
        : await apiClient.createTenantExperiment(accessToken, createRequest);
      setExperimentKey(created.experimentKey);
      reloadExperiments();
      await refreshCapabilities();
      notify(
        "success",
        `새 테넌트 A/B 실험(${created.experimentKey})이 등록되어 OpenFeature 평가에 즉시 활성화되었습니다.`
      );
      return true;
    },
    { fallbackError: "새 테넌트 A/B 실험 등록에 실패했습니다.", onError }
  );

  const updateExperimentAction = useAsyncAction(
    async (targetKey: string, updatePayload: UpdateTenantExperimentRequest) => {
      if (!canCallTenantApi || !accessToken) return false;
      if (scopedTenantId) {
        await apiClient.updateTenantExperiment(accessToken, targetKey, updatePayload, scopedTenantId);
      } else {
        await apiClient.updateTenantExperiment(accessToken, targetKey, updatePayload);
      }
      reloadExperiments();
      reloadReport();
      notify("success", `테넌트 A/B 실험(${targetKey}) 메타데이터를 수정했습니다.`);
      return true;
    },
    { fallbackError: "테넌트 A/B 실험 수정에 실패했습니다.", onError }
  );

  const archiveExperimentAction = useAsyncAction(
    async (targetKey: string) => {
      if (!canCallTenantApi || !accessToken) return false;
      const archiveBody = { reason: "console-archive" };
      if (scopedTenantId) {
        await apiClient.archiveTenantExperiment(accessToken, targetKey, archiveBody, scopedTenantId);
      } else {
        await apiClient.archiveTenantExperiment(accessToken, targetKey, archiveBody);
      }
      reloadExperiments();
      reloadControl();
      await refreshCapabilities();
      notify("success", `테넌트 A/B 실험(${targetKey})을 보관(ARCHIVED) 처리했습니다.`);
      return true;
    },
    { fallbackError: "테넌트 A/B 실험 보관에 실패했습니다.", onError }
  );

  const restoreExperimentAction = useAsyncAction(
    async (targetKey: string) => {
      if (!canCallTenantApi || !accessToken) return false;
      const restoreBody = { rolloutPercentage: 50, reason: "console-restore" };
      if (scopedTenantId) {
        await apiClient.restoreTenantExperiment(accessToken, targetKey, restoreBody, scopedTenantId);
      } else {
        await apiClient.restoreTenantExperiment(accessToken, targetKey, restoreBody);
      }
      reloadExperiments();
      reloadControl();
      await refreshCapabilities();
      notify("success", `테넌트 A/B 실험(${targetKey})을 50% 비율로 복구했습니다.`);
      return true;
    },
    { fallbackError: "테넌트 A/B 실험 복구에 실패했습니다.", onError }
  );

  return {
    creatingExperiment: createExperimentAction.isRunning,
    mutatingExperiment:
      updateExperimentAction.isRunning ||
      archiveExperimentAction.isRunning ||
      restoreExperimentAction.isRunning,
    createExperiment: async (createRequest: CreateTenantExperimentRequest) =>
      Boolean(await createExperimentAction.run(createRequest)),
    updateExperiment: async (targetKey: string, updatePayload: UpdateTenantExperimentRequest) =>
      Boolean(await updateExperimentAction.run(targetKey, updatePayload)),
    archiveExperiment: async (targetKey: string) =>
      Boolean(await archiveExperimentAction.run(targetKey)),
    restoreExperiment: async (targetKey: string) =>
      Boolean(await restoreExperimentAction.run(targetKey)),
  };
}
