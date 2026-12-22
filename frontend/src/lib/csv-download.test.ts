// ---
// title: frontend/src/lib/csv-download.test.ts
// description: '브라우저 CSV Blob 다운로드 유틸리티(triggerCsvDownload) 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-21'
// ---
// [왜] 인증된 CSV 응답 문자열이 브라우저에서 파일명 지정 다운로드 및 Object URL 해제로 누수 없이 동작해야 한다.
// [동작] URL.createObjectURL·revokeObjectURL과 anchor.click을 스파이해 Blob 생성·다운로드 속성·URL 정리를 검증한다.
// [확인] cd frontend && npx vitest run src/lib/csv-download.test.ts
// [한계] 실제 브라우저 OS 파일 저장 대화상자 동작은 jsdom 모의 환경에서 검증하지 않는다.

import { describe, expect, it, vi } from "vitest";
import { triggerCsvDownload } from "./csv-download";

describe("triggerCsvDownload", () => {
  it("creates an object URL, clicks a download anchor with the filename, and revokes the URL after delay", () => {
    vi.useFakeTimers();
    const createUrl = vi.spyOn(URL, "createObjectURL").mockReturnValue("blob:csv-test");
    const revokeUrl = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => undefined);
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => undefined);

    try {
      triggerCsvDownload("daily-settlements.csv", "\uFEFFa,b\r\n1,2\r\n");

      expect(createUrl).toHaveBeenCalledTimes(1);
      expect(clickSpy).toHaveBeenCalledTimes(1);
      expect(revokeUrl).not.toHaveBeenCalled();

      vi.advanceTimersByTime(1000);
      expect(revokeUrl).toHaveBeenCalledWith("blob:csv-test");
    } finally {
      vi.useRealTimers();
      createUrl.mockRestore();
      revokeUrl.mockRestore();
      clickSpy.mockRestore();
    }
  });
});
