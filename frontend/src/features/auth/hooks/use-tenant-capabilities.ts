// ---
// title: frontend/src/features/auth/hooks/use-tenant-capabilities.ts
// description: '테넌트 범위(SUPER_ADMIN 전환 포함), /api/v1/capabilities 조회, 기능 플래그·A/B 변형 셀렉터 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] AuthProvider에서 SUPER_ADMIN 테넌트 범위 전환과 기능 플래그·OpenFeature A/B 변형 조회 로직을 분리해
//   세션 라이프사이클과 권한/실험 설정 책임을 명확히 나눈다.
// [동작] 액세스 토큰 또는 SUPER_ADMIN 선택 테넌트가 바뀔 때마다 /api/v1/capabilities를 조회해
//   hasFeature 및 experimentVariant 판별 함수를 제공한다.
// [확인] src/features/auth/components/auth-provider.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] 백엔드 capabilities 응답이 일시 실패할 경우 수동 재조회 시 기존 스냅샷을 보존한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import {
  apiClient,
  type AuthSession,
  type CapabilitiesView,
  syncScopedSuperAdminTenantId,
} from "@/api/client";
import type { SettlebookFeatureKey } from "@/api/types";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";
import { DEFAULT_SETTLEBOOK_FEATURES } from "@/lib/feature-flags";

interface CapabilitiesCacheEntry {
  readonly scopeKey: string;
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
      scopeKey: null,
    };
  }
  const isSuperAdmin = session.role === "SUPER_ADMIN";
  const superAdminScopeParam = isSuperAdmin ? superAdminTenantId : null;
  const scopeKey = `${session.userId}:${session.role}:${session.tenantId ?? "global"}:${superAdminScopeParam ?? "self"}`;
  return {
    isSuperAdmin,
    activeTenantId: isSuperAdmin ? superAdminTenantId : session.tenantId,
    superAdminScopeParam,
    scopeKey,
  };
}

function resolveActiveCapabilities(
  scopeKey: string | null,
  capabilitiesEntry: CapabilitiesCacheEntry | null
): CapabilitiesView | null {
  if (scopeKey === null || capabilitiesEntry === null) {
    return null;
  }
  return capabilitiesEntry.scopeKey === scopeKey ? capabilitiesEntry.view : null;
}

export function useTenantCapabilities(session: AuthSession | null) {
  const [superAdminTenantId, setSuperAdminTenantId] = useState<string | null>(null);
  const [capabilitiesEntry, setCapabilitiesEntry] = useState<CapabilitiesCacheEntry | null>(null);
  const accessTokenRef = useStableAccessToken(session?.accessToken);

  const { isSuperAdmin, activeTenantId, superAdminScopeParam, scopeKey } = resolveTenantScope(
    session,
    superAdminTenantId
  );

  const latestScopeKeyRef = useRef<string | null>(scopeKey);
  const requestSeqRef = useRef(0);

  useEffect(() => {
    latestScopeKeyRef.current = scopeKey;
    syncScopedSuperAdminTenantId(superAdminScopeParam);
  }, [scopeKey, superAdminScopeParam]);

  const setActiveTenantId = useCallback(
    (nextTenantId: string | null) => {
      if (isSuperAdmin) {
        syncScopedSuperAdminTenantId(nextTenantId);
        setSuperAdminTenantId(nextTenantId);
      }
    },
    [isSuperAdmin]
  );

  const clearCapabilities = useCallback(() => {
    requestSeqRef.current += 1;
    setCapabilitiesEntry(null);
  }, []);

  const resetTenantScope = useCallback(() => {
    requestSeqRef.current += 1;
    syncScopedSuperAdminTenantId(null);
    setSuperAdminTenantId(null);
    setCapabilitiesEntry(null);
  }, []);

  useEffect(() => {
    const token = accessTokenRef.current;
    if (!scopeKey || !token) {
      return;
    }
    const seq = ++requestSeqRef.current;
    let active = true;
    fetchScopedCapabilities(token, superAdminScopeParam)
      .then((view) => {
        if (active && seq === requestSeqRef.current && latestScopeKeyRef.current === scopeKey) {
          setCapabilitiesEntry({ scopeKey, view });
        }
      })
      .catch(() => {
        if (active && seq === requestSeqRef.current && latestScopeKeyRef.current === scopeKey) {
          setCapabilitiesEntry(null);
        }
      });
    return () => {
      active = false;
    };
  }, [accessTokenRef, scopeKey, superAdminScopeParam]);

  const activeCapabilities = resolveActiveCapabilities(scopeKey, capabilitiesEntry);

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
    const token = accessTokenRef.current;
    if (!scopeKey || !token) {
      return;
    }
    const seq = ++requestSeqRef.current;
    try {
      const view = await fetchScopedCapabilities(token, superAdminScopeParam);
      if (seq === requestSeqRef.current && latestScopeKeyRef.current === scopeKey) {
        setCapabilitiesEntry({ scopeKey, view });
      }
    } catch {
      // Keep prior capabilities snapshot on transient error
    }
  }, [accessTokenRef, scopeKey, superAdminScopeParam]);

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
