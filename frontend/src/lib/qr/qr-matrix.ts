// ---
// title: frontend/src/lib/qr/qr-matrix.ts
// description: 'QR 코드 모듈 행렬 초기화, 탐색·정렬·타이밍·포맷·버전 기능 패턴 및 지그재그 부호어 배치 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] 행렬·기능 마스크 두 배열을 QrMatrixGrid 객체로 묶어 setFunctionModule 인자를 5개에서 4개로 줄이고,
//   탐색·정렬·지그재그 배치의 3~4단 중첩 루프를 평탄화해 순환 복잡도(<=7)와 중첩 깊이(<=2)를 준수한다.
// [동작] 빈 행렬 생성, 기능 패턴(타이밍·탐색·정렬·포맷·버전) 기입, 지그재그 부호어 비트 배치를 수행한다.
// [확인] src/lib/qr-svg.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 마스킹 평가와 SVG 경로 직렬화는 qr-mask-penalty.ts 및 qr-svg.ts가 담당한다.

import { computeFormatBits, computeVersionBits, type QrVersionSpec } from "./qr-tables";

export interface QrMatrixGrid {
  readonly size: number;
  readonly modules: boolean[][];
  readonly isFunction: boolean[][];
}

export function createQrMatrix(size: number): QrMatrixGrid {
  const modules = Array.from({ length: size }, () => new Array<boolean>(size).fill(false));
  const isFunction = Array.from({ length: size }, () => new Array<boolean>(size).fill(false));
  return { size, modules, isFunction };
}

export function setFunctionModule(grid: QrMatrixGrid, row: number, col: number, isDark: boolean): void {
  const moduleRow = grid.modules[row];
  const functionRow = grid.isFunction[row];
  if (!moduleRow || !functionRow) {
    return;
  }
  moduleRow[col] = isDark;
  functionRow[col] = true;
}

function drawFinderPattern(grid: QrMatrixGrid, topRow: number, leftCol: number): void {
  for (let deltaRow = -1; deltaRow <= 7; deltaRow += 1) {
    drawFinderRow(grid, topRow, leftCol, deltaRow);
  }
}

function isFinderModuleDark(deltaRow: number, deltaCol: number): boolean {
  const isInsideBounds = deltaRow >= 0 && deltaRow <= 6 && deltaCol >= 0 && deltaCol <= 6;
  const chebyshevDistance = Math.max(Math.abs(deltaRow - 3), Math.abs(deltaCol - 3));
  return isInsideBounds && chebyshevDistance !== 2;
}

function drawFinderRow(grid: QrMatrixGrid, topRow: number, leftCol: number, deltaRow: number): void {
  const targetRow = topRow + deltaRow;
  if (targetRow < 0 || targetRow >= grid.size) {
    return;
  }
  for (let deltaCol = -1; deltaCol <= 7; deltaCol += 1) {
    const targetCol = leftCol + deltaCol;
    if (targetCol >= 0 && targetCol < grid.size) {
      setFunctionModule(grid, targetRow, targetCol, isFinderModuleDark(deltaRow, deltaCol));
    }
  }
}

function drawAlignmentPattern(grid: QrMatrixGrid, centerRow: number, centerCol: number): void {
  for (let deltaRow = -2; deltaRow <= 2; deltaRow += 1) {
    for (let deltaCol = -2; deltaCol <= 2; deltaCol += 1) {
      const chebyshevDistance = Math.max(Math.abs(deltaRow), Math.abs(deltaCol));
      setFunctionModule(grid, centerRow + deltaRow, centerCol + deltaCol, chebyshevDistance !== 1);
    }
  }
}

function drawAlignmentPatterns(grid: QrMatrixGrid, coordinates: readonly number[]): void {
  const lastIndex = coordinates.length - 1;
  for (let rowIndex = 0; rowIndex < coordinates.length; rowIndex += 1) {
    drawAlignmentRow(grid, coordinates, rowIndex, lastIndex);
  }
}

function drawAlignmentRow(
  grid: QrMatrixGrid,
  coordinates: readonly number[],
  rowIndex: number,
  lastIndex: number
): void {
  const centerRow = coordinates[rowIndex];
  if (centerRow === undefined) {
    return;
  }
  for (let colIndex = 0; colIndex < coordinates.length; colIndex += 1) {
    const centerCol = coordinates[colIndex];
    if (centerCol === undefined || isAlignmentCornerOverlap(rowIndex, colIndex, lastIndex)) {
      continue;
    }
    drawAlignmentPattern(grid, centerRow, centerCol);
  }
}

