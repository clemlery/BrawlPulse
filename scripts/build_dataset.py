"""Build a CSV of the top active players of the global 1v1 ranked leaderboard.

"Active" means: listed on the ranked leaderboard of the current season AND
games (wins + losses) >= --min-games. The leaderboard is sorted by rating, so
pages are walked in order until --target unique players pass the filter.

Sources:
  v1 (default, no key): GET /v1/leaderboard/ranked?game_mode=1v1&region=ALL&page=N&max_results=50
  v0 (BH_API_KEY):      GET /rankings/1v1/{region}/{page}?api_key=...

The run can be interrupted at any time and resumed: progress is saved in a
checkpoint file next to the CSV after every page.

Usage:
  uv run build_dataset.py [--target 10000] [--min-games 10] [--region ALL]
                          [--source v1|v0] [--out data/players_top1v1.csv]
"""

from __future__ import annotations

import argparse
import csv
import email.utils
import json
import logging
import os
import sys
import time
from collections import deque
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

import httpx

ROOT_DIR = Path(__file__).resolve().parent.parent
BASE_URL = "https://api.brawlhalla.com"
PAGE_SIZE = 50  # v1 rejects max_results > 50 with a 400; v0 pages are fixed at 50.

CSV_COLUMNS = [
    "brawlhalla_id",
    "name",
    "rating",
    "peak_rating",
    "wins",
    "games",
    "region",
    "tier",
    "rank",
    "collected_at",
]

# Official limits: v1 2000 req / 5 min; v0 180 req / 15 min and 10 req / s.
# Kept below them so a second client sharing the quota does not trip a 429.
RATE_LIMITS = {
    "v1": [(1500, 300.0)],
    "v0": [(170, 900.0), (8, 1.0)],
}

# v1 accepts only these values (checked with curl: anything else answers 400).
V1_REGIONS = {"ALL", "US-E", "EU", "SEA", "BRZ", "AUS", "US-W", "JPN", "SA", "ME"}

MAX_ATTEMPTS = 6
MAX_BACKOFF_SECONDS = 120.0

log = logging.getLogger("build_dataset")


# --------------------------------------------------------------------------- #
#  Rate limiting
# --------------------------------------------------------------------------- #


class RateLimiter:
    """Sliding-window limiter enforcing several (max_requests, window_seconds) at once."""

    def __init__(self, limits: list[tuple[int, float]], clock=time.monotonic, sleep=time.sleep):
        self._windows = [(count, period, deque()) for count, period in limits]
        self._clock = clock
        self._sleep = sleep

    def acquire(self) -> None:
        while True:
            now = self._clock()
            wait = 0.0
            for count, period, stamps in self._windows:
                while stamps and now - stamps[0] >= period:
                    stamps.popleft()
                if len(stamps) >= count:
                    wait = max(wait, period - (now - stamps[0]))
            if wait <= 0:
                for _, _, stamps in self._windows:
                    stamps.append(now)
                return
            self._sleep(wait)


# --------------------------------------------------------------------------- #
#  HTTP
# --------------------------------------------------------------------------- #


class ApiError(RuntimeError):
    """Failure talking to the Brawlhalla API. Its message never contains the query string."""


def describe(request: httpx.Request) -> str:
    # The v0 API key travels in the query string: only method, host and path are shown.
    return f"{request.method} {request.url.host}{request.url.path}"


def retry_after_seconds(response: httpx.Response) -> float | None:
    value = response.headers.get("Retry-After")
    if not value:
        return None
    try:
        return max(0.0, float(value))
    except ValueError:
        pass
    try:
        when = email.utils.parsedate_to_datetime(value)
        return max(0.0, (when - datetime.now(timezone.utc)).total_seconds())
    except (TypeError, ValueError):
        return None


def get_json(client: httpx.Client, limiter: RateLimiter, url: str, params: dict) -> object:
    """GET with rate limiting and exponential backoff on 429, 5xx and network errors."""
    request = client.build_request("GET", url, params=params)
    for attempt in range(1, MAX_ATTEMPTS + 1):
        limiter.acquire()
        delay = min(MAX_BACKOFF_SECONDS, 2.0 ** attempt)
        try:
            response = client.send(request)
        except httpx.TransportError as e:
            # The exception message is dropped on purpose: httpx may embed the URL.
            reason = type(e).__name__
        else:
            status = response.status_code
            if status == 200:
                try:
                    return response.json()
                except ValueError:
                    raise ApiError(f"{describe(request)} returned a non-JSON body") from None
            if status != 429 and status < 500:
                body = response.text[:200].replace("\n", " ")
                raise ApiError(f"{describe(request)} failed with {status}: {body}")
            reason = f"HTTP {status}"
            delay = retry_after_seconds(response) or delay
        if attempt == MAX_ATTEMPTS:
            break
        log.warning("%s: %s, retry %d/%d in %.1fs", describe(request), reason, attempt, MAX_ATTEMPTS - 1, delay)
        time.sleep(delay)
    raise ApiError(f"{describe(request)} still failing after {MAX_ATTEMPTS} attempts ({reason})")


