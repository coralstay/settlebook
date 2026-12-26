// ---
// title: frontend/src/features/admin/hooks/use-admin-console.ts
// description: '관리자 콘솔(매장·사용자·웹훅 비밀키·보존 점검·테넌트 UI 프로필) 상태 조회와 쓰기 액션을 조합하는 파사드 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] 관리자 콘솔의 조회·디렉토리 변경·운영 액션 3개 하위 훅을 단일 인터페이스로 조합해
//   호출부 계약을 유지하면서도 각 모듈의 순환 복잡도를 7 이하로 관리한다.
// [동작] useAdminQueries·useAdminDirectoryActions·useAdminOpsActions를 연결해 AdminPage에 제공한다.
// [확인] src/app/admin/page.test.tsx(Vitest), e2e/admin-console.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 보안 감사 탭(ComplianceAuditTab)의 세부 상태는 use-compliance-audit.ts 훅이 독립 관리한다.

"use client";

import { useCallback, useState } from "react";
import { useAdminDirectoryActions } from "@/features/admin/hooks/use-admin-directory-actions";
import { useAdminOpsActions } from "@/features/admin/hooks/use-admin-ops-actions";
import { type AdminTabId, useAdminQueries } from "@/features/admin/hooks/use-admin-queries";
import { useAuth } from "@/features/auth";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

export type { AdminTabId };

function resolveAdminSessionContext(
  session: ReturnType<typeof useAuth>["session"],
  activeTenantId: string | null
) {
  if (!session) {
    return { accessToken: null, userId: null, scopedTenantId: null };
  }
  return {
    accessToken: session.accessToken,
    userId: session.userId,
    scopedTenantId: session.role === "SUPER_ADMIN" ? activeTenantId : null,
  };
}

export function useAdminConsole() {
  const { session, activeTenantId, canWrite, refreshCapabilities, notify } = useAuth();
  const [activeTab, setActiveTab] = useState<AdminTabId>("stores");
  const { accessToken, userId, scopedTenantId } = resolveAdminSessionContext(session, activeTenantId);
  const accessTokenRef = useStableAccessToken(accessToken);
  const notifyError = useCallback((message: string) => notify("error", message), [notify]);

  const queries = useAdminQueries({
    accessTokenRef,
    userId,
    scopedTenantId,
    canWrite,
    activeTab,
    notifyError,
  });

  const directoryActions = useAdminDirectoryActions({
    accessToken,
    canWrite,
    setStores: queries.setStores,
    setUsers: queries.setUsers,
    notify,
  });

  const opsActions = useAdminOpsActions({
    accessToken,
    scopedTenantId,
    canWrite,
    setUiProfile: queries.setUiProfile,
    refreshCapabilities,
    loadAll: queries.loadAll,
    notify,
  });

  return {
    session,
    canWrite,
    notify,
    activeTab,
    setActiveTab,
    loading: queries.loading,
    stores: queries.stores,
    users: queries.users,
    secrets: queries.secrets,
    opsStatus: queries.opsStatus,
    uiProfile: queries.uiProfile,
    loadAll: queries.loadAll,
    ...directoryActions,
    ...opsActions,
  };
}