function isAlignmentCornerOverlap(rowIndex: number, colIndex: number, lastIndex: number): boolean {
  const isTopLeft = rowIndex === 0 && colIndex === 0;
  const isTopRight = rowIndex === 0 && colIndex === lastIndex;
  const isBottomLeft = rowIndex === lastIndex && colIndex === 0;
  return isTopLeft || isTopRight || isBottomLeft;
}

function drawVersionBits(grid: QrMatrixGrid, version: number): void {
  if (version < 7) {
    return;
  }
  const versionBits = computeVersionBits(version);
  for (let bitIndex = 0; bitIndex < 18; bitIndex += 1) {
    const isDark = ((versionBits >> bitIndex) & 1) !== 0;
    const major = grid.size - 11 + (bitIndex % 3);
    const minor = Math.floor(bitIndex / 3);
    setFunctionModule(grid, major, minor, isDark);
    setFunctionModule(grid, minor, major, isDark);
  }
}

export function drawFormatBits(grid: QrMatrixGrid, maskPattern: number): void {
  const bits = computeFormatBits(maskPattern);
  const bitAt = (index: number): boolean => ((bits >> index) & 1) !== 0;

  for (let index = 0; index <= 5; index += 1) setFunctionModule(grid, index, 8, bitAt(index));
  setFunctionModule(grid, 7, 8, bitAt(6));
  setFunctionModule(grid, 8, 8, bitAt(7));
  setFunctionModule(grid, 8, 7, bitAt(8));
  for (let index = 9; index < 15; index += 1) setFunctionModule(grid, 8, 14 - index, bitAt(index));

  for (let index = 0; index < 8; index += 1) setFunctionModule(grid, 8, grid.size - 1 - index, bitAt(index));
  for (let index = 8; index < 15; index += 1) setFunctionModule(grid, grid.size - 15 + index, 8, bitAt(index));
  setFunctionModule(grid, grid.size - 8, 8, true);
}

export function drawFunctionPatterns(grid: QrMatrixGrid, spec: QrVersionSpec): void {
  for (let index = 0; index < grid.size; index += 1) {
    const isDark = index % 2 === 0;
    setFunctionModule(grid, 6, index, isDark);
    setFunctionModule(grid, index, 6, isDark);
  }
  drawFinderPattern(grid, 0, 0);
  drawFinderPattern(grid, 0, grid.size - 7);
  drawFinderPattern(grid, grid.size - 7, 0);
  drawAlignmentPatterns(grid, spec.alignments);
  drawFormatBits(grid, 0);
  setFunctionModule(grid, grid.size - 8, 8, true);
  drawVersionBits(grid, spec.version);
}

interface BitCursor {
  bitIndex: number;
  readonly totalBits: number;
  readonly codewords: readonly number[];
}

function readNextCodewordBit(cursor: BitCursor): boolean {
  if (cursor.bitIndex >= cursor.totalBits) {
    return false;
  }
  const codeword = cursor.codewords[cursor.bitIndex >> 3] ?? 0;
  const isDark = ((codeword >> (7 - (cursor.bitIndex & 7))) & 1) !== 0;
  cursor.bitIndex += 1;
  return isDark;
}

function writeZigzagPair(grid: QrMatrixGrid, row: number, rightCol: number, cursor: BitCursor): void {
  const moduleRow = grid.modules[row];
  if (!moduleRow) {
    return;
  }
  for (let offset = 0; offset < 2; offset += 1) {
    const col = rightCol - offset;
    if (!grid.isFunction[row]?.[col]) {
      moduleRow[col] = readNextCodewordBit(cursor);
    }
  }
}

export function drawCodewords(grid: QrMatrixGrid, codewords: readonly number[]): void {
  const cursor: BitCursor = { bitIndex: 0, totalBits: codewords.length * 8, codewords };
  for (let rightCol = grid.size - 1; rightCol >= 1; rightCol -= 2) {
    if (rightCol === 6) {
      rightCol = 5;
    }
    const isUpward = ((rightCol + 1) & 2) === 0;
    for (let verticalIndex = 0; verticalIndex < grid.size; verticalIndex += 1) {
      const row = isUpward ? grid.size - 1 - verticalIndex : verticalIndex;
      writeZigzagPair(grid, row, rightCol, cursor);
    }
  }
}
