// ---
// title: frontend/src/features/auth/hooks/use-tenant-capabilities.ts
// description: '테넌트 범위(SUPER_ADMIN 전환 포함), /api/v1/capabilities 조회, 기능 플래그·A/B 변형 셀렉터 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] AuthProvider에서 SUPER_ADMIN 테넌트 범위 전환과 기능 플래그·OpenFeature A/B 변형 조회 로직을 분리해
//   세션 라이프사이클과 권한/실험 설정 책임을 명확히 나눈다.
// [동작] 액세스 토큰 또는 SUPER_ADMIN 선택 테넌트가 바뀔 때마다 /api/v1/capabilities를 조회해
//   hasFeature 및 experimentVariant 판별 함수를 제공한다.
// [확인] src/components/auth-provider.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] 백엔드 capabilities 응답이 일시 실패할 경우 수동 재조회 시 기존 스냅샷을 보존한다.

"use client";

import { useCallback, useEffect, useState } from "react";
import { apiClient, type AuthSession, type CapabilitiesView } from "@/api/client";
import type { SettlebookFeatureKey } from "@/api/types";
import { DEFAULT_SETTLEBOOK_FEATURES } from "@/components/providers/feature-gate";

interface CapabilitiesCacheEntry {
  readonly token: string;
  readonly tenantScope: string | null;
  readonly view: CapabilitiesView;
}

function fetchScopedCapabilities(token: string, tenantScope: string | null): Promise<CapabilitiesView> {
  return tenantScope
    ? apiClient.getCapabilities(token, undefined, tenantScope)
    : apiClient.getCapabilities(token);
}

function resolveAssignedExperimentVariant(
  capabilities: CapabilitiesView | null,
  experimentKey: string,
  fallback: string
): string {
  const experimentsMap = (capabilities as { experiments?: Partial<Record<string, string>> } | null)?.experiments;
  const assigned = experimentsMap?.[experimentKey];
  return typeof assigned === "string" && assigned.trim().length > 0 ? assigned : fallback;
}

function resolveTenantScope(session: AuthSession | null, superAdminTenantId: string | null) {
  if (session === null) {
    return {
      isSuperAdmin: false,
      activeTenantId: null,
      superAdminScopeParam: null,
      accessToken: null,
    };
  }
  const isSuperAdmin = session.role === "SUPER_ADMIN";
  return {
    isSuperAdmin,
    activeTenantId: isSuperAdmin ? superAdminTenantId : session.tenantId,
    superAdminScopeParam: isSuperAdmin ? superAdminTenantId : null,
    accessToken: session.accessToken,
  };
}

function resolveActiveCapabilities(
  accessToken: string | null,
  superAdminScopeParam: string | null,
  capabilitiesEntry: CapabilitiesCacheEntry | null
): CapabilitiesView | null {
  if (accessToken === null || capabilitiesEntry === null) {
    return null;
  }
  const matchesCurrentScope =
    capabilitiesEntry.token === accessToken &&
    capabilitiesEntry.tenantScope === superAdminScopeParam;
  return matchesCurrentScope ? capabilitiesEntry.view : null;
}

export function useTenantCapabilities(session: AuthSession | null) {
  const [superAdminTenantId, setSuperAdminTenantId] = useState<string | null>(null);
  const [capabilitiesEntry, setCapabilitiesEntry] = useState<CapabilitiesCacheEntry | null>(null);

  const { isSuperAdmin, activeTenantId, superAdminScopeParam, accessToken } = resolveTenantScope(
    session,
    superAdminTenantId
  );

  const setActiveTenantId = useCallback(
    (nextTenantId: string | null) => {
      if (isSuperAdmin) {
        setSuperAdminTenantId(nextTenantId);
      }
    },
    [isSuperAdmin]
  );

  const clearCapabilities = useCallback(() => {
    setCapabilitiesEntry(null);
  }, []);

  const resetTenantScope = useCallback(() => {
    setSuperAdminTenantId(null);
    setCapabilitiesEntry(null);
  }, []);

  useEffect(() => {
    if (!accessToken) {
      return;
    }
    let active = true;
    fetchScopedCapabilities(accessToken, superAdminScopeParam)
      .then((view) => {
        if (active) {
          setCapabilitiesEntry({ token: accessToken, tenantScope: superAdminScopeParam, view });
        }
      })
      .catch(() => {
        if (active) {
          setCapabilitiesEntry(null);
        }
      });
    return () => {
      active = false;
    };
  }, [accessToken, superAdminScopeParam]);

  const activeCapabilities = resolveActiveCapabilities(
    accessToken,
    superAdminScopeParam,
    capabilitiesEntry
  );

  const hasFeature = useCallback(
    (feature: SettlebookFeatureKey): boolean => {
      const featureMap: Partial<Record<string, boolean>> = activeCapabilities?.features ?? DEFAULT_SETTLEBOOK_FEATURES;
      return featureMap[feature] === true;
    },
    [activeCapabilities]
  );

  const experimentVariant = useCallback(
    (experiment: string, fallback = "control"): string =>
      resolveAssignedExperimentVariant(activeCapabilities, experiment, fallback),
    [activeCapabilities]
  );

  const refreshCapabilities = useCallback(async () => {
    if (!accessToken) {
      return;
    }
    try {
      const view = await fetchScopedCapabilities(accessToken, superAdminScopeParam);
      setCapabilitiesEntry({ token: accessToken, tenantScope: superAdminScopeParam, view });
    } catch {
      // Keep prior capabilities snapshot on transient error
    }
  }, [accessToken, superAdminScopeParam]);

  return {
    capabilities: activeCapabilities,
    activeTenantId,
    setActiveTenantId,
    hasFeature,
    experimentVariant,
    refreshCapabilities,
    clearCapabilities,
    resetTenantScope,
  };
}