# --------------------------------------------------------------------------- #
#  Leaderboard parsing
# --------------------------------------------------------------------------- #


def fix_mojibake(name: str) -> str:
    """Repair names whose UTF-8 bytes were decoded as Latin-1.

    Checked on a sample of v0 /rankings pages (2026-11): every non-ASCII name
    arrives this way, e.g. "yÃ¼z" for "yüz", "Ï\\x80" for "π", emoji split into
    four Latin-1 characters. The v1 leaderboard returns the same names correctly
    encoded, so the repair is only applied to v0 data.

    The repair is attempted only when every character fits in one byte
    (otherwise the string cannot be such a mis-decoding) and is kept only if
    the bytes form valid UTF-8: a genuine Latin-1 name such as "kixè" is not
    valid UTF-8 once re-encoded, so it is returned unchanged.
    """
    if name.isascii() or any(ord(c) > 0xFF for c in name):
        return name
    try:
        return name.encode("latin-1").decode("utf-8")
    except UnicodeDecodeError:
        return name


@dataclass
class Entry:
    brawlhalla_id: int
    name: str
    rating: int
    peak_rating: int
    wins: int
    games: int
    region: str
    tier: str
    rank: int


def fetch_page_v1(client, limiter, region: str, page: int) -> tuple[list[Entry], int | None]:
    data = get_json(
        client,
        limiter,
        f"{BASE_URL}/v1/leaderboard/ranked",
        {"game_mode": "1v1", "region": region, "page": page, "max_results": PAGE_SIZE},
    )
    entries = []
    for row in data.get("rankings", []):
        players = row.get("players") or []
        if len(players) != 1:
            continue
        player = players[0]
        wins, losses = int(row["wins"]), int(row["losses"])
        entries.append(
            Entry(
                brawlhalla_id=int(player["id"]),
                name=player["username"],
                rating=int(row["rating"]),
                peak_rating=int(row["best_rating"]),
                wins=wins,
                games=wins + losses,
                region=row.get("region", ""),
                tier=row.get("tier", ""),
                rank=int(row["rank"]),
            )
        )
    return entries, data.get("total_pages")


def fetch_page_v0(client, limiter, region: str, page: int, api_key: str) -> tuple[list[Entry], int | None]:
    data = get_json(
        client,
        limiter,
        f"{BASE_URL}/rankings/1v1/{region.lower()}/{page}",
        {"api_key": api_key},
    )
    entries = [
        Entry(
            brawlhalla_id=int(row["brawlhalla_id"]),
            name=fix_mojibake(row["name"]),
            rating=int(row["rating"]),
            peak_rating=int(row["peak_rating"]),
            wins=int(row["wins"]),
            games=int(row["games"]),
            region=row.get("region", ""),
            tier=row.get("tier", ""),
            rank=int(row["rank"]),
        )
        for row in (data or [])
    ]
    return entries, None  # v0 does not expose a page count: stop on an empty page.


# --------------------------------------------------------------------------- #
#  Checkpoint
# --------------------------------------------------------------------------- #


def checkpoint_path(out: Path) -> Path:
    return out.with_name(out.name + ".checkpoint.json")


def run_signature(args) -> dict:
    return {"source": args.source, "region": args.region, "min_games": args.min_games}


def load_checkpoint(path: Path, signature: dict) -> dict | None:
    if not path.exists():
        return None
    state = json.loads(path.read_text())
    if state.get("signature") != signature:
        sys.exit(
            f"{path} was written with {state.get('signature')}, not {signature}. "
            "Delete it (or pass --restart) to start over."
        )
    return state


def save_checkpoint(path: Path, signature: dict, last_page: int, rows_written: int) -> None:
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps({"signature": signature, "last_page": last_page, "rows_written": rows_written}))
    os.replace(tmp, path)


def restore_csv(out: Path, rows_written: int) -> set[int]:
    """Keeps the first rows_written rows (drops a page half-written before a crash)."""
    with out.open(newline="", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))[:rows_written]
    if len(rows) < rows_written:
        sys.exit(f"{out} has fewer rows than its checkpoint says ({len(rows)} < {rows_written}): pass --restart")
    with out.open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=CSV_COLUMNS)
        writer.writeheader()
        writer.writerows(rows)
    return {int(r["brawlhalla_id"]) for r in rows}


# --------------------------------------------------------------------------- #
#  Main
# --------------------------------------------------------------------------- #


