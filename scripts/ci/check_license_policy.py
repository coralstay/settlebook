#!/usr/bin/env python3
# ---
# title: scripts/ci/check_license_policy
# description: 'SPDX 표현식(OR·AND·WITH) 파서와 license-policy.json 정본으로 루트 LICENSE·npm 락파일·Gradle 런타임 매니페스트·CycloneDX SBOM의 오픈소스 라이선스를 검증하는 게이트'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-17'
# updated_date: '2027-01-02'
# ---
# [왜] 금융·결제 상용 서비스에서 전이 의존성 하나가 AGPL·Classpath 예외 없는 GPL·SSPL·BUSL·비상업용 라이선스를 유입하면
#   소스 공개 의무나 라이선스 위반 리스크가 발생하므로, 외부 유료 SaaS 없이 결정적 오프라인·지속적 통합 라이선스 게이트가 필요하다.
# [동작] 입력: license-policy.json, 선택적 루트 LICENSE·package-lock.json·Gradle runtime-licenses.json·CycloneDX SBOM(*.cdx.json) →
#   처리: 자유 형식 Maven POM 라이선스명을 정규 SPDX 식별자로 매핑하고 재귀 하강 SPDX 파서로 OR(최선 선택)/AND(모두 충족)/WITH 예외를 평가하며,
#   앱 계층(pkg:maven·pkg:npm 등)과 컨테이너 OS 베이스 레이어(pkg:apk·pkg:deb 등)를 분리 판정한다 →
#   출력: PASS/FAIL 표준출력, 선택적 JSON 보고서 및 GitHub Step Summary 마크다운 표(약한 카피레프트 고지 목록 포함), 위반 시 종료 코드 1.
# [확인] python3 -m unittest discover -s scripts -p "test_license_policy.py" -v 및 ci.yml·security.yml·deploy-cloudrun.yml·cd-image-release.yml로 검증한다.
# [한계] 패키지 메타데이터·POM·CycloneDX SBOM에 기록된 라이선스 선언을 기준으로 검사하며, 소스 파일 내부에 직접 붙여 넣은 미표기 코드 스니펫은 탐지하지 않는다.
"""오픈소스 라이선스 컴플라이언스 정책 게이트 (표준 라이브러리 전용, Python 3.9+)."""
from __future__ import annotations

import argparse
import json
import re
import sys
from collections import Counter
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_POLICY_PATH = REPO_ROOT / "license-policy.json"

# Decision precedence for AND (strictest wins) and OR (most permissive wins)
DECISION_RANK = {
    "ALLOW": 0,
    "NOTICE": 1,
    "UNKNOWN": 2,
    "DENY": 3,
}

