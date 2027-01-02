#!/usr/bin/env python3
# ---
# title: scripts.docs.sync_use_cases
# description: Settlebook 7대 액터·4대 관점·12개 수직 슬라이스 단일 정본 카탈로그 역방향 누락 검증 및 Living Markdown 자동 생성기
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] OpenAPI 3.1 76경로·Flyway V1~V24 27개 테이블·GitHub Actions 19워크플로·Next.js 14라우트가
#   코드에서 변경될 때 온보딩·유즈케이스 문서가 뒤처지거나 누락되는 드리프트를 CI 단계에서 원천 차단해야 한다.
# [동작] 입력: docs/specs/use-cases/catalog.json 및 실제 저장소 OpenAPI·Flyway SQL·워크플로·프론트엔드 라우트 ->
#   처리: 순수 코어에서 100% 역방향 커버리지·파일 실존·경로 비유출을 감사하고 결정론적 수직 슬라이스 문서 13종을 조립 ->
#   출력: --write 시 docs/specs/slices/*.md 생성, --check --strict 시 누락·표류·불일치 1건 이상이면 종료 코드 1 반환.
# [확인] python3 scripts/docs/sync_use_cases.py --check --strict --json, scripts/docs/test_use_case_catalog.py, source-header lint.
# [한계] 코드 정적 파싱은 OpenAPI 3.1 스냅샷, Flyway CREATE TABLE DDL, .github/workflows/*.yml, frontend/src/app/**/page.tsx를 기준으로 한다.

"""Single-source use-case & vertical-slice catalog verifier and Living Markdown generator."""

from __future__ import annotations

import argparse
import json
import re
import sys
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any

CATALOG_RELATIVE_PATH = Path("docs/specs/use-cases/catalog.json")
SLICES_OUTPUT_DIR = Path("docs/specs/slices")
OPENAPI_RELATIVE_PATH = Path("contracts/openapi/settlebook-v1.openapi.json")
MIGRATIONS_RELATIVE_DIR = Path("backend/settlebook-api/src/main/resources/db/migration")
WORKFLOWS_RELATIVE_DIR = Path(".github/workflows")
FRONTEND_APP_RELATIVE_DIR = Path("frontend/src/app")

_HOME_PATH_LEAK_RE = re.compile(r"/(?:Users|home)/[A-Za-z0-9][A-Za-z0-9._-]*")
_CREATE_TABLE_RE = re.compile(
    r"CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?([a-zA-Z0-9_]+)",
    re.IGNORECASE,
)
_PARTITION_OF_LOOKAHEAD_RE = re.compile(r"PARTITION\s+OF", re.IGNORECASE)


@dataclass(frozen=True)
class CoverageFinding:
    """Structured audit finding emitted by the reverse-coverage checker."""

    code: str
    severity: str
    target: str
    message: str

    def to_dict(self) -> dict[str, str]:
        return {
            "code": self.code,
            "severity": self.severity,
            "target": self.target,
            "message": self.message,
        }


@dataclass(frozen=True)
class RepositoryInventory:
    """Ground-truth repository assets extracted directly from live code and contracts."""

    openapi_paths: frozenset[str]
    flyway_tables: frozenset[str]
    workflow_files: frozenset[str]
    frontend_routes: frozenset[str]


def extract_openapi_paths(openapi_file: Path) -> frozenset[str]:
    """Extract all declared API paths from the committed OpenAPI 3.1 contract."""
    payload = json.loads(openapi_file.read_text(encoding="utf-8"))
    raw_paths = payload.get("paths", {})
    return frozenset(str(path_key) for path_key in raw_paths)


def extract_flyway_logical_tables(migrations_dir: Path) -> frozenset[str]:
    """Extract logical base table names from Flyway V*.sql migrations (excluding child partitions)."""
    discovered_tables: set[str] = set()
    for migration_file in sorted(migrations_dir.glob("V*.sql")):
        sql_text = migration_file.read_text(encoding="utf-8")
        for match in _CREATE_TABLE_RE.finditer(sql_text):
            table_name = match.group(1).lower()
            lookahead = sql_text[match.end() : match.end() + 100]
            if _PARTITION_OF_LOOKAHEAD_RE.search(lookahead) or table_name.endswith("_default"):
                continue
            discovered_tables.add(table_name)
    return frozenset(discovered_tables)


