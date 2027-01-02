#!/usr/bin/env python3
# ---
# title: scripts/ops/sync_frontend_cdn_assets.py
# description: 'Next.js .next/static 해시 정적 번들을 Cloud Storage + Cloud CDN 버킷(_next/static)에 불변 캐시 헤더로 동기화하는 CLI'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] 3안(Next.js standalone 유지 + 정적 번들 CDN 오프로드) 전환 시 .next/static/* 해시 자산을
#   Cloud Storage 버킷(_next/static)에 public, max-age=31536000, immutable 헤더와 무결성 매니페스트로
#   반복 가능하게 동기화할 표준 스크립트가 필요하다.
# [동작] frontend/.next/static 하위를 스캔해 파일 목록·바이트 합계·SHA-256 매니페스트를 생성하고,
#   --dry-run에서는 실행 예정 gcloud storage rsync 명령과 매니페스트만 출력하며,
#   --execute 시 실제 gcloud storage rsync를 실행해 버킷의 _next/static 경로로 업로드한다.
# [확인] python3 -m unittest scripts/ops/test_sync_frontend_cdn_assets.py 및 make test-pricing으로 검증한다.
# [한계] Tier 0($0~$10/월)에서는 기본 비활성화이며 Tier 1 Cloud CDN 버킷 프로비저닝 후 --execute를 호출한다.

"""Synchronize Next.js hashed static bundles (.next/static) to Cloud Storage + Cloud CDN."""

from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import re
import subprocess
import sys
from typing import Dict, List, Sequence

IMMUTABLE_CACHE_CONTROL = "public,max-age=31536000,immutable"
BUCKET_NAME_PATTERN = re.compile(r"^[a-z0-9][a-z0-9._-]{1,61}[a-z0-9]$")


def normalize_gcs_bucket_name(raw_bucket: str) -> str:
    """Validate and normalize a Cloud Storage bucket name (with or without gs:// prefix)."""
    candidate = raw_bucket.strip()
    if candidate.startswith("gs://"):
        candidate = candidate[len("gs://") :]
    candidate = candidate.rstrip("/")
    if not BUCKET_NAME_PATTERN.match(candidate) or ".." in candidate:
        raise ValueError(f"유효하지 않은 Cloud Storage 버킷 이름입니다: {raw_bucket!r}")
    return candidate


def normalize_object_prefix(raw_prefix: str) -> str:
    """Validate and normalize an optional bucket path prefix before _next/static."""
    cleaned = raw_prefix.strip().strip("/")
    if not cleaned:
        return ""
    if ".." in cleaned.split("/") or not re.match(r"^[A-Za-z0-9._/-]+$", cleaned):
        raise ValueError(f"유효하지 않은 객체 경로 접두사입니다: {raw_prefix!r}")
    return cleaned


def collect_static_asset_manifest(static_dir: pathlib.Path) -> Dict[str, object]:
    """Scan .next/static recursively and compute deterministic SHA-256 inventory."""
    resolved_dir = static_dir.resolve()
    if not resolved_dir.is_dir():
        raise FileNotFoundError(f"정적 빌드 디렉터리를 찾을 수 없습니다: {resolved_dir}")

    assets: List[Dict[str, object]] = []
    total_bytes = 0
    for file_path in sorted(path for path in resolved_dir.rglob("*") if path.is_file()):
        relative_posix = file_path.relative_to(resolved_dir).as_posix()
        payload = file_path.read_bytes()
        total_bytes += len(payload)
        assets.append(
            {
                "path": f"_next/static/{relative_posix}",
                "bytes": len(payload),
                "sha256": hashlib.sha256(payload).hexdigest(),
            }
        )

    if not assets:
        raise ValueError(f"동기화할 정적 자산이 0건입니다: {resolved_dir}")

    return {
        "static_dir": str(resolved_dir),
        "cache_control": IMMUTABLE_CACHE_CONTROL,
        "file_count": len(assets),
        "total_bytes": total_bytes,
        "assets": assets,
    }


def build_destination_uri(bucket_name: str, object_prefix: str) -> str:
    """Build gs://<bucket>/[<prefix>/]_next/static URI."""
    normalized_bucket = normalize_gcs_bucket_name(bucket_name)
    normalized_prefix = normalize_object_prefix(object_prefix)
    if normalized_prefix:
        return f"gs://{normalized_bucket}/{normalized_prefix}/_next/static"
    return f"gs://{normalized_bucket}/_next/static"


def build_gcloud_rsync_command(static_dir: pathlib.Path, destination_uri: str) -> List[str]:
    """Build deterministic gcloud storage rsync command with immutable cache headers."""
    return [
        "gcloud",
        "storage",
        "rsync",
        "--recursive",
        f"--cache-control={IMMUTABLE_CACHE_CONTROL}",
        str(static_dir.resolve()),
        destination_uri,
    ]


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Sync Next.js .next/static hashed assets to Cloud Storage + Cloud CDN."
    )
    parser.add_argument(
        "--static-dir",
        default="frontend/.next/static",
        help="Path to Next.js .next/static directory (default: frontend/.next/static).",
    )
    parser.add_argument(
        "--bucket",
        required=True,
        help="Target Cloud Storage bucket name (e.g. settlebook-static-cdn or gs://settlebook-static-cdn).",
    )
    parser.add_argument(
        "--prefix",
        default="",
        help="Optional object prefix inside the bucket before _next/static.",
    )
    parser.add_argument(
        "--manifest-out",
        default="",
        help="Optional JSON path to write the SHA-256 static asset manifest.",
    )
    parser.add_argument(
        "--execute",
        action="store_true",
        help="Execute gcloud storage rsync (default is safe dry-run).",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    static_dir = pathlib.Path(args.static_dir)
    manifest = collect_static_asset_manifest(static_dir)
    destination_uri = build_destination_uri(args.bucket, args.prefix)
    rsync_command = build_gcloud_rsync_command(static_dir, destination_uri)
    manifest["destination_uri"] = destination_uri
    manifest["command"] = rsync_command
    manifest["mode"] = "execute" if args.execute else "dry-run"

    if args.manifest_out:
        output_path = pathlib.Path(args.manifest_out)
        output_path.parent.mkdir(parents=True, exist_ok=True)
        output_path.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    print(
        f"[cdn-sync] mode={manifest['mode']} files={manifest['file_count']} "
        f"bytes={manifest['total_bytes']} destination={destination_uri}"
    )
    print(f"[cdn-sync] command={' '.join(rsync_command)}")

    if not args.execute:
        return 0

    completed = subprocess.run(rsync_command, check=False)
    return int(completed.returncode)


if __name__ == "__main__":
    sys.exit(main())