# Exact canonical mapping for Maven POM / CycloneDX freeform license names (lowercased, collapsed whitespace)
EXACT_NAME_TO_SPDX: Dict[str, str] = {
    "apache 2": "Apache-2.0",
    "apache 2.0": "Apache-2.0",
    "apache-2.0": "Apache-2.0",
    "apache license 2.0": "Apache-2.0",
    "apache license version 2.0": "Apache-2.0",
    "apache license, version 2.0": "Apache-2.0",
    "the apache license, version 2.0": "Apache-2.0",
    "the apache software license, version 2.0": "Apache-2.0",
    "apache software license, version 2.0": "Apache-2.0",
    "apache software license - version 2.0": "Apache-2.0",
    "asf 2.0": "Apache-2.0",
    "mit": "MIT",
    "mit license": "MIT",
    "the mit license": "MIT",
    "the mit license (mit)": "MIT",
    "mit-0": "MIT-0",
    "mit no attribution": "MIT-0",
    "bouncy castle licence": "Bouncy-Castle-Licence",
    "bouncy castle license": "Bouncy-Castle-Licence",
    "isc": "ISC",
    "isc license": "ISC",
    "0bsd": "0BSD",
    "bsd 2-clause": "BSD-2-Clause",
    "bsd-2-clause": "BSD-2-Clause",
    "the 2-clause bsd license": "BSD-2-Clause",
    "simplified bsd license": "BSD-2-Clause",
    "bsd 3-clause": "BSD-3-Clause",
    "bsd-3-clause": "BSD-3-Clause",
    "bsd new license": "BSD-3-Clause",
    "new bsd license": "BSD-3-Clause",
    "the 3-clause bsd license": "BSD-3-Clause",
    "3-clause bsd license": "BSD-3-Clause",
    "go license": "BSD-3-Clause",
    "edl 1.0": "BSD-3-Clause",
    "eclipse distribution license 1.0": "BSD-3-Clause",
    "eclipse distribution license - v 1.0": "BSD-3-Clause",
    "eclipse distribution license v. 1.0": "BSD-3-Clause",
    "eclipse distribution license - version 1.0": "BSD-3-Clause",
    "postgresql": "PostgreSQL",
    "postgresql license": "PostgreSQL",
    "unlicense": "Unlicense",
    "the unlicense": "Unlicense",
    "zlib": "Zlib",
    "zlib license": "Zlib",
    "cc0 1.0": "CC0-1.0",
    "cc0-1.0": "CC0-1.0",
    "public domain, per creative commons cc0": "CC0-1.0",
    "creative commons zero v1.0 universal": "CC0-1.0",
    "cc-by-4.0": "CC-BY-4.0",
    "blueoak-1.0.0": "BlueOak-1.0.0",
    "epl 1.0": "EPL-1.0",
    "epl-1.0": "EPL-1.0",
    "eclipse public license 1.0": "EPL-1.0",
    "eclipse public license - v 1.0": "EPL-1.0",
    "epl 2.0": "EPL-2.0",
    "epl-2.0": "EPL-2.0",
    "eclipse public license 2.0": "EPL-2.0",
    "eclipse public license v. 2.0": "EPL-2.0",
    "eclipse public license - v 2.0": "EPL-2.0",
    "eclipse public license - version 2.0": "EPL-2.0",
    "lgpl 2.1": "LGPL-2.1-only",
    "lgpl-2.1": "LGPL-2.1-only",
    "lgpl-2.1-only": "LGPL-2.1-only",
    "lgpl-2.1-or-later": "LGPL-2.1-or-later",
    "gnu lesser general public license": "LGPL-2.1-or-later",
    "gnu lesser general public license, version 2.1": "LGPL-2.1-only",
    "gnu lesser general public license v2.1 or later": "LGPL-2.1-or-later",
    "lgpl-3.0": "LGPL-3.0-only",
    "lgpl-3.0-only": "LGPL-3.0-only",
    "lgpl-3.0-or-later": "LGPL-3.0-or-later",
    "mpl 2.0": "MPL-2.0",
    "mpl-2.0": "MPL-2.0",
    "mozilla public license 2.0": "MPL-2.0",
    "mozilla public license, version 2.0": "MPL-2.0",
    "cddl 1.0": "CDDL-1.0",
    "cddl-1.0": "CDDL-1.0",
    "cddl 1.1": "CDDL-1.1",
    "cddl-1.1": "CDDL-1.1",
    "gpl2 w/ cpe": "GPL-2.0-with-classpath-exception",
    "gplv2 with classpath exception": "GPL-2.0-with-classpath-exception",
    "gnu general public license, version 2 with the classpath exception": "GPL-2.0-with-classpath-exception",
    "gpl-2.0-with-classpath-exception": "GPL-2.0-with-classpath-exception",
    "gpl-2.0-only with classpath-exception-2.0": "GPL-2.0-with-classpath-exception",
    "gpl-2.0-or-later with classpath-exception-2.0": "GPL-2.0-with-classpath-exception",
    "cddl + gplv2 with classpath exception": "(CDDL-1.1 OR GPL-2.0-with-classpath-exception)",
    "cddl/gplv2+ce": "(CDDL-1.1 OR GPL-2.0-with-classpath-exception)",
    "dual license consisting of the cddl v1.1 and gpl v2": "(CDDL-1.1 OR GPL-2.0-with-classpath-exception)",
    "gpl-2.0": "GPL-2.0-only",
    "gpl-3.0": "GPL-3.0-only",
    "gnu general public license v3.0": "GPL-3.0-only",
    "agpl-3.0": "AGPL-3.0-only",
    "gnu affero general public license v3.0": "AGPL-3.0-only",
    "sspl-1.0": "SSPL-1.0",
    "busl-1.1": "BUSL-1.1",
    "unlicensed": "UNLICENSED",
}

