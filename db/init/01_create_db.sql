--
-- SYNOPSIS:
-- Database initialization script for BrawlPulse that creates core tables for tracking
-- Brawlhalla player statistics and daily performance snapshots. This schema maintains
-- a record of player identities (keyed by Brawlhalla ID, optionally linked to a Steam ID) and historical
-- ELO ratings, match statistics, and legend-specific data.
--
-- TABLES:
-- - tracked_players: Master table of monitored players with identity mappings
-- - daily_snapshots: Time-series data capturing daily player statistics and ratings

-- tracked_players table
CREATE TABLE IF NOT EXISTS tracked_players (
    id SERIAL PRIMARY KEY,
    steam_id BIGINT UNIQUE,
    brawlhalla_id INT UNIQUE NOT NULL,
    current_name TEXT NOT NULL,
    added_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS player_names (
    player_id INT NOT NULL REFERENCES tracked_players(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (player_id, name)
);

CREATE INDEX idx_player_names_name ON player_names(name);
-- tracked_players table comments
COMMENT ON COLUMN tracked_players.steam_id IS 'Optional: only set when the player was added by Steam ID';
COMMENT ON COLUMN tracked_players.brawlhalla_id IS 'Main business identifier, resolved from the Brawlhalla API';
COMMENT ON COLUMN tracked_players.current_name IS 'Last known in game name';
COMMENT ON COLUMN tracked_players.added_at IS 'DEFAULT NOW()';

-- daily_snapshots table
CREATE TABLE IF NOT EXISTS daily_snapshots (
    id SERIAL PRIMARY KEY,
    player_id INT NOT NULL,
    snapshot_date DATE NOT NULL DEFAULT CURRENT_DATE,
    wins INT NOT NULL,
    games INT NOT NULL,
    rating INT NOT NULL,
    peak_rating INT NOT NULL,
    legends_raw JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_player_id
    FOREIGN KEY (player_id)
    REFERENCES tracked_players(id)
    ON DELETE CASCADE
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_player_id_snapshot_date ON daily_snapshots (player_id, snapshot_date DESC);

-- daily_snapshots table comments  
COMMENT ON COLUMN daily_snapshots.player_id IS 'CASCADE DELETE';
COMMENT ON COLUMN daily_snapshots.snapshot_date IS 'DEFAULT CURRENT_DATE';
COMMENT ON COLUMN daily_snapshots.rating IS 'Global ELO';
COMMENT ON COLUMN daily_snapshots.legends_raw IS 'Full per-legend stats';
COMMENT ON COLUMN daily_snapshots.created_at IS 'DEFAULT NOW()';
