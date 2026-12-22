// ---
// title: frontend/src/api/types.ts
// description: '인증·정산·운영관리·실험실 도메인 DTO 계약을 단일 진입점으로 재수출하는 타입 배럴 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-22'
// ---
// [왜] 768줄 단일 타입 파일을 4개 도메인 파일(auth·settlement·admin·experiment)로 분할하면서도
//   기존 @/api/types 및 @/api/client 임포트 경로의 하위 호환성을 100% 유지해야 한다.
// [동작] ./types/auth, ./types/settlement, ./types/admin, ./types/experiment의 모든 공개 타입을 재수출한다.
// [확인] npm --prefix frontend run typecheck 및 npm --prefix frontend run test로 검증한다.
// [한계] 신규 화면은 필요한 도메인 하위 모듈에서 직접 임포트하거나 본 배럴을 통해 일관되게 가져온다.

export * from "./types/auth";
export * from "./types/settlement";
export * from "./types/admin";
export * from "./types/experiment";
export * from "./types/analytics";
