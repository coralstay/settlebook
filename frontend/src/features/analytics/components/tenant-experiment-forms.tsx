// ---
// title: frontend/src/features/analytics/components/tenant-experiment-forms.tsx
// description: '테넌트별 커스텀 A/B 실험 신규 등록·수정 폼 배럴 재수출 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 신규 등록 폼(create-tenant-experiment-form.tsx)과 수정 폼(edit-tenant-experiment-form.tsx)을
//   각각 독립 파일로 분리하되 기존 임포트 경로 호환성을 유지한다.
// [동작] CreateTenantExperimentForm과 EditTenantExperimentForm을 그대로 재수출한다.
// [확인] src/app/labs/ux-analytics/page.test.tsx 및 npm run typecheck로 검증한다.
// [한계] 신규 호출부는 필요 시 개별 폼 모듈을 직접 임포트해도 무방하다.

export { CreateTenantExperimentForm } from "@/features/analytics/components/create-tenant-experiment-form";
export { EditTenantExperimentForm } from "@/features/analytics/components/edit-tenant-experiment-form";