def extract_workflow_files(workflows_dir: Path) -> frozenset[str]:
    """Extract all GitHub Actions workflow filenames under .github/workflows/."""
    return frozenset(
        workflow_path.name
        for workflow_path in sorted(workflows_dir.glob("*.yml"))
        if workflow_path.is_file()
    )


def extract_frontend_routes(app_dir: Path) -> frozenset[str]:
    """Extract Next.js App Router route strings from page.tsx entry files."""
    discovered_routes: set[str] = set()
    for page_file in sorted(app_dir.rglob("page.tsx")):
        relative_parent = page_file.parent.relative_to(app_dir)
        route_segments = [
            segment
            for segment in relative_parent.parts
            if segment not in {"", "."} and not (segment.startswith("(") and segment.endswith(")"))
        ]
        route_path = "/" + "/".join(route_segments) if route_segments else "/"
        discovered_routes.add(route_path)
    return frozenset(discovered_routes)


def collect_repository_inventory(repo_root: Path) -> RepositoryInventory:
    """Collect live ground-truth inventory from contracts, Flyway DDL, workflows, and Next.js routes."""
    return RepositoryInventory(
        openapi_paths=extract_openapi_paths(repo_root / OPENAPI_RELATIVE_PATH),
        flyway_tables=extract_flyway_logical_tables(repo_root / MIGRATIONS_RELATIVE_DIR),
        workflow_files=extract_workflow_files(repo_root / WORKFLOWS_RELATIVE_DIR),
        frontend_routes=extract_frontend_routes(repo_root / FRONTEND_APP_RELATIVE_DIR),
    )


def _scan_home_path_leaks(value: Any, path_label: str, findings: list[CoverageFinding]) -> None:
    if isinstance(value, str):
        if _HOME_PATH_LEAK_RE.search(value):
            findings.append(
                CoverageFinding(
                    code="HOME_PATH_LEAK",
                    severity="error",
                    target=path_label,
                    message=f"Local user home path leaked in catalog field {path_label}",
                )
            )
    elif isinstance(value, list):
        for index, item in enumerate(value):
            _scan_home_path_leaks(item, f"{path_label}[{index}]", findings)
    elif isinstance(value, dict):
        for key, item in value.items():
            _scan_home_path_leaks(item, f"{path_label}.{key}", findings)


