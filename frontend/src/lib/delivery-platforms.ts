// ---
// title: frontend/src/lib/delivery-platforms.ts
// description: '배달 플랫폼 3종(BAEMIN_SIM · COUPANG_EATS_SIM · YOGIYO_SIM) 코드·표시명 단일 정본 상수'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 주문 필터·규칙 미리보기·시뮬레이터·대사·관리자 화면에 흩어져 반복되던 배달 플랫폼 3종 목록을
//   단일 정본 상수로 통합해 신규 플랫폼 추가 시 누락과 오타를 막는다.
// [동작] DELIVERY_PLATFORM_OPTIONS와 DELIVERY_PLATFORM_CODES 불변 배열을 노출한다.
// [확인] npm --prefix frontend run verify로 검증한다.
// [한계] 시뮬레이터 및 백엔드 정규화기(DeliveryPlatformNormalizerRegistry)에 등록된 3개 플랫폼을 기준으로 한다.

export type DeliveryPlatformCode = "BAEMIN_SIM" | "COUPANG_EATS_SIM" | "YOGIYO_SIM";

export interface DeliveryPlatformOption {
  readonly code: DeliveryPlatformCode;
  readonly label: string;
}

export const DELIVERY_PLATFORM_OPTIONS: readonly DeliveryPlatformOption[] = [
  { code: "BAEMIN_SIM", label: "배달의민족 (BAEMIN_SIM)" },
  { code: "COUPANG_EATS_SIM", label: "쿠팡이츠 (COUPANG_EATS_SIM)" },
  { code: "YOGIYO_SIM", label: "요기요 (YOGIYO_SIM)" },
];

export const DELIVERY_PLATFORM_CODES: readonly DeliveryPlatformCode[] = [
  "BAEMIN_SIM",
  "COUPANG_EATS_SIM",
  "YOGIYO_SIM",
];
