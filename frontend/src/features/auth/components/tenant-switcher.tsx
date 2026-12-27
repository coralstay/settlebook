// ---
// title: frontend/src/features/auth/components/tenant-switcher.tsx
// description: 'SUPER_ADMIN 전용 헤더 테넌트 컨텍스트 전환 드롭다운 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] SUPER_ADMIN 운영자가 재로그인 없이 상단 헤더에서 활성 테넌트를 전환해 테넌트별 기능 권한·A/B 실험·
//   유입 퍼널 리포트를 즉시 점검할 수 있어야 한다.
// [동작] session.role === 'SUPER_ADMIN'일 때만 GET /api/v1/analytics/tenants를 호출해 활성 테넌트 목록을 표시하고,
//   선택 변경 시 AuthProvider의 setActiveTenantId를 호출해 capabilities와 분석 범위를 전환한다.
// [확인] src/app/_components/console-shell.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 일반 테넌트 계정(TENANT_ADMIN·FINANCE_VIEWER)에게는 렌더링되지 않으며 JWT 소속 테넌트로 고정된다.

"use client";

import { useEffect, useRef, useState } from "react";
import { Building2 } from "lucide-react";
import { apiClient, type AnalyticsTenantScopeView } from "@/api/client";
import { useAuth } from "@/features/auth/components/auth-provider";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";

export function TenantSwitcher() {
  const { session, activeTenantId, setActiveTenantId } = useAuth();
  const [tenants, setTenants] = useState<AnalyticsTenantScopeView[]>([]);

  const isSuperAdmin = session?.role === "SUPER_ADMIN";
  const userId = session?.userId ?? null;
  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const activeTenantIdRef = useRef<string | null>(activeTenantId);
  useEffect(() => {
    activeTenantIdRef.current = activeTenantId;
  }, [activeTenantId]);

  useEffect(() => {
    const accessToken = accessTokenRef.current;
    if (!isSuperAdmin || !userId || !accessToken) {
      return;
    }
    const abortController = new AbortController();
    apiClient
      .listAnalyticsTenants(accessToken, abortController.signal)
      .then((loadedTenants) => {
        if (abortController.signal.aborted) return;
        setTenants(loadedTenants);
        if (!activeTenantIdRef.current && loadedTenants[0]?.tenantId) {
          setActiveTenantId(loadedTenants[0].tenantId);
        }
      })
      .catch(() => {
        // Keep switcher non-blocking if tenant listing transiently fails
      });
    return () => abortController.abort();
  }, [isSuperAdmin, userId, accessTokenRef, setActiveTenantId]);

  if (!isSuperAdmin || tenants.length === 0) {
    return null;
  }

  return (
    <label
      data-testid="super-admin-tenant-switcher"
      className="inline-flex items-center gap-1.5 rounded-full bg-indigo-50 border border-indigo-200 px-2.5 py-1 text-[11px] font-semibold text-indigo-800"
    >
      <Building2 className="h-3.5 w-3.5 text-indigo-600 shrink-0" />
      <span className="sr-only">활성 테넌트 전환</span>
      <select
        aria-label="활성 테넌트 전환"
        value={activeTenantId ?? ""}
        onChange={(event) => setActiveTenantId(event.target.value || null)}
        className="bg-transparent font-mono text-[11px] text-indigo-900 focus:outline-none cursor-pointer"
      >
        {tenants.map((tenant) => (
          <option key={tenant.tenantId} value={tenant.tenantId}>
            {tenant.tenantCode} · {tenant.tenantName}
          </option>
        ))}
      </select>
    </label>
  );
}