def read_env_value(path: Path, key: str) -> str | None:
    if not path.exists():
        return None
    for line in path.read_text().splitlines():
        line = line.strip()
        if line.startswith(f"{key}="):
            return line.split("=", 1)[1].strip().strip("\"'") or None
    return None


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--target", type=int, default=10000, help="number of unique active players to collect")
    parser.add_argument("--min-games", type=int, default=10, help="minimum ranked 1v1 games (wins + losses)")
    parser.add_argument("--region", default="ALL", help="leaderboard region (ALL, EU, US-E, ...)")
    parser.add_argument("--source", choices=["v1", "v0"], default="v1", help="API version to read")
    parser.add_argument("--out", type=Path, default=Path("data/players_top1v1.csv"), help="CSV output path")
    parser.add_argument("--restart", action="store_true", help="ignore an existing checkpoint and start over")
    args = parser.parse_args(argv)
    args.region = args.region.upper()
    if args.source == "v1" and args.region not in V1_REGIONS:
        parser.error(f"--region must be one of {sorted(V1_REGIONS)}")
    if args.target <= 0:
        parser.error("--target must be positive")
    return args


def main(argv=None) -> int:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    # httpx logs every request URL at INFO level, v0 API key included.
    logging.getLogger("httpx").setLevel(logging.WARNING)
    logging.getLogger("httpcore").setLevel(logging.WARNING)

    args = parse_args(argv)

    api_key = None
    if args.source == "v0":
        api_key = os.environ.get("BH_API_KEY") or read_env_value(ROOT_DIR / ".env", "BH_API_KEY")
        if not api_key:
            sys.exit("BH_API_KEY is required with --source v0 (environment or root .env)")

    out: Path = args.out
    out.parent.mkdir(parents=True, exist_ok=True)
    ckpt = checkpoint_path(out)
    signature = run_signature(args)

    state = None if args.restart else load_checkpoint(ckpt, signature)
    if state and out.exists():
        seen = restore_csv(out, state["rows_written"])
        page = state["last_page"] + 1
        log.info("Resuming from page %d with %d players already collected", page, len(seen))
    else:
        seen = set()
        page = 1
        with out.open("w", newline="", encoding="utf-8") as f:
            csv.DictWriter(f, fieldnames=CSV_COLUMNS).writeheader()

    if len(seen) >= args.target:
        log.info("Target already reached (%d players) in %s", len(seen), out)
        ckpt.unlink(missing_ok=True)
        return 0

    limiter = RateLimiter(RATE_LIMITS[args.source])
    started = time.monotonic()
    start_count = len(seen)
    pages_this_run = 0
    skipped_low_games = skipped_duplicates = 0

    with httpx.Client(timeout=30.0, headers={"Accept": "application/json"}) as client, out.open(
        "a", newline="", encoding="utf-8"
    ) as f:
        writer = csv.DictWriter(f, fieldnames=CSV_COLUMNS)
        while len(seen) < args.target:
            if args.source == "v1":
                entries, total_pages = fetch_page_v1(client, limiter, args.region, page)
            else:
                entries, total_pages = fetch_page_v0(client, limiter, args.region, page, api_key)

            if not entries:
                log.info("Page %d is empty: end of the leaderboard", page)
                break

            collected_at = datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")
            for e in entries:
                if len(seen) >= args.target:
                    break
                if e.games < args.min_games:
                    skipped_low_games += 1
                    continue
                if e.brawlhalla_id in seen:
                    # Players move between pages while we paginate.
                    skipped_duplicates += 1
                    continue
                seen.add(e.brawlhalla_id)
                writer.writerow({**e.__dict__, "collected_at": collected_at})
            f.flush()
            os.fsync(f.fileno())
            save_checkpoint(ckpt, signature, page, len(seen))

            pages_this_run += 1
            elapsed = time.monotonic() - started
            gained = len(seen) - start_count
            if gained > 0:
                eta = (args.target - len(seen)) * elapsed / gained
                eta_text = time.strftime("%H:%M:%S", time.gmtime(eta))
            else:
                eta_text = "unknown"
            log.info(
                "page %d%s: %d/%d players collected, ETA %s",
                page,
                f"/{total_pages}" if total_pages else "",
                len(seen),
                args.target,
                eta_text,
            )

            if total_pages is not None and page >= total_pages:
                log.info("Last page reached (%d)", total_pages)
                break
            page += 1

    log.info(
        "Done: %d players in %s (%d pages this run, skipped %d under %d games, %d duplicates)",
        len(seen),
        out,
        pages_this_run,
        skipped_low_games,
        args.min_games,
        skipped_duplicates,
    )
    if len(seen) < args.target:
        log.warning("Leaderboard exhausted before reaching --target %d", args.target)
    ckpt.unlink(missing_ok=True)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except ApiError as e:
        log.error("%s", e)
        log.error("Progress is saved: re-run the same command to resume.")
        sys.exit(1)
    except KeyboardInterrupt:
        log.warning("Interrupted: re-run the same command to resume.")
        sys.exit(130)
