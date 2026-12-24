// ---
// title: frontend/src/features/admin/index.ts
// description: 'admin 도메인 기능 모듈의 공개 진입점(Bulletproof React Public API 배럴)'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 외부 라우트·셸·타 도메인이 admin 내부 폴더(components/hooks/model)에 직접 결합하지 않도록 공개 API 경계를 고정한다.
// [동작] admin 기능의 외부 공개 컴포넌트·훅·모델 심볼만 배럴로 재수출한다.
// [확인] src/test/frontend-architecture.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 내부 전용 컴포넌트·헬퍼는 이 배럴에 노출하지 않는다.

export * from "./components/compliance-audit-tab";
export * from "./components/ops-tab";
export * from "./components/secrets-tab";
export * from "./components/stores-tab";
export * from "./components/ui-profile-tab";
export * from "./components/users-tab";
export * from "./hooks/use-admin-console";
