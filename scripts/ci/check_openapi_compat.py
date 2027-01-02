#!/usr/bin/env python3
# ---
# title: scripts.ci.check_openapi_compat
# description: 전략 13 OpenAPI 3.1(JSON Schema 2020-12) 요청·응답 공변/반공변 하위 호환성(Breaking Change) 자동 Diff 게이트
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 백엔드 컨트롤러·DTO 변경이 기존 프론트엔드나 외부 클라이언트를 깨뜨리는 파괴적 계약 변경(경로 삭제,
#   필수 요청 필드 추가, 응답 필드 삭제, 비널 응답 필드의 null 허용 전환 등)을 일으킬 때 PR 단계에서 자동 차단해야 한다.
# [동작] 입력: 기준(base)과 대상(head) OpenAPI 3.1 JSON(또는 git base-ref) 및 허용 목록(breaking-allowlist.json) ->
#   처리: $ref 해소 및 JSON Schema 2020-12 type 배열(["string","null"]) 정규화 후 요청(반공변)·응답(공변) 10대 규칙 대조 ->
#   출력: PASS/FAIL 판정 및 JSON/텍스트 파괴적 변경 목록.
# [확인] python3 scripts/ci/check_openapi_compat.py --base contracts/openapi/settlebook-v1.openapi.json
#   --head contracts/openapi/settlebook-v1.openapi.json --json 및
#   python3 -m unittest scripts/ci/test_check_openapi_compat.py -v로 검증한다.
# [한계] 런타임 비즈니스 의미 변경(예: 동일 문자열 필드의 단위 변경)은 정적 스키마 비교만으로 판별할 수 없어 통합 테스트와 병행한다.

"""OpenAPI 3.1 / JSON Schema 2020-12 backward-compatibility diff gate."""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any

HTTP_METHODS = ("get", "post", "put", "patch", "delete", "head", "options", "trace")
DEFAULT_SPEC_REL_PATH = Path("contracts/openapi/settlebook-v1.openapi.json")
DEFAULT_ALLOWLIST_REL_PATH = Path("contracts/openapi/breaking-allowlist.json")


@dataclass(frozen=True)
class BreakingChange:
    """Single backward-incompatible OpenAPI contract change."""

    rule: str
    location: str
    detail: str


def _resolve_ref(doc: dict[str, Any], schema: Any, seen: frozenset[str] = frozenset()) -> dict[str, Any]:
    """Resolve local JSON Pointer $ref definitions safely with cycle protection."""
    if not isinstance(schema, dict):
        return {}
    ref = schema.get("$ref")
    if not isinstance(ref, str) or not ref.startswith("#/") or ref in seen:
        return schema
    current: Any = doc
    for segment in ref[2:].split("/"):
        unescaped = segment.replace("~1", "/").replace("~0", "~")
        if not isinstance(current, dict) or unescaped not in current:
            return schema
        current = current[unescaped]
    resolved = _resolve_ref(doc, current, seen | {ref})
    merged = dict(resolved)
    for key, value in schema.items():
        if key != "$ref":
            merged[key] = value
    return merged


def _extract_schema_types(schema: dict[str, Any]) -> tuple[frozenset[str], bool]:
    """Normalize OpenAPI 3.1 type / nullable / anyOf into (non_null_types, is_nullable)."""
    raw_type = schema.get("type")
    types: set[str] = set()
    is_nullable = bool(schema.get("nullable", False))

    if isinstance(raw_type, str):
        if raw_type == "null":
            is_nullable = True
        else:
            types.add(raw_type)
    elif isinstance(raw_type, list):
        for entry in raw_type:
            if entry == "null":
                is_nullable = True
            elif isinstance(entry, str):
                types.add(entry)

    for union_key in ("anyOf", "oneOf"):
        variants = schema.get(union_key)
        if isinstance(variants, list):
            for variant in variants:
                if isinstance(variant, dict):
                    sub_types, sub_null = _extract_schema_types(variant)
                    types.update(sub_types)
                    is_nullable = is_nullable or sub_null

    return frozenset(types), is_nullable


def _collect_properties_and_required(
    doc: dict[str, Any],
    schema: dict[str, Any],
) -> tuple[dict[str, dict[str, Any]], set[str]]:
    """Collect effective object properties and required keys including allOf composition."""
    resolved = _resolve_ref(doc, schema)
    properties: dict[str, dict[str, Any]] = {}
    required: set[str] = set()

    if isinstance(resolved.get("allOf"), list):
        for member in resolved["allOf"]:
            sub_props, sub_req = _collect_properties_and_required(doc, _resolve_ref(doc, member))
            properties.update(sub_props)
            required.update(sub_req)

    if isinstance(resolved.get("properties"), dict):
        for prop_name, prop_schema in resolved["properties"].items():
            if isinstance(prop_schema, dict):
                properties[str(prop_name)] = _resolve_ref(doc, prop_schema)

    if isinstance(resolved.get("required"), list):
        required.update(str(field) for field in resolved["required"])

    return properties, required


def _compare_schema(
    base_doc: dict[str, Any],
    head_doc: dict[str, Any],
    base_raw: Any,
    head_raw: Any,
    location: str,
    *,
    direction: str,
    findings: list[BreakingChange],
    depth: int = 0,
) -> None:
    """Compare two schemas with variance: request is contravariant, response is covariant."""
    if depth > 14:
        return
    base_schema = _resolve_ref(base_doc, base_raw)
    head_schema = _resolve_ref(head_doc, head_raw)
    if not base_schema or not head_schema:
        return

    base_types, base_nullable = _extract_schema_types(base_schema)
    head_types, head_nullable = _extract_schema_types(head_schema)

    if base_types and head_types:
        if direction == "request":
            # Request accepts old inputs: removing an accepted type is breaking.
            removed_types = base_types - head_types
            if removed_types and not (removed_types == {"integer"} and "number" in head_types):
                findings.append(
                    BreakingChange(
                        rule="REQUEST_TYPE_NARROWED",
                        location=location,
                        detail=f"accepted request types narrowed: {sorted(base_types)} -> {sorted(head_types)}",
                    )
                )
            if base_nullable and not head_nullable:
                findings.append(
                    BreakingChange(
                        rule="REQUEST_NULLABLE_REMOVED",
                        location=location,
                        detail="request field no longer accepts null",
                    )
                )
        else:
            # Response guarantees types to consumers: introducing unexpected types/null is breaking.
            added_types = head_types - base_types
            if added_types:
                findings.append(
                    BreakingChange(
                        rule="RESPONSE_TYPE_CHANGED",
                        location=location,
                        detail=f"response types widened/changed: {sorted(base_types)} -> {sorted(head_types)}",
                    )
                )
            if not base_nullable and head_nullable:
                findings.append(
                    BreakingChange(
                        rule="RESPONSE_NULLABLE_ADDED",
                        location=location,
                        detail="previously non-null response field became nullable",
                    )
                )

    base_enum = base_schema.get("enum")
    head_enum = head_schema.get("enum")
    if isinstance(base_enum, list) and isinstance(head_enum, list):
        base_enum_set = {json.dumps(item, sort_keys=True) for item in base_enum}
        head_enum_set = {json.dumps(item, sort_keys=True) for item in head_enum}
        if direction == "request":
            removed_vals = base_enum_set - head_enum_set
            if removed_vals:
                findings.append(
                    BreakingChange(
                        rule="REQUEST_ENUM_NARROWED",
                        location=location,
                        detail=f"request enum values removed: {sorted(removed_vals)}",
                    )
                )
        else:
            added_vals = head_enum_set - base_enum_set
            if added_vals:
                findings.append(
                    BreakingChange(
                        rule="RESPONSE_ENUM_WIDENED",
                        location=location,
                        detail=f"unexpected response enum values added: {sorted(added_vals)}",
                    )
                )

    base_props, base_req = _collect_properties_and_required(base_doc, base_schema)
    head_props, head_req = _collect_properties_and_required(head_doc, head_schema)

    if base_props or head_props:
        if direction == "request":
            added_required = sorted(head_req - base_req)
            for field in added_required:
                findings.append(
                    BreakingChange(
                        rule="REQUEST_REQUIRED_FIELD_ADDED",
                        location=f"{location}.{field}",
                        detail=f"new required request field '{field}' breaks existing callers",
                    )
                )
        else:
            removed_fields = sorted(set(base_props) - set(head_props))
            for field in removed_fields:
                findings.append(
                    BreakingChange(
                        rule="RESPONSE_FIELD_REMOVED",
                        location=f"{location}.{field}",
                        detail=f"response property '{field}' removed",
                    )
                )
            relaxed_required = sorted((base_req - head_req) & set(head_props))
            for field in relaxed_required:
                findings.append(
                    BreakingChange(
                        rule="RESPONSE_REQUIRED_REMOVED",
                        location=f"{location}.{field}",
                        detail=f"previously required response field '{field}' became optional",
                    )
                )

        for shared_field in sorted(set(base_props) & set(head_props)):
            _compare_schema(
                base_doc,
                head_doc,
                base_props[shared_field],
                head_props[shared_field],
                f"{location}.{shared_field}",
                direction=direction,
                findings=findings,
                depth=depth + 1,
            )

    if "items" in base_schema and "items" in head_schema:
        _compare_schema(
            base_doc,
            head_doc,
            base_schema["items"],
            head_schema["items"],
            f"{location}[]",
            direction=direction,
            findings=findings,
            depth=depth + 1,
        )


def _index_parameters(doc: dict[str, Any], path_item: dict[str, Any], operation: dict[str, Any]) -> dict[tuple[str, str], dict[str, Any]]:
    """Index merged path-level and operation-level parameters by (in, name)."""
    indexed: dict[tuple[str, str], dict[str, Any]] = {}
    for source in (path_item.get("parameters", []), operation.get("parameters", [])):
        if not isinstance(source, list):
            continue
        for raw_param in source:
            param = _resolve_ref(doc, raw_param)
            param_in = str(param.get("in", ""))
            param_name = str(param.get("name", ""))
            if param_in and param_name:
                indexed[(param_in, param_name)] = param
    return indexed


def compare_openapi_specs(
    base_doc: dict[str, Any],
    head_doc: dict[str, Any],
    *,
    allowlist_entries: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    """Compare base vs head OpenAPI 3.1 documents and return breaking-change audit report."""
    findings: list[BreakingChange] = []
    base_paths = base_doc.get("paths", {})
    head_paths = head_doc.get("paths", {})

    for path_key in sorted(base_paths):
        base_path_item = base_paths[path_key]
        if path_key not in head_paths:
            findings.append(
                BreakingChange(
                    rule="PATH_REMOVED",
                    location=path_key,
                    detail=f"API path '{path_key}' was removed",
                )
            )
            continue
        head_path_item = head_paths[path_key]

        for method in HTTP_METHODS:
            if method not in base_path_item:
                continue
            op_loc = f"{method.upper()} {path_key}"
            if method not in head_path_item:
                findings.append(
                    BreakingChange(
                        rule="OPERATION_REMOVED",
                        location=op_loc,
                        detail=f"Operation '{op_loc}' was removed",
                    )
                )
                continue

            base_op = base_path_item[method]
            head_op = head_path_item[method]

            base_params = _index_parameters(base_doc, base_path_item, base_op)
            head_params = _index_parameters(head_doc, head_path_item, head_op)

            for key, base_param in sorted(base_params.items()):
                param_loc = f"{op_loc} param({key[0]}:{key[1]})"
                if key not in head_params:
                    findings.append(
                        BreakingChange(
                            rule="PARAMETER_REMOVED",
                            location=param_loc,
                            detail=f"Parameter '{key[1]}' ({key[0]}) was removed",
                        )
                    )
                    continue
                head_param = head_params[key]
                if not bool(base_param.get("required", False)) and bool(head_param.get("required", False)):
                    findings.append(
                        BreakingChange(
                            rule="PARAMETER_MADE_REQUIRED",
                            location=param_loc,
                            detail=f"Optional parameter '{key[1]}' became required",
                        )
                    )
                _compare_schema(
                    base_doc,
                    head_doc,
                    base_param.get("schema"),
                    head_param.get("schema"),
                    param_loc,
                    direction="request",
                    findings=findings,
                )

            for key, head_param in sorted(head_params.items()):
                if key not in base_params and bool(head_param.get("required", False)):
                    findings.append(
                        BreakingChange(
                            rule="REQUIRED_PARAMETER_ADDED",
                            location=f"{op_loc} param({key[0]}:{key[1]})",
                            detail=f"New required parameter '{key[1]}' ({key[0]}) added",
                        )
                    )

            base_rb = _resolve_ref(base_doc, base_op.get("requestBody"))
            head_rb = _resolve_ref(head_doc, head_op.get("requestBody"))
            if head_rb and bool(head_rb.get("required", False)) and not bool(base_rb.get("required", False)):
                findings.append(
                    BreakingChange(
                        rule="REQUEST_BODY_MADE_REQUIRED",
                        location=f"{op_loc} requestBody",
                        detail="Request body became required",
                    )
                )
            base_rb_content = base_rb.get("content", {}) if isinstance(base_rb, dict) else {}
            head_rb_content = head_rb.get("content", {}) if isinstance(head_rb, dict) else {}
            for media_type, base_media in sorted(base_rb_content.items()):
                if media_type not in head_rb_content:
                    findings.append(
                        BreakingChange(
                            rule="REQUEST_CONTENT_TYPE_REMOVED",
                            location=f"{op_loc} requestBody[{media_type}]",
                            detail=f"Request media type '{media_type}' removed",
                        )
                    )
                    continue
                _compare_schema(
                    base_doc,
                    head_doc,
                    base_media.get("schema"),
                    head_rb_content[media_type].get("schema"),
                    f"{op_loc} requestBody[{media_type}]",
                    direction="request",
                    findings=findings,
                )

            base_responses = base_op.get("responses", {})
            head_responses = head_op.get("responses", {})
            for status_code, base_resp_raw in sorted(base_responses.items()):
                if not str(status_code).startswith("2"):
                    continue
                if status_code not in head_responses:
                    findings.append(
                        BreakingChange(
                            rule="RESPONSE_STATUS_REMOVED",
                            location=f"{op_loc} response[{status_code}]",
                            detail=f"Success response status '{status_code}' removed",
                        )
                    )
                    continue
                base_resp = _resolve_ref(base_doc, base_resp_raw)
                head_resp = _resolve_ref(head_doc, head_responses[status_code])
                base_content = base_resp.get("content", {}) if isinstance(base_resp, dict) else {}
                head_content = head_resp.get("content", {}) if isinstance(head_resp, dict) else {}
                for media_type, base_media in sorted(base_content.items()):
                    if media_type not in head_content:
                        findings.append(
                            BreakingChange(
                                rule="RESPONSE_CONTENT_TYPE_REMOVED",
                                location=f"{op_loc} response[{status_code}][{media_type}]",
                                detail=f"Response media type '{media_type}' removed",
                            )
                        )
                        continue
                    _compare_schema(
                        base_doc,
                        head_doc,
                        base_media.get("schema"),
                        head_content[media_type].get("schema"),
                        f"{op_loc} response[{status_code}][{media_type}]",
                        direction="response",
                        findings=findings,
                    )

    allowed_pairs = {
        (str(entry.get("rule", "")), str(entry.get("location", "")))
        for entry in (allowlist_entries or [])
        if entry.get("reason")
    }
    active_findings: list[dict[str, str]] = []
    allowlisted_findings: list[dict[str, str]] = []
    for item in findings:
        serialized = {"rule": item.rule, "location": item.location, "detail": item.detail}
        if (item.rule, item.location) in allowed_pairs:
            allowlisted_findings.append(serialized)
        else:
            active_findings.append(serialized)

    return {
        "verdict": "PASS" if not active_findings else "FAIL",
        "summary": {
            "base_paths": len(base_paths),
            "head_paths": len(head_paths),
            "breaking_changes": len(active_findings),
            "allowlisted_changes": len(allowlisted_findings),
        },
        "breaking_changes": active_findings,
        "allowlisted_changes": allowlisted_findings,
    }


def load_spec_from_git_ref(repo_root: Path, git_ref: str, spec_rel_path: Path) -> dict[str, Any]:
    """Load an OpenAPI JSON snapshot from a given Git ref."""
    git_object = f"{git_ref}:{spec_rel_path.as_posix()}"
    process = subprocess.run(
        ["git", "show", git_object],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    if process.returncode != 0:
        raise RuntimeError(f"git show {git_object} failed: {process.stderr.strip()}")
    return json.loads(process.stdout)


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Enforce OpenAPI 3.1 backward compatibility between base and head contracts."
    )
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--base", type=Path, default=None, help="Path to base OpenAPI 3.1 JSON file")
    parser.add_argument("--base-ref", type=str, default=None, help="Git ref for base OpenAPI snapshot")
    parser.add_argument("--head", type=Path, default=DEFAULT_SPEC_REL_PATH, help="Path to head OpenAPI 3.1 JSON file")
    parser.add_argument("--allowlist", type=Path, default=DEFAULT_ALLOWLIST_REL_PATH)
    parser.add_argument("--json", action="store_true", help="Emit JSON report")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    repo_root = args.repo_root.resolve()
    head_path = args.head if args.head.is_absolute() else repo_root / args.head
    head_doc = json.loads(head_path.read_text(encoding="utf-8"))

    if args.base is not None:
        base_path = args.base if args.base.is_absolute() else repo_root / args.base
        base_doc = json.loads(base_path.read_text(encoding="utf-8"))
    elif args.base_ref:
        spec_rel = head_path.relative_to(repo_root)
        base_doc = load_spec_from_git_ref(repo_root, args.base_ref, spec_rel)
    else:
        base_doc = head_doc

    allowlist_path = args.allowlist if args.allowlist.is_absolute() else repo_root / args.allowlist
    allowlist_entries: list[dict[str, Any]] = []
    if allowlist_path.is_file():
        allowlist_entries = json.loads(allowlist_path.read_text(encoding="utf-8")).get("allowlist", [])

    report = compare_openapi_specs(base_doc, head_doc, allowlist_entries=allowlist_entries)
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        summary = report["summary"]
        print(
            f"[OPENAPI COMPAT {report['verdict']}] "
            f"paths={summary['base_paths']}->{summary['head_paths']} "
            f"breaking={summary['breaking_changes']} "
            f"allowlisted={summary['allowlisted_changes']}"
        )
        for item in report["breaking_changes"]:
            print(f"  - {item['rule']} [{item['location']}]: {item['detail']}", file=sys.stderr)
    return 0 if report["verdict"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
