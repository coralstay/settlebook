// ---
// title: frontend/src/lib/qr-svg.ts
// description: '외부 네트워크 호출·추가 패키지 없이 RFC 6238 otpauth:// URI를 ISO/IEC 18004 표준 QR 코드 SVG 경로로 생성하는 순수 인코더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] TOTP 2차 인증 비밀키가 담긴 otpauth:// URI를 외부 QR 이미지 API로 전송하면 비밀키가 제3자 서버에 유출된다.
//   외부 의존성 없이 브라우저 메모리 안에서 결정적 ISO/IEC 18004 QR 코드 SVG를 생성해 보안성과 오프라인 완결성을 동시에 확보한다.
// [동작] UTF-8 바이트 모드·오류 정정 수준 M(버전 1~10, 최대 213바이트)으로 GF(256) 리드-솔로몬 오류 정정 부호어와
//   인터리빙을 계산하고, 탐색/정렬/타이밍/포맷(BCH 15,5)/버전(BCH 18,6) 패턴 및 8종 마스크 중 최소 패널티 마스크를
//   적용해 단일 SVG path 문자열과 모듈 행렬을 반환한다.
// [확인] src/lib/qr-svg.test.ts(ISO 18004 포맷·버전 BCH 벡터, 리드-솔로몬 신드롬 0 검증, 탐색/타이밍 패턴 검증)로 확인한다.
// [한계] Byte 모드 ECC-M 버전 1~10(UTF-8 213바이트 이하) 범위만 지원하며, TOTP otpauth:// URI 길이에 최적화되어 있다.

export interface QrSvgResult {
  readonly version: number;
  readonly size: number;
  readonly quietZone: number;
  readonly viewBoxSize: number;
  readonly modules: readonly (readonly boolean[])[];
  readonly svgPath: string;
}

interface VersionSpec {
  readonly version: number;
  readonly totalCodewords: number;
  readonly eccPerBlock: number;
  readonly group1Blocks: number;
  readonly group1Data: number;
  readonly group2Blocks: number;
  readonly group2Data: number;
  readonly alignments: readonly number[];
}