def audit_catalog(
    catalog: Mapping[str, Any],
    inventory: RepositoryInventory,
    repo_root: Path,
) -> list[CoverageFinding]:
    """Audit catalog structural integrity, reverse coverage, and referenced file existence."""
    findings: list[CoverageFinding] = []
    _scan_home_path_leaks(catalog, "catalog", findings)

    actors = catalog.get("actors", [])
    personas = catalog.get("reader_personas", [])
    viewpoints = catalog.get("viewpoints", [])
    slices = catalog.get("slices", [])
    internal_paths = frozenset(str(entry) for entry in catalog.get("internal_api_paths", []))

    actor_ids = {str(actor["id"]) for actor in actors}
    viewpoint_ids = {str(viewpoint["id"]) for viewpoint in viewpoints}
    slice_ids = {str(slice_item["id"]) for slice_item in slices}

    for actor in actors:
        for referenced_slice_id in actor.get("primary_slices", []):
            if referenced_slice_id not in slice_ids:
                findings.append(
                    CoverageFinding(
                        code="INVALID_SLICE_REF",
                        severity="error",
                        target=f"actors.{actor['id']}",
                        message=f"Unknown primary slice '{referenced_slice_id}'",
                    )
                )

    for persona in personas:
        for referenced_slice_id in persona.get("slice_path", []):
            if referenced_slice_id not in slice_ids:
                findings.append(
                    CoverageFinding(
                        code="INVALID_SLICE_REF",
                        severity="error",
                        target=f"reader_personas.{persona['id']}",
                        message=f"Unknown slice '{referenced_slice_id}' in persona path",
                    )
                )

    covered_api_paths: set[str] = set()
    covered_tables: set[str] = set()
    covered_workflows: set[str] = set()
    covered_routes: set[str] = set()
    seen_slugs: set[str] = set()

    for slice_item in slices:
        slice_id = str(slice_item["id"])
        slug = str(slice_item["slug"])
        if slug in seen_slugs:
            findings.append(
                CoverageFinding(
                    code="DUPLICATE_SLICE_SLUG",
                    severity="error",
                    target=slice_id,
                    message=f"Duplicate slice slug '{slug}'",
                )
            )
        seen_slugs.add(slug)

        if slice_item["viewpoint"] not in viewpoint_ids:
            findings.append(
                CoverageFinding(
                    code="INVALID_VIEWPOINT_REF",
                    severity="error",
                    target=slice_id,
                    message=f"Unknown viewpoint '{slice_item['viewpoint']}'",
                )
            )

        for actor_id in slice_item.get("actors", []):
            if actor_id not in actor_ids:
                findings.append(
                    CoverageFinding(
                        code="INVALID_ACTOR_REF",
                        severity="error",
                        target=slice_id,
                        message=f"Unknown actor '{actor_id}'",
                    )
                )

        for api_path in slice_item.get("api_paths", []):
            if api_path not in inventory.openapi_paths and api_path not in internal_paths:
                findings.append(
                    CoverageFinding(
                        code="STALE_OPENAPI_PATH",
                        severity="error",
                        target=slice_id,
                        message=f"Catalog api_path '{api_path}' does not exist in OpenAPI 3.1 or internal_api_paths",
                    )
                )
            if api_path in inventory.openapi_paths:
                covered_api_paths.add(api_path)

        for table_name in slice_item.get("tables", []):
            if table_name not in inventory.flyway_tables:
                findings.append(
                    CoverageFinding(
                        code="STALE_DB_TABLE",
                        severity="error",
                        target=slice_id,
                        message=f"Catalog table '{table_name}' does not exist in Flyway V1~V24 DDL",
                    )
                )
            else:
                covered_tables.add(table_name)

        for workflow_name in slice_item.get("workflows", []):
            if workflow_name not in inventory.workflow_files:
                findings.append(
                    CoverageFinding(
                        code="STALE_WORKFLOW",
                        severity="error",
                        target=slice_id,
                        message=f"Catalog workflow '{workflow_name}' does not exist in .github/workflows/",
                    )
                )
            else:
                covered_workflows.add(workflow_name)

        for route_path in slice_item.get("frontend_routes", []):
            if route_path not in inventory.frontend_routes:
                findings.append(
                    CoverageFinding(
                        code="STALE_FRONTEND_ROUTE",
                        severity="error",
                        target=slice_id,
                        message=f"Catalog frontend_route '{route_path}' does not exist in frontend/src/app/",
                    )
                )
            else:
                covered_routes.add(route_path)

        for code_file in slice_item.get("code_files", []):
            if not (repo_root / code_file).is_file():
                findings.append(
                    CoverageFinding(
                        code="MISSING_CODE_FILE",
                        severity="error",
                        target=slice_id,
                        message=f"Referenced code file '{code_file}' does not exist",
                    )
                )

        for doc_file in slice_item.get("canonical_docs", []):
            if not (repo_root / doc_file).is_file():
                findings.append(
                    CoverageFinding(
                        code="MISSING_CANONICAL_DOC",
                        severity="error",
                        target=slice_id,
                        message=f"Referenced canonical doc '{doc_file}' does not exist",
                    )
                )

    for unmapped_path in sorted(inventory.openapi_paths - covered_api_paths):
        findings.append(
            CoverageFinding(
                code="UNMAPPED_OPENAPI_PATH",
                severity="error",
                target=unmapped_path,
                message=f"OpenAPI path '{unmapped_path}' is not mapped to any vertical slice in catalog.json",
            )
        )

    for unmapped_table in sorted(inventory.flyway_tables - covered_tables):
        findings.append(
            CoverageFinding(
                code="UNMAPPED_DB_TABLE",
                severity="error",
                target=unmapped_table,
                message=f"Flyway table '{unmapped_table}' is not mapped to any vertical slice in catalog.json",
            )
        )

    for unmapped_workflow in sorted(inventory.workflow_files - covered_workflows):
        findings.append(
            CoverageFinding(
                code="UNMAPPED_WORKFLOW",
                severity="error",
                target=unmapped_workflow,
                message=f"GitHub Actions workflow '{unmapped_workflow}' is not mapped to any vertical slice",
            )
        )

    for unmapped_route in sorted(inventory.frontend_routes - covered_routes):
        findings.append(
            CoverageFinding(
                code="UNMAPPED_FRONTEND_ROUTE",
                severity="error",
                target=unmapped_route,
                message=f"Next.js route '{unmapped_route}' is not mapped to any vertical slice",
            )
        )

    return findings


