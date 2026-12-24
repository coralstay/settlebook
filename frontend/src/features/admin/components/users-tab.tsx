// ---
// title: frontend/src/features/admin/components/users-tab.tsx
// description: '운영 관리 콘솔(/admin) 사용자 생성·권한 전환·연속 실패 잠금 해제·TOTP MFA 초기화 탭 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 사용자 테이블 행과 조치 버튼 분기를 UserTableRow 컴포넌트로 분리해
//   매핑 콜백의 순환 복잡도를 낮추고 KISA 계정 통제 UI를 명확히 읽히도록 만든다.
// [동작] KISA 비밀번호 규칙 안내가 포함된 사용자 생성 폼과, 계정 상태·실패 횟수·잠금 여부·TOTP 활성 여부·
//   비밀번호 변경 시각 및 잠금 해제/MFA 초기화/비활성화 버튼을 렌더링한다.
// [확인] src/app/admin/page.test.tsx 및 e2e/admin-console.spec.ts로 검증한다.
// [한계] 비밀번호 초기화 이메일 발송 대신 계정 비활성화·신규 생성 또는 자가 비밀번호 변경 흐름을 사용한다.

"use client";

import { type SubmitEvent, useState } from "react";
import { ShieldCheck, Unlock, UserPlus } from "lucide-react";
import type { AdminUserView } from "@/api/types";
import { cn, formatKstDateTime } from "@/lib/format";

interface UsersTabProps {
  users: AdminUserView[];
  onCreateUser: (payload: {
    email: string;
    password: string;
    role: "TENANT_ADMIN" | "FINANCE_VIEWER";
  }) => Promise<void>;
  onToggleUserEnabled: (user: AdminUserView) => Promise<void>;
  onUnlockUser: (user: AdminUserView) => Promise<void>;
  onResetUserMfa: (user: AdminUserView) => Promise<void>;
}

function UserRowActions({
  user,
  onToggleUserEnabled,
  onUnlockUser,
  onResetUserMfa,
}: {
  readonly user: AdminUserView;
  readonly onToggleUserEnabled: (user: AdminUserView) => Promise<void>;
  readonly onUnlockUser: (user: AdminUserView) => Promise<void>;
  readonly onResetUserMfa: (user: AdminUserView) => Promise<void>;
}) {
  const canUnlock = user.locked || user.failedLoginAttempts > 0;
  return (
    <td className="py-3 text-right space-x-1.5 whitespace-nowrap">
      {canUnlock && (
        <button
          type="button"
          onClick={() => void onUnlockUser(user)}
          className="inline-flex items-center gap-1 rounded-lg border border-amber-200 bg-amber-50 px-2.5 py-1 text-[11px] font-semibold text-amber-800 hover:bg-amber-100 cursor-pointer"
        >
          <Unlock className="h-3 w-3" />
          잠금 해제
        </button>
      )}
      {user.totpEnabled && (
        <button
          type="button"
          onClick={() => void onResetUserMfa(user)}
          className="rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-1 text-[11px] font-semibold text-indigo-700 hover:bg-indigo-100 cursor-pointer"
        >
          MFA 초기화
        </button>
      )}
      <button
        type="button"
        onClick={() => void onToggleUserEnabled(user)}
        className="rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 cursor-pointer"
      >
        {user.enabled ? "비활성화" : "활성화"}
      </button>
    </td>
  );
}