URL_TO_SPDX: Tuple[Tuple[str, str], ...] = (
    ("apache.org/licenses/license-2.0", "Apache-2.0"),
    ("opensource.org/licenses/apache-2.0", "Apache-2.0"),
    ("opensource.org/licenses/mit", "MIT"),
    ("opensource.org/license/mit", "MIT"),
    ("spdx.org/licenses/mit-0", "MIT-0"),
    ("spdx.org/licenses/mit", "MIT"),
    ("bouncycastle.org/licence", "Bouncy-Castle-Licence"),
    ("eclipse.org/org/documents/edl-v10", "BSD-3-Clause"),
    ("eclipse.org/legal/epl-2.0", "EPL-2.0"),
    ("eclipse.org/legal/epl-v20", "EPL-2.0"),
    ("eclipse.org/org/documents/epl-2.0", "EPL-2.0"),
    ("eclipse.org/legal/epl-v10", "EPL-1.0"),
    ("gnu.org/software/classpath/license", "GPL-2.0-with-classpath-exception"),
    ("gnu.org/licenses/old-licenses/lgpl-2.1", "LGPL-2.1-only"),
    ("opensource.org/licenses/bsd-3-clause", "BSD-3-Clause"),
    ("opensource.org/licenses/bsd-2-clause", "BSD-2-Clause"),
    ("jdbc.postgresql.org/about/license", "BSD-2-Clause"),
    ("creativecommons.org/publicdomain/zero/1.0", "CC0-1.0"),
    ("mozilla.org/en-us/mpl/2.0", "MPL-2.0"),
    ("gnu.org/licenses/agpl-3.0", "AGPL-3.0-only"),
    ("gnu.org/licenses/gpl-3.0", "GPL-3.0-only"),
)

_TOKEN_RE = re.compile(r"\s*(\(|\)|\bAND\b|\bOR\b|\bWITH\b|[^\s()]+)\s*", re.IGNORECASE)


@dataclass(frozen=True)
class ComponentLicense:
    source: str
    layer: str  # "app" or "os"
    name: str
    version: str
    purl: str
    expression: str
    dev_only: bool = False


@dataclass(frozen=True)
class EvaluatedComponent:
    component: ComponentLicense
    decision: str  # "ALLOW" | "NOTICE" | "UNKNOWN" | "DENY"
    matched_tokens: Tuple[str, ...]
    exception_applied: Optional[str] = None


def _collapse_ws(value: str) -> str:
    return re.sub(r"\s+", " ", value.strip())


def normalize_single_license(name: str, url: str = "") -> str:
    """단일 라이선스 이름·URL을 정규 SPDX 식별자(또는 복합 표현식)로 변환한다."""
    cleaned = _collapse_ws(name)
    low = cleaned.lower()
    if low in EXACT_NAME_TO_SPDX:
        return EXACT_NAME_TO_SPDX[low]

    if url:
        low_url = url.strip().lower()
        for needle, spdx in URL_TO_SPDX:
            if needle in low_url:
                return spdx

    # Already looks like an SPDX expression or identifier
    if cleaned:
        return cleaned
    return "UNKNOWN"


def _tokenize_spdx(expr: str) -> List[str]:
    tokens: List[str] = []
    pos = 0
    while pos < len(expr):
        m = _TOKEN_RE.match(expr, pos)
        if not m:
            break
        tok = m.group(1)
        upper = tok.upper()
        if upper in ("AND", "OR", "WITH"):
            tokens.append(upper)
        else:
            tokens.append(tok)
        pos = m.end()
    return tokens


