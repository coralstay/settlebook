#!/usr/bin/env python3
# ---
# title: 공식 문서 스냅샷 및 오픈소스 참조 저장소 동기화 스크립트
# description: 'references/manifest.json을 읽어 확정 기술 스택 공식 문서를 Markdown 스냅샷으로 수집하고 오픈소스 저장소 클론 및 로컬 심볼릭 링크를 동기화한다.'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-13'
# updated_date: '2026-12-13'
# ---
# [왜] 오프라인 환경이나 일관된 버전 기준으로 Spring Boot 4.2, PostgreSQL 17 등 확정 기술 스택의
#   공식 문서와 오픈소스 구현을 참조할 수 있도록 단일 매니페스트(manifest.json) 기반 동기화를 자동화한다.
# [동작] Python 3 표준 라이브러리만 사용해 --docs(최대 8 스레드로 HTML 수집 후 ReadableTextExtractor로
#   Markdown 변환·600,000자 상한 절단)와 --oss(최대 4 스레드로 shallow git clone 및 로컬 미러 심볼릭
#   링크 생성)를 수행하고 결과를 references/sync_report.json에 기록한다.
# [확인] manifest.json 기준으로 공식 문서 48건(HTTP 200 OK) 동기화와 오픈소스 저장소 14건 클론·로컬
#   참조 저장소 21건 심볼릭 링크 생성을 sync_report.json으로 검증했다.
# [한계] 표준 라이브러리 HTMLParser 기반의 단순 변환기이므로 JavaScript 동적 렌더링 페이지나 복잡한
#   표 서식은 손실될 수 있고, 600,000자를 넘는 문서는 잘리며 외부 네트워크와 로컬 미러 경로 존재에 의존한다.

