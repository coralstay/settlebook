// ---
// title: frontend/src/lib/qr-svg.ts
// description: '외부 네트워크 호출·추가 패키지 없이 RFC 6238 otpauth:// URI를 ISO/IEC 18004 표준 QR 코드 SVG 경로로 생성하는 순수 인코더 파사드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] TOTP 2차 인증 비밀키가 담긴 otpauth:// URI를 외부 QR 이미지 API로 전송하면 비밀키가 제3자 서버에 유출된다.
//   단일 공개 진입점(qr-svg.ts)은 유지하되 규격·리드솔로몬·행렬·마스크 평가를 하위 모듈(src/lib/qr/*)로 분리한다.
// [동작] UTF-8 바이트 인코딩, 버전 선택, 리드-솔로몬 인터리빙, 기능 패턴·부호어 배치, 최적 마스크 선택 후
//   단일 SVG path 문자열과 모듈 행렬을 반환한다.
// [확인] src/lib/qr-svg.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] Byte 모드 ECC-M 버전 1~10(UTF-8 213바이트 이하) 범위만 지원한다.

import { selectOptimalMaskedModules } from "./qr/qr-mask-penalty";
import { createQrMatrix, drawCodewords, drawFunctionPatterns } from "./qr/qr-matrix";
import { computeReedSolomonEcc, encodeDataCodewords, interleaveBlocks } from "./qr/qr-reed-solomon";
import { computeFormatBits, computeVersionBits, type QrSvgResult, selectVersionSpec } from "./qr/qr-tables";

export { computeFormatBits, computeReedSolomonEcc, computeVersionBits, type QrSvgResult };

function buildSvgPath(modules: readonly (readonly boolean[])[], quietZone: number): string {
  const pathCommands: string[] = [];
  for (let rowIndex = 0; rowIndex < modules.length; rowIndex += 1) {
    appendRowPathCommands(pathCommands, modules[rowIndex], rowIndex, quietZone);
  }
  return pathCommands.join("");
}

function appendRowPathCommands(
  pathCommands: string[],
  rowValues: readonly boolean[] | undefined,
  rowIndex: number,
  quietZone: number
): void {
  if (!rowValues) {
    return;
  }
  for (let colIndex = 0; colIndex < rowValues.length; colIndex += 1) {
    if (rowValues[colIndex]) {
      pathCommands.push(`M${colIndex + quietZone},${rowIndex + quietZone}h1v1h-1z`);
    }
  }
}

export function encodeQrSvg(text: string, quietZone = 4): QrSvgResult {
  if (text.length === 0) {
    throw new Error("QR payload must not be empty");
  }
  const bytes = new TextEncoder().encode(text);
  const versionSpec = selectVersionSpec(bytes.length);
  const matrixSize = 17 + 4 * versionSpec.version;

  const dataCodewords = encodeDataCodewords(bytes, versionSpec);
  const finalCodewords = interleaveBlocks(dataCodewords, versionSpec);

  const baseGrid = createQrMatrix(matrixSize);
  drawFunctionPatterns(baseGrid, versionSpec);
  drawCodewords(baseGrid, finalCodewords);

  const optimalModules = selectOptimalMaskedModules(baseGrid);
  return {
    version: versionSpec.version,
    size: matrixSize,
    quietZone,
    viewBoxSize: matrixSize + quietZone * 2,
    modules: optimalModules,
    svgPath: buildSvgPath(optimalModules, quietZone),
  };
}
