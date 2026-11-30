# db

PostgreSQL schema for BrawlPulse.

## `init/`

Mounted into `/docker-entrypoint-initdb.d` by `docker-compose.yml`. Postgres runs these
scripts **only when the data volume is empty** (first `docker compose up`). They always
describe the latest schema.

## `migrations/`

Manual, idempotent migrations that bring a database created by an older `init/` up to
date. A fresh database does not need them (applying them anyway is harmless).

Apply them in order, from the repository root, with the `db` service running:

```bash
docker compose exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < db/migrations/001_daily_snapshots_fk_cascade.sql
docker compose exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < db/migrations/002_daily_snapshots_not_null_defaults.sql
docker compose exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < db/migrations/003_tracked_players_steam_id_nullable.sql
```

| Migration | Change |
|-----------|--------|
| `001_daily_snapshots_fk_cascade.sql` | `daily_snapshots.player_id` deletes on cascade |
| `002_daily_snapshots_not_null_defaults.sql` | `daily_snapshots` columns `NOT NULL`, defaults on `snapshot_date` / `created_at` |
| `003_tracked_players_steam_id_nullable.sql` | `tracked_players.steam_id` becomes optional (still `UNIQUE`) |

Each migration runs in a single transaction and aborts without changing anything when
existing data is incompatible (the error message says what to inspect).