class _SpdxParser:
    """재귀 하강 SPDX 표현식 파서 (괄호 · WITH 예외 · AND · OR 우선순위 준수)."""

    def __init__(self, tokens: Sequence[str], atom_evaluator: Any) -> None:
        self._tokens = list(tokens)
        self._pos = 0
        self._eval_atom = atom_evaluator

    def _peek(self) -> Optional[str]:
        return self._tokens[self._pos] if self._pos < len(self._tokens) else None

    def _consume(self) -> str:
        tok = self._tokens[self._pos]
        self._pos += 1
        return tok

    def parse(self) -> Tuple[str, Tuple[str, ...]]:
        if not self._tokens:
            return ("UNKNOWN", ("UNKNOWN",))
        result = self._parse_or()
        if self._pos < len(self._tokens):
            # Malformed trailing tokens -> fail closed as UNKNOWN
            return ("UNKNOWN", tuple(self._tokens))
        return result

    def _parse_or(self) -> Tuple[str, Tuple[str, ...]]:
        left_dec, left_toks = self._parse_and()
        while self._peek() == "OR":
            self._consume()
            right_dec, right_toks = self._parse_and()
            if DECISION_RANK[right_dec] < DECISION_RANK[left_dec]:
                left_dec = right_dec
            left_toks = tuple(dict.fromkeys(left_toks + right_toks))
        return left_dec, left_toks

    def _parse_and(self) -> Tuple[str, Tuple[str, ...]]:
        left_dec, left_toks = self._parse_primary()
        while self._peek() == "AND":
            self._consume()
            right_dec, right_toks = self._parse_primary()
            if DECISION_RANK[right_dec] > DECISION_RANK[left_dec]:
                left_dec = right_dec
            left_toks = tuple(dict.fromkeys(left_toks + right_toks))
        return left_dec, left_toks

    def _parse_primary(self) -> Tuple[str, Tuple[str, ...]]:
        tok = self._peek()
        if tok is None or tok in ("AND", "OR", "WITH", ")"):
            return ("UNKNOWN", ("UNKNOWN",))
        if tok == "(":
            self._consume()
            inner = self._parse_or()
            if self._peek() == ")":
                self._consume()
                return inner
            return ("UNKNOWN", inner[1])
        base = self._consume()
        if self._peek() == "WITH":
            self._consume()
            exc = self._consume() if self._peek() not in (None, "(", ")", "AND", "OR", "WITH") else ""
            combined = normalize_single_license(f"{base} WITH {exc}") if exc else base
            return self._eval_atom(combined), (combined,)
        canonical = normalize_single_license(base)
        if canonical != base and (" " in canonical or "(" in canonical):
            return _SpdxParser(_tokenize_spdx(canonical), self._eval_atom).parse()
        return self._eval_atom(canonical), (canonical,)


def classify_atom(token: str, policy: Dict[str, Any], layer: str) -> str:
    """단일 정규 SPDX 식별자를 ALLOW / NOTICE / DENY / UNKNOWN으로 분류한다."""
    canonical = normalize_single_license(token)
    upper = canonical.upper()

    if layer == "os":
        os_deny_prefixes = [p.upper() for p in policy.get("osLayerDenyPrefixes", [])]
        if any(upper.startswith(p) for p in os_deny_prefixes):
            return "DENY"
        return "ALLOW"

    allow_set = {x.upper() for x in policy.get("allow", [])}
    notice_set = {x.upper() for x in policy.get("notice", [])}
    deny_set = {x.upper() for x in policy.get("deny", [])}
    deny_prefixes = [p.upper() for p in policy.get("denyPrefixes", [])]

    if upper in allow_set:
        return "ALLOW"
    if upper in notice_set:
        return "NOTICE"
    if upper in deny_set or any(upper.startswith(p) for p in deny_prefixes):
        return "DENY"
    # Catch bare GPL-x.y without classpath exception
    if upper.startswith("GPL-") and "CLASSPATH" not in upper:
        return "DENY"
    return "UNKNOWN"


def evaluate_expression(expr: str, policy: Dict[str, Any], layer: str) -> Tuple[str, Tuple[str, ...]]:
    """SPDX 표현식(단일 또는 OR/AND/WITH 복합식)을 정책에 따라 평가한다."""
    cleaned = _collapse_ws(expr)
    if not cleaned or cleaned.upper() in ("UNKNOWN", "NONE", "NOASSERTION"):
        return ("ALLOW", ("UNKNOWN",)) if layer == "os" else ("UNKNOWN", ("UNKNOWN",))

    # First check whole-string normalization (e.g. Maven POM freeform names with spaces)
    whole_norm = EXACT_NAME_TO_SPDX.get(cleaned.lower())
    if whole_norm is not None:
        cleaned = whole_norm

    tokens = _tokenize_spdx(cleaned)
    return _SpdxParser(tokens, lambda atom: classify_atom(atom, policy, layer)).parse()


def detect_layer(purl: str, policy: Dict[str, Any], default_layer: str = "app") -> str:
    """Package URL(purl) 접두사로 앱 계층과 컨테이너 OS 베이스 레이어를 구분한다."""
    low = purl.strip().lower()
    for prefix in policy.get("osPurlPrefixes", []):
        if low.startswith(prefix.lower()):
            return "os"
    for prefix in policy.get("appPurlPrefixes", []):
        if low.startswith(prefix.lower()):
            return "app"
    return default_layer


