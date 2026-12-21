// ---
// title: frontend/src/app/.well-known/security.txt/route.ts
// description: 'RFC 9116 취약점 공개 정책 (/.well-known/security.txt) Next.js Route Handler'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] RFC 9116 표준에 따라 보안 연구자 및 고객사가 취약점 제보 연락처·정책·만료일을
//   공개 웹 진입점(settlebook-web standalone 컨테이너 포함)의 /.well-known/security.txt 경로에서 조회할 수 있어야 한다.
// [동작] GET /.well-known/security.txt 요청에 text/plain; charset=utf-8 본문과 24시간 Cache-Control 헤더를 반환한다.
// [확인] e2e/platform.spec.ts 및 npm run verify로 검증한다.
// [한계] PGP 서명 블록은 상용 조직 보안 메일 키 발급 시 별도 서명본으로 교체한다.

import { NextResponse } from "next/server";

export const dynamic = "force-dynamic";

const SECURITY_TXT = [
  "Contact: mailto:security@settlebook.dev",
  "Expires: 2027-12-31T23:59:59.000Z",
  "Preferred-Languages: ko, en",
  "Canonical: https://settlebook-web-nwdgfa6bwq-du.a.run.app/.well-known/security.txt",
  "Policy: https://github.com/coralstay/settlebook/blob/main/docs/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md",
  "",
].join("\n");

export function GET() {
  return new NextResponse(SECURITY_TXT, {
    status: 200,
    headers: {
      "Content-Type": "text/plain; charset=utf-8",
      "Cache-Control": "public, max-age=86400",
    },
  });
}