function UserTableRow({
  user,
  onToggleUserEnabled,
  onUnlockUser,
  onResetUserMfa,
}: {
  readonly user: AdminUserView;
  readonly onToggleUserEnabled: (user: AdminUserView) => Promise<void>;
  readonly onUnlockUser: (user: AdminUserView) => Promise<void>;
  readonly onResetUserMfa: (user: AdminUserView) => Promise<void>;
}) {
  const passwordChangedLabel = formatKstDateTime(user.passwordChangedAt ?? user.createdAt);

  return (
    <tr>
      <td className="py-3 pr-3 font-mono text-slate-800">{user.email}</td>
      <td className="py-3 pr-3 font-semibold text-indigo-700">{user.role}</td>
      <td className="py-3 pr-3">
        <span
          className={cn(
            "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
            user.enabled ? "bg-emerald-100 text-emerald-700" : "bg-slate-200 text-slate-600"
          )}
        >
          {user.enabled ? "ACTIVE" : "DISABLED"}
        </span>
      </td>
      <td className="py-3 pr-3">
        {user.locked ? (
          <span className="rounded-full bg-rose-100 px-2.5 py-0.5 text-[10px] font-bold text-rose-700">
            LOCKED ({user.failedLoginAttempts}회)
          </span>
        ) : (
          <span className="font-mono text-[11px] text-slate-500 tabular-nums">
            실패 {user.failedLoginAttempts}회
          </span>
        )}
      </td>
      <td className="py-3 pr-3">
        <span
          className={cn(
            "inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[10px] font-bold",
            user.totpEnabled ? "bg-indigo-100 text-indigo-700" : "bg-slate-100 text-slate-500"
          )}
        >
          {user.totpEnabled && <ShieldCheck className="h-3 w-3" />}
          {user.totpEnabled ? "TOTP ON" : "OFF"}
        </span>
      </td>
      <td className="py-3 pr-3 font-mono text-[11px] text-slate-500">{passwordChangedLabel}</td>
      <UserRowActions
        user={user}
        onToggleUserEnabled={onToggleUserEnabled}
        onUnlockUser={onUnlockUser}
        onResetUserMfa={onResetUserMfa}
      />
    </tr>
  );
}

export function UsersTab({
  users,
  onCreateUser,
  onToggleUserEnabled,
  onUnlockUser,
  onResetUserMfa,
}: UsersTabProps) {
  const [newEmail, setNewEmail] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [newRole, setNewRole] = useState<"FINANCE_VIEWER" | "TENANT_ADMIN">("FINANCE_VIEWER");
  const [saving, setSaving] = useState(false);

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (saving) return;
    setSaving(true);
    try {
      await onCreateUser({
        email: newEmail.trim(),
        password: newPassword,
        role: newRole,
      });
      setNewEmail("");
      setNewPassword("");
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="space-y-6">
      <form
        onSubmit={(event) => void handleSubmit(event)}
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4"
      >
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
              onChange={(event) => setNewEmail(event.target.value)}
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
              onChange={(event) => setNewPassword(event.target.value)}
              placeholder="3종 8자+ 또는 2종 10자+"
              className="w-full rounded-xl border border-slate-200 px-3 py-2"
            />
          </label>
          <label className="space-y-1">
            <span className="font-semibold text-slate-700">역할</span>
            <select
              value={newRole}
              onChange={(event) => setNewRole(event.target.value as "FINANCE_VIEWER" | "TENANT_ADMIN")}
              className="w-full rounded-xl border border-slate-200 px-3 py-2 bg-white"
            >
              <option value="FINANCE_VIEWER">FINANCE_VIEWER (읽기 전용)</option>
              <option value="TENANT_ADMIN">TENANT_ADMIN (테넌트 관리자)</option>
            </select>
          </label>
        </div>
        <p className="text-[11px] text-slate-500">
          KISA 비밀번호 규칙: 대·소문자·숫자·특수문자 중 3종 조합 8자 이상 또는 2종 조합 10자 이상, 공백·4연속 동일문자·이메일 식별자 포함 금지.
        </p>
        <button
          type="submit"
          disabled={saving}
          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
        >
          {saving ? "생성 중..." : "사용자 생성"}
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
              <th className="py-2 pr-3">잠금 · 실패</th>
              <th className="py-2 pr-3">2차 인증</th>
              <th className="py-2 pr-3">비밀번호 변경</th>
              <th className="py-2 text-right">조치</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {users.map((user) => (
              <UserTableRow
                key={user.id}
                user={user}
                onToggleUserEnabled={onToggleUserEnabled}
                onUnlockUser={onUnlockUser}
                onResetUserMfa={onResetUserMfa}
              />
            ))}
          </tbody>
        </table>
      </section>
    </div>
  );
}
