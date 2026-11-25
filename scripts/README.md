# scripts

One-off data scripts for BrawlPulse, run with [uv](https://docs.astral.sh/uv/) from this folder.

## build_dataset.py

Collects the top active players of the global 1v1 ranked leaderboard into a CSV
(`data/players_top1v1.csv` by default, git-ignored).

```bash
uv run build_dataset.py                       # 10 000 players, >= 10 games, v1 API (no key)
uv run build_dataset.py --target 500 --region EU
uv run build_dataset.py --source v0           # v0 API, reads BH_API_KEY from ../.env
```

"Active" means listed on the current season's ranked leaderboard with
`wins + losses >= --min-games`. Entries with more than one player are ignored and
players are deduplicated by `brawlhalla_id`.

Requests are rate limited below the official quotas (v1: 1 500 / 5 min, v0: 170 / 15 min
and 8 / s) and retried with exponential backoff on 429 and 5xx (`Retry-After` is honoured).
Progress is checkpointed after every page in `<out>.checkpoint.json`: re-running the same
command resumes where it stopped; `--restart` starts over.
