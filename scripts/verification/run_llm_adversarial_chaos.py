#!/usr/bin/env python3
# ---
# title: scripts.verification.run_llm_adversarial_chaos
# description: 대규모 언어 모델(LLM) 다중 어댑터(외부 OpenAI 호환 API · GitHub Models · Copilot CLI) 기반 주간 적대적 카오스 분석('이 시스템이 고장나는 순간')·근거 실존 검증·SHA-256 봉인·중복 제거 이슈 생성 CLI
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-01'
# updated_date: '2027-01-02'
# ---
# [왜] 고정된 20개 카오스 시나리오만으로는 코드 변경에 따라 새로 생기는 공격 경로·경합 사각지대·운영 장애 순간을
#   사전에 탐지하기 어렵므로, 매주 대규모 언어 모델이 공격자·장애 분석가 관점에서 '이 시스템이 고장나는 순간'을 도출하되
#   환각 경로는 기계적으로 격리(UNGROUNDED_CLAIM)하고 실존 근거가 확인된 고위험 가설만 추적해야 한다.
# [동작] 입력: 최근 Git 변경분(65 KiB 상한, *.bak·비밀 제외), docs/specs/fitness-functions/catalog.json,
#   docs/reports/chaos-engineering/latest.json ->
#   처리: ① A안 다중 어댑터(외부 OpenAI 호환 HTTP API -> GitHub Models API -> Copilot CLI -> 자격 미설정 시 정직한 폴백),
#   ② blast_radius_guard(prod_write_forbidden=true), ③ grounding_validator(파일·줄 범위·FF-* ID 실존 기계 검증),
#   ④ SHA-256 봉인 JSON·마크다운 생성 및 1안(GROUNDED + HIGH/CRITICAL + UNVERIFIED_HYPOTHESIS 한정) 중복 제거 이슈 생성 ->
#   출력: latest.json, ADVERSARIAL_REPORT.md 및 종료 코드(0 PASS, 1 FAIL).
# [확인] python3 -m unittest scripts/verification/test_llm_adversarial_chaos.py -v, python3 scripts/verification/run_llm_adversarial_chaos.py --check, ruff check, source-header lint.
# [한계] 대규모 언어 모델이 도출한 신규 시나리오는 자동 재현 테스트로 입증되기 전까지 UNVERIFIED_HYPOTHESIS로 분류하며,
#   운영 환경 쓰기·파괴 주입은 blast_radius_guard가 무조건 차단한다.

"""Weekly Multi-Provider LLM Adversarial Chaos Analyzer ('When This System Breaks')."""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any

DEFAULT_REPORT_DIR = Path("docs/reports/chaos-engineering/adversarial-llm")
FITNESS_CATALOG_RELATIVE_PATH = Path("docs/specs/fitness-functions/catalog.json")
CHAOS_LATEST_RELATIVE_PATH = Path("docs/reports/chaos-engineering/latest.json")
SQL_TELEMETRY_LATEST_RELATIVE_PATH = Path("docs/reports/sql-telemetry/latest.json")
DEFAULT_REPO_SLUG = "coralstay/settlebook"
DEFAULT_MAX_DIFF_BYTES = 65_000
DEFAULT_LOOKBACK_DAYS = 7
DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
DEFAULT_GITHUB_MODELS_URL = "https://models.github.ai/inference"
DEFAULT_GITHUB_MODELS_MODEL = "openai/gpt-4.1-mini"
VALID_ENVIRONMENTS: frozenset[str] = frozenset({"ci-ephemeral", "local-readonly"})
VALID_SEVERITIES: frozenset[str] = frozenset({"CRITICAL", "HIGH", "MEDIUM", "LOW"})
VALID_VERIFICATION_STATUSES: frozenset[str] = frozenset(
    {"UNVERIFIED_HYPOTHESIS", "REPRODUCED_IN_PROBE", "MITIGATED_BY_TEST"}
)
VALID_PROVIDERS: frozenset[str] = frozenset(
    {"auto", "openai_compatible", "github_models", "copilot_cli", "offline_baseline"}
)
EXCLUDE_DIFF_PATHSPECS: tuple[str, ...] = (
    ":(exclude)docs/reports/**",
    ":(exclude)docs/ops-reports/**",
    ":(exclude)docs/reviews/**",
    ":(exclude)references/**",
    ":(exclude,glob)**/*.bak",
    ":(exclude,glob)**/*.bak/**",
    ":(exclude,glob)**/package-lock.json",
    ":(exclude,glob)**/*.jar",
)

ATTACKER_PERSONAS: tuple[dict[str, str], ...] = (
    {
        "id": "settlement-ledger-corruptor",
        "title": "정산 · 복식부기 · 3자 대사 · 파티션 침식 공격자",
        "focus": "1원 반올림 누적 오차, 역순 취소/부분환불 경합, 파티션 경계/DEFAULT 오염, 회계 마감 우회, 합계 상쇄 오류",
    },
    {
        "id": "auth-tenant-proxy-bypass",
        "title": "인증 · 테넌트 행 수준 보안 · 프록시 · 웹훅 우회 공격자",
        "focus": "교차 테넌트 BOLA, 실시간 JWT 회수 공백, X-Tenant-Id/XFF 스푸핑, 웹훅 HMAC·Pub/Sub OIDC 우회, Next.js 프록시 오픈 리다이렉트/SSRF",
    },
    {
        "id": "db-cache-cascade-breaker",
        "title": "데이터베이스 풀 · Valkey · 아웃박스 · ERP 연쇄 장애 유발자",
        "focus": "HikariCP pool=4 고갈·자기 교착, Valkey 장애·세대 오염, 아웃박스 가시성 타임아웃·DLT 폭주, 외부 ERP 503/504 타임아웃 중복 전표",
    },
    {
        "id": "frontend-contract-racer",
        "title": "프론트엔드 경쟁 상태 · 세션 갱신 · OpenAPI 계약 불일치 공격자",
        "focus": "비동기 훅 경쟁 상태, 토큰 선제 갱신 폭주, 이중 제출 멱등성 누락, CSP/보안 헤더 틈새, OpenAPI 계약 괴리",
    },
    {
        "id": "cicd-rollout-supplychain-saboteur",
        "title": "CI/CD · 카나리 롤아웃 · Terraform 드리프트 · 공급망 사각지대 분석가",
        "focus": "워크플로 권한 과다, 카나리 콜드 스타트 오탐 롤백, 파괴적 마이그레이션 우회, 피트니스 함수 미검증 공백",
    },
    {
        "id": "p6spy-sql-auditor",
        "title": "P6Spy SQL 이상 탐지 · JPA/jOOQ 트랜잭션 동기화 · 슬로우/N+1 감사관",
        "focus": "JPA(CUD)와 jOOQ(조회) 영속성 컨텍스트 flush 불일치, P6Spy 슬로우 쿼리(>=100ms)·N+1(>=15/요청)·OFFSET/SELECT */불변 테이블 변조 시도, 인덱스 누락 및 파티션 프루닝 실패",
    },
)

