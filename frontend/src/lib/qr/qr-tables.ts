// ---
// title: frontend/src/lib/qr/qr-tables.ts
// description: 'ISO/IEC 18004 QR 버전 1~10(오류 정정 수준 M) 규격 테이블과 BCH 포맷·버전 비트 계산 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] 486줄 단일 qr-svg.ts에서 정적 규격 테이블과 BCH 비트 계산을 분리해 파일 길이와 인지 부하를 낮춘다.
// [동작] ISO/IEC 18004 Table 9 및 Annex E 정렬 좌표를 정의하고, 입력 바이트 길이에 맞는 최소 버전을 선택하며
//   포맷 정보(BCH 15,5)와 버전 정보(BCH 18,6) 비트를 계산한다.
// [확인] src/lib/qr-svg.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] Byte 모드 ECC-M 버전 1~10(UTF-8 213바이트 이하) 범위만 지원한다.

export interface QrSvgResult {
  readonly version: number;
  readonly size: number;
  readonly quietZone: number;
  readonly viewBoxSize: number;
  readonly modules: readonly (readonly boolean[])[];
  readonly svgPath: string;
}

export interface QrVersionSpec {
  readonly version: number;
  readonly totalCodewords: number;
  readonly eccPerBlock: number;
  readonly group1Blocks: number;
  readonly group1Data: number;
  readonly group2Blocks: number;
  readonly group2Data: number;
  readonly alignments: readonly number[];
}

const ECC_LEVEL_M_FORMAT_BITS = 0b00;
const FORMAT_MASK = 0x5412;
const FORMAT_GENERATOR = 0x537;
const VERSION_GENERATOR = 0x1f25;

// ISO/IEC 18004 Table 9 (ECC Level M) & Annex E alignment center coordinates for Versions 1..10.
export const VERSION_SPECS_M: readonly QrVersionSpec[] = [
  { version: 1, totalCodewords: 26, eccPerBlock: 10, group1Blocks: 1, group1Data: 16, group2Blocks: 0, group2Data: 0, alignments: [] },
  { version: 2, totalCodewords: 44, eccPerBlock: 16, group1Blocks: 1, group1Data: 28, group2Blocks: 0, group2Data: 0, alignments: [6, 18] },
  { version: 3, totalCodewords: 70, eccPerBlock: 26, group1Blocks: 1, group1Data: 44, group2Blocks: 0, group2Data: 0, alignments: [6, 22] },
  { version: 4, totalCodewords: 100, eccPerBlock: 18, group1Blocks: 2, group1Data: 32, group2Blocks: 0, group2Data: 0, alignments: [6, 26] },
  { version: 5, totalCodewords: 134, eccPerBlock: 24, group1Blocks: 2, group1Data: 43, group2Blocks: 0, group2Data: 0, alignments: [6, 30] },
  { version: 6, totalCodewords: 172, eccPerBlock: 16, group1Blocks: 4, group1Data: 27, group2Blocks: 0, group2Data: 0, alignments: [6, 34] },
  { version: 7, totalCodewords: 196, eccPerBlock: 18, group1Blocks: 4, group1Data: 31, group2Blocks: 0, group2Data: 0, alignments: [6, 22, 38] },
  { version: 8, totalCodewords: 242, eccPerBlock: 22, group1Blocks: 2, group1Data: 38, group2Blocks: 2, group2Data: 39, alignments: [6, 24, 42] },
  { version: 9, totalCodewords: 292, eccPerBlock: 22, group1Blocks: 3, group1Data: 36, group2Blocks: 2, group2Data: 37, alignments: [6, 26, 46] },
  { version: 10, totalCodewords: 346, eccPerBlock: 26, group1Blocks: 4, group1Data: 43, group2Blocks: 1, group2Data: 44, alignments: [6, 28, 50] },
];

export function computeFormatBits(maskPattern: number): number {
  const payload = (ECC_LEVEL_M_FORMAT_BITS << 3) | (maskPattern & 0b111);
  let remainder = payload << 10;
  for (let bitIndex = 14; bitIndex >= 10; bitIndex -= 1) {
    if (((remainder >> bitIndex) & 1) !== 0) {
      remainder ^= FORMAT_GENERATOR << (bitIndex - 10);
    }
  }
  return ((payload << 10) | remainder) ^ FORMAT_MASK;
}

export function computeVersionBits(version: number): number {
  let remainder = version << 12;
  for (let bitIndex = 17; bitIndex >= 12; bitIndex -= 1) {
    if (((remainder >> bitIndex) & 1) !== 0) {
      remainder ^= VERSION_GENERATOR << (bitIndex - 12);
    }
  }
  return (version << 12) | remainder;
}

export function selectVersionSpec(byteLength: number): QrVersionSpec {
  for (const spec of VERSION_SPECS_M) {
    const dataCapacity = spec.group1Blocks * spec.group1Data + spec.group2Blocks * spec.group2Data;
    const countBits = spec.version <= 9 ? 8 : 16;
    const maxBytes = Math.floor((dataCapacity * 8 - (4 + countBits)) / 8);
    if (byteLength <= maxBytes) {
      return spec;
    }
  }
  throw new RangeError(`QR payload exceeds Version 10-M byte capacity (213 bytes): ${byteLength}`);
}
