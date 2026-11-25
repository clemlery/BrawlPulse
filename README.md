# BrawlPulse

Tracks Brawlhalla ranked progress over time. A daily job captures a snapshot of every
tracked player through the official API, and a one-page web dashboard shows rating
distribution, per-player ELO deltas and their evolution over weekly, monthly and yearly
windows. Players are identified by their Brawlhalla ID (a Steam ID can be used to add one).

| Folder | Content |
|--------|---------|
| `backend/` | Ktor API, daily snapshot job and the web dashboard (served on `/`) |
| `db/` | PostgreSQL schema (`init/`) and manual migrations (`migrations/`) |
| `scripts/` | Dataset builder and seeding of the top 1v1 players |
| `docs/` | Brawlhalla API notes (v0 and v1) |

```bash
cp .env.example .env              # fill in the values
docker compose up --build -d      # Postgres + backend, dashboard on http://localhost:$API_PORT/
```
