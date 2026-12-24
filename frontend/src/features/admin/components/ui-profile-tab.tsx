// ---
// title: frontend/src/features/admin/components/ui-profile-tab.tsx
// description: '테넌트별 브랜드 표시명·강조색(5종)·공개 포털 문구·기본 홈 경로·메뉴 기능 권한(7종) 설정 탭 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 고객사 관리자가 단일 일관 UI 안에서 브랜드·공개 포털·메뉴 ON/OFF 권한을 편집하되
//   프로필 드래프트 초기화를 단일 함수로 추출해 컴포넌트 복잡도를 낮춘다.
// [동작] TenantUiProfileView를 단일 UiProfileDraft 상태로 편집해 PUT /api/v1/admin/ui-profile을 호출한다.
// [확인] src/app/admin/page.test.tsx 및 Playwright E2E로 검증한다.
// [한계] 허용 강조색 5종과 허용 기본 홈 경로 6종 밖의 임의 스타일 주입은 차단한다.

"use client";

import { type SyntheticEvent, useState } from "react";
import { Palette, Save } from "lucide-react";
import type {
  TenantDefaultHomeRoute,
  TenantUiProfileView,
  UpdateTenantUiProfileRequest,
} from "@/api/types";
import { cn } from "@/lib/format";

interface UiProfileTabProps {
  profile: TenantUiProfileView | null;
  saving: boolean;
  onSave: (updateRequest: UpdateTenantUiProfileRequest) => Promise<void>;
}

interface UiProfileDraft {
  readonly displayName: string;
  readonly brandAccentToken: TenantUiProfileView["brandAccentToken"];
  readonly landingHeadline: string;
  readonly landingSubheadline: string;
  readonly defaultHomeRoute: TenantDefaultHomeRoute;
  readonly featureEntitlements: Record<string, boolean>;
}

const ACCENT_OPTIONS: readonly { token: TenantUiProfileView["brandAccentToken"]; label: string; dotClass: string }[] = [
  { token: "indigo", label: "Indigo (기본)", dotClass: "bg-indigo-600" },
  { token: "emerald", label: "Emerald", dotClass: "bg-emerald-600" },
  { token: "sky", label: "Sky", dotClass: "bg-sky-600" },
  { token: "amber", label: "Amber", dotClass: "bg-amber-600" },
  { token: "rose", label: "Rose", dotClass: "bg-rose-600" },
];

const HOME_ROUTE_OPTIONS: readonly { route: TenantDefaultHomeRoute; label: string }[] = [
  { route: "/", label: "통합 대시보드 (/)" },
  { route: "/ledgers", label: "일별 정산 · 복식부기 원장 (/ledgers)" },
  { route: "/orders", label: "주문 검색 · 부분 환불 (/orders)" },
  { route: "/rules", label: "정산 규칙 · 시뮬레이터 (/rules)" },
  { route: "/reconciliation", label: "3자 차액 대사 (/reconciliation)" },
  { route: "/vouchers", label: "회계 전표 · 회로 차단기 (/vouchers)" },
];

const ENTITLEMENT_ITEMS: readonly { key: string; label: string; desc: string }[] = [
  { key: "dashboard_overview", label: "통합 대시보드", desc: "KPI 및 일별 추이 차트" },
  { key: "ledger_explorer", label: "일별 정산 · 원장", desc: "복식부기 원장 및 CSV 다운로드" },
  { key: "rule_studio", label: "정산 규칙 스튜디오", desc: "수수료·로열티 버전 및 미리보기" },
  { key: "reconciliation_audit", label: "3자 차액 대사", desc: "내부/외부 정본 대사 및 회계 마감" },
  { key: "voucher_dispatch", label: "회계 전표 전송", desc: "ERP 전표 재전송 및 일괄 생성" },
  { key: "chaos_simulator", label: "웹훅 · 카오스 시뮬레이터", desc: "외부 장애 주입 및 웹훅 실험" },
  { key: "dev_beta_analytics", label: "개발 베타 분석", desc: "개발 환경 전용 베타 기능" },
];

function createUiProfileDraft(profile: TenantUiProfileView | null): UiProfileDraft {
  if (profile === null) {
    return {
      displayName: "",
      brandAccentToken: "indigo",
      landingHeadline: "",
      landingSubheadline: "",
      defaultHomeRoute: "/",
      featureEntitlements: {},
    };
  }
  return {
    displayName: profile.displayName,
    brandAccentToken: profile.brandAccentToken,
    landingHeadline: profile.landingHeadline,
    landingSubheadline: profile.landingSubheadline,
    defaultHomeRoute: profile.defaultHomeRoute,
    featureEntitlements: profile.featureEntitlements,
  };
}