ISSUE_MARKER_RE = re.compile(r"<!--\s*settlebook-adversarial-chaos:\s*([a-f0-9]{12,64})\s*-->")
JSON_FENCE_RE = re.compile(r"```(?:json)?\s*(\{.*\})\s*```", re.DOTALL)


@dataclass(frozen=True)
class ProviderResolution:
    """Resolved LLM provider configuration chosen under multi-provider A-option priority."""

    provider: str
    model: str
    base_url: str
    credential_env: str
    reason: str


def enforce_blast_radius_guard(environment: str, prod_write_forbidden: bool) -> dict[str, Any]:
    """Fail closed if anyone attempts to run adversarial chaos against a production target."""
    normalized_env = environment.strip().lower()
    if not prod_write_forbidden:
        raise ValueError("blast_radius_guard violation: prod_write_forbidden must always remain true")
    if normalized_env not in VALID_ENVIRONMENTS or "prod" in normalized_env:
        raise ValueError(
            f"blast_radius_guard violation: environment '{environment}' is forbidden; "
            f"allowed={sorted(VALID_ENVIRONMENTS)}"
        )
    return {
        "environment": normalized_env,
        "prod_write_forbidden": True,
        "read_only_code_analysis": True,
        "destructive_probe_allowed": False,
    }


def validate_https_endpoint(raw_url: str) -> str:
    """Allow only HTTPS endpoints (or loopback HTTP strictly for local test servers)."""
    cleaned = raw_url.strip().rstrip("/")
    parsed = urllib.parse.urlsplit(cleaned)
    hostname = (parsed.hostname or "").lower()
    if parsed.scheme == "https" and hostname:
        return cleaned
    if parsed.scheme == "http" and hostname in {"127.0.0.1", "localhost"}:
        return cleaned
    raise ValueError(f"Unsupported LLM API endpoint scheme/host (HTTPS required): {raw_url!r}")


def resolve_llm_provider(
    requested_provider: str,
    requested_model: str,
    env: Mapping[str, str],
    *,
    copilot_binary_finder: Callable[[str], str | None] = shutil.which,
) -> ProviderResolution:
    """Select LLM provider using A-option priority: External API -> GitHub Models -> Copilot CLI -> Offline."""
    normalized = requested_provider.strip().lower()
    if normalized not in VALID_PROVIDERS:
        raise ValueError(f"Unsupported provider '{requested_provider}'; expected one of {sorted(VALID_PROVIDERS)}")

    openai_url = env.get("LLM_API_BASE_URL", "").strip()
    openai_key = env.get("LLM_API_KEY", "").strip()
    openai_model = requested_model.strip() or env.get("LLM_MODEL", "").strip() or DEFAULT_OPENAI_MODEL

    gh_models_token = (env.get("GITHUB_MODELS_TOKEN", "") or env.get("GITHUB_TOKEN", "")).strip()
    gh_models_enabled = env.get("ENABLE_GITHUB_MODELS", "").strip().lower() in {"1", "true", "yes"} or bool(
        env.get("GITHUB_MODELS_TOKEN", "").strip()
    )
    gh_models_model = requested_model.strip() or env.get("LLM_MODEL", "").strip() or DEFAULT_GITHUB_MODELS_MODEL

    copilot_token = env.get("COPILOT_GITHUB_TOKEN", "").strip()
    copilot_bin = copilot_binary_finder("copilot")

    if normalized == "offline_baseline":
        return ProviderResolution("offline_baseline", "none", "", "", "Explicit offline_baseline mode requested")

    if normalized == "openai_compatible":
        if not (openai_url and openai_key):
            return ProviderResolution(
                "offline_baseline",
                "none",
                "",
                "",
                "LLM_SKIPPED_MISSING_CREDENTIALS: missing LLM_API_BASE_URL or LLM_API_KEY",
            )
        return ProviderResolution(
            "openai_compatible",
            openai_model,
            validate_https_endpoint(openai_url),
            "LLM_API_KEY",
            "Explicit openai_compatible provider selected",
        )

    if normalized == "github_models":
        if not gh_models_token:
            return ProviderResolution(
                "offline_baseline",
                "none",
                "",
                "",
                "LLM_SKIPPED_MISSING_CREDENTIALS: missing GITHUB_MODELS_TOKEN or GITHUB_TOKEN",
            )
        token_env_name = "GITHUB_MODELS_TOKEN" if env.get("GITHUB_MODELS_TOKEN", "").strip() else "GITHUB_TOKEN"
        return ProviderResolution(
            "github_models",
            gh_models_model,
            DEFAULT_GITHUB_MODELS_URL,
            token_env_name,
            "Explicit github_models provider selected",
        )

    if normalized == "copilot_cli":
        if not (copilot_token and copilot_bin):
            return ProviderResolution(
                "offline_baseline",
                "none",
                "",
                "",
                "LLM_SKIPPED_MISSING_CREDENTIALS: missing COPILOT_GITHUB_TOKEN or copilot CLI",
            )
        return ProviderResolution(
            "copilot_cli",
            requested_model.strip() or "copilot-default",
            "copilot-cli://readonly",
            "COPILOT_GITHUB_TOKEN",
            "Explicit copilot_cli provider selected",
        )

    # Auto priority: (1) External OpenAI-compatible HTTP API -> (2) GitHub Models -> (3) Copilot CLI -> (4) Offline
    if openai_url and openai_key:
        return ProviderResolution(
            "openai_compatible",
            openai_model,
            validate_https_endpoint(openai_url),
            "LLM_API_KEY",
            "Auto-selected priority 1: external OpenAI-compatible HTTP API",
        )
    if gh_models_enabled and gh_models_token:
        token_env_name = "GITHUB_MODELS_TOKEN" if env.get("GITHUB_MODELS_TOKEN", "").strip() else "GITHUB_TOKEN"
        return ProviderResolution(
            "github_models",
            gh_models_model,
            DEFAULT_GITHUB_MODELS_URL,
            token_env_name,
            "Auto-selected priority 2: GitHub Models API",
        )
    if copilot_token and copilot_bin:
        return ProviderResolution(
            "copilot_cli",
            requested_model.strip() or "copilot-default",
            "copilot-cli://readonly",
            "COPILOT_GITHUB_TOKEN",
            "Auto-selected priority 3: GitHub Copilot CLI (read-only)",
        )
    return ProviderResolution(
        "offline_baseline",
        "none",
        "",
        "",
        "LLM_SKIPPED_MISSING_CREDENTIALS: no external LLM API, GitHub Models, or Copilot CLI credentials configured",
    )


