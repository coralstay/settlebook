// ---
// title: frontend/src/lib/qr-svg.test.ts
// description: '오프라인 ISO/IEC 18004 QR 코드 SVG 인코더의 BCH 포맷/버전 코드·리드-솔로몬 신드롬·탐색/타이밍 패턴·otpauth URI 인코딩 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] TOTP 2차 인증 앱이 오프라인 SVG QR 코드를 안정적으로 스캔하려면 포맷 BCH, 버전 BCH, 리드-솔로몬 오류 정정,
//   탐색 패턴과 타이밍 패턴이 ISO/IEC 18004 규격 벡터와 비트 단위로 일치해야 한다.
// [동작] ISO 18004 Table C.1/D.1 공식 비트 벡터, GF(256) 신드롬 0 검증, 3개 탐색 패턴·타이밍 패턴·고정 암흑 모듈,
//   실제 otpauth://totp/... URI 인코딩 결과와 용량 초과 오류를 검증한다.
// [확인] npm --prefix frontend run test로 검증한다.
// [한계] 실제 스마트폰 카메라 광학 인식 대신 ISO 18004 수학적 규격 벡터로 정합성을 보증한다.

import { describe, expect, it } from "vitest";
import { computeFormatBits, computeReedSolomonEcc, computeVersionBits, encodeQrSvg } from "./qr-svg";

function gfMul(a: number, b: number): number {
  let out = 0;
  let lhs = a;
  let rhs = b;
  while (rhs > 0) {
    if ((rhs & 1) !== 0) out ^= lhs;
    lhs <<= 1;
    if ((lhs & 0x100) !== 0) lhs ^= 0x11d;
    rhs >>= 1;
  }
  return out;
}

describe("ISO/IEC 18004 offline QR SVG encoder", () => {
  it("matches ISO/IEC 18004 Table C.1 format information BCH(15,5) vectors for ECC-M", () => {
    expect(computeFormatBits(0)).toBe(0x5412);
    expect(computeFormatBits(1)).toBe(0x5125);
    expect(computeFormatBits(2)).toBe(0x5e7c);
    expect(computeFormatBits(3)).toBe(0x5b4b);
    expect(computeFormatBits(4)).toBe(0x45f9);
    expect(computeFormatBits(5)).toBe(0x40ce);
    expect(computeFormatBits(6)).toBe(0x4f97);
    expect(computeFormatBits(7)).toBe(0x4aa0);
  });

  it("matches ISO/IEC 18004 Table D.1 version information BCH(18,6) vectors for versions 7..10", () => {
    expect(computeVersionBits(7)).toBe(0x07c94);
    expect(computeVersionBits(8)).toBe(0x085bc);
    expect(computeVersionBits(9)).toBe(0x09a99);
    expect(computeVersionBits(10)).toBe(0x0a4d3);
  });

  it("produces Reed-Solomon codewords with zero syndrome at all generator roots alpha^0..alpha^(k-1)", () => {
    const data = [0x40, 0xd2, 0x75, 0x47, 0x76, 0x17, 0x32, 0x06, 0x27, 0x26, 0x96, 0xc6, 0xc6, 0x96, 0x70, 0xec];
    const ecc = computeReedSolomonEcc(data, 10);
    const fullCodeword = [...data, ...ecc];

    let alphaPow = 1;
    for (let i = 0; i < 10; i += 1) {
      let acc = 0;
      for (const coeff of fullCodeword) {
        acc = gfMul(acc, alphaPow) ^ coeff;
      }
      expect(acc).toBe(0);
      alphaPow = gfMul(alphaPow, 2);
    }
  });

  it("encodes a realistic RFC 6238 otpauth://totp URI with valid finder, timing, and dark modules", () => {
    const uri =
      "otpauth://totp/Settlebook:admin%40settlebook.dev?secret=JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP&issuer=Settlebook&algorithm=SHA1&digits=6&period=30";
    const qr = encodeQrSvg(uri);

    expect(qr.version).toBeGreaterThanOrEqual(7);
    expect(qr.version).toBeLessThanOrEqual(10);
    expect(qr.size).toBe(17 + 4 * qr.version);
    expect(qr.viewBoxSize).toBe(qr.size + 8);
    expect(qr.svgPath.length).toBeGreaterThan(200);

    // Top-left, top-right, bottom-left 7x7 finder outer ring and 3x3 inner core
    for (const [tr, tc] of [
      [0, 0],
      [0, qr.size - 7],
      [qr.size - 7, 0],
    ] as const) {
      expect(qr.modules[tr]?.[tc]).toBe(true);
      expect(qr.modules[tr + 1]?.[tc + 1]).toBe(false);
      expect(qr.modules[tr + 3]?.[tc + 3]).toBe(true);
    }
    // Mandatory dark module at (size - 8, 8)
    expect(qr.modules[qr.size - 8]?.[8]).toBe(true);
    // Timing pattern alternating on row 6 and col 6 between finders
    for (let i = 8; i < qr.size - 8; i += 1) {
      expect(qr.modules[6]?.[i]).toBe(i % 2 === 0);
      expect(qr.modules[i]?.[6]).toBe(i % 2 === 0);
    }
  });

  it("rejects empty or oversized payloads deterministically", () => {
    expect(() => encodeQrSvg("")).toThrow("QR payload must not be empty");
    expect(() => encodeQrSvg("A".repeat(220))).toThrow("QR payload exceeds Version 10-M byte capacity");
  });
});