export function UiProfileTab({ profile, saving, onSave }: UiProfileTabProps) {
  const [draft, setDraft] = useState<UiProfileDraft>(() => createUiProfileDraft(profile));

  if (!profile) {
    return (
      <div className="rounded-2xl border border-slate-200 bg-white p-6 text-xs text-slate-500">
        테넌트 UI 프로필 정보를 불러오는 중입니다...
      </div>
    );
  }

  function updateDraft<Key extends keyof UiProfileDraft>(field: Key, value: UiProfileDraft[Key]) {
    setDraft((previous) => ({ ...previous, [field]: value }));
  }

  async function handleSubmit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    await onSave({
      displayName: draft.displayName.trim(),
      brandAccentToken: draft.brandAccentToken,
      landingHeadline: draft.landingHeadline.trim(),
      landingSubheadline: draft.landingSubheadline.trim(),
      defaultHomeRoute: draft.defaultHomeRoute,
      featureEntitlements: draft.featureEntitlements,
    });
  }

  return (
    <form
      onSubmit={(event) => void handleSubmit(event)}
      className="rounded-2xl border border-slate-200 bg-white p-6 space-y-6"
      data-track-section="admin-ui-profile"
    >
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 pb-4">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <Palette className="h-4 w-4 text-indigo-600" />
            <h3 className="text-sm font-bold text-slate-900">
              테넌트 브랜드 · 공개 포털 · 메뉴 권한 설정 ({profile.tenantCode})
            </h3>
          </div>
          <p className="text-xs text-slate-500">
            코드 하드코딩 없이 공개 진입 포털(
            <code className="font-mono">/tenants/{profile.tenantCode.toLowerCase().replace(/_/g, "-")}</code>)의
            브랜드 문구·강조색과 콘솔 사이드바 메뉴 ON/OFF 권한을 데이터베이스에 저장합니다.
          </p>
        </div>
        <span className="rounded-full bg-slate-100 px-2.5 py-1 text-[10px] font-mono text-slate-600">
          {profile.source} · v{profile.version}
        </span>
      </div>

      <div className="grid gap-4 md:grid-cols-2 text-xs">
        <label className="space-y-1 block">
          <span className="font-semibold text-slate-700">표시 브랜드명</span>
          <input
            type="text"
            required
            maxLength={120}
            value={draft.displayName}
            disabled={saving}
            onChange={(event) => updateDraft("displayName", event.target.value)}
            className="w-full rounded-xl border border-slate-300 bg-white px-3 py-2 text-xs text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="font-semibold text-slate-700">기본 홈 경로</span>
          <select
            value={draft.defaultHomeRoute}
            disabled={saving}
            onChange={(event) => updateDraft("defaultHomeRoute", event.target.value as TenantDefaultHomeRoute)}
            className="w-full rounded-xl border border-slate-300 bg-white px-3 py-2 text-xs text-slate-900"
          >
            {HOME_ROUTE_OPTIONS.map((option) => (
              <option key={option.route} value={option.route}>
                {option.label}
              </option>
            ))}
          </select>
        </label>
      </div>

      <div className="space-y-2 text-xs">
        <span className="font-semibold text-slate-700 block">브랜드 강조색 토큰 (허용 팔레트 5종)</span>
        <div className="flex flex-wrap gap-2">
          {ACCENT_OPTIONS.map((accentOption) => (
            <button
              key={accentOption.token}
              type="button"
              disabled={saving}
              onClick={() => updateDraft("brandAccentToken", accentOption.token)}
              className={cn(
                "inline-flex items-center gap-2 rounded-xl border px-3 py-1.5 text-xs font-semibold transition cursor-pointer",
                draft.brandAccentToken === accentOption.token
                  ? "border-slate-900 bg-slate-900 text-white"
                  : "border-slate-200 bg-white text-slate-700 hover:bg-slate-50"
              )}
            >
              <span className={cn("h-2.5 w-2.5 rounded-full", accentOption.dotClass)} />
              {accentOption.label}
            </button>
          ))}
        </div>
      </div>

      <div className="grid gap-4 text-xs">
        <label className="space-y-1 block">
          <span className="font-semibold text-slate-700">공개 포털 헤드라인</span>
          <input
            type="text"
            required
            maxLength={160}
            value={draft.landingHeadline}
            disabled={saving}
            onChange={(event) => updateDraft("landingHeadline", event.target.value)}
            className="w-full rounded-xl border border-slate-300 bg-white px-3 py-2 text-xs text-slate-900"
          />
        </label>
        <label className="space-y-1 block">
          <span className="font-semibold text-slate-700">공개 포털 서브헤드라인</span>
          <input
            type="text"
            required
            maxLength={320}
            value={draft.landingSubheadline}
            disabled={saving}
            onChange={(event) => updateDraft("landingSubheadline", event.target.value)}
            className="w-full rounded-xl border border-slate-300 bg-white px-3 py-2 text-xs text-slate-900"
          />
        </label>
      </div>

      <div className="space-y-2.5 text-xs">
        <span className="font-semibold text-slate-700 block">
          테넌트 메뉴 기능 권한 (OpenFeature 역할·환경 상한 아래 ON/OFF 교집합)
        </span>
        <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
          {ENTITLEMENT_ITEMS.map((item) => {
            const isChecked = draft.featureEntitlements[item.key] !== false;
            return (
              <label
                key={item.key}
                className="flex items-start gap-2.5 rounded-xl border border-slate-200 bg-slate-50/70 p-3 cursor-pointer"
              >
                <input
                  type="checkbox"
                  checked={isChecked}
                  disabled={saving}
                  onChange={(event) =>
                    setDraft((previous) => ({
                      ...previous,
                      featureEntitlements: {
                        ...previous.featureEntitlements,
                        [item.key]: event.target.checked,
                      },
                    }))
                  }
                  className="mt-0.5 accent-indigo-600"
                />
                <div className="min-w-0">
                  <p className="font-semibold text-slate-900">{item.label}</p>
                  <p className="text-[11px] text-slate-500">{item.desc}</p>
                </div>
              </label>
            );
          })}
        </div>
      </div>

      <div className="flex justify-end pt-2 border-t border-slate-100">
        <button
          type="submit"
          data-track-id="admin-save-ui-profile"
          disabled={saving}
          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 transition cursor-pointer"
        >
          <Save className="h-3.5 w-3.5" />
          {saving ? "저장 중..." : "브랜드 · 메뉴 설정 저장"}
        </button>
      </div>
    </form>
  );
}
