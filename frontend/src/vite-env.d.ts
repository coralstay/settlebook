// ---
// title: Vite 클라이언트 전역 타입 선언
// description: 'TypeScript 컴파일러가 import.meta.env 및 정적 자산 임포트를 인식할 수 있도록 Vite 클라이언트 타입 참조를 선언한다.'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] frontend/src/api/client.ts 등에서 사용하는 import.meta.env 속성이 strict TypeScript
//   검사에서 타입 오류 없이 해석되도록 Vite 제공 클라이언트 타입을 포함해야 한다.
// [동작] TypeScript 삼중 슬래시 참조 지시문으로 vite/client 타입 정의를 전역 컴파일 문맥에 불러온다.
// [확인] npm run build(tsc --noEmit && vite build)와 Docker 이미지 빌드(settlebook-web)로
//   import.meta.env 타입 검사를 검증했다. 브라우저 런타임 종단 간(End-to-End) 확인은 미검증 상태다.
// [한계] Vite 기본 환경 변수 타입만 선언하며 VITE_API_BASE_URL, VITE_SIM_BASE_URL에 대한
//   명시적 ImportMetaEnv 인터페이스 확장은 포함하지 않는다.

/// <reference types="vite/client" />
