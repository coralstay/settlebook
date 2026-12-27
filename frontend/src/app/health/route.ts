// ---
// title: frontend/src/app/health/route.ts
// description: 'Google Cloud Run Google Frontend(GFE) 비예약 경로(/health) Next.js Route Handler 외부 헬스 엔드포인트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] Google Cloud Run 앞단의 Google Frontend(GFE)는 /_ah/* 및 /healthz 같은 z로 끝나는 일부 예약 경로를
//   컨테이너 도달 전에 Google 자체 HTTP 404로 차단한다(Issue #94 실측 확인). 외부 HTTPS 프로브(check_deploy_status.py·
//   deploy-cloudrun.yml·rollout-control.yml·canary-watchdog.yml)가 컨테이너까지 정상 도달할 수 있는 비예약 경로(/health)가 필요하다.
// [동작] GET /health 요청에 Cache-Control: no-store 헤더와 text/plain 본문 "ok\n"(HTTP 200)을 반환한다.
// [확인] npm --prefix frontend run verify, e2e/platform.spec.ts 및 Cloud Run 라이브 HTTPS 프로브로 검증한다.
// [한계] 프론트엔드 프로세스 응답 가능 여부만 확인하며 백엔드·데이터베이스 연결 검증은 /.well-known/jwks.json 프록시 프로브가 담당한다.

import { NextResponse } from "next/server";

export const dynamic = "force-dynamic";

export function GET() {
  return new NextResponse("ok\n", {
    status: 200,
    headers: {
      "Content-Type": "text/plain; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}