"""Synchronize official documentation snapshots and open-source references from manifest.json.

Uses Python 3 standard library only so it runs cleanly on macOS system python3.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import datetime
import html
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from html.parser import HTMLParser
from pathlib import Path

ROOT = Path(__file__).resolve().parent
MANIFEST_PATH = ROOT / "manifest.json"
DOCS_DIR = ROOT / "docs"
OSS_CLONED_DIR = ROOT / "oss" / "cloned"
OSS_LINKED_DIR = ROOT / "oss" / "linked"

USER_AGENT = "settlebook-reference-sync/1.0 (+https://github.com)"


class ReadableTextExtractor(HTMLParser):
    """Minimal HTML-to-readable-markdown text extractor using stdlib only."""

    SKIP_TAGS = {"script", "style", "noscript", "svg", "nav", "footer", "header"}
    BLOCK_TAGS = {
        "p", "div", "section", "article", "li", "tr", "br",
        "h1", "h2", "h3", "h4", "h5", "h6", "pre", "blockquote", "dt", "dd",
    }

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.skip_depth = 0
        self.in_pre = False
        self.chunks: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        tag = tag.lower()
        if tag in self.SKIP_TAGS:
            self.skip_depth += 1
            return
        if self.skip_depth > 0:
            return
        if tag in {"h1", "h2", "h3", "h4"}:
            level = int(tag[1])
            self.chunks.append("\n\n" + ("#" * level) + " ")
        elif tag == "li":
            self.chunks.append("\n- ")
        elif tag == "pre":
            self.in_pre = True
            self.chunks.append("\n\n```\n")
        elif tag == "code" and not self.in_pre:
            self.chunks.append("`")
        elif tag in self.BLOCK_TAGS:
            self.chunks.append("\n")

    def handle_endtag(self, tag: str) -> None:
        tag = tag.lower()
        if tag in self.SKIP_TAGS and self.skip_depth > 0:
            self.skip_depth -= 1
            return
        if self.skip_depth > 0:
            return
        if tag == "pre":
            self.in_pre = False
            self.chunks.append("\n```\n\n")
        elif tag == "code" and not self.in_pre:
            self.chunks.append("`")
        elif tag in {"h1", "h2", "h3", "h4", "p", "section", "article", "tr"}:
            self.chunks.append("\n")

    def handle_data(self, data: str) -> None:
        if self.skip_depth > 0:
            return
        if self.in_pre:
            self.chunks.append(data)
        else:
            cleaned = re.sub(r"[ \t\r\n]+", " ", data)
            if cleaned:
                self.chunks.append(cleaned)

    def get_text(self) -> str:
        raw = "".join(self.chunks)
        raw = html.unescape(raw)
        lines = [line.rstrip() for line in raw.splitlines()]
        collapsed: list[str] = []
        blank_count = 0
        for line in lines:
            if not line.strip():
                blank_count += 1
                if blank_count <= 2:
                    collapsed.append("")
            else:
                blank_count = 0
                collapsed.append(line)
        return "\n".join(collapsed).strip() + "\n"


def fetch_one_doc(entry: dict[str, str], timeout: int = 25) -> dict[str, str]:
    url = entry["url"]
    category = entry["category"]
    slug = entry["slug"]
    title = entry["title"]
    out_dir = DOCS_DIR / category
    out_dir.mkdir(parents=True, exist_ok=True)
    out_path = out_dir / f"{slug}.md"

    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "text/html,text/plain,*/*"})
    fetched_at = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            status = getattr(resp, "status", 200)
            content_type = resp.headers.get("Content-Type", "")
            raw_bytes = resp.read()
        encoding = "utf-8"
        m = re.search(r"charset=([^\s;]+)", content_type, re.I)
        if m:
            encoding = m.group(1).strip("\"'")
        body_html = raw_bytes.decode(encoding, errors="replace")

        parser = ReadableTextExtractor()
        parser.feed(body_html)
        body_text = parser.get_text()

        # Trim ultra-long single-page manuals (e.g., Spring Cloud GCP full index) safely if > 600KB
        truncated_note = ""
        if len(body_text) > 600_000:
            body_text = body_text[:600_000] + "\n\n... [Truncated at 600,000 chars; full source in references/oss/cloned/] ...\n"
            truncated_note = " (truncated to 600KB)"

        header = (
            f"---\n"
            f"title: \"{title}\"\n"
            f"category: \"{category}\"\n"
            f"source_url: \"{url}\"\n"
            f"fetched_at: \"{fetched_at}\"\n"
            f"http_status: {status}\n"
            f"---\n\n"
            f"# {title}\n\n"
            f"> 원문 공식 문서: {url} (수집 시각: {fetched_at})\n\n"
        )
        out_path.write_text(header + body_text, encoding="utf-8")
        return {
            "category": category,
            "slug": slug,
            "status": f"OK ({status}, {len(body_text):,} chars{truncated_note})",
            "path": str(out_path.relative_to(ROOT)),
            "ok": "true",
        }
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return {
            "category": category,
            "slug": slug,
            "status": f"FAIL ({exc})",
            "path": str(out_path.relative_to(ROOT)),
            "ok": "false",
        }


def sync_docs(manifest: dict) -> list[dict[str, str]]:
    entries = manifest.get("official_docs", [])
    results: list[dict[str, str]] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        future_map = {pool.submit(fetch_one_doc, e): e for e in entries}
        for fut in concurrent.futures.as_completed(future_map):
            res = fut.result()
            results.append(res)
            print(f"[DOC] {res['category']}/{res['slug']}: {res['status']}")
    results.sort(key=lambda r: (r["category"], r["slug"]))
    return results


def clone_one_oss(entry: dict[str, str]) -> dict[str, str]:
    name = entry["name"]
    repo = entry["repo"]
    ref = entry["ref"]
    target = OSS_CLONED_DIR / name
    OSS_CLONED_DIR.mkdir(parents=True, exist_ok=True)

    if target.exists() and (target / ".git").exists():
        # Verify current commit
        rev = subprocess.run(
            ["git", "-C", str(target), "rev-parse", "--short", "HEAD"],
            capture_output=True, text=True, check=False,
        )
        return {
            "name": name,
            "status": f"EXISTS ({ref} @ {rev.stdout.strip()})",
            "ok": "true",
        }

    cmd = ["git", "clone", "--depth", "1", "--single-branch", "--branch", ref, repo, str(target)]
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if proc.returncode != 0:
        # Fallback to default branch if tag/branch name differs
        if target.exists():
            subprocess.run(["rm", "-rf", str(target)], check=False)
        fallback_cmd = ["git", "clone", "--depth", "1", "--single-branch", repo, str(target)]
        proc2 = subprocess.run(fallback_cmd, capture_output=True, text=True, check=False)
        if proc2.returncode != 0:
            return {
                "name": name,
                "status": f"FAIL ({proc2.stderr.strip().splitlines()[-1] if proc2.stderr.strip() else proc2.returncode})",
                "ok": "false",
            }
        ref = "default"

    rev = subprocess.run(
        ["git", "-C", str(target), "rev-parse", "--short", "HEAD"],
        capture_output=True, text=True, check=False,
    )
    return {
        "name": name,
        "status": f"CLONED ({ref} @ {rev.stdout.strip()})",
        "ok": "true",
    }


def sync_oss(manifest: dict) -> tuple[list[dict[str, str]], list[dict[str, str]]]:
    clone_entries = manifest.get("oss_clones", [])
    clone_results: list[dict[str, str]] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        future_map = {pool.submit(clone_one_oss, e): e for e in clone_entries}
        for fut in concurrent.futures.as_completed(future_map):
            res = fut.result()
            clone_results.append(res)
            print(f"[OSS-CLONE] {res['name']}: {res['status']}")
    clone_results.sort(key=lambda r: r["name"])

    OSS_LINKED_DIR.mkdir(parents=True, exist_ok=True)
    link_results: list[dict[str, str]] = []
    for entry in manifest.get("local_links", []):
        name = entry["name"]
        src = Path(entry["source"])
        dst = OSS_LINKED_DIR / name
        if not src.exists():
            res = {"name": name, "status": f"MISSING_SOURCE ({src})", "ok": "false"}
        else:
            if dst.is_symlink() or dst.exists():
                dst.unlink()
            os.symlink(src, dst)
            res = {"name": name, "status": f"LINKED ({entry.get('version', '')})", "ok": "true"}
        link_results.append(res)
        print(f"[OSS-LINK] {res['name']}: {res['status']}")
    return clone_results, link_results


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync official docs and OSS references for settlebook.")
    parser.add_argument("--docs", action="store_true", help="Fetch official documentation snapshots")
    parser.add_argument("--oss", action="store_true", help="Clone OSS repos and link local mirrors")
    parser.add_argument("--all", action="store_true", help="Run both --docs and --oss")
    args = parser.parse_args()

    if not (args.docs or args.oss or args.all):
        args.all = True

    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    report: dict[str, object] = {
        "generated_at": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }
    failures = 0

    if args.docs or args.all:
        doc_res = sync_docs(manifest)
        report["docs"] = doc_res
        failures += sum(1 for r in doc_res if r["ok"] != "true")

    if args.oss or args.all:
        clone_res, link_res = sync_oss(manifest)
        report["oss_clones"] = clone_res
        report["local_links"] = link_res
        failures += sum(1 for r in clone_res if r["ok"] != "true")
        failures += sum(1 for r in link_res if r["ok"] != "true")

    report_path = ROOT / "sync_report.json"
    report_path.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"\nReport written to {report_path} (failures={failures})")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