def find_matching_exception(comp: ComponentLicense, policy: Dict[str, Any]) -> Optional[str]:
    for exc in policy.get("exceptions", []):
        prefix = str(exc.get("purlPrefix", "")).strip()
        if prefix and comp.purl.startswith(prefix):
            return str(exc.get("reason") or prefix)
    return None


def evaluate_component(comp: ComponentLicense, policy: Dict[str, Any]) -> EvaluatedComponent:
    exc_reason = find_matching_exception(comp, policy)
    if exc_reason is not None:
        return EvaluatedComponent(comp, "NOTICE", (comp.expression,), exception_applied=exc_reason)
    decision, matched = evaluate_expression(comp.expression, policy, comp.layer)
    return EvaluatedComponent(comp, decision, matched)


def verify_root_license(license_path: Path, expected_spdx: str) -> Tuple[bool, str]:
    """루트 LICENSE 파일 존재 여부와 선언된 프로젝트 라이선스(Apache-2.0 등) 일치 여부를 검증한다."""
    if not license_path.is_file():
        return False, f"루트 LICENSE 파일이 없습니다: {license_path}"
    text = license_path.read_text(encoding="utf-8", errors="replace")
    if expected_spdx == "Apache-2.0":
        ok = "Apache License" in text and "Version 2.0" in text
        return (
            (True, f"{license_path.name}: Apache-2.0 확인")
            if ok
            else (False, f"{license_path.name}: Apache License Version 2.0 본문과 불일치")
        )
    if expected_spdx.upper() in text.upper():
        return True, f"{license_path.name}: {expected_spdx} 확인"
    return False, f"{license_path.name}: 기대 라이선스({expected_spdx}) 문구 미발견"


def load_npm_lockfile(lockfile_path: Path) -> List[ComponentLicense]:
    """frontend/package-lock.json(v2/v3)에서 모든 설치 패키지 라이선스를 읽는다."""
    data = json.loads(lockfile_path.read_text(encoding="utf-8"))
    packages = data.get("packages") or {}
    items: List[ComponentLicense] = []
    source = str(lockfile_path)
    for pkg_path, meta in sorted(packages.items()):
        if not pkg_path or not isinstance(meta, dict):
            continue
        if meta.get("link") is True:
            continue
        raw_name = str(meta.get("name") or pkg_path.split("node_modules/")[-1])
        version = str(meta.get("version") or "0.0.0")
        lic_val = meta.get("license")
        if isinstance(lic_val, dict):
            expr = str(lic_val.get("type") or "UNKNOWN")
        elif isinstance(lic_val, str) and lic_val.strip():
            expr = lic_val.strip()
        else:
            expr = "UNKNOWN"
        items.append(
            ComponentLicense(
                source=source,
                layer="app",
                name=raw_name,
                version=version,
                purl=f"pkg:npm/{raw_name}@{version}",
                expression=expr,
                dev_only=bool(meta.get("dev", False)),
            )
        )
    return items


def load_license_manifest(manifest_path: Path, policy: Dict[str, Any]) -> List[ComponentLicense]:
    """Gradle exportRuntimeLicenses 출력 JSON(runtime-licenses.json)을 읽는다."""
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    source = f"{manifest_path.name} ({data.get('project', 'unknown')})"
    items: List[ComponentLicense] = []
    for entry in data.get("components") or []:
        name = str(entry.get("name") or "unknown")
        version = str(entry.get("version") or "0.0.0")
        purl = str(entry.get("purl") or f"pkg:maven/{name}@{version}")
        raw_lics = entry.get("licenses") or []
        norm_parts: List[str] = []
        for lic in raw_lics:
            if isinstance(lic, dict):
                norm = normalize_single_license(str(lic.get("name") or ""), str(lic.get("url") or ""))
                if norm not in norm_parts:
                    norm_parts.append(norm)
            elif isinstance(lic, str) and lic.strip():
                norm = normalize_single_license(lic)
                if norm not in norm_parts:
                    norm_parts.append(norm)
        # In Maven POM, multiple <license> elements represent a dual-license OR choice
        expr = " OR ".join(norm_parts) if norm_parts else "UNKNOWN"
        items.append(
            ComponentLicense(
                source=source,
                layer=detect_layer(purl, policy, default_layer="app"),
                name=name,
                version=version,
                purl=purl,
                expression=expr,
            )
        )
    return items


