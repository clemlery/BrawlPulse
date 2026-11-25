# bot

Discord bot for BrawlPulse. It calls the backend (`API_URL`, default `http://localhost:4000`).

```bash
uv run main.py   # needs DISCORD_TOKEN in bot/.env
```

## Slash commands

| Command | Parameters | Description |
|---------|------------|-------------|
| `/add` | `brawlhalla_id` **or** `steam_id` (exactly one) | Start tracking a player |
| `/remove` | `brawlhalla_id` | Stop tracking a player |
| `/stats` | `brawlhalla_id`, `period` (optional, default last 7 days) | Show stat deltas |

The Brawlhalla ID is shown by `/add` and in the player's in-game profile.
