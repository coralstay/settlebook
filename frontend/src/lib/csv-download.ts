// ---
// title: frontend/src/lib/csv-download.ts
// description: '브라우저에서 인증된 CSV 응답 문자열을 파일 다운로드로 트리거하는 경량 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-22'
// ---
// [왜] JWT Bearer 인증 헤더로 내려받은 CSV 텍스트를 브라우저 파일 저장 대화상자로 일관되게 전달해야 한다.
// [동작] UTF-8 text/csv Blob과 임시 Object URL을 생성해 앵커 클릭을 트리거한 뒤 즉시 URL을 해제한다.
// [확인] src/app/ledgers/page.test.tsx 및 npm run typecheck / npm run build로 검증한다.
// [한계] 대용량 스트리밍 다운로드는 다루지 않으며 백엔드 상한 이내 응답 문자열을 대상으로 한다.

export function triggerCsvDownload(
  filename: string,
  content: string,
  mimeType = "text/csv;charset=utf-8;"
): void {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  // Delay object URL revocation so Safari/WebKit finishes reading the Blob stream before cleanup
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
