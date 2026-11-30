"""Seed tracked_players and player_names from the CSV built by build_dataset.py.

Only identities are inserted, never daily_snapshots: the leaderboard's wins and
games cover ranked 1v1 only, while daily_snapshots.wins / games come from the
all-modes player stats. Mixing both would break the time series; the first
snapshot of each seeded player is taken by the backend's DailySnapshotJob.

Idempotent: players already tracked (same brawlhalla_id) are left untouched.
Everything runs in a single transaction, rolled back with --dry-run.

Connection: POSTGRES_DB, POSTGRES_USER and POSTGRES_PASSWORD are read from the
environment, falling back to the repository's root .env. Requires migration
003 (tracked_players.steam_id nullable) on databases created before it.

Usage:
  uv run seed_players.py [--csv data/players_top1v1.csv] [--host localhost] [--port 5432]
                         [--limit N] [--dry-run]
"""

from __future__ import annotations

import argparse
import csv
import logging
import os
import sys
from pathlib import Path

import psycopg

ROOT_DIR = Path(__file__).resolve().parent.parent

log = logging.getLogger("seed_players")


def read_env_file(path: Path) -> dict[str, str]:
    values = {}
    if not path.exists():
        return values
    for line in path.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip().strip("\"'")
    return values


def db_settings() -> dict[str, str]:
    env_file = read_env_file(ROOT_DIR / ".env")
    settings = {}
    for key in ("POSTGRES_DB", "POSTGRES_USER", "POSTGRES_PASSWORD"):
        value = os.environ.get(key) or env_file.get(key)
        if not value:
            sys.exit(f"{key} is not set (environment or {ROOT_DIR / '.env'})")
        settings[key] = value
    return settings


def load_players(path: Path, limit: int | None) -> list[tuple[int, str]]:
    """Reads (brawlhalla_id, name) pairs, first occurrence wins on duplicate IDs."""
    players: dict[int, str] = {}
    with path.open(newline="", encoding="utf-8") as f:
        for line_no, row in enumerate(csv.DictReader(f), start=2):
            try:
                brawlhalla_id = int(row["brawlhalla_id"])
            except (KeyError, TypeError, ValueError):
                sys.exit(f"{path}:{line_no}: invalid brawlhalla_id {row.get('brawlhalla_id')!r}")
            if not 0 < brawlhalla_id <= 2**31 - 1:
                sys.exit(f"{path}:{line_no}: brawlhalla_id {brawlhalla_id} does not fit tracked_players.brawlhalla_id")
            players.setdefault(brawlhalla_id, row.get("name") or "")
            if limit is not None and len(players) >= limit:
                break
    return list(players.items())


def seed(conn: psycopg.Connection, players: list[tuple[int, str]]) -> tuple[int, int]:
    """Returns (players inserted, names inserted). Runs inside the caller's transaction."""
    with conn.cursor() as cur:
        cur.execute(
            "CREATE TEMP TABLE seed_players (brawlhalla_id INT PRIMARY KEY, name TEXT NOT NULL) ON COMMIT DROP"
        )
        with cur.copy("COPY seed_players (brawlhalla_id, name) FROM STDIN") as copy:
            for player in players:
                copy.write_row(player)

        cur.execute(
            """
            INSERT INTO tracked_players (brawlhalla_id, current_name)
            SELECT brawlhalla_id, name FROM seed_players
            ON CONFLICT (brawlhalla_id) DO NOTHING
            """
        )
        players_inserted = cur.rowcount

        cur.execute(
            """
            INSERT INTO player_names (player_id, name)
            SELECT tp.id, s.name
            FROM seed_players s
            JOIN tracked_players tp ON tp.brawlhalla_id = s.brawlhalla_id
            ON CONFLICT DO NOTHING
            """
        )
        names_inserted = cur.rowcount
    return players_inserted, names_inserted


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--csv", type=Path, default=Path("data/players_top1v1.csv"), help="dataset to seed")
    parser.add_argument("--host", default="localhost", help="Postgres host (default: the port published by the db service)")
    parser.add_argument("--port", type=int, default=5432, help="Postgres port")
    parser.add_argument("--limit", type=int, help="seed only the first N players of the CSV")
    parser.add_argument("--dry-run", action="store_true", help="run everything, then roll back")
    args = parser.parse_args(argv)
    if args.limit is not None and args.limit <= 0:
        parser.error("--limit must be positive")
    return args


def main(argv=None) -> int:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    args = parse_args(argv)

    if not args.csv.exists():
        sys.exit(f"{args.csv} not found: run build_dataset.py first")
    players = load_players(args.csv, args.limit)
    if not players:
        log.warning("%s contains no player", args.csv)
        return 0

    settings = db_settings()
    # Only non-secret settings are ever logged.
    log.info(
        "Seeding %d players from %s into %s@%s:%d/%s%s",
        len(players),
        args.csv,
        settings["POSTGRES_USER"],
        args.host,
        args.port,
        settings["POSTGRES_DB"],
        " (dry run)" if args.dry_run else "",
    )

    try:
        with psycopg.connect(
            host=args.host,
            port=args.port,
            dbname=settings["POSTGRES_DB"],
            user=settings["POSTGRES_USER"],
            password=settings["POSTGRES_PASSWORD"],
            connect_timeout=10,
            application_name="brawlpulse-seed",
        ) as conn:
            # psycopg opens a transaction on the first statement; the context
            # manager commits on success and rolls back on any exception.
            players_inserted, names_inserted = seed(conn, players)
            if args.dry_run:
                conn.rollback()
    except psycopg.errors.NotNullViolation as e:
        if e.diag.column_name == "steam_id":
            sys.exit("tracked_players.steam_id is NOT NULL: apply db/migrations/003_tracked_players_steam_id_nullable.sql first")
        raise
    except psycopg.OperationalError as e:
        # libpq messages name the host, port and user, never the password.
        sys.exit(f"Cannot connect to Postgres: {str(e).strip()}")

    verb = "would be" if args.dry_run else "were"
    log.info(
        "%d players %s inserted, %d ignored (already tracked); %d names %s inserted",
        players_inserted,
        verb,
        len(players) - players_inserted,
        names_inserted,
        verb,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
