// ---
// title: frontend/src/lib/qr/qr-reed-solomon.ts
// description: 'GF(256) 리드-솔로몬 오류 정정 부호어 계산, 바이트 모드 비트 패킹 및 블록 인터리빙 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] qr-svg.ts에서 리드-솔로몬 생성 다항식·나머지 계산과 블록 인터리빙의 깊은 중첩 루프를 분리해
//   각 함수의 순환 복잡도를 7 이하, 중첩 깊이를 2 이하로 유지한다.
// [동작] UTF-8 바이트 배열을 Byte 모드 부호어로 패킹하고, 그룹 1/2 블록별 ECC를 계산한 뒤 데이터·ECC를 교차 배치한다.
// [확인] src/lib/qr-svg.test.ts(리드-솔로몬 신드롬 0 검증 포함)로 검증한다.
// [한계] ISO/IEC 18004 GF(256) 원시 다항식 0x11d 및 Byte 모드 패딩(0xEC/0x11) 전용이다.

import type { QrVersionSpec } from "./qr-tables";

const GF_PRIMITIVE = 0x11d;
const PAD_CODEWORDS = [0xec, 0x11] as const;

function gfMultiply(leftOperand: number, rightOperand: number): number {
  let result = 0;
  let lhs = leftOperand;
  let rhs = rightOperand;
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

function buildGeneratorPolynomial(eccLength: number): number[] {
  const generator = new Array<number>(eccLength).fill(0);
  generator[eccLength - 1] = 1;
  let root = 1;
  for (let degreeIndex = 0; degreeIndex < eccLength; degreeIndex += 1) {
    multiplyGeneratorTerm(generator, eccLength, root);
    root = gfMultiply(root, 2);
  }
  return generator;
}

function multiplyGeneratorTerm(generator: number[], eccLength: number, root: number): void {
  for (let index = 0; index < eccLength; index += 1) {
    const scaled = gfMultiply(generator[index] ?? 0, root);
    const nextCoeff = index + 1 < eccLength ? (generator[index + 1] ?? 0) : 0;
    generator[index] = scaled ^ nextCoeff;
  }
}

export function computeReedSolomonEcc(data: readonly number[], eccLength: number): number[] {
  const generator = buildGeneratorPolynomial(eccLength);
  const remainder = new Array<number>(eccLength).fill(0);
  for (const byte of data) {
    const factor = byte ^ (remainder[0] ?? 0);
    for (let index = 0; index < eccLength - 1; index += 1) {
      remainder[index] = (remainder[index + 1] ?? 0) ^ gfMultiply(generator[index] ?? 0, factor);
    }
    remainder[eccLength - 1] = gfMultiply(generator[eccLength - 1] ?? 0, factor);
  }
  return remainder;
}

function appendBits(targetBits: number[], value: number, bitWidth: number): void {
  for (let shift = bitWidth - 1; shift >= 0; shift -= 1) {
    targetBits.push((value >> shift) & 1);
  }
}

function packBitsToBytes(bits: readonly number[]): number[] {
  const codewords: number[] = [];
  for (let offset = 0; offset < bits.length; offset += 8) {
    codewords.push(readByteFromBits(bits, offset));
  }
  return codewords;
}

function readByteFromBits(bits: readonly number[], startOffset: number): number {
  let byteValue = 0;
  for (let bitIndex = 0; bitIndex < 8; bitIndex += 1) {
    byteValue = (byteValue << 1) | (bits[startOffset + bitIndex] ?? 0);
  }
  return byteValue;
}

export function encodeDataCodewords(bytes: Uint8Array, spec: QrVersionSpec): number[] {
  const totalDataCodewords = spec.group1Blocks * spec.group1Data + spec.group2Blocks * spec.group2Data;
  const bits: number[] = [];
  appendBits(bits, 0b0100, 4);
  appendBits(bits, bytes.length, spec.version <= 9 ? 8 : 16);
  for (const byte of bytes) {
    appendBits(bits, byte, 8);
  }
  const terminatorLength = Math.min(4, totalDataCodewords * 8 - bits.length);
  for (let index = 0; index < terminatorLength; index += 1) {
    bits.push(0);
  }
  while (bits.length % 8 !== 0) {
    bits.push(0);
  }
  const codewords = packBitsToBytes(bits);
  for (let padIndex = 0; codewords.length < totalDataCodewords; padIndex += 1) {
    codewords.push(PAD_CODEWORDS[padIndex % 2] ?? 0xec);
  }
  return codewords;
}

function sliceBlockGroup(
  dataCodewords: readonly number[],
  startOffset: number,
  blockCount: number,
  blockSize: number,
  eccLength: number
): { dataBlocks: number[][]; eccBlocks: number[][]; nextOffset: number } {
  const dataBlocks: number[][] = [];
  const eccBlocks: number[][] = [];
  let offset = startOffset;
  for (let blockIndex = 0; blockIndex < blockCount; blockIndex += 1) {
    const block = dataCodewords.slice(offset, offset + blockSize);
    offset += blockSize;
    dataBlocks.push(block);
    eccBlocks.push(computeReedSolomonEcc(block, eccLength));
  }
  return { dataBlocks, eccBlocks, nextOffset: offset };
}

function appendInterleavedRows(target: number[], blocks: readonly (readonly number[])[], maxColumnCount: number): void {
  for (let colIndex = 0; colIndex < maxColumnCount; colIndex += 1) {
    appendColumnBytes(target, blocks, colIndex);
  }
}

function appendColumnBytes(target: number[], blocks: readonly (readonly number[])[], colIndex: number): void {
  for (const block of blocks) {
    const value = block[colIndex];
    if (value !== undefined) {
      target.push(value);
    }
  }
}

export function interleaveBlocks(dataCodewords: readonly number[], spec: QrVersionSpec): number[] {
  const group1 = sliceBlockGroup(dataCodewords, 0, spec.group1Blocks, spec.group1Data, spec.eccPerBlock);
  const group2 = sliceBlockGroup(
    dataCodewords,
    group1.nextOffset,
    spec.group2Blocks,
    spec.group2Data,
    spec.eccPerBlock
  );
  const dataBlocks = [...group1.dataBlocks, ...group2.dataBlocks];
  const eccBlocks = [...group1.eccBlocks, ...group2.eccBlocks];

  const interleaved: number[] = [];
  appendInterleavedRows(interleaved, dataBlocks, Math.max(spec.group1Data, spec.group2Data));
  appendInterleavedRows(interleaved, eccBlocks, spec.eccPerBlock);
  return interleaved;
}