def _relative_link_from_slices(target_repo_path: str) -> str:
    return f"../../../{target_repo_path}"


def render_slices_index_markdown(
    catalog: Mapping[str, Any],
    inventory: RepositoryInventory,
) -> str:
    """Render deterministic docs/specs/slices/README.md from the single-source catalog."""
    created_date = str(catalog["created_date"])
    updated_date = str(catalog["updated_date"])
    actors = catalog["actors"]
    personas = catalog["reader_personas"]
    viewpoints = sorted(catalog["viewpoints"], key=lambda item: int(item["order"]))
    slices = sorted(catalog["slices"], key=lambda item: int(item["order"]))
    slice_by_id = {str(item["id"]): item for item in slices}

    lines: list[str] = [
        "---",
        "title: Settlebook 액터·관점·수직 슬라이스 온보딩 허브",
        "description: '7대 액터, 5대 독자 진입 경로, 4대 관점 12개 수직 슬라이스와 코드 역방향 100% 커버리지 정본 색인 (catalog.json 자동 생성)'",
        "authors: [coralstay, ai-antigravity]",
        "license: Apache-2.0",
        "status: draft",
        f"created_date: '{created_date}'",
        f"updated_date: '{updated_date}'",
        "---",
        "",
        "# 액터 · 관점 · 수직 슬라이스 온보딩 허브 (`docs/specs/slices/`)",
        "",
        "<!-- [왜] 코드베이스 전체를 순차 탐독하지 않고 액터·관점·수직 슬라이스 단위로 5분 이내에 핵심 코드·테이블·API·워크플로·검증 명령에 진입하며, 코드 변경과 문서 불일치를 역방향 커버리지 게이트로 차단한다. -->",
        "<!-- [동작] 단일 정본 docs/specs/use-cases/catalog.json에서 7대 액터, 5대 독자 경로, 4대 관점 12개 수직 슬라이스 색인과 개별 슬라이스 문서를 결정론적으로 생성한다. -->",
        "<!-- [확인] python3 scripts/docs/sync_use_cases.py --check --strict --json 및 source-header lint --strict . 실행으로 100% 역방향 커버리지와 문서 일치를 검증한다. -->",
        "<!-- [한계] 이 디렉터리의 마크다운은 자동 생성 산출물이므로 직접 편집하지 말고 docs/specs/use-cases/catalog.json을 수정한 뒤 python3 scripts/docs/sync_use_cases.py --write를 실행한다. -->",
        "",
        "> 단일 정본 카탈로그: [`docs/specs/use-cases/catalog.json`](../use-cases/catalog.json) · 상위 명세 허브: [`docs/specs/README.md`](../README.md) · 전체 색인: [`docs/README.md`](../../README.md)",
        "",
        "## 1. 역방향 코드 커버리지 실측 요약",
        "",
        "| 검증 대상 코드 자산 | 실측 총량 | 카탈로그 매핑률 | 검증 명령 |",
        "| :--- | ---: | :---: | :--- |",
        f"| `OpenAPI 3.1` 공개 API 경로 | `{len(inventory.openapi_paths)}`개 | `100%` | `python3 scripts/docs/sync_use_cases.py --check --strict` |",
        f"| `Flyway V1~V24` 논리 테이블 | `{len(inventory.flyway_tables)}`개 | `100%` | `python3 scripts/docs/sync_use_cases.py --check --strict` |",
        f"| `GitHub Actions` 워크플로 | `{len(inventory.workflow_files)}`개 | `100%` | `python3 scripts/docs/sync_use_cases.py --check --strict` |",
        f"| `Next.js 16` App Router 화면 | `{len(inventory.frontend_routes)}`개 | `100%` | `python3 scripts/docs/sync_use_cases.py --check --strict` |",
        "",
        "## 2. 독자 역할별 5분 진입 경로 (*Docs for Developers* 독자 루프 기준)",
        "",
        "| 독자 역할 | 목표 | 권장 수직 슬라이스 순서 |",
        "| :--- | :--- | :--- |",
    ]

    for persona in personas:
        ordered_links = " → ".join(
            f"[`{slice_id}`]({slice_by_id[slice_id]['slug']}.md)" for slice_id in persona["slice_path"]
        )
        lines.append(f"| **{persona['title']}** | {persona['goal']} | {ordered_links} |")

    lines.extend([
        "",
        "## 3. 7대 액터(Actor) 권한 · 경계 지도",
        "",
        "| 액터 | 권한 토큰 | 인증 경계 | 주요 관여 슬라이스 | 역할 요약 |",
        "| :--- | :--- | :--- | :--- | :--- |",
    ])

    for actor in actors:
        slice_links = ", ".join(
            f"[`{slice_id}`]({slice_by_id[slice_id]['slug']}.md)" for slice_id in actor["primary_slices"]
        )
        lines.append(
            f"| **{actor['title']}** | `{actor['role_token']}` | {actor['auth_boundary']} | {slice_links} | {actor['summary']} |"
        )

    lines.extend([
        "",
        "## 4. 4대 관점 · 12개 수직 슬라이스 색인",
        "",
    ])

    for viewpoint in viewpoints:
        lines.append(f"### {viewpoint['title']}")
        lines.append("")
        lines.append(f"{viewpoint['description']}")
        lines.append("")
        lines.append("| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |")
        lines.append("| :--- | :--- | :--- |")
        viewpoint_slices = [item for item in slices if item["viewpoint"] == viewpoint["id"]]
        for slice_item in viewpoint_slices:
            counts_summary = (
                f"API `{len(slice_item['api_paths'])}` · 테이블 `{len(slice_item['tables'])}` · "
                f"워크플로 `{len(slice_item['workflows'])}` · 화면 `{len(slice_item['frontend_routes'])}`"
            )
            lines.append(
                f"| [{slice_item['title']}]({slice_item['slug']}.md) | {slice_item['subtitle']} | {counts_summary} |"
            )
        lines.append("")

    return "\n".join(lines).rstrip() + "\n"


