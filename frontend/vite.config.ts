// ---
// title: Settlebook 프론트엔드 Vite 빌드 및 개발 프록시 설정
// description: 'React 플러그인을 활성화하고 로컬 개발 서버(포트 5173)에서 /api, /sim, /erp 경로를 백엔드와 시뮬레이터로 프록시한다.'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 로컬 개발 중 브라우저 교차 출처 리소스 공유(CORS) 제약 없이 운영 콘솔이 백엔드 API와
//   외부 배달·회계 시뮬레이터를 동일 출처 경로로 호출할 수 있게 개발 서버를 구성한다.
// [동작] @vitejs/plugin-react를 등록하고 포트 5173에서 /api를 VITE_API_PROXY_TARGET(기본 8080),
//   /sim과 /erp를 VITE_SIM_PROXY_TARGET(기본 8081) 대상으로 changeOrigin: true 프록시한다.
// [확인] npm run build(tsc --noEmit && vite build)와 Docker 이미지 빌드(settlebook-web)로
//   설정 파싱과 프로덕션 번들 빌드를 검증했다. 로컬 개발 프록시 런타임 및 브라우저 종단 간 검증은 미검증 상태다.
// [한계] server.proxy 설정은 로컬 vite dev 서버에만 적용되며, 컨테이너 배포 시 경로 라우팅은
//   별도의 frontend/nginx.conf 설정이 담당한다.

import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      "/api": {
        target: process.env.VITE_API_PROXY_TARGET ?? "http://localhost:8080",
        changeOrigin: true,
      },
      "/sim": {
        target: process.env.VITE_SIM_PROXY_TARGET ?? "http://localhost:8081",
        changeOrigin: true,
      },
      "/erp": {
        target: process.env.VITE_SIM_PROXY_TARGET ?? "http://localhost:8081",
        changeOrigin: true,
      },
    },
  },
});