def _parse_maven_purl(purl: str) -> Optional[Tuple[str, str, str]]:
    """pkg:maven/<group>/<artifact>@<version> 형식에서 (group, artifact, version)을 추출한다."""
    base = purl.split("?", 1)[0]
    if not base.startswith("pkg:maven/") or "@" not in base:
        return None
    coord_part, version = base[len("pkg:maven/") :].rsplit("@", 1)
    if "/" not in coord_part:
        return None
    group, artifact = coord_part.rsplit("/", 1)
    return (group, artifact, version)


def load_cyclonedx_sbom(
    sbom_path: Path,
    policy: Dict[str, Any],
    known_by_purl: Optional[Dict[str, str]] = None,
    known_maven_by_ga: Optional[Dict[Tuple[str, str], str]] = None,
    known_maven_by_av: Optional[Dict[Tuple[str, str], str]] = None,
) -> List[ComponentLicense]:
    """Trivy 등이 생성한 CycloneDX JSON 소프트웨어 자재 명세서(*.cdx.json)에서 패키지 라이선스를 읽는다."""
    data = json.loads(sbom_path.read_text(encoding="utf-8"))
    source = sbom_path.name
    known = known_by_purl or {}
    by_ga = known_maven_by_ga or {}
    by_av = known_maven_by_av or {}
    own_prefixes = [str(p).lower() for p in policy.get("ownPurlPrefixes", [])]
    backfills = policy.get("verifiedMetadataBackfills") or {}
    project_license = str(policy.get("projectLicense", "Apache-2.0"))
    items: List[ComponentLicense] = []
    for comp in data.get("components") or []:
        comp_type = str(comp.get("type") or "")
        purl = str(comp.get("purl") or "")
        if comp_type not in ("library", "framework", "application") or not purl:
            continue
        layer = detect_layer(purl, policy, default_layer="os")
        group = str(comp.get("group") or "")
        name = f"{group}:{comp.get('name', 'unknown')}" if group else str(comp.get("name") or "unknown")
        version = str(comp.get("version") or "0.0.0")
        raw_lics = comp.get("licenses") or []
        parts: List[str] = []
        for entry in raw_lics:
            if not isinstance(entry, dict):
                continue
            if "expression" in entry and str(entry["expression"]).strip():
                expr_val = _collapse_ws(str(entry["expression"]))
                if expr_val not in parts:
                    parts.append(expr_val)
            elif isinstance(entry.get("license"), dict):
                lic_obj = entry["license"]
                lic_id = str(lic_obj.get("id") or "").strip()
                lic_name = str(lic_obj.get("name") or "").strip()
                lic_url = str(lic_obj.get("url") or "").strip()
                norm = normalize_single_license(lic_id or lic_name, lic_url)
                if norm not in parts:
                    parts.append(norm)
        if parts:
            expr = " OR ".join(parts)
        else:
            # Trivy container SBOMs cannot fetch Maven parent POMs offline and may infer legacy group aliases
            # or shaded nested pom.properties versions. Resolve only against Gradle/npm manifests or audited
            # verifiedMetadataBackfills (explicit SBOM licenses are NEVER overridden; unknown jars fail closed).
            base_purl = purl.split("?", 1)[0]
            maven_parts = _parse_maven_purl(base_purl)
            backfill_entry = backfills.get(base_purl)
            if any(base_purl.lower().startswith(pref) for pref in own_prefixes):
                expr = project_license
            elif base_purl in known:
                expr = known[base_purl]
            elif maven_parts is not None and (maven_parts[0], maven_parts[1]) in by_ga:
                expr = by_ga[(maven_parts[0], maven_parts[1])]
            elif maven_parts is not None and (maven_parts[1], maven_parts[2]) in by_av:
                expr = by_av[(maven_parts[1], maven_parts[2])]
            elif isinstance(backfill_entry, dict) and str(backfill_entry.get("spdx") or "").strip():
                expr = str(backfill_entry["spdx"]).strip()
            else:
                expr = "UNKNOWN"
        items.append(
            ComponentLicense(
                source=source,
                layer=layer,
                name=name,
                version=version,
                purl=purl,
                expression=expr,
            )
        )
    return items