def collect_recent_diff_context(
    repo_root: Path,
    *,
    lookback_days: int = DEFAULT_LOOKBACK_DAYS,
    max_diff_bytes: int = DEFAULT_MAX_DIFF_BYTES,
) -> dict[str, Any]:
    """Collect bounded Git diff context excluding quarantined *.bak files and raw artifacts."""
    head_proc = subprocess.run(
        ["git", "rev-parse", "--short=12", "HEAD"],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    head_sha = head_proc.stdout.strip() if head_proc.returncode == 0 else "unknown"

    since_arg = f"--since={lookback_days}.days.ago"
    log_proc = subprocess.run(
        ["git", "log", since_arg, "--pretty=format:%H %s", "-n", "50"],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    commit_lines = [line.strip() for line in log_proc.stdout.splitlines() if line.strip()]
    base_commit = commit_lines[-1].split(" ", 1)[0] + "~1" if commit_lines else "HEAD~1"

    diff_cmd = ["git", "diff", "--stat", f"{base_commit}..HEAD", "--", ".", *EXCLUDE_DIFF_PATHSPECS]
    stat_proc = subprocess.run(diff_cmd, cwd=str(repo_root), capture_output=True, text=True, check=False)
    diff_stat = stat_proc.stdout.strip() if stat_proc.returncode == 0 else ""

    patch_cmd = ["git", "diff", "--unified=2", f"{base_commit}..HEAD", "--", ".", *EXCLUDE_DIFF_PATHSPECS]
    patch_proc = subprocess.run(patch_cmd, cwd=str(repo_root), capture_output=True, text=True, check=False)
    raw_patch = patch_proc.stdout if patch_proc.returncode == 0 else ""
    encoded_patch = raw_patch.encode("utf-8")
    original_bytes = len(encoded_patch)
    truncated = original_bytes > max_diff_bytes
    if truncated:
        patch_text = encoded_patch[:max_diff_bytes].decode("utf-8", errors="ignore")
    else:
        patch_text = raw_patch

    return {
        "head_sha": head_sha,
        "lookback_days": lookback_days,
        "commit_count": len(commit_lines),
        "recent_commits": commit_lines[:20],
        "diff_stat": diff_stat[:8000],
        "patch_text": patch_text,
        "original_diff_bytes": original_bytes,
        "diff_truncated": truncated,
    }


def load_fitness_catalog_summary(repo_root: Path) -> tuple[set[str], str, list[dict[str, str]]]:
    """Load valid fitness function IDs, catalog SHA-256, and compact prompt summary."""
    catalog_path = repo_root / FITNESS_CATALOG_RELATIVE_PATH
    if not catalog_path.is_file():
        return set(), "", []
    raw_text = catalog_path.read_text(encoding="utf-8")
    catalog_sha = hashlib.sha256(raw_text.encode("utf-8")).hexdigest()
    catalog = json.loads(raw_text)
    valid_ids: set[str] = set()
    compact_entries: list[dict[str, str]] = []
    for item in catalog.get("fitness_functions", []):
        if not isinstance(item, Mapping):
            continue
        fitness_id = str(item.get("id", "")).strip()
        if fitness_id:
            valid_ids.add(fitness_id)
            compact_entries.append(
                {
                    "id": fitness_id,
                    "category": str(item.get("category", "")),
                    "enforcement": str(item.get("enforcement", "")),
                    "name": str(item.get("name", "")),
                }
            )
    return valid_ids, catalog_sha, compact_entries


def load_sql_telemetry_context(
    repo_root: Path,
    *,
    cloud_anomalies_jsonl: Path | None = None,
) -> dict[str, Any]:
    """Load sealed P6Spy SQL telemetry snapshot and optional read-only Cloud Run SQL anomaly samples."""
    telemetry_path = repo_root / SQL_TELEMETRY_LATEST_RELATIVE_PATH
    telemetry_payload: dict[str, Any] = {}
    telemetry_sha = ""
    if telemetry_path.is_file():
        raw_text = telemetry_path.read_text(encoding="utf-8")
        telemetry_sha = hashlib.sha256(raw_text.encode("utf-8")).hexdigest()
        loaded = json.loads(raw_text)
        if isinstance(loaded, Mapping):
            telemetry_payload = dict(loaded)

    cloud_samples: list[dict[str, Any]] = []
    if cloud_anomalies_jsonl is not None and cloud_anomalies_jsonl.is_file():
        for raw_line in cloud_anomalies_jsonl.read_text(encoding="utf-8", errors="ignore").splitlines():
            stripped = raw_line.strip()
            if not stripped:
                continue
            try:
                parsed = json.loads(stripped)
            except json.JSONDecodeError:
                continue
            if isinstance(parsed, Mapping):
                cloud_samples.append(dict(parsed))
            if len(cloud_samples) >= 25:
                break

    summary = telemetry_payload.get("summary") or {}
    return {
        "available": bool(telemetry_payload),
        "sql_telemetry_sha256": telemetry_sha,
        "summary": summary,
        "top_slow_templates": list(telemetry_payload.get("top_slow_templates") or [])[:10],
        "anomaly_samples": list(telemetry_payload.get("anomaly_samples") or [])[:15],
        "cloud_anomaly_samples": cloud_samples,
    }


def build_adversarial_prompt(
    diff_context: Mapping[str, Any],
    fitness_entries: Sequence[Mapping[str, str]],
    sql_telemetry_context: Mapping[str, Any] | None = None,
) -> tuple[str, str]:
    """Construct strict system and user prompts enforcing grounded JSON-only failure-moment analysis."""
    system_prompt = (
        "You are an adversarial Chaos Engineering, Security Red-Team, and P6Spy SQL Auditor analyzing coralstay/settlebook. "
        "Your ONLY job is to identify concrete, high-signal 'When This System Breaks (이 시스템이 고장나는 순간)' "
        "failure scenarios and P6Spy SQL/JPA+jOOQ anomalies that can slip past existing Architectural Fitness Functions. "
        "NEVER fabricate file paths, line numbers, SQL hashes, or FF-* IDs. "
        "Return strictly valid JSON with schema: "
        '{"scenarios": [{"scenario_id": "LLM-BREAK-01", "persona": "<persona_id>", '
        '"severity": "CRITICAL|HIGH|MEDIUM|LOW", "title": "...", '
        '"target_files": [{"path": "relative/repo/path", "start_line": 1, "end_line": 10}], '
        '"existing_fitness_function_ids": ["FF-..."], '
        '"failure_trigger_sequence": "...", "why_existing_gates_miss": "...", '
        '"recommended_regression_test": "...", "verification_status": "UNVERIFIED_HYPOTHESIS"}]}.'
    )
    personas_summary = "\n".join(
        f"- {persona['id']}: {persona['title']} ({persona['focus']})" for persona in ATTACKER_PERSONAS
    )
    fitness_summary = "\n".join(
        f"- {entry['id']} [{entry['enforcement']}] {entry['name']}" for entry in fitness_entries
    )
    sql_section = "(no P6Spy SQL telemetry snapshot available)"
    if sql_telemetry_context and sql_telemetry_context.get("available"):
        sql_summary = sql_telemetry_context.get("summary") or {}
        slow_lines = "\n".join(
            f"  - [{item.get('sql_hash')}] {item.get('query_type')} max={item.get('max_ms')}ms "
            f"count={item.get('execution_count')} tables={item.get('tables')} anomalies={item.get('anomalies')} "
            f"sql={str(item.get('prepared_sql', ''))[:160]}"
            for item in sql_telemetry_context.get("top_slow_templates", [])
        )
        cloud_anomalies = sql_telemetry_context.get("cloud_anomaly_samples") or []
        sql_section = (
            f"total_queries={sql_summary.get('total_queries', 0)}, "
            f"unique_templates={sql_summary.get('unique_templates', 0)}, "
            f"by_type={sql_summary.get('by_query_type', {})}, "
            f"by_anomaly={sql_summary.get('by_anomaly_kind', {})}, "
            f"cloud_run_anomaly_samples={len(cloud_anomalies)}\n"
            f"Top slow parameter-free SQL templates:\n{slow_lines or '  (none)'}"
        )
    user_prompt = (
        f"HEAD: {diff_context['head_sha']} (lookback_days={diff_context['lookback_days']}, "
        f"commits={diff_context['commit_count']})\n\n"
        f"## 6 Fixed Attacker / Failure & P6Spy SQL Auditor Personas\n{personas_summary}\n\n"
        f"## Existing Architectural Fitness Functions ({len(fitness_entries)})\n{fitness_summary}\n\n"
        f"## Parameter-Free P6Spy SQL Telemetry Snapshot (JPA CUD + jOOQ Read + RLS)\n{sql_section}\n\n"
        f"## Recent Diff Stat\n{diff_context['diff_stat'] or '(no recent diff)'}\n\n"
        f"## Bounded Recent Patch (max {DEFAULT_MAX_DIFF_BYTES} bytes)\n"
        f"{diff_context['patch_text'] or '(empty diff; inspect architectural boundaries above)'}\n"
    )
    return system_prompt, user_prompt


def _extract_json_object(raw_response_text: str) -> dict[str, Any]:
    cleaned = raw_response_text.strip()
    fence_match = JSON_FENCE_RE.search(cleaned)
    if fence_match:
        cleaned = fence_match.group(1).strip()
    parsed = json.loads(cleaned)
    if not isinstance(parsed, dict):
        raise TypeError("LLM output must be a JSON object containing 'scenarios'")
    return parsed


def invoke_openai_compatible_chat(
    *,
    base_url: str,
    api_key: str,
    model: str,
    system_prompt: str,
    user_prompt: str,
    timeout_seconds: float = 120.0,
    url_opener: Callable[..., Any] = urllib.request.urlopen,
) -> dict[str, Any]:
    """Call OpenAI-compatible or GitHub Models /chat/completions endpoint via stdlib urllib."""
    endpoint = f"{base_url.rstrip('/')}/chat/completions"
    payload = {
        "model": model,
        "temperature": 0.1,
        "response_format": {"type": "json_object"},
        "messages": [
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": user_prompt},
        ],
    }
    request = urllib.request.Request(
        endpoint,
        data=json.dumps(payload).encode("utf-8"),
        method="POST",
        headers={
            "Content-Type": "application/json",
            "Authorization": f"Bearer {api_key}",
            "User-Agent": "settlebook-adversarial-llm-chaos/1.0",
        },
    )
    with url_opener(request, timeout=timeout_seconds) as response:
        body = json.loads(response.read().decode("utf-8"))
    choices = body.get("choices") or []
    if not choices or not isinstance(choices[0], Mapping):
        raise ValueError("LLM chat/completions response missing choices[0]")
    content = str((choices[0].get("message") or {}).get("content") or "")
    return _extract_json_object(content)


def invoke_copilot_cli_readonly(
    *,
    repo_root: Path,
    model: str,
    system_prompt: str,
    user_prompt: str,
    env: Mapping[str, str],
    timeout_seconds: int = 300,
) -> dict[str, Any]:
    """Invoke GitHub Copilot CLI strictly in read-only mode (write/shell/url/memory denied)."""
    combined_prompt = f"{system_prompt}\n\n{user_prompt}"
    command = [
        "copilot",
        "--prompt",
        combined_prompt,
        "--allow-tool=read",
        "--deny-tool=write",
        "--deny-tool=shell",
        "--deny-tool=url",
        "--deny-tool=memory",
        "--deny-tool=read(.env)",
    ]
    if model and model != "copilot-default" and not model.startswith("-"):
        command.extend(["--model", model])
    process = subprocess.run(
        command,
        cwd=str(repo_root),
        env=dict(env),
        capture_output=True,
        text=True,
        timeout=timeout_seconds,
        check=False,
    )
    if process.returncode != 0:
        raise RuntimeError(f"copilot CLI failed with exit {process.returncode}: {process.stderr[:400]}")
    return _extract_json_object(process.stdout)


def _resolve_safe_repo_file(repo_root: Path, raw_path: str) -> Path | None:
    cleaned = raw_path.strip()
    if not cleaned or cleaned.startswith("/") or ".." in Path(cleaned).parts or cleaned.endswith(".bak"):
        return None
    resolved_root = repo_root.resolve()
    candidate = (resolved_root / cleaned).resolve()
    try:
        candidate.relative_to(resolved_root)
    except ValueError:
        return None
    return candidate if candidate.is_file() else None


def validate_adversarial_scenarios(
    raw_scenarios: Sequence[Mapping[str, Any]],
    *,
    repo_root: Path,
    valid_fitness_ids: set[str],
) -> list[dict[str, Any]]:
    """Mechanically ground every scenario against real repo files, line bounds, and catalog.json FF-* IDs."""
    validated: list[dict[str, Any]] = []
    line_count_cache: dict[str, int] = {}
    valid_personas = {persona["id"] for persona in ATTACKER_PERSONAS}

    for index, raw_item in enumerate(raw_scenarios, start=1):
        if not isinstance(raw_item, Mapping):
            continue
        scenario_id = str(raw_item.get("scenario_id") or f"LLM-BREAK-{index:02d}").strip()
        persona = str(raw_item.get("persona") or "unknown").strip()
        severity = str(raw_item.get("severity") or "MEDIUM").strip().upper()
        if severity not in VALID_SEVERITIES:
            severity = "MEDIUM"
        title = str(raw_item.get("title") or "").strip()
        trigger_sequence = str(raw_item.get("failure_trigger_sequence") or "").strip()
        why_missed = str(raw_item.get("why_existing_gates_miss") or "").strip()
        recommended_test = str(raw_item.get("recommended_regression_test") or "").strip()
        verification_status = str(raw_item.get("verification_status") or "UNVERIFIED_HYPOTHESIS").strip().upper()
        if verification_status not in VALID_VERIFICATION_STATUSES:
            verification_status = "UNVERIFIED_HYPOTHESIS"

        grounding_errors: list[str] = []
        if not title or not trigger_sequence:
            grounding_errors.append("missing title or failure_trigger_sequence")
        if persona not in valid_personas:
            grounding_errors.append(f"unknown persona '{persona}'")

        raw_files = raw_item.get("target_files")
        normalized_files: list[dict[str, Any]] = []
        if not isinstance(raw_files, list) or not raw_files:
            grounding_errors.append("missing target_files")
        else:
            for file_ref in raw_files:
                if not isinstance(file_ref, Mapping):
                    grounding_errors.append("target_files entry is not an object")
                    continue
                rel_path = str(file_ref.get("path") or "").strip()
                start_line = file_ref.get("start_line")
                end_line = file_ref.get("end_line")
                resolved = _resolve_safe_repo_file(repo_root, rel_path)
                if resolved is None:
                    grounding_errors.append(f"nonexistent or forbidden target_file '{rel_path}'")
                    continue
                if not isinstance(start_line, int) or not isinstance(end_line, int):
                    grounding_errors.append(f"invalid line range type for '{rel_path}'")
                    continue
                if rel_path not in line_count_cache:
                    line_count_cache[rel_path] = len(
                        resolved.read_text(encoding="utf-8", errors="ignore").splitlines()
                    )
                total_lines = line_count_cache[rel_path]
                if start_line < 1 or end_line < start_line or end_line > total_lines:
                    grounding_errors.append(
                        f"out-of-bounds lines L{start_line}-L{end_line} for '{rel_path}' (total={total_lines})"
                    )
                    continue
                normalized_files.append({"path": rel_path, "start_line": start_line, "end_line": end_line})

        raw_ff_ids = raw_item.get("existing_fitness_function_ids")
        normalized_ff_ids: list[str] = []
        if not isinstance(raw_ff_ids, list) or not raw_ff_ids:
            grounding_errors.append("missing existing_fitness_function_ids")
        else:
            for raw_ff_id in raw_ff_ids:
                ff_id = str(raw_ff_id).strip()
                if ff_id not in valid_fitness_ids:
                    grounding_errors.append(f"unknown fitness_function_id '{ff_id}'")
                else:
                    normalized_ff_ids.append(ff_id)

        grounding_status = "GROUNDED" if not grounding_errors else "UNGROUNDED_CLAIM"
        fingerprint_seed = json.dumps(
            {
                "persona": persona,
                "title": title,
                "files": [entry["path"] for entry in normalized_files],
            },
            sort_keys=True,
            ensure_ascii=False,
        )
        dedup_hash = hashlib.sha256(fingerprint_seed.encode("utf-8")).hexdigest()[:16]

        validated.append(
            {
                "scenario_id": scenario_id,
                "dedup_hash": dedup_hash,
                "persona": persona,
                "severity": severity,
                "title": title,
                "grounding_status": grounding_status,
                "grounding_errors": grounding_errors,
                "verification_status": verification_status,
                "target_files": normalized_files,
                "existing_fitness_function_ids": sorted(set(normalized_ff_ids)),
                "failure_trigger_sequence": trigger_sequence,
                "why_existing_gates_miss": why_missed,
                "recommended_regression_test": recommended_test,
                "issue_eligible": (
                    grounding_status == "GROUNDED"
                    and severity in {"CRITICAL", "HIGH"}
                    and verification_status == "UNVERIFIED_HYPOTHESIS"
                ),
            }
        )
    return validated


def compute_adversarial_report_sha256(report: Mapping[str, Any]) -> str:
    """Compute deterministic SHA-256 over the report excluding the self-seal field."""
    sealed_copy = {key: value for key, value in report.items() if key != "report_sha256"}
    canonical = json.dumps(sealed_copy, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def render_adversarial_markdown(report: Mapping[str, Any]) -> str:
    """Render deterministic Markdown report for ADVERSARIAL_REPORT.md."""
    report_date = str(report.get("report_date_utc", "2027-01-01"))[:10]
    summary = report.get("summary", {})
    guard = report.get("blast_radius_guard", {})
    provider = report.get("provider", {})
    scenarios = report.get("scenarios", [])

    lines: list[str] = [
        "---",
        "title: Settlebook 주간 대규모 언어 모델(LLM) 적대적 카오스 분석 리포트 ('이 시스템이 고장나는 순간')",
        "description: '다중 어댑터(외부 OpenAI 호환 API·GitHub Models·Copilot CLI) 기반 공격자·장애 관점 분석, 코드 실존 근거 검증 및 SHA-256 봉인 리포트'",
        "authors: [coralstay, ai-antigravity]",
        "license: Apache-2.0",
        "status: draft",
        "created_date: '2027-01-01'",
        f"updated_date: '{report_date}'",
        "---",
        "",
        "# 이 시스템이 고장나는 순간 — 주간 대규모 언어 모델(LLM) 적대적 카오스 분석 리포트",
        "",
        "<!-- [왜] 고정된 20종 카오스 스위트 외에 코드 변경으로 새롭게 생길 수 있는 공격 경로와 장애 순간을 주간 단위로 선제 발굴하되, 환각 경로는 기계 검증으로 격리한다. -->",
        "<!-- [동작] scripts/verification/run_llm_adversarial_chaos.py가 5대 공격자 페르소나로 시나리오를 수집하고 grounding_validator로 파일·줄 범위·FF-* ID 실존을 대조해 SHA-256 봉인 리포트를 생성한다. -->",
        "<!-- [확인] python3 scripts/verification/run_llm_adversarial_chaos.py --check 및 scripts/verification/test_llm_adversarial_chaos.py로 무결성과 격리 동작을 검증한다. -->",
        "<!-- [한계] 신규 도출 시나리오는 자동 재현 테스트가 추가되기 전까지 UNVERIFIED_HYPOTHESIS 상태로 관리되며, prod_write_forbidden=true 경계로 운영 쓰기 주입은 전면 차단한다. -->",
        "",
        f"- **실행 상태**: `{report.get('execution_status')}`",
        f"- **프로바이더 / 모델**: `{provider.get('name')}` / `{provider.get('model')}` ({provider.get('reason')})",
        f"- **기준 커밋 (`HEAD`)**: `{report.get('head_sha')}` · **생성 시각 (UTC)**: `{report.get('generated_at_utc')}`",
        f"- **위험 범위 가드 (`blast_radius_guard`)**: `environment={guard.get('environment')}`, `prod_write_forbidden={guard.get('prod_write_forbidden')}`",
        f"- **피트니스 카탈로그 SHA-256**: `{str(report.get('fitness_catalog_sha256', ''))[:16]}` · **리포트 SHA-256**: `{str(report.get('report_sha256', ''))[:16]}`",
        "",
        "## 1. 근거 검증 및 이슈 승격 요약",
        "",
        "| 지표 | 수치 |",
        "| :--- | ---: |",
        f"| 전체 도출 시나리오 | `{summary.get('total_scenarios', 0)}` |",
        f"| 실존 근거 검증 통과 (`GROUNDED`) | `{summary.get('grounded_count', 0)}` |",
        f"| 환각·오류 격리 (`UNGROUNDED_CLAIM`) | `{summary.get('ungrounded_count', 0)}` |",
        f"| 고위험 미검증 이슈 승격 대상 (`HIGH`/`CRITICAL` + `UNVERIFIED_HYPOTHESIS`) | `{summary.get('issue_eligible_count', 0)}` |",
        f"| 회귀 테스트 완화 완료 (`MITIGATED_BY_TEST`) | `{summary.get('mitigated_count', 0)}` |",
        "",
        "## 2. 시나리오 상세 ('이 시스템이 고장나는 순간')",
        "",
    ]

    if not scenarios:
        lines.append("- 이번 실행에서 보고된 적대적 시나리오가 없다(자격 미설정 폴백 또는 변경분 없음).")
        lines.append("")
        return "\n".join(lines)

    lines.extend(
        [
            "| ID | 심각도 | 페르소나 | 근거 검증 | 상태 | 이슈 대상 | 제목 | 대상 코드 · 기존 FF |",
            "| :--- | :---: | :--- | :---: | :---: | :---: | :--- | :--- |",
        ]
    )
    for item in scenarios:
        files_text = ", ".join(
            f"`{Path(entry['path']).name}#L{entry['start_line']}-L{entry['end_line']}`"
            for entry in item.get("target_files", [])
        ) or "`(미검증)`"
        ff_text = ", ".join(f"`{ff_id}`" for ff_id in item.get("existing_fitness_function_ids", [])) or "`-`"
        safe_title = str(item.get("title", "")).replace("|", "\\|")
        lines.append(
            f"| `{item['scenario_id']}` | `{item['severity']}` | `{item['persona']}` | "
            f"`{item['grounding_status']}` | `{item['verification_status']}` | "
            f"`{'YES' if item.get('issue_eligible') else 'NO'}` | {safe_title} | {files_text} / {ff_text} |"
        )
    lines.append("")

    for item in scenarios:
        lines.extend(
            [
                f"### {item['scenario_id']}. {item['title']}",
                "",
                f"- **심각도 / 근거 / 상태**: `{item['severity']}` · `{item['grounding_status']}` · `{item['verification_status']}`",
                f"- **유발 시퀀스**: {item['failure_trigger_sequence']}",
                f"- **기존 피트니스 함수 사각지대**: {item['why_existing_gates_miss'] or '미기재'}",
                f"- **권장 회귀 테스트 및 조치**: {item['recommended_regression_test'] or '미기재'}",
            ]
        )
        if item.get("grounding_errors"):
            lines.append(f"- **격리 사유 (`UNGROUNDED_CLAIM`)**: `{'; '.join(item['grounding_errors'])}`")
        lines.append("")
    return "\n".join(lines)


def select_issue_eligible_scenarios(report: Mapping[str, Any]) -> list[dict[str, Any]]:
    """Select strictly GROUNDED + HIGH/CRITICAL + UNVERIFIED_HYPOTHESIS scenarios (1-option policy)."""
    selected: list[dict[str, Any]] = []
    for item in report.get("scenarios", []):
        if (
            isinstance(item, Mapping)
            and item.get("grounding_status") == "GROUNDED"
            and item.get("severity") in {"CRITICAL", "HIGH"}
            and item.get("verification_status") == "UNVERIFIED_HYPOTHESIS"
        ):
            selected.append(dict(item))
    return selected


def sync_deduped_github_issues(
    report: Mapping[str, Any],
    *,
    repo_slug: str,
    github_token: str,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Create or update deduplicated chaos-adversarial GitHub issues for high-risk grounded hypotheses."""
    eligible = select_issue_eligible_scenarios(report)
    if not eligible:
        return {"eligible": 0, "created": 0, "updated": 0, "skipped_reason": "no_eligible_scenarios"}
    if dry_run or not github_token.strip():
        return {
            "eligible": len(eligible),
            "created": 0,
            "updated": 0,
            "skipped_reason": "dry_run_or_missing_github_token",
        }

    headers = {
        "Accept": "application/vnd.github+json",
        "Authorization": f"Bearer {github_token.strip()}",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "settlebook-adversarial-llm-chaos/1.0",
    }
    list_url = f"https://api.github.com/repos/{repo_slug}/issues?state=open&labels=chaos-adversarial&per_page=100"
    existing_by_hash: dict[str, int] = {}
    try:
        req = urllib.request.Request(list_url, headers=headers)
        with urllib.request.urlopen(req, timeout=15.0) as resp:
            existing_issues = json.loads(resp.read().decode("utf-8"))
        for issue in existing_issues:
            if not isinstance(issue, Mapping) or "pull_request" in issue:
                continue
            body_text = str(issue.get("body") or "")
            marker_match = ISSUE_MARKER_RE.search(body_text)
            if marker_match and isinstance(issue.get("number"), int):
                existing_by_hash[marker_match.group(1)] = issue["number"]
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, OSError) as exc:
        return {"eligible": len(eligible), "created": 0, "updated": 0, "error": str(exc)}

    created_count = 0
    updated_count = 0
    for item in eligible:
        dedup_hash = str(item["dedup_hash"])
        marker = f"<!-- settlebook-adversarial-chaos: {dedup_hash} -->"
        files_block = "\n".join(
            f"- `{entry['path']}#L{entry['start_line']}-L{entry['end_line']}`"
            for entry in item.get("target_files", [])
        )
        issue_body = (
            f"{marker}\n"
            f"## 이 시스템이 고장나는 순간 — 적대적 카오스 가설 ({item['scenario_id']})\n\n"
            f"- **심각도**: `{item['severity']}` · **페르소나**: `{item['persona']}`\n"
            f"- **근거 검증**: `{item['grounding_status']}` · **상태**: `{item['verification_status']}`\n"
            f"- **기준 커밋**: `{report.get('head_sha')}` · **리포트 SHA-256**: `{str(report.get('report_sha256', ''))[:16]}`\n\n"
            f"### 대상 코드\n{files_block}\n\n"
            f"### 유발 시퀀스\n{item['failure_trigger_sequence']}\n\n"
            f"### 기존 피트니스 함수 사각지대\n{item['why_existing_gates_miss']}\n\n"
            f"### 권장 회귀 테스트 및 조치\n{item['recommended_regression_test']}\n"
        )
        if dedup_hash in existing_by_hash:
            issue_number = existing_by_hash[dedup_hash]
            comment_url = f"https://api.github.com/repos/{repo_slug}/issues/{issue_number}/comments"
            payload = {
                "body": (
                    f"[주간 적대적 카오스 재탐지] HEAD=`{report.get('head_sha')}` "
                    f"리포트 SHA-256=`{str(report.get('report_sha256', ''))[:16]}`에서 동일 미검증 가설이 유지됨."
                )
            }
            post_req = urllib.request.Request(
                comment_url,
                data=json.dumps(payload).encode("utf-8"),
                method="POST",
                headers={**headers, "Content-Type": "application/json"},
            )
            with urllib.request.urlopen(post_req, timeout=15.0):
                updated_count += 1
        else:
            create_url = f"https://api.github.com/repos/{repo_slug}/issues"
            issue_labels = (
                ["chaos-adversarial", "sql-p6spy-anomaly"]
                if item.get("persona") == "p6spy-sql-auditor"
                else ["chaos-adversarial"]
            )
            payload = {
                "title": f"[Chaos-Adversarial][{item['severity']}] {item['title']}",
                "body": issue_body,
                "labels": issue_labels,
            }
            post_req = urllib.request.Request(
                create_url,
                data=json.dumps(payload).encode("utf-8"),
                method="POST",
                headers={**headers, "Content-Type": "application/json"},
            )
            with urllib.request.urlopen(post_req, timeout=15.0):
                created_count += 1
    return {"eligible": len(eligible), "created": created_count, "updated": updated_count}


def verify_sealed_report(repo_root: Path, report_dir: Path) -> list[str]:
    """Verify SHA-256 self-seal, blast_radius_guard, grounding parity, and 1:1 Markdown match."""
    errors: list[str] = []
    json_path = report_dir / "latest.json"
    md_path = report_dir / "ADVERSARIAL_REPORT.md"
    if not json_path.is_file():
        return [f"Missing sealed JSON report: {json_path}"]
    if not md_path.is_file():
        return [f"Missing rendered Markdown report: {md_path}"]

    report = json.loads(json_path.read_text(encoding="utf-8"))
    expected_sha = compute_adversarial_report_sha256(report)
    if report.get("report_sha256") != expected_sha:
        errors.append(
            f"report_sha256 mismatch: recorded={report.get('report_sha256')} expected={expected_sha}"
        )
    guard = report.get("blast_radius_guard") or {}
    if guard.get("prod_write_forbidden") is not True:
        errors.append("blast_radius_guard.prod_write_forbidden must be true")

    valid_ff_ids, _, _ = load_fitness_catalog_summary(repo_root)
    revalidated = validate_adversarial_scenarios(
        report.get("scenarios", []),
        repo_root=repo_root,
        valid_fitness_ids=valid_ff_ids,
    )
    for recorded_item, fresh_item in zip(report.get("scenarios", []), revalidated):
        if recorded_item.get("grounding_status") == "GROUNDED" and fresh_item.get("grounding_status") != "GROUNDED":
            errors.append(
                f"Scenario {recorded_item.get('scenario_id')} lost grounding: {fresh_item.get('grounding_errors')}"
            )

    expected_md = render_adversarial_markdown(report)
    actual_md = md_path.read_text(encoding="utf-8")
    if actual_md != expected_md:
        errors.append("ADVERSARIAL_REPORT.md drifted from latest.json")
    return errors


def build_report_document(
    *,
    repo_root: Path,
    provider_resolution: ProviderResolution,
    environment: str,
    diff_context: Mapping[str, Any],
    fitness_catalog_sha256: str,
    validated_scenarios: Sequence[Mapping[str, Any]],
    execution_status: str,
    generated_at_utc: str | None = None,
) -> dict[str, Any]:
    """Assemble and SHA-256 self-seal the adversarial chaos report payload."""
    guard = enforce_blast_radius_guard(environment, prod_write_forbidden=True)
    timestamp_utc = generated_at_utc or dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    grounded_count = sum(1 for item in validated_scenarios if item.get("grounding_status") == "GROUNDED")
    ungrounded_count = sum(1 for item in validated_scenarios if item.get("grounding_status") != "GROUNDED")
    issue_eligible_count = sum(1 for item in validated_scenarios if item.get("issue_eligible") is True)
    mitigated_count = sum(1 for item in validated_scenarios if item.get("verification_status") == "MITIGATED_BY_TEST")

    report: dict[str, Any] = {
        "schema_version": 1,
        "title": "이 시스템이 고장나는 순간 — 주간 LLM 적대적 카오스 분석",
        "execution_status": execution_status,
        "generated_at_utc": timestamp_utc,
        "report_date_utc": timestamp_utc[:10],
        "head_sha": str(diff_context.get("head_sha", "unknown")),
        "fitness_catalog_sha256": fitness_catalog_sha256,
        "blast_radius_guard": guard,
        "provider": {
            "name": provider_resolution.provider,
            "model": provider_resolution.model,
            "reason": provider_resolution.reason,
        },
        "diff_window": {
            "lookback_days": int(diff_context.get("lookback_days", DEFAULT_LOOKBACK_DAYS)),
            "commit_count": int(diff_context.get("commit_count", 0)),
            "original_diff_bytes": int(diff_context.get("original_diff_bytes", 0)),
            "diff_truncated": bool(diff_context.get("diff_truncated", False)),
        },
        "summary": {
            "total_scenarios": len(validated_scenarios),
            "grounded_count": grounded_count,
            "ungrounded_count": ungrounded_count,
            "issue_eligible_count": issue_eligible_count,
            "mitigated_count": mitigated_count,
        },
        "scenarios": list(validated_scenarios),
    }
    report["report_sha256"] = compute_adversarial_report_sha256(report)
    return report


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Weekly multi-provider LLM adversarial chaos analyzer ('When This System Breaks')."
    )
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--output-dir", type=Path, default=None)
    parser.add_argument("--provider", type=str, default="auto", choices=sorted(VALID_PROVIDERS))
    parser.add_argument("--model", type=str, default="")
    parser.add_argument("--environment", type=str, default="ci-ephemeral")
    parser.add_argument("--lookback-days", type=int, default=DEFAULT_LOOKBACK_DAYS)
    parser.add_argument("--baseline-scenarios-json", type=Path, default=None)
    parser.add_argument("--cloud-sql-anomalies-jsonl", type=Path, default=None)
    parser.add_argument("--check", action="store_true", help="Verify committed sealed report integrity")
    parser.add_argument("--sync-issues", action="store_true", help="Sync deduped issues for eligible hypotheses")
    parser.add_argument("--repo-slug", type=str, default=DEFAULT_REPO_SLUG)
    parser.add_argument("--step-summary", type=Path, default=None)
    parser.add_argument("--dry-run-issues", action="store_true")
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    repo_root = args.repo_root.resolve()
    output_dir = (args.output_dir or (repo_root / DEFAULT_REPORT_DIR)).resolve()

    if args.check:
        errors = verify_sealed_report(repo_root, output_dir)
        if errors:
            print(f"[ADVERSARIAL LLM CHAOS CHECK FAIL] errors={len(errors)}", file=sys.stderr)
            for error_text in errors:
                print(f"  - {error_text}", file=sys.stderr)
            return 1
        print(f"[ADVERSARIAL LLM CHAOS CHECK PASS] dir={output_dir}")
        if args.sync_issues:
            report_data = json.loads((output_dir / "latest.json").read_text(encoding="utf-8"))
            issue_result = sync_deduped_github_issues(
                report_data,
                repo_slug=args.repo_slug,
                github_token=os.environ.get("GITHUB_TOKEN", ""),
                dry_run=args.dry_run_issues,
            )
            print(f"[ADVERSARIAL LLM CHAOS ISSUES] {json.dumps(issue_result, ensure_ascii=False)}")
        return 0

    enforce_blast_radius_guard(args.environment, prod_write_forbidden=True)
    valid_ff_ids, fitness_sha, fitness_entries = load_fitness_catalog_summary(repo_root)
    sql_telemetry_context = load_sql_telemetry_context(
        repo_root,
        cloud_anomalies_jsonl=args.cloud_sql_anomalies_jsonl,
    )
    diff_context = collect_recent_diff_context(repo_root, lookback_days=max(1, args.lookback_days))
    resolution = resolve_llm_provider(args.provider, args.model, os.environ)

    raw_scenarios: list[dict[str, Any]] = []
    execution_status = "COMPLETED"

    if args.baseline_scenarios_json is not None and args.baseline_scenarios_json.is_file():
        loaded_baseline = json.loads(args.baseline_scenarios_json.read_text(encoding="utf-8"))
        if isinstance(loaded_baseline, Mapping) and isinstance(loaded_baseline.get("scenarios"), list):
            raw_scenarios.extend(loaded_baseline["scenarios"])

    if resolution.provider == "offline_baseline":
        execution_status = (
            "BASELINE_VERIFIED" if raw_scenarios else "LLM_SKIPPED_MISSING_CREDENTIALS"
        )
    else:
        system_prompt, user_prompt = build_adversarial_prompt(
            diff_context, fitness_entries, sql_telemetry_context=sql_telemetry_context
        )
        try:
            if resolution.provider in {"openai_compatible", "github_models"}:
                api_key = os.environ.get(resolution.credential_env, "").strip()
                llm_output = invoke_openai_compatible_chat(
                    base_url=resolution.base_url,
                    api_key=api_key,
                    model=resolution.model,
                    system_prompt=system_prompt,
                    user_prompt=user_prompt,
                )
            else:
                llm_output = invoke_copilot_cli_readonly(
                    repo_root=repo_root,
                    model=resolution.model,
                    system_prompt=system_prompt,
                    user_prompt=user_prompt,
                    env=os.environ,
                )
            llm_scenarios = llm_output.get("scenarios", [])
            if isinstance(llm_scenarios, list):
                raw_scenarios.extend(llm_scenarios)
            execution_status = "LLM_ANALYZED"
        except (
            urllib.error.URLError,
            TimeoutError,
            ValueError,
            TypeError,
            json.JSONDecodeError,
            RuntimeError,
            OSError,
            subprocess.SubprocessError,
        ) as exc:
            execution_status = f"LLM_PROVIDER_ERROR_FALLBACK:{type(exc).__name__}"
            print(f"[ADVERSARIAL LLM CHAOS WARN] provider call failed: {exc}", file=sys.stderr)

    validated = validate_adversarial_scenarios(
        raw_scenarios,
        repo_root=repo_root,
        valid_fitness_ids=valid_ff_ids,
    )
    report = build_report_document(
        repo_root=repo_root,
        provider_resolution=resolution,
        environment=args.environment,
        diff_context=diff_context,
        fitness_catalog_sha256=fitness_sha,
        validated_scenarios=validated,
        execution_status=execution_status,
    )
    markdown_text = render_adversarial_markdown(report)

    output_dir.mkdir(parents=True, exist_ok=True)
    (output_dir / "latest.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    (output_dir / "ADVERSARIAL_REPORT.md").write_text(markdown_text, encoding="utf-8")

    if args.step_summary is not None:
        args.step_summary.parent.mkdir(parents=True, exist_ok=True)
        with args.step_summary.open("a", encoding="utf-8") as handle:
            handle.write(markdown_text + "\n")

    if args.sync_issues:
        issue_result = sync_deduped_github_issues(
            report,
            repo_slug=args.repo_slug,
            github_token=os.environ.get("GITHUB_TOKEN", ""),
            dry_run=args.dry_run_issues,
        )
        print(f"[ADVERSARIAL LLM CHAOS ISSUES] {json.dumps(issue_result, ensure_ascii=False)}")

    print(
        f"[ADVERSARIAL LLM CHAOS {execution_status}] provider={resolution.provider} "
        f"total={report['summary']['total_scenarios']} grounded={report['summary']['grounded_count']} "
        f"ungrounded={report['summary']['ungrounded_count']} eligible={report['summary']['issue_eligible_count']}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
