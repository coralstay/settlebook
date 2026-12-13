// ---
// title: frontend/src/app/healthz/route.ts
// description: 'Kubernetes readiness 및 liveness 프로브용 Next.js Route Handler 헬스 엔드포인트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] Google Kubernetes Engine Autopilot과 GCE Ingress가 Next.js standalone 컨테이너의 생존·준비 상태를
//   정적 리소스 오버헤드 없이 즉시 판별할 경량 HTTP 200 엔드포인트가 필요하다.
// [동작] GET /healthz 요청에 Cache-Control: no-store 헤더와 본문 "ok\n" (HTTP 200)을 반환한다.
// [확인] Next.js 프로덕션 빌드 및 GKE Autopilot readinessProbe·livenessProbe 정상 통과로 검증한다.
// [한계] 프론트엔드 프로세스 생존 여부만 확인하며 백엔드 데이터베이스 연결 상태는 검사하지 않는다.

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