def render_slice_markdown(
    slice_item: Mapping[str, Any],
    catalog: Mapping[str, Any],
) -> str:
    """Render one deterministic vertical-slice onboarding document."""
    created_date = str(catalog["created_date"])
    updated_date = str(catalog["updated_date"])
    actor_by_id = {str(actor["id"]): actor for actor in catalog["actors"]}
    viewpoint_by_id = {str(viewpoint["id"]): viewpoint for viewpoint in catalog["viewpoints"]}
    viewpoint = viewpoint_by_id[str(slice_item["viewpoint"])]

    verify_summary = ", ".join(slice_item["verify_commands"])
    lines: list[str] = [
        "---",
        f"title: '{slice_item['title']}'",
        f"description: '{slice_item['subtitle']}'",
        "authors: [coralstay, ai-antigravity]",
        "license: Apache-2.0",
        "status: draft",
        f"created_date: '{created_date}'",
        f"updated_date: '{updated_date}'",
        "---",
        "",
        f"# {slice_item['title']}",
        "",
        f"<!-- [왜] {slice_item['why']} -->",
        f"<!-- [동작] {slice_item['summary']} -->",
        f"<!-- [확인] {verify_summary} 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->",
        f"<!-- [한계] {slice_item['limits']} -->",
        "",
        f"> 관점: **{viewpoint['title']}** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)",
        "",
        f"**요약**: {slice_item['summary']}",
        "",
        "## 1. 흐름 도식",
        "",
        "```mermaid",
        str(slice_item["mermaid_diagram"]),
        "```",
        "",
        "## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)",
        "",
        f"- **왜 필요한가**: {slice_item['why']}",
        "- **동작 순서**:",
    ]

    for step_index, step_text in enumerate(slice_item["how_steps"], start=1):
        lines.append(f"  {step_index}. {step_text}")

    lines.extend([
        "",
        "## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)",
        "",
        "### 관여 액터",
        "",
    ])
    for actor_id in slice_item["actors"]:
        actor = actor_by_id[str(actor_id)]
        lines.append(f"- **{actor['title']}** (`{actor['role_token']}`) — {actor['auth_boundary']}")

    lines.extend([
        "",
        "### 핵심 코드 파일 (실행·의존 순서)",
        "",
    ])
    for code_file in slice_item["code_files"]:
        basename = Path(code_file).name
        lines.append(f"- [`{basename}`]({_relative_link_from_slices(code_file)}) (`{code_file}`)")

    lines.extend([
        "",
        "## 4. 연결된 계약 · 테이블 · 워크플로 · 화면",
        "",
        "| 자산 분류 | 연결 항목 |",
        "| :--- | :--- |",
    ])
    api_text = ", ".join(f"`{path}`" for path in slice_item["api_paths"]) if slice_item["api_paths"] else "없음 (운영·인프라 전용 슬라이스)"
    tables_text = ", ".join(f"`{table}`" for table in slice_item["tables"]) if slice_item["tables"] else "없음"
    workflows_text = ", ".join(f"`{workflow}`" for workflow in slice_item["workflows"]) if slice_item["workflows"] else "없음"
    routes_text = ", ".join(f"`{route}`" for route in slice_item["frontend_routes"]) if slice_item["frontend_routes"] else "없음"
    lines.append(f"| **API 경로** | {api_text} |")
    lines.append(f"| **PostgreSQL 18 테이블** | {tables_text} |")
    lines.append(f"| **GitHub Actions 워크플로** | {workflows_text} |")
    lines.append(f"| **Next.js 화면 라우트** | {routes_text} |")

    lines.extend([
        "",
        "## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서",
        "",
        "- **정형 · 아키텍처 불변식**:",
    ])
    for formal_check in slice_item["formal_checks"]:
        lines.append(f"  - `{formal_check}`")

    lines.append("- **즉시 검증 명령**:")
    lines.append("  ```bash")
    for command_line in slice_item["verify_commands"]:
        lines.append(f"  {command_line}")
    lines.append("  ```")

    lines.append("- **연계 정본 문서**:")
    for doc_file in slice_item["canonical_docs"]:
        lines.append(f"  - [`{doc_file}`]({_relative_link_from_slices(doc_file)})")

    lines.append("- **1차 참고 도서 · 기준 원전**:")
    for book_ref in slice_item["book_references"]:
        lines.append(f"  - {book_ref}")

    lines.extend([
        "",
        "## 6. 적용 경계 및 한계",
        "",
        f"- {slice_item['limits']}",
        "",
    ])

    return "\n".join(lines)


