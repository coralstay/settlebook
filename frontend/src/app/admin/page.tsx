// ---
// title: frontend/src/app/admin/page.tsx
// description: '가맹점 관리·사용자 권한 관리·웹훅 HMAC 비밀키 1회성 로테이션·실시간 운영 상태 및 데이터 보존 정리 4탭 관리자 콘솔 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-21'
// ---
// [왜] 프랜차이즈 운영자가 매장 등록/상태 변경, RBAC 사용자 추가/비활성화, 배달 플랫폼 웹훅 HMAC 비밀키 즉시 회전,
//   실시간 운영 지표·데이터 보존 정리를 SQL 직접 접근 없이 웹 콘솔에서 안전하게 수행해야 한다.
// [동작] 관리자 권한(canWrite)일 때만 /api/v1/admin/* 데이터를 병렬 로드해 4개 탭으로 렌더링하고,
//   읽기 전용 계정(FINANCE_VIEWER)에게는 관리자 전용 안내만 표시해 불필요한 403 호출을 차단한다.
// [확인] src/app/admin/page.test.tsx(Vitest), e2e/admin-console.spec.ts(Playwright OpenAPI 3.1 계약 검증)로 확인한다.
// [한계] 신규 테넌트 자체 온보딩은 지원하지 않으며 로그인된 현재 테넌트 소속 자원만 관리한다.

"use client";

