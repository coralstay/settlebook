// ---
// title: frontend/src/lib/errors.ts
// description: '알 수 없는 예외(unknown)를 사용자 표시용 오류 메시지로 정규화하는 순수 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] 여러 훅과 페이지의 catch 블록마다 `error instanceof Error ? error.message : fallback` 분기를 중복 작성하면
//   순환 복잡도와 보일러플레이트가 불필요하게 증가한다.
// [동작] Error 인스턴스의 비어 있지 않은 message를 반환하고 그 외에는 호출자가 지정한 기본 한국어 안내문을 반환한다.
// [확인] npm --prefix frontend run verify 및 기존 Vitest 스위트로 검증한다.
// [한계] 구조화된 HTTP 오류 코드 추출은 `@/api/client`의 `ApiError` 타입 가드를 함께 사용한다.

export function toErrorMessage(error: unknown, fallbackMessage: string): string {
  if (error instanceof Error && error.message.trim() !== "") {
    return error.message;
  }
  return fallbackMessage;
}