def build_expected_slice_files(
    catalog: Mapping[str, Any],
    inventory: RepositoryInventory,
) -> dict[Path, str]:
    """Build deterministic mapping of relative output file paths to exact Markdown contents."""
    expected_files: dict[Path, str] = {
        SLICES_OUTPUT_DIR / "README.md": render_slices_index_markdown(catalog, inventory),
    }
    for slice_item in sorted(catalog["slices"], key=lambda item: int(item["order"])):
        output_path = SLICES_OUTPUT_DIR / f"{slice_item['slug']}.md"
        expected_files[output_path] = render_slice_markdown(slice_item, catalog)
    return expected_files


def audit_generated_files(
    expected_files: Mapping[Path, str],
    repo_root: Path,
) -> list[CoverageFinding]:
    """Check that generated slice Markdown files exist, match deterministic output, and contain no stale extras."""
    findings: list[CoverageFinding] = []
    slices_dir = repo_root / SLICES_OUTPUT_DIR

    for relative_path, expected_content in sorted(expected_files.items()):
        absolute_path = repo_root / relative_path
        if not absolute_path.is_file():
            findings.append(
                CoverageFinding(
                    code="MISSING_GENERATED_SLICE_DOC",
                    severity="error",
                    target=str(relative_path),
                    message=f"Generated slice doc '{relative_path}' is missing; run sync_use_cases.py --write",
                )
            )
            continue
        actual_content = absolute_path.read_text(encoding="utf-8")
        if actual_content != expected_content:
            findings.append(
                CoverageFinding(
                    code="STALE_GENERATED_SLICE_DOC",
                    severity="error",
                    target=str(relative_path),
                    message=f"Generated slice doc '{relative_path}' differs from catalog.json; run sync_use_cases.py --write",
                )
            )

    if slices_dir.is_dir():
        expected_names = {relative_path.name for relative_path in expected_files}
        for existing_file in sorted(slices_dir.glob("*.md")):
            if existing_file.name not in expected_names:
                findings.append(
                    CoverageFinding(
                        code="ORPHAN_GENERATED_SLICE_DOC",
                        severity="error",
                        target=str(SLICES_OUTPUT_DIR / existing_file.name),
                        message=f"Unregistered markdown file '{existing_file.name}' under {SLICES_OUTPUT_DIR}",
                    )
                )

    return findings


