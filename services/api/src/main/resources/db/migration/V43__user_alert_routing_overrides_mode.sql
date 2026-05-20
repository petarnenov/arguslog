-- =====================================================================
-- Per-user override mode: 'additive' (default — append to rule defaults)
-- or 'replace' (assignee gets ONLY their overrides, not the team channel).
--
-- 'replace' is for users who route assignments to a personal DM and don't
-- want the duplicate ping in the team channel — they explicitly opt in
-- per row, so a misconfigured override never accidentally silences the
-- team channel for non-assignees.
--
-- Stored as TEXT + CHECK rather than a Postgres enum so the next mode
-- (e.g. 'mute') is an ALTER on the CHECK constraint rather than an
-- ALTER TYPE … ADD VALUE in its own transaction-bound migration.
--
-- Existing rows backfill to 'additive' via the column default, which
-- matches the pre-V43 dispatcher behaviour exactly.
-- =====================================================================

ALTER TABLE user_alert_routing_overrides
  ADD COLUMN mode TEXT NOT NULL DEFAULT 'additive'
    CHECK (mode IN ('additive', 'replace'));
