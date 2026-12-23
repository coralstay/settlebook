// ---
// title: frontend/src/lib/qr/qr-mask-penalty.ts
// description: 'ISO/IEC 18004 8종 QR 마스크 적용 및 최소 패널티 점수 평가(Rule 1·Rule 2·Rule 4) 순수 모듈'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] 33에 달하던 scorePenalty와 9-branch switch shouldFlipMask를 마스크 술어 테이블과 규칙별 순수 함수로 분해해
//   순환 복잡도(<=6)와 중첩 깊이(<=2)를 달성한다.
// [동작] 8종 마스크 술어 배열로 데이터 모듈을 반전하고, 가로·세로 연속 런(Rule 1), 2x2 블록(Rule 2),
//   명암 비율(Rule 4) 패널티를 합산해 최적 마스크 후보를 선택한다.
// [확인] src/lib/qr-svg.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] ISO/IEC 18004 Rule 3(탐색 패턴 유사 시퀀스)은 경량 인코더 설계상 생략하며 기존 qr-svg.ts 동작을 보존한다.

import { drawFormatBits, type QrMatrixGrid } from "./qr-matrix";

type MaskPredicate = (row: number, col: number) => boolean;

const MASK_PREDICATES: readonly MaskPredicate[] = [
  (row, col) => (row + col) % 2 === 0,
  (row) => row % 2 === 0,
  (_row, col) => col % 3 === 0,
  (row, col) => (row + col) % 3 === 0,
  (row, col) => (Math.floor(row / 2) + Math.floor(col / 3)) % 2 === 0,
  (row, col) => ((row * col) % 2) + ((row * col) % 3) === 0,
  (row, col) => (((row * col) % 2) + ((row * col) % 3)) % 2 === 0,
  (row, col) => (((row + col) % 2) + ((row * col) % 3)) % 2 === 0,
];

function shouldFlipMask(maskPattern: number, row: number, col: number): boolean {
  const predicate = MASK_PREDICATES[maskPattern];
  return predicate ? predicate(row, col) : false;
}

function applyMask(grid: QrMatrixGrid, maskPattern: number): boolean[][] {
  return grid.modules.map((rowValues, rowIndex) =>
    rowValues.map((cell, colIndex) =>
      grid.isFunction[rowIndex]?.[colIndex] ? cell : cell !== shouldFlipMask(maskPattern, rowIndex, colIndex)
    )
  );
}

function scoreLineRuns(lineValues: readonly boolean[]): number {
  let penalty = 0;
  let runColor = false;
  let runLength = 0;
  for (let index = 0; index < lineValues.length; index += 1) {
    const isDark = lineValues[index] ?? false;
    if (index === 0 || isDark !== runColor) {
      penalty += runLength >= 5 ? 3 + (runLength - 5) : 0;
      runColor = isDark;
      runLength = 1;
    } else {
      runLength += 1;
    }
  }
  return penalty + (runLength >= 5 ? 3 + (runLength - 5) : 0);
}

function scoreRunPenalty(modules: readonly (readonly boolean[])[]): number {
  const size = modules.length;
  let penalty = 0;
  for (let index = 0; index < size; index += 1) {
    const rowValues = modules[index] ?? [];
    const columnValues = modules.map((row) => row[index] ?? false);
    penalty += scoreLineRuns(rowValues) + scoreLineRuns(columnValues);
  }
  return penalty;
}

function moduleAt(modules: readonly (readonly boolean[])[], row: number, col: number): boolean {
  return modules[row]?.[col] ?? false;
}

function isSolidBox(modules: readonly (readonly boolean[])[], row: number, col: number): boolean {
  const topLeft = moduleAt(modules, row, col);
  return (
    topLeft === moduleAt(modules, row, col + 1) &&
    topLeft === moduleAt(modules, row + 1, col) &&
    topLeft === moduleAt(modules, row + 1, col + 1)
  );
}

function countRowDarkModules(rowValues: readonly boolean[]): number {
  let darkCount = 0;
  for (const isDark of rowValues) {
    if (isDark) {
      darkCount += 1;
    }
  }
  return darkCount;
}

function scoreRowSolidBoxes(modules: readonly (readonly boolean[])[], row: number): number {
  let rowBoxPenalty = 0;
  for (let col = 0; col < modules.length - 1; col += 1) {
    if (isSolidBox(modules, row, col)) {
      rowBoxPenalty += 3;
    }
  }
  return rowBoxPenalty;
}

function scoreSolidBoxAndDarkCount(modules: readonly (readonly boolean[])[]): {
  boxPenalty: number;
  darkCount: number;
} {
  let boxPenalty = 0;
  let darkCount = 0;
  for (let row = 0; row < modules.length; row += 1) {
    darkCount += countRowDarkModules(modules[row] ?? []);
    if (row + 1 < modules.length) {
      boxPenalty += scoreRowSolidBoxes(modules, row);
    }
  }
  return { boxPenalty, darkCount };
}

export function scorePenalty(modules: readonly (readonly boolean[])[]): number {
  const size = modules.length;
  const runPenalty = scoreRunPenalty(modules);
  const { boxPenalty, darkCount } = scoreSolidBoxAndDarkCount(modules);
  const totalModules = size * size;
  const balanceStep = Math.floor(Math.abs(darkCount * 20 - totalModules * 10) / totalModules);
  return runPenalty + boxPenalty + balanceStep * 10;
}

export function selectOptimalMaskedModules(baseGrid: QrMatrixGrid): boolean[][] {
  let bestMask = 0;
  let bestScore = Number.POSITIVE_INFINITY;
  let bestModules = baseGrid.modules;

  for (let maskPattern = 0; maskPattern < 8; maskPattern += 1) {
    const candidateModules = applyMask(baseGrid, maskPattern);
    const candidateGrid: QrMatrixGrid = {
      size: baseGrid.size,
      modules: candidateModules,
      isFunction: baseGrid.isFunction,
    };
    drawFormatBits(candidateGrid, maskPattern);
    const score = scorePenalty(candidateModules);
    if (score < bestScore) {
      bestScore = score;
      bestMask = maskPattern;
      bestModules = candidateModules;
    }
  }
  drawFormatBits({ size: baseGrid.size, modules: bestModules, isFunction: baseGrid.isFunction }, bestMask);
  return bestModules;
}