def write_generated_files(expected_files: Mapping[Path, str], repo_root: Path) -> list[Path]:
    """Write deterministic slice Markdown files and prune orphan markdown files."""
    slices_dir = repo_root / SLICES_OUTPUT_DIR
    slices_dir.mkdir(parents=True, exist_ok=True)
    written_paths: list[Path] = []
    expected_names = {relative_path.name for relative_path in expected_files}

    for existing_file in sorted(slices_dir.glob("*.md")):
        if existing_file.name not in expected_names:
            existing_file.unlink()

    for relative_path, content in sorted(expected_files.items()):
        absolute_path = repo_root / relative_path
        absolute_path.parent.mkdir(parents=True, exist_ok=True)
        absolute_path.write_text(content, encoding="utf-8")
        written_paths.append(relative_path)
    return written_paths


def parse_arguments(argv: Sequence[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Verify Settlebook use-case catalog reverse coverage and sync generated slice docs."
    )
    mode_group = parser.add_mutually_exclusive_group(required=True)
    mode_group.add_argument("--write", action="store_true", help="Validate catalog and write docs/specs/slices/*.md")
    mode_group.add_argument("--check", action="store_true", help="Validate catalog and verify generated docs match")
    parser.add_argument("--strict", action="store_true", help="Fail with exit code 1 on any finding")
    parser.add_argument("--json", action="store_true", dest="emit_json", help="Emit structured JSON report")
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[2])
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    arguments = parse_arguments(sys.argv[1:] if argv is None else argv)
    repo_root = arguments.repo_root.resolve()
    catalog_path = repo_root / CATALOG_RELATIVE_PATH
    catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
    inventory = collect_repository_inventory(repo_root)

    findings = audit_catalog(catalog, inventory, repo_root)
    expected_files = build_expected_slice_files(catalog, inventory)

    written_count = 0
    if arguments.write:
        if not findings:
            written_paths = write_generated_files(expected_files, repo_root)
            written_count = len(written_paths)
    else:
        findings.extend(audit_generated_files(expected_files, repo_root))

    report = {
        "status": "PASS" if not findings else "FAIL",
        "counts": {
            "actors": len(catalog.get("actors", [])),
            "reader_personas": len(catalog.get("reader_personas", [])),
            "viewpoints": len(catalog.get("viewpoints", [])),
            "slices": len(catalog.get("slices", [])),
            "openapi_paths": len(inventory.openapi_paths),
            "flyway_tables": len(inventory.flyway_tables),
            "workflows": len(inventory.workflow_files),
            "frontend_routes": len(inventory.frontend_routes),
            "generated_docs": len(expected_files),
            "written_docs": written_count,
            "findings": len(findings),
        },
        "findings": [finding.to_dict() for finding in findings],
    }

    if arguments.emit_json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(
            f"[use-cases] {report['status']} "
            f"(actors={report['counts']['actors']}, viewpoints={report['counts']['viewpoints']}, "
            f"slices={report['counts']['slices']}, openapi={report['counts']['openapi_paths']}, "
            f"tables={report['counts']['flyway_tables']}, workflows={report['counts']['workflows']}, "
            f"routes={report['counts']['frontend_routes']}, findings={report['counts']['findings']})"
        )
        for finding in findings:
            print(f"  - [{finding.code}] {finding.target}: {finding.message}")

    if findings and (arguments.strict or arguments.check or arguments.write):
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