def build_summary_markdown(
    root_license_status: Optional[Tuple[bool, str]],
    evaluated: Sequence[EvaluatedComponent],
    verdict: str,
) -> str:
    app_items = [e for e in evaluated if e.component.layer == "app"]
    os_items = [e for e in evaluated if e.component.layer == "os"]
    allow_count = sum(1 for e in app_items if e.decision == "ALLOW")
    notice_items = [e for e in app_items if e.decision == "NOTICE"]
    unknown_items = [e for e in app_items if e.decision == "UNKNOWN"]
    deny_items = [e for e in evaluated if e.decision == "DENY"]

    lines: List[str] = [
        "### 오픈소스 라이선스 준수 게이트 (`scripts/ci/check_license_policy.py` · `license-policy.json`)",
        "",
        "| 항목 | 실측 결과 |",
        "| :--- | :--- |",
        f"| **최종 판정** | **`{verdict}`** |",
    ]
    if root_license_status is not None:
        lines.append(f"| **루트 LICENSE 검증** | `{'PASS' if root_license_status[0] else 'FAIL'}` ({root_license_status[1]}) |")
    lines.extend(
        [
            f"| **앱 계층 의존성 (`maven`·`npm`)** | 총 **{len(app_items)}건** (`ALLOW` {allow_count} · `NOTICE` {len(notice_items)} · `UNKNOWN` {len(unknown_items)} · `DENY` {sum(1 for e in app_items if e.decision == 'DENY')}) |",
            f"| **컨테이너 OS 베이스 레이어 (`apk`·`deb`)** | 총 **{len(os_items)}건** (`DENY` {sum(1 for e in os_items if e.decision == 'DENY')}건) |",
        ]
    )

    if deny_items or unknown_items:
        lines.extend(["", "#### 차단 위반 항목 (`DENY` / `UNKNOWN`)", "", "| 판정 | 계층 | 패키지 | 버전 | 라이선스 표현식 | 출처 |", "| :--- | :--- | :--- | :--- | :--- | :--- |"])
        for item in (deny_items + unknown_items)[:30]:
            c = item.component
            lines.append(f"| `{item.decision}` | `{c.layer}` | `{c.name}` | `{c.version}` | `{c.expression}` | `{c.source}` |")

    if notice_items:
        grouped = Counter((e.component.name, e.component.expression, e.component.dev_only) for e in notice_items)
        lines.extend(["", "#### 약한 카피레프트 고지 대상 (`NOTICE` · 통과)", "", "| 패키지 | 라이선스 | 범위 | 건수 |", "| :--- | :--- | :--- | ---: |"])
        for (name, expr, dev_only), cnt in sorted(grouped.items())[:25]:
            scope = "dev" if dev_only else "runtime"
            lines.append(f"| `{name}` | `{expr}` | `{scope}` | {cnt} |")

    lines.append("")
    return "\n".join(lines)