// ISO/IEC 18004 Table 9 (ECC Level M) & Annex E alignment center coordinates for Versions 1..10.
const VERSION_SPECS_M: readonly VersionSpec[] = [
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

const GF_PRIMITIVE = 0x11d;
const ECC_LEVEL_M_FORMAT_BITS = 0b00;
const FORMAT_MASK = 0x5412;
const FORMAT_GENERATOR = 0x537;
const VERSION_GENERATOR = 0x1f25;

function gfMultiply(a: number, b: number): number {
  let result = 0;
  let lhs = a;
  let rhs = b;
  while (rhs > 0) {
    if ((rhs & 1) !== 0) {
      result ^= lhs;
    }
    lhs <<= 1;
    if ((lhs & 0x100) !== 0) {
      lhs ^= GF_PRIMITIVE;
    }
    rhs >>= 1;
  }
  return result;
}

export function computeReedSolomonEcc(data: readonly number[], eccLength: number): number[] {
  const generator = new Array<number>(eccLength).fill(0);
  generator[eccLength - 1] = 1;
  let root = 1;
  for (let i = 0; i < eccLength; i += 1) {
    for (let j = 0; j < eccLength; j += 1) {
      generator[j] = gfMultiply(generator[j] ?? 0, root);
      if (j + 1 < eccLength) {
        generator[j] = (generator[j] ?? 0) ^ (generator[j + 1] ?? 0);
      }
    }
    root = gfMultiply(root, 2);
  }

  const remainder = new Array<number>(eccLength).fill(0);
  for (const byte of data) {
    const factor = byte ^ (remainder[0] ?? 0);
    for (let j = 0; j < eccLength - 1; j += 1) {
      remainder[j] = (remainder[j + 1] ?? 0) ^ gfMultiply(generator[j] ?? 0, factor);
    }
    remainder[eccLength - 1] = gfMultiply(generator[eccLength - 1] ?? 0, factor);
  }
  return remainder;
}

export function computeFormatBits(maskPattern: number): number {
  const data = (ECC_LEVEL_M_FORMAT_BITS << 3) | (maskPattern & 0b111);
  let rem = data << 10;
  for (let bit = 14; bit >= 10; bit -= 1) {
    if (((rem >> bit) & 1) !== 0) {
      rem ^= FORMAT_GENERATOR << (bit - 10);
    }
  }
  return ((data << 10) | rem) ^ FORMAT_MASK;
}

export function computeVersionBits(version: number): number {
  let rem = version << 12;
  for (let bit = 17; bit >= 12; bit -= 1) {
    if (((rem >> bit) & 1) !== 0) {
      rem ^= VERSION_GENERATOR << (bit - 12);
    }
  }
  return (version << 12) | rem;
}

function selectVersionSpec(byteLength: number): VersionSpec {
  for (const spec of VERSION_SPECS_M) {
    const dataCapacity = spec.group1Blocks * spec.group1Data + spec.group2Blocks * spec.group2Data;
    const countBits = spec.version <= 9 ? 8 : 16;
    const headerBits = 4 + countBits;
    const maxBytes = Math.floor((dataCapacity * 8 - headerBits) / 8);
    if (byteLength <= maxBytes) {
      return spec;
    }
  }
  throw new RangeError(`QR payload exceeds Version 10-M byte capacity (213 bytes): ${byteLength}`);
}

function encodeDataCodewords(bytes: Uint8Array, spec: VersionSpec): number[] {
  const totalDataCodewords = spec.group1Blocks * spec.group1Data + spec.group2Blocks * spec.group2Data;
  const bits: number[] = [];
  const pushBits = (value: number, width: number) => {
    for (let i = width - 1; i >= 0; i -= 1) {
      bits.push((value >> i) & 1);
    }
  };

  pushBits(0b0100, 4); // Byte mode
  pushBits(bytes.length, spec.version <= 9 ? 8 : 16);
  for (const byte of bytes) {
    pushBits(byte, 8);
  }

  const maxBits = totalDataCodewords * 8;
  const terminatorLen = Math.min(4, maxBits - bits.length);
  for (let i = 0; i < terminatorLen; i += 1) {
    bits.push(0);
  }
  while (bits.length % 8 !== 0) {
    bits.push(0);
  }

  const codewords: number[] = [];
  for (let i = 0; i < bits.length; i += 8) {
    let val = 0;
    for (let j = 0; j < 8; j += 1) {
      val = (val << 1) | (bits[i + j] ?? 0);
    }
    codewords.push(val);
  }

  const padBytes = [0xec, 0x11];
  let padIdx = 0;
  while (codewords.length < totalDataCodewords) {
    codewords.push(padBytes[padIdx % 2] ?? 0xec);
    padIdx += 1;
  }
  return codewords;
}

function interleaveBlocks(dataCodewords: readonly number[], spec: VersionSpec): number[] {
  const dataBlocks: number[][] = [];
  const eccBlocks: number[][] = [];
  let offset = 0;

  for (let b = 0; b < spec.group1Blocks; b += 1) {
    const block = dataCodewords.slice(offset, offset + spec.group1Data);
    offset += spec.group1Data;
    dataBlocks.push(block);
    eccBlocks.push(computeReedSolomonEcc(block, spec.eccPerBlock));
  }
  for (let b = 0; b < spec.group2Blocks; b += 1) {
    const block = dataCodewords.slice(offset, offset + spec.group2Data);
    offset += spec.group2Data;
    dataBlocks.push(block);
    eccBlocks.push(computeReedSolomonEcc(block, spec.eccPerBlock));
  }

  const maxDataLen = Math.max(spec.group1Data, spec.group2Data);
  const interleaved: number[] = [];
  for (let i = 0; i < maxDataLen; i += 1) {
    for (const block of dataBlocks) {
      const value = block[i];
      if (value !== undefined) {
        interleaved.push(value);
      }
    }
  }
  for (let i = 0; i < spec.eccPerBlock; i += 1) {
    for (const ecc of eccBlocks) {
      const value = ecc[i];
      if (value !== undefined) {
        interleaved.push(value);
      }
    }
  }
  return interleaved;
}

function createMatrix(size: number): { modules: boolean[][]; isFunction: boolean[][] } {
  const modules = Array.from({ length: size }, () => new Array<boolean>(size).fill(false));
  const isFunction = Array.from({ length: size }, () => new Array<boolean>(size).fill(false));
  return { modules, isFunction };
}

function setFunctionModule(
  modules: boolean[][],
  isFunction: boolean[][],
  row: number,
  col: number,
  dark: boolean
): void {
  const modRow = modules[row];
  const fnRow = isFunction[row];
  if (!modRow || !fnRow) return;
  modRow[col] = dark;
  fnRow[col] = true;
}

function drawFinderPattern(modules: boolean[][], isFunction: boolean[][], topRow: number, leftCol: number): void {
  const size = modules.length;
  for (let dr = -1; dr <= 7; dr += 1) {
    for (let dc = -1; dc <= 7; dc += 1) {
      const r = topRow + dr;
      const c = leftCol + dc;
      if (r < 0 || r >= size || c < 0 || c >= size) continue;
      const inside = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
      const dist = Math.max(Math.abs(dr - 3), Math.abs(dc - 3));
      const dark = inside && (dist !== 2);
      setFunctionModule(modules, isFunction, r, c, dark);
    }
  }
}

function drawAlignmentPattern(modules: boolean[][], isFunction: boolean[][], centerRow: number, centerCol: number): void {
  for (let dr = -2; dr <= 2; dr += 1) {
    for (let dc = -2; dc <= 2; dc += 1) {
      const dist = Math.max(Math.abs(dr), Math.abs(dc));
      setFunctionModule(modules, isFunction, centerRow + dr, centerCol + dc, dist !== 1);
    }
  }
}

function drawFunctionPatterns(modules: boolean[][], isFunction: boolean[][], spec: VersionSpec): void {
  const size = modules.length;
  for (let i = 0; i < size; i += 1) {
    setFunctionModule(modules, isFunction, 6, i, i % 2 === 0);
    setFunctionModule(modules, isFunction, i, 6, i % 2 === 0);
  }

  drawFinderPattern(modules, isFunction, 0, 0);
  drawFinderPattern(modules, isFunction, 0, size - 7);
  drawFinderPattern(modules, isFunction, size - 7, 0);

  const coords = spec.alignments;
  for (let i = 0; i < coords.length; i += 1) {
    for (let j = 0; j < coords.length; j += 1) {
      const isCornerOverlap =
        (i === 0 && j === 0) ||
        (i === 0 && j === coords.length - 1) ||
        (i === coords.length - 1 && j === 0);
      if (isCornerOverlap) continue;
      const r = coords[i];
      const c = coords[j];
      if (r !== undefined && c !== undefined) {
        drawAlignmentPattern(modules, isFunction, r, c);
      }
    }
  }

  // Reserve format areas + mandatory dark module at (size - 8, 8)
  drawFormatBits(modules, isFunction, 0);
  setFunctionModule(modules, isFunction, size - 8, 8, true);

  if (spec.version >= 7) {
    const versionBits = computeVersionBits(spec.version);
    for (let i = 0; i < 18; i += 1) {
      const dark = ((versionBits >> i) & 1) !== 0;
      const a = size - 11 + (i % 3);
      const b = Math.floor(i / 3);
      setFunctionModule(modules, isFunction, a, b, dark);
      setFunctionModule(modules, isFunction, b, a, dark);
    }
  }
}

function drawFormatBits(modules: boolean[][], isFunction: boolean[][], maskPattern: number): void {
  const size = modules.length;
  const bits = computeFormatBits(maskPattern);
  const bitAt = (i: number) => ((bits >> i) & 1) !== 0;

  for (let i = 0; i <= 5; i += 1) setFunctionModule(modules, isFunction, i, 8, bitAt(i));
  setFunctionModule(modules, isFunction, 7, 8, bitAt(6));
  setFunctionModule(modules, isFunction, 8, 8, bitAt(7));
  setFunctionModule(modules, isFunction, 8, 7, bitAt(8));
  for (let i = 9; i < 15; i += 1) setFunctionModule(modules, isFunction, 8, 14 - i, bitAt(i));

  for (let i = 0; i < 8; i += 1) setFunctionModule(modules, isFunction, 8, size - 1 - i, bitAt(i));
  for (let i = 8; i < 15; i += 1) setFunctionModule(modules, isFunction, size - 15 + i, 8, bitAt(i));
  setFunctionModule(modules, isFunction, size - 8, 8, true);
}

function drawCodewords(modules: boolean[][], isFunction: boolean[][], codewords: readonly number[]): void {
  const size = modules.length;
  let bitIndex = 0;
  const totalBits = codewords.length * 8;

  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    for (let vert = 0; vert < size; vert += 1) {
      const upward = (((right + 1) & 2) === 0);
      const row = upward ? size - 1 - vert : vert;
      for (let j = 0; j < 2; j += 1) {
        const col = right - j;
        if (isFunction[row]?.[col]) continue;
        let dark = false;
        if (bitIndex < totalBits) {
          const cw = codewords[bitIndex >> 3] ?? 0;
          dark = ((cw >> (7 - (bitIndex & 7))) & 1) !== 0;
          bitIndex += 1;
        }
        const modRow = modules[row];
        if (modRow) {
          modRow[col] = dark;
        }
      }
    }
  }
}

