// ---
// title: frontend/src/api/client.ts
// description: 'Settlebook 백엔드 및 외부 시뮬레이터의 도메인별 API 모듈을 단일 진입점으로 조합하는 타입 안전 HTTP 클라이언트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-27'
// ---
// [왜] Next.js 운영 콘솔의 모든 업무 화면이 단일 import(@/api/client)로 API를 호출하면서도, 내부 구현은
//   http-core·auth-api·settlement-api·admin-api·experiment-sim-api 5개 모듈로 분리해 가독성을 확보해야 한다.
// [동작] http-core의 공통 오류·세션 동기화 유틸리티와 4개 도메인 API 모듈을 apiClient 객체로 합성해 내보낸다.
// [확인] src/api/client.test.ts, npm --prefix frontend run verify 및 Playwright 전체 36건으로 검증한다.
// [한계] 오프라인 요청 큐잉이나 네트워크 단절 시 지수 백오프 자동 재전송은 제공하지 않는다.

import { adminApi } from "./admin-api";
import { analyticsApi } from "./analytics-api";
import { authApi } from "./auth-api";
import { experimentSimApi } from "./experiment-sim-api";
import { settlementApi } from "./settlement-api";

export type * from "./types";
export {
  ApiError,
  broadcastAuthEvent,
  getOrCreateStickyCohortId,
  getScopedSuperAdminTenantId,
  invalidateInFlightAuthOperations,
  isDefinitiveAuthRejection,
  registerSessionSyncHandler,
  subscribeAuthBroadcast,
  syncKnownSession,
  syncScopedSuperAdminTenantId,
} from "./http-core";

export const apiClient = {
  ...authApi,
  ...settlementApi,
  ...adminApi,
  ...experimentSimApi,
  ...analyticsApi,
};