def run_check(args: argparse.Namespace) -> int:
    policy_path = Path(args.policy)
    policy = json.loads(policy_path.read_text(encoding="utf-8"))

    root_status: Optional[Tuple[bool, str]] = None
    if args.root_license:
        root_status = verify_root_license(Path(args.root_license), str(policy.get("projectLicense", "Apache-2.0")))

    components: List[ComponentLicense] = []
    known_by_purl: Dict[str, str] = {}
    ga_candidates: Dict[Tuple[str, str], set] = {}
    av_candidates: Dict[Tuple[str, str], set] = {}
    for lockfile in args.npm_lockfile or []:
        loaded = load_npm_lockfile(Path(lockfile))
        components.extend(loaded)
        for item in loaded:
            if item.expression and item.expression != "UNKNOWN":
                known_by_purl[item.purl.split("?", 1)[0]] = item.expression
    for manifest in args.license_manifest or []:
        loaded = load_license_manifest(Path(manifest), policy)
        components.extend(loaded)
        for item in loaded:
            if item.expression and item.expression != "UNKNOWN":
                base_purl = item.purl.split("?", 1)[0]
                known_by_purl[base_purl] = item.expression
                mp = _parse_maven_purl(base_purl)
                if mp is not None:
                    ga_candidates.setdefault((mp[0], mp[1]), set()).add(item.expression)
                    av_candidates.setdefault((mp[1], mp[2]), set()).add(item.expression)
    # Only use (group, artifact) or (artifact, version) fallback when all resolved entries unanimously agree
    known_maven_by_ga = {k: next(iter(v)) for k, v in ga_candidates.items() if len(v) == 1}
    known_maven_by_av = {k: next(iter(v)) for k, v in av_candidates.items() if len(v) == 1}
    for sbom in args.sbom or []:
        components.extend(
            load_cyclonedx_sbom(
                Path(sbom),
                policy,
                known_by_purl=known_by_purl,
                known_maven_by_ga=known_maven_by_ga,
                known_maven_by_av=known_maven_by_av,
            )
        )

    if not components and root_status is None:
        print("[LICENSE GATE FAIL] 검사 대상 입력(--root-license, --npm-lockfile, --license-manifest, --sbom)이 없습니다.", file=sys.stderr)
        return 1

    evaluated = [evaluate_component(comp, policy) for comp in components]
    fail_on_unknown = bool(policy.get("failOnUnknownAppLicense", True))

    deny_items = [e for e in evaluated if e.decision == "DENY"]
    unknown_app_items = [e for e in evaluated if e.component.layer == "app" and e.decision == "UNKNOWN"]
    root_failed = root_status is not None and not root_status[0]

    passed = (not root_failed) and (len(deny_items) == 0) and (not fail_on_unknown or len(unknown_app_items) == 0)
    verdict = "PASS" if passed else "FAIL"

    summary_md = build_summary_markdown(root_status, evaluated, verdict)
    if args.step_summary:
        with Path(args.step_summary).open("a", encoding="utf-8") as sf:
            sf.write("\n" + summary_md)

    if args.json_out:
        report = {
            "verdict": verdict,
            "policyPath": str(policy_path),
            "rootLicense": {"passed": root_status[0], "detail": root_status[1]} if root_status else None,
            "counts": {
                "total": len(evaluated),
                "appTotal": sum(1 for e in evaluated if e.component.layer == "app"),
                "osTotal": sum(1 for e in evaluated if e.component.layer == "os"),
                "allow": sum(1 for e in evaluated if e.decision == "ALLOW"),
                "notice": sum(1 for e in evaluated if e.decision == "NOTICE"),
                "unknown": len(unknown_app_items),
                "deny": len(deny_items),
            },
            "violations": [
                {
                    "decision": e.decision,
                    "layer": e.component.layer,
                    "name": e.component.name,
                    "version": e.component.version,
                    "purl": e.component.purl,
                    "expression": e.component.expression,
                    "source": e.component.source,
                }
                for e in (deny_items + unknown_app_items)
            ],
            "notices": [
                {
                    "name": e.component.name,
                    "version": e.component.version,
                    "purl": e.component.purl,
                    "expression": e.component.expression,
                    "devOnly": e.component.dev_only,
                    "source": e.component.source,
                }
                for e in evaluated
                if e.component.layer == "app" and e.decision == "NOTICE"
            ],
        }
        out_path = Path(args.json_out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    app_total = sum(1 for e in evaluated if e.component.layer == "app")
    os_total = sum(1 for e in evaluated if e.component.layer == "os")
    notice_total = sum(1 for e in evaluated if e.component.layer == "app" and e.decision == "NOTICE")

    if passed:
        print(
            f"[LICENSE GATE PASS] app={app_total} (notice={notice_total}, deny=0, unknown=0), os={os_total} (deny=0)"
            + (f", root={root_status[1]}" if root_status else "")
        )
        return 0

    print(
        f"[LICENSE GATE FAIL] deny={len(deny_items)}, unknown_app={len(unknown_app_items)}"
        + (f", root_error={root_status[1]}" if root_failed and root_status else ""),
        file=sys.stderr,
    )
    for item in (deny_items + unknown_app_items)[:20]:
        c = item.component
        print(f"  - [{item.decision}] ({c.layer}) {c.name}@{c.version} [{c.expression}] from {c.source}", file=sys.stderr)
    return 1


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Settlebook 오픈소스 라이선스 컴플라이언스 게이트")
    parser.add_argument("--policy", default=str(DEFAULT_POLICY_PATH), help="license-policy.json 경로")
    parser.add_argument("--root-license", help="루트 LICENSE 파일 경로")
    parser.add_argument("--npm-lockfile", action="append", help="npm package-lock.json 경로 (반복 가능)")
    parser.add_argument("--license-manifest", action="append", help="Gradle runtime-licenses.json 경로 (반복 가능)")
    parser.add_argument("--sbom", action="append", help="CycloneDX *.cdx.json SBOM 경로 (반복 가능)")
    parser.add_argument("--json-out", help="기계 판독용 JSON 보고서 출력 경로")
    parser.add_argument("--step-summary", help="GitHub Actions GITHUB_STEP_SUMMARY 추가 출력 경로")
    args = parser.parse_args(argv)
    return run_check(args)


if __name__ == "__main__":
    raise SystemExit(main())