function shouldFlipMask(mask: number, row: number, col: number): boolean {
  switch (mask) {
    case 0:
      return (row + col) % 2 === 0;
    case 1:
      return row % 2 === 0;
    case 2:
      return col % 3 === 0;
    case 3:
      return (row + col) % 3 === 0;
    case 4:
      return (Math.floor(row / 2) + Math.floor(col / 3)) % 2 === 0;
    case 5:
      return ((row * col) % 2) + ((row * col) % 3) === 0;
    case 6:
      return (((row * col) % 2) + ((row * col) % 3)) % 2 === 0;
    case 7:
      return (((row + col) % 2) + ((row * col) % 3)) % 2 === 0;
    default:
      return false;
  }
}

function applyMask(base: readonly (readonly boolean[])[], isFunction: readonly (readonly boolean[])[], mask: number): boolean[][] {
  return base.map((row, r) =>
    row.map((cell, c) => (isFunction[r]?.[c] ? cell : cell !== shouldFlipMask(mask, r, c)))
  );
}

function scorePenalty(modules: readonly (readonly boolean[])[]): number {
  const size = modules.length;
  let penalty = 0;

  // Rule 1: adjacent runs of 5+ same-colored modules
  for (let r = 0; r < size; r += 1) {
    let runColor = false;
    let runLen = 0;
    for (let c = 0; c < size; c += 1) {
      const dark = modules[r]?.[c] ?? false;
      if (c === 0 || dark !== runColor) {
        if (runLen >= 5) penalty += 3 + (runLen - 5);
        runColor = dark;
        runLen = 1;
      } else {
        runLen += 1;
      }
    }
    if (runLen >= 5) penalty += 3 + (runLen - 5);
  }
  for (let c = 0; c < size; c += 1) {
    let runColor = false;
    let runLen = 0;
    for (let r = 0; r < size; r += 1) {
      const dark = modules[r]?.[c] ?? false;
      if (r === 0 || dark !== runColor) {
        if (runLen >= 5) penalty += 3 + (runLen - 5);
        runColor = dark;
        runLen = 1;
      } else {
        runLen += 1;
      }
    }
    if (runLen >= 5) penalty += 3 + (runLen - 5);
  }

  // Rule 2: 2x2 solid blocks
  let darkCount = 0;
  for (let r = 0; r < size; r += 1) {
    for (let c = 0; c < size; c += 1) {
      const cell = modules[r]?.[c] ?? false;
      if (cell) darkCount += 1;
      if (r + 1 < size && c + 1 < size) {
        if (
          cell === (modules[r]?.[c + 1] ?? false) &&
          cell === (modules[r + 1]?.[c] ?? false) &&
          cell === (modules[r + 1]?.[c + 1] ?? false)
        ) {
          penalty += 3;
        }
      }
    }
  }

  // Rule 4: dark/light balance deviation from 50%
  const total = size * size;
  const k = Math.floor(Math.abs(darkCount * 20 - total * 10) / total);
  penalty += k * 10;
  return penalty;
}

