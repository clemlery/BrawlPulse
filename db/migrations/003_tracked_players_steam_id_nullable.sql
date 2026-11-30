-- Migration 003: make tracked_players.steam_id optional
--
-- Context: brawlhalla_id is now the main business identifier. Players can be
-- added directly by Brawlhalla ID (seed script, POST /players with
-- brawlhallaId), in which case no Steam ID is known. Databases created before
-- this change declare steam_id as NOT NULL.
--
-- Apply manually, once, on an existing database, after migrations 001 and 002.
-- Aborts without changing anything if steam_id has no UNIQUE constraint (or
-- unique index): PostgreSQL UNIQUE accepts any number of NULLs, so it still forbids
-- two players sharing the same Steam ID once the column is nullable.
-- Idempotent: safe to re-run (DROP NOT NULL on a nullable column is a no-op).

BEGIN;

DO $$
BEGIN
    -- A UNIQUE constraint or a standalone unique index both qualify.
    IF NOT EXISTS (
        SELECT 1
        FROM pg_index i
        JOIN pg_attribute a
          ON a.attrelid = i.indrelid
         AND a.attnum = i.indkey[0]
        WHERE i.indrelid = 'tracked_players'::regclass
          AND i.indisunique
          AND i.indnatts = 1
          AND i.indpred IS NULL
          AND a.attname = 'steam_id'
    ) THEN
        RAISE EXCEPTION 'Migration aborted: no UNIQUE constraint on tracked_players.steam_id';
    END IF;
END $$;

ALTER TABLE tracked_players
    ALTER COLUMN steam_id DROP NOT NULL;

COMMENT ON COLUMN tracked_players.steam_id IS 'Optional: only set when the player was added by Steam ID';
COMMENT ON COLUMN tracked_players.brawlhalla_id IS 'Main business identifier, resolved from the Brawlhalla API';

COMMIT;
