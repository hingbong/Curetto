#!/usr/bin/env python3
"""Keep only the newest GitHub Actions cache in each family used by this build.

gradle/actions/setup-gradle saves its cache entries in post-job steps, so a run from
inside the build job prunes everything older than the latest pre-existing entry.
A dependent job can instead run this script after the new entry has been saved.
It leaves cache families it does not recognise untouched.

Usage:
    GH_TOKEN=... python3 scripts/prune-actions-caches.py \
        --repo owner/repository --ref refs/heads/main
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from collections import defaultdict
from datetime import datetime
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen


GRADLE_FAMILY = re.compile(r"^(gradle-[a-z0-9-]+)-v\d+(?:-|\|)")
BASIC_GRADLE_FAMILY = re.compile(r"^(setup-java-[A-Za-z0-9]+-[A-Za-z0-9]+-gradle)(?:-|$)")
REPOSITORY = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")


class ApiError(RuntimeError):
    def __init__(self, message: str, status: int | None = None) -> None:
        super().__init__(message)
        self.status = status


def cache_family(key: str) -> str | None:
    """Group the immutable cache keys produced by the Gradle setup action."""
    match = GRADLE_FAMILY.match(key)
    if match:
        return match.group(1)
    match = BASIC_GRADLE_FAMILY.match(key)
    if match:
        return match.group(1)
    return None


def human_size(value: Any) -> str:
    try:
        size = int(value)
    except (TypeError, ValueError):
        return "?"
    for unit in ("B", "KiB", "MiB", "GiB"):
        if size < 1024 or unit == "GiB":
            return "%.1f %s" % (size, unit) if unit != "B" else "%d B" % size
        size /= 1024
    return "?"


def created_timestamp(cache: dict[str, Any]) -> float:
    raw = cache.get("created_at")
    if not isinstance(raw, str):
        return 0.0
    try:
        return datetime.fromisoformat(raw.replace("Z", "+00:00")).timestamp()
    except ValueError:
        return 0.0


def order_key(cache: dict[str, Any]) -> tuple[float, int]:
    try:
        cache_id = int(cache.get("id") or 0)
    except (TypeError, ValueError):
        cache_id = 0
    return created_timestamp(cache), cache_id


class GitHub:
    def __init__(self, api_url: str, token: str) -> None:
        self.api_url = api_url.rstrip("/")
        self.token = token

    def request(self, method: str, path: str) -> Any:
        request = Request(
            self.api_url + path,
            method=method,
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": "Bearer %s" % self.token,
                "X-GitHub-Api-Version": "2022-11-28",
                "User-Agent": "curetto-cache-prune",
            },
        )
        try:
            with urlopen(request, timeout=30) as response:
                body = response.read()
        except HTTPError as error:
            detail = error.read().decode("utf-8", "replace").strip()
            if len(detail) > 300:
                detail = detail[:300] + "..."
            raise ApiError(
                "%s %s failed: HTTP %d%s"
                % (method, path, error.code, (": " + detail) if detail else ""),
                status=error.code,
            ) from error
        except URLError as error:
            raise ApiError("%s %s failed: %s" % (method, path, error.reason)) from error
        if not body:
            return None
        try:
            return json.loads(body)
        except json.JSONDecodeError as error:
            raise ApiError("%s %s returned invalid JSON" % (method, path)) from error

    def list_caches(self, repo: str, ref: str) -> list[dict[str, Any]]:
        caches: list[dict[str, Any]] = []
        page = 1
        while True:
            query = urlencode({"ref": ref, "per_page": 100, "page": page})
            data = self.request("GET", "/repos/%s/actions/caches?%s" % (repo, query))
            if not isinstance(data, dict):
                raise ApiError("cache list response is not an object")
            batch = data.get("actions_caches")
            if not isinstance(batch, list):
                raise ApiError("cache list response has no actions_caches array")
            caches.extend(batch)
            if len(batch) < 100:
                return caches
            page += 1

    def delete_cache(self, repo: str, cache_id: int) -> None:
        self.request("DELETE", "/repos/%s/actions/caches/%d" % (repo, cache_id))


def describe(cache: dict[str, Any]) -> str:
    return "%s (%s, id=%s)" % (
        cache.get("key", "?"),
        human_size(cache.get("size_in_bytes")),
        cache.get("id", "?"),
    )


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Delete old Actions caches, keeping the newest per family."
    )
    parser.add_argument("--repo", required=True, help="owner/repository")
    parser.add_argument(
        "--ref",
        required=True,
        help="Full Git ref whose caches should be pruned, e.g. refs/heads/main",
    )
    parser.add_argument(
        "--api-url",
        default="https://api.github.com",
        help="GitHub API base URL (default: %(default)s)",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Print the planned deletions without calling DELETE",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if not REPOSITORY.match(args.repo):
        print("error: --repo must have the form owner/repository", file=sys.stderr)
        return 1
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    if not token:
        print("error: GH_TOKEN or GITHUB_TOKEN is required", file=sys.stderr)
        return 1

    api = GitHub(args.api_url, token)
    try:
        caches = api.list_caches(args.repo, args.ref)
        families: dict[str, list[dict[str, Any]]] = defaultdict(list)
        unknown: list[dict[str, Any]] = []
        for cache in caches:
            key = cache.get("key")
            if not isinstance(key, str):
                unknown.append(cache)
                continue
            family = cache_family(key)
            if family is None:
                unknown.append(cache)
            else:
                families[family].append(cache)

        deleted = 0
        kept = 0
        for family in sorted(families):
            entries = sorted(families[family], key=order_key, reverse=True)
            newest = entries[0]
            kept += 1
            print("keep %s: %s" % (family, describe(newest)))
            for cache in entries[1:]:
                cache_id = cache.get("id")
                if not isinstance(cache_id, int):
                    raise ApiError("cache entry has no numeric id: %r" % cache)
                print("delete %s: %s" % (family, describe(cache)))
                if not args.dry_run:
                    try:
                        api.delete_cache(args.repo, cache_id)
                    except ApiError as error:
                        if error.status == 404:
                            print("  already gone")
                            continue
                        raise
                deleted += 1

        if unknown:
            print("left untouched: %d cache(s) in unrecognised families" % len(unknown))
            for cache in unknown:
                print("  unknown: %s" % describe(cache))

        print(
            "listed %d cache(s); kept %d family cache(s), %s %d cache(s)"
            % (
                len(caches),
                kept,
                "would delete" if args.dry_run else "deleted",
                deleted,
            )
        )
        return 0
    except ApiError as error:
        print("error: %s" % error, file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