export function encodeQrSvg(text: string, quietZone = 4): QrSvgResult {
  if (text.length === 0) {
    throw new Error("QR payload must not be empty");
  }
  const bytes = new TextEncoder().encode(text);
  const spec = selectVersionSpec(bytes.length);
  const size = 17 + 4 * spec.version;

  const dataCodewords = encodeDataCodewords(bytes, spec);
  const finalCodewords = interleaveBlocks(dataCodewords, spec);

  const { modules: baseModules, isFunction } = createMatrix(size);
  drawFunctionPatterns(baseModules, isFunction, spec);
  drawCodewords(baseModules, isFunction, finalCodewords);

  let bestMask = 0;
  let bestScore = Number.POSITIVE_INFINITY;
  let bestModules = baseModules;

  for (let mask = 0; mask < 8; mask += 1) {
    const candidate = applyMask(baseModules, isFunction, mask);
    drawFormatBits(candidate, isFunction, mask);
    const score = scorePenalty(candidate);
    if (score < bestScore) {
      bestScore = score;
      bestMask = mask;
      bestModules = candidate;
    }
  }
  drawFormatBits(bestModules, isFunction, bestMask);

  const pathCommands: string[] = [];
  for (let r = 0; r < size; r += 1) {
    const row = bestModules[r];
    if (!row) continue;
    for (let c = 0; c < size; c += 1) {
      if (row[c]) {
        pathCommands.push(`M${c + quietZone},${r + quietZone}h1v1h-1z`);
      }
    }
  }

  return {
    version: spec.version,
    size,
    quietZone,
    viewBoxSize: size + quietZone * 2,
    modules: bestModules,
    svgPath: pathCommands.join(""),
  };
}