import { SubmitEvent, useCallback, useEffect, useRef, useState } from "react";
import {
  Activity,
  Building2,
  KeyRound,
  Lock,
  RefreshCw,
  ShieldAlert,
  Trash2,
  UserPlus,
  Users,
} from "lucide-react";
import {
  apiClient,
  type AdminStoreView,
  type AdminUserView,
  type OpsStatusView,
  type RetentionPurgeSummary,
  type RotateWebhookSecretResponse,
  type WebhookSecretSummaryView,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { PageContextGuide } from "@/components/page-context-guide";
import { ADMIN_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { cn, formatKstDateTime } from "@/lib/format";

type AdminTab = "stores" | "users" | "secrets" | "ops";

const PLATFORMS = ["BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM"] as const;

export default function AdminPage() {
  const { session, canWrite, notify } = useAuth();
  const [activeTab, setActiveTab] = useState<AdminTab>("stores");
  const [loading, setLoading] = useState(false);

  const [stores, setStores] = useState<AdminStoreView[]>([]);
  const [users, setUsers] = useState<AdminUserView[]>([]);
  const [secrets, setSecrets] = useState<WebhookSecretSummaryView[]>([]);
  const [opsStatus, setOpsStatus] = useState<OpsStatusView | null>(null);
  const [lastPurge, setLastPurge] = useState<RetentionPurgeSummary | null>(null);
  const [rotatedSecretOnce, setRotatedSecretOnce] = useState<RotateWebhookSecretResponse | null>(null);

  // Store creation form state
  const [storeCode, setStoreCode] = useState("");
  const [storeName, setStoreName] = useState("");
  const [bizNo, setBizNo] = useState("");
  const [savingStore, setSavingStore] = useState(false);

  // User creation form state
  const [newEmail, setNewEmail] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [newRole, setNewRole] = useState<"FINANCE_VIEWER" | "TENANT_ADMIN">("FINANCE_VIEWER");
  const [savingUser, setSavingUser] = useState(false);

  const [rotatingPlatform, setRotatingPlatform] = useState<string | null>(null);
  const [purging, setPurging] = useState(false);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const abortRef = useRef<AbortController | null>(null);
  const userId = session?.userId ?? null;

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  const loadAll = useCallback(async () => {
    const token = accessTokenRef.current;
    if (!token || !canWrite) return;
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    setLoading(true);
    try {
      const [storeList, userList, secretList, status] = await Promise.all([
        apiClient.listAdminStores(token, controller.signal),
        apiClient.listAdminUsers(token, controller.signal),
        apiClient.listWebhookSecrets(token, controller.signal),
        apiClient.getAdminOpsStatus(token, controller.signal),
      ]);
      if (controller.signal.aborted) return;
      setStores(storeList);
      setUsers(userList);
      setSecrets(secretList);
      setOpsStatus(status);
    } catch (err) {
      if (controller.signal.aborted) return;
      notify("error", err instanceof Error ? err.message : "운영 관리 데이터 조회에 실패했습니다.");
    } finally {
      if (!controller.signal.aborted) {
        setLoading(false);
      }
    }
  }, [canWrite, notify]);

  useEffect(() => {
    if (!userId || !canWrite) return;
    void loadAll();
    return () => {
      abortRef.current?.abort();
    };
  }, [userId, canWrite, loadAll]);

  async function handleCreateStore(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!session || !canWrite || savingStore) return;
    setSavingStore(true);
    try {
      const created = await apiClient.createAdminStore(session.accessToken, {
        storeCode: storeCode.trim(),
        name: storeName.trim(),
        businessRegistrationNo: bizNo.trim(),
      });
      setStores((prev) => [...prev, created]);
      setStoreCode("");
      setStoreName("");
      setBizNo("");
      notify("success", `매장 ${created.name} (${created.storeCode}) 등록을 완료했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "매장 등록에 실패했습니다.");
    } finally {
      setSavingStore(false);
    }
  }

  async function handleToggleStoreStatus(store: AdminStoreView, nextStatus: "ACTIVE" | "INACTIVE" | "CLOSED") {
    if (!session || !canWrite) return;
    try {
      const updated = await apiClient.updateAdminStore(session.accessToken, store.id, {
        name: store.name,
        businessRegistrationNo: store.businessRegistrationNo,
        status: nextStatus,
      });
      setStores((prev) => prev.map((s) => (s.id === updated.id ? updated : s)));
      notify("success", `매장 ${updated.storeCode} 상태를 ${updated.status}(으)로 변경했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "매장 상태 변경에 실패했습니다.");
    }
  }

  async function handleCreateUser(e: SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!session || !canWrite || savingUser) return;
    setSavingUser(true);
    try {
      const created = await apiClient.createAdminUser(session.accessToken, {
        email: newEmail.trim(),
        password: newPassword,
        role: newRole,
      });
      setUsers((prev) => [...prev, created]);
      setNewEmail("");
      setNewPassword("");
      notify("success", `사용자 ${created.email} (${created.role}) 계정을 생성했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "사용자 생성에 실패했습니다.");
    } finally {
      setSavingUser(false);
    }
  }

  async function handleToggleUserEnabled(user: AdminUserView) {
    if (!session || !canWrite) return;
    try {
      const updated = await apiClient.updateAdminUser(session.accessToken, user.id, {
        role: user.role,
        enabled: !user.enabled,
      });
      setUsers((prev) => prev.map((u) => (u.id === updated.id ? updated : u)));
      notify("success", `사용자 ${updated.email} 계정을 ${updated.enabled ? "활성화" : "비활성화"}했습니다.`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "사용자 상태 변경에 실패했습니다.");
    }
  }

  async function handleRotateSecret(platformCode: string) {
    if (!session || !canWrite || rotatingPlatform) return;
    setRotatingPlatform(platformCode);
    try {
      const rotated = await apiClient.rotateWebhookSecret(session.accessToken, platformCode);
      setRotatedSecretOnce(rotated);
      notify("success", `${platformCode} 웹훅 HMAC 비밀키를 즉시 회전했습니다. 아래 1회성 평문 키를 안전하게 복사하세요.`);
      await loadAll();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "웹훅 비밀키 회전에 실패했습니다.");
    } finally {
      setRotatingPlatform(null);
    }
  }

  async function handleRetentionPurge() {
    if (!session || !canWrite || purging) return;
    setPurging(true);
    try {
      const summary = await apiClient.triggerRetentionPurge(session.accessToken);
      setLastPurge(summary);
      notify(
        "success",
        `보존 정리 완료 · 만료 토큰 ${summary.purgedExpiredRefreshTokens}건, 완료 아웃박스 ${summary.purgedPublishedOutboxEvents}건 정리`
      );
      await loadAll();
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "보존 정리 실행에 실패했습니다.");
    } finally {
      setPurging(false);
    }
  }

  if (!canWrite) {
    return (
      <div className="space-y-6">
        <PageContextGuide guide={ADMIN_CONTEXT_GUIDE} />
        <section className="rounded-2xl border border-amber-200 bg-amber-50 p-6 shadow-xs flex items-start gap-3">
          <Lock className="h-5 w-5 text-amber-700 shrink-0 mt-0.5" />
          <div className="space-y-1">
            <h2 className="text-sm font-bold text-amber-950">관리자 전용(TENANT_ADMIN) 권한이 필요합니다</h2>
            <p className="text-xs text-amber-800">
              매장 마스터 변경, 사용자·역할 관리, 웹훅 HMAC 비밀키 로테이션 및 운영 보존 정리는 테넌트 관리자만 접근할 수 있습니다.
            </p>
          </div>
        </section>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <PageContextGuide guide={ADMIN_CONTEXT_GUIDE} />

      {/* Tabs & Refresh */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div role="tablist" aria-label="운영 관리 탭" className="inline-flex flex-wrap gap-1.5 rounded-2xl bg-slate-100 p-1.5">
          {[
            { id: "stores" as const, label: "매장 관리", icon: Building2 },
            { id: "users" as const, label: "사용자 · 권한", icon: Users },
            { id: "secrets" as const, label: "웹훅 HMAC 비밀키", icon: KeyRound },
            { id: "ops" as const, label: "운영 · 보존 점검", icon: Activity },
          ].map((tab) => (
            <button
              key={tab.id}
              role="tab"
              type="button"
              aria-selected={activeTab === tab.id}
              onClick={() => setActiveTab(tab.id)}
              className={cn(
                "inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold transition cursor-pointer",
                activeTab === tab.id ? "bg-indigo-600 text-white shadow-xs" : "text-slate-600 hover:bg-white/80"
              )}
            >
              <tab.icon className="h-3.5 w-3.5" />
              {tab.label}
            </button>
          ))}
        </div>
        <button
          type="button"
          onClick={() => void loadAll()}
          disabled={loading}
          className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
        >
          <RefreshCw className={cn("h-3.5 w-3.5", loading && "animate-spin")} />
          새로고침
        </button>
      </div>

      {/* Tab 1: Stores */}
      {activeTab === "stores" && (
        <div className="space-y-6">
          <form onSubmit={(e) => void handleCreateStore(e)} className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
            <h2 className="text-sm font-bold text-slate-900">신규 매장 등록</h2>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 text-xs">
              <label className="space-y-1">
                <span className="font-semibold text-slate-700">매장 코드</span>
                <input
                  type="text"
                  required
                  placeholder="CK-SEONGSU"
                  value={storeCode}
                  onChange={(e) => setStoreCode(e.target.value)}
                  className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
                />
              </label>
              <label className="space-y-1">
                <span className="font-semibold text-slate-700">매장명</span>
                <input
                  type="text"
                  required
                  placeholder="성수직영점"
                  value={storeName}
                  onChange={(e) => setStoreName(e.target.value)}
                  className="w-full rounded-xl border border-slate-200 px-3 py-2"
                />
              </label>
              <label className="space-y-1">
                <span className="font-semibold text-slate-700">사업자등록번호</span>
                <input
                  type="text"
                  required
                  placeholder="123-45-67890"
                  value={bizNo}
                  onChange={(e) => setBizNo(e.target.value)}
                  className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
                />
              </label>
            </div>
            <button
              type="submit"
              disabled={savingStore}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
            >
              {savingStore ? "등록 중..." : "매장 등록"}
            </button>
          </form>

          <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs overflow-x-auto">
            <table className="w-full text-left text-xs border-collapse">
              <thead>
                <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                  <th className="py-2 pr-3">매장 코드</th>
                  <th className="py-2 pr-3">매장명</th>
                  <th className="py-2 pr-3">사업자등록번호</th>
                  <th className="py-2 pr-3">상태</th>
                  <th className="py-2 text-right">상태 전환</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {stores.map((s) => (
                  <tr key={s.id}>
                    <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{s.storeCode}</td>
                    <td className="py-3 pr-3 font-medium text-slate-900">{s.name}</td>
                    <td className="py-3 pr-3 font-mono text-slate-600">{s.businessRegistrationNo}</td>
                    <td className="py-3 pr-3">
                      <span
                        className={cn(
                          "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                          s.status === "ACTIVE" && "bg-emerald-100 text-emerald-700",
                          s.status === "INACTIVE" && "bg-amber-100 text-amber-800",
                          s.status === "CLOSED" && "bg-rose-100 text-rose-700"
                        )}
                      >
                        {s.status}
                      </span>
                    </td>
                    <td className="py-3 text-right space-x-1.5">
                      {s.status !== "ACTIVE" && (
                        <button
                          type="button"
                          onClick={() => void handleToggleStoreStatus(s, "ACTIVE")}
                          className="rounded-lg border border-emerald-200 bg-emerald-50 px-2.5 py-1 text-[11px] font-semibold text-emerald-700 hover:bg-emerald-100 cursor-pointer"
                        >
                          활성 전환
                        </button>
                      )}
                      {s.status === "ACTIVE" && (
                        <button
                          type="button"
                          onClick={() => void handleToggleStoreStatus(s, "INACTIVE")}
                          className="rounded-lg border border-amber-200 bg-amber-50 px-2.5 py-1 text-[11px] font-semibold text-amber-800 hover:bg-amber-100 cursor-pointer"
                        >
                          비활성 전환
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>
        </div>
      )}

      {/* Tab 2: Users */}
      {activeTab === "users" && (
        <div className="space-y-6">
          <form onSubmit={(e) => void handleCreateUser(e)} className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
            <h2 className="text-sm font-bold text-slate-900 flex items-center gap-1.5">
              <UserPlus className="h-4 w-4 text-indigo-600" />
              신규 사용자 계정 생성
            </h2>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 text-xs">
              <label className="space-y-1">
                <span className="font-semibold text-slate-700">사용자 이메일</span>
                <input
                  type="email"
                  required
                  value={newEmail}
                  onChange={(e) => setNewEmail(e.target.value)}
                  placeholder="ops@settlebook.dev"
                  className="w-full rounded-xl border border-slate-200 px-3 py-2"
                />
              </label>
              <label className="space-y-1">
                <span className="font-semibold text-slate-700">초기 비밀번호</span>
                <input
                  type="password"
                  required
                  minLength={8}
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  placeholder="영문+숫자 8자 이상"
                  className="w-full rounded-xl border border-slate-200 px-3 py-2"
                />
              </label>
              <label className="space-y-1">
                <span className="font-semibold text-slate-700">역할</span>
                <select
                  value={newRole}
                  onChange={(e) => setNewRole(e.target.value as "FINANCE_VIEWER" | "TENANT_ADMIN")}
                  className="w-full rounded-xl border border-slate-200 px-3 py-2 bg-white"
                >
                  <option value="FINANCE_VIEWER">FINANCE_VIEWER (읽기 전용)</option>
                  <option value="TENANT_ADMIN">TENANT_ADMIN (테넌트 관리자)</option>
                </select>
              </label>
            </div>
            <button
              type="submit"
              disabled={savingUser}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
            >
              {savingUser ? "생성 중..." : "사용자 생성"}
            </button>
          </form>

          <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs overflow-x-auto">
            <p className="text-[11px] text-slate-500 mb-3">
              최후 1명의 활성 테넌트 관리자(TENANT_ADMIN)는 계정 잠김 방지를 위해 비활성화·강등할 수 없습니다.
            </p>
            <table className="w-full text-left text-xs border-collapse">
              <thead>
                <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                  <th className="py-2 pr-3">이메일</th>
                  <th className="py-2 pr-3">역할</th>
                  <th className="py-2 pr-3">활성 상태</th>
                  <th className="py-2 pr-3">생성 시각</th>
                  <th className="py-2 text-right">조치</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {users.map((u) => (
                  <tr key={u.id}>
                    <td className="py-3 pr-3 font-mono text-slate-800">{u.email}</td>
                    <td className="py-3 pr-3 font-semibold text-indigo-700">{u.role}</td>
                    <td className="py-3 pr-3">
                      <span
                        className={cn(
                          "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                          u.enabled ? "bg-emerald-100 text-emerald-700" : "bg-slate-200 text-slate-600"
                        )}
                      >
                        {u.enabled ? "ACTIVE" : "DISABLED"}
                      </span>
                    </td>
                    <td className="py-3 pr-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(u.createdAt)}</td>
                    <td className="py-3 text-right">
                      <button
                        type="button"
                        onClick={() => void handleToggleUserEnabled(u)}
                        className="rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 cursor-pointer"
                      >
                        {u.enabled ? "비활성화" : "활성화"}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>
        </div>
      )}

      {/* Tab 3: Webhook HMAC Secrets */}
      {activeTab === "secrets" && (
        <div className="space-y-6">
          {rotatedSecretOnce && (
            <section className="rounded-2xl border border-rose-300 bg-rose-50 p-5 shadow-xs space-y-2">
              <div className="flex items-center justify-between">
                <h3 className="text-xs font-bold text-rose-900 flex items-center gap-1.5">
                  <ShieldAlert className="h-4 w-4 text-rose-600" />
                  1회성 새 웹훅 비밀키 ({rotatedSecretOnce.platformCode}) — 이 화면을 벗어나면 다시 조회할 수 없습니다
                </h3>
                <button
                  type="button"
                  onClick={() => setRotatedSecretOnce(null)}
                  className="text-[11px] font-semibold text-rose-700 underline cursor-pointer"
                >
                  닫기
                </button>
              </div>
              <pre className="rounded-xl bg-slate-950 text-emerald-300 p-3 text-xs font-mono break-all select-all">
                {rotatedSecretOnce.rawSecretOnce}
              </pre>
            </section>
          )}

          <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <h2 className="text-sm font-bold text-slate-900">플랫폼별 웹훅 HMAC-SHA256 비밀키</h2>
                <p className="text-xs text-slate-500 mt-0.5">
                  조회 API는 항상 마스킹된 값만 반환하며, 회전 시 기존 키는 즉시 무효화되고 새 256비트 키가 1회만 발급됩니다.
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                {PLATFORMS.map((platform) => (
                  <button
                    key={platform}
                    type="button"
                    disabled={rotatingPlatform !== null}
                    onClick={() => void handleRotateSecret(platform)}
                    className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-50 cursor-pointer"
                  >
                    <KeyRound className="h-3.5 w-3.5 text-amber-300" />
                    {rotatingPlatform === platform ? `${platform} 회전 중...` : `${platform} 비밀키 즉시 회전`}
                  </button>
                ))}
              </div>
            </div>

            <div className="rounded-xl border border-indigo-200 bg-indigo-50/40 p-3.5 text-[11px] text-slate-700 leading-relaxed space-y-1">
              <p className="font-bold text-slate-900">비밀키 회전 직후 반드시 이어서 수행할 절차</p>
              <p>
                ① 회전 직후 상단에 1회만 표시되는 256비트 새 비밀키를 복사합니다 →
                ② 해당 배달 플랫폼 웹훅 설정(또는 시뮬레이터)의 서명 키를 새 값으로 교체합니다 →
                ③ 교체 직후부터 구 키 서명은 WebhookSignatureVerificationFilter에서 즉시 401로 차단되며, 새 키로 서명된 요청만 5분 허용 창 안에서 통과합니다.
              </p>
            </div>

            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                    <th className="py-2 pr-3">플랫폼</th>
                    <th className="py-2 pr-3">마스킹 키</th>
                    <th className="py-2 pr-3">상태</th>
                    <th className="py-2 pr-3">발급 시각</th>
                    <th className="py-2">만료(회전) 시각</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {secrets.map((sec) => (
                    <tr key={sec.id}>
                      <td className="py-3 pr-3 font-mono font-semibold text-slate-800">{sec.platformCode}</td>
                      <td className="py-3 pr-3 font-mono text-indigo-700">{sec.maskedSecret}</td>
                      <td className="py-3 pr-3">
                        <span
                          className={cn(
                            "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                            sec.active ? "bg-emerald-100 text-emerald-700" : "bg-slate-200 text-slate-600"
                          )}
                        >
                          {sec.active ? "ACTIVE" : "ROTATED"}
                        </span>
                      </td>
                      <td className="py-3 pr-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(sec.createdAt)}</td>
                      <td className="py-3 font-mono text-[11px] text-slate-500">{formatKstDateTime(sec.rotatedAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>
        </div>
      )}

      {/* Tab 4: Ops Status & Retention Purge */}
      {activeTab === "ops" && (
        <div className="space-y-6">
          <section className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
            <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
              <p className="text-[11px] text-slate-500">활성 리비전</p>
              <p className="font-mono font-bold text-slate-900 mt-1 truncate">{opsStatus?.revision ?? "-"}</p>
            </div>
            <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
              <p className="text-[11px] text-slate-500">회계 기간 마감 기준일</p>
              <p className="font-mono font-bold text-indigo-700 mt-1">
                {opsStatus?.accountingClosedThroughDate ?? "미마감 (전체 개방)"}
              </p>
            </div>
            <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
              <p className="text-[11px] text-slate-500">활성 매장 · 사용자 · 비밀키</p>
              <p className="font-bold text-slate-900 tabular-nums mt-1">
                {opsStatus ? `${opsStatus.activeStoreCount} / ${opsStatus.activeUserCount} / ${opsStatus.activeWebhookSecretCount}` : "-"}
              </p>
            </div>
            <div className="bg-white rounded-2xl border border-slate-200/80 p-4 shadow-xs">
              <p className="text-[11px] text-slate-500">전표 대기 · 실패 · 격리 / 아웃박스</p>
              <p className="font-bold text-slate-900 tabular-nums mt-1">
                {opsStatus
                  ? `${opsStatus.pendingVoucherCount} · ${opsStatus.failedVoucherCount} · ${opsStatus.deadLetterVoucherCount} / ${opsStatus.pendingOutboxCount}`
                  : "-"}
              </p>
            </div>
          </section>

          <section className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 className="text-sm font-bold text-slate-900">데이터 보존 정리 · 월별 파티션 점검</h2>
                <p className="text-xs text-slate-500 mt-0.5">
                  만료 리프레시 토큰과 전송 완료된 아웃박스 행을 제한된 배치로 정리하고 향후 월별 파티션 존재 여부를 점검합니다.
                </p>
              </div>
              <button
                type="button"
                disabled={purging}
                onClick={() => void handleRetentionPurge()}
                className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-4 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-50 cursor-pointer"
              >
                <Trash2 className="h-3.5 w-3.5" />
                {purging ? "실행 중..." : "보존 정리 · 파티션 점검 실행"}
              </button>
            </div>
            {lastPurge && (
              <div className="rounded-xl bg-emerald-50 border border-emerald-200 p-4 text-xs text-emerald-900 space-y-1">
                <p className="font-bold">
                  보존 정리 완료 ({formatKstDateTime(lastPurge.executedAt)})
                </p>
                <p className="tabular-nums">
                  만료 토큰 {lastPurge.purgedExpiredRefreshTokens}건 정리 · 완료 아웃박스 {lastPurge.purgedPublishedOutboxEvents}건 정리 · 누락 파티션{" "}
                  {lastPurge.missingUpcomingPartitions.length}건 · 단계 오류 {lastPurge.stepErrors.length}건
                </p>
              </div>
            )}
          </section>
        </div>
      )}
    </div>
  );
}
