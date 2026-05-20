-- =====================================================================
-- Per-user alert routing overrides.
--
-- Today an alert rule fans out to a fixed set of org-level destinations
-- (alert_rules.actions.destinationIds). Everyone watching the channel
-- gets the same firehose. This table lets an individual user say "when
-- an issue is assigned to me, also send the alert to MY destination"
-- (e.g. a private channel or a personal DM webhook installed under the
-- same org).
--
-- Scope: project_id NULL = the override applies to every project in the
-- org; non-null = scoped to that project. The dispatcher unions both
-- scopes when an assignee fires.
--
-- The destination itself still lives in alert_destinations (org-scoped,
-- already encrypted). This table only points at it — that way we
-- don't fork the secret-handling path and `enabled` / delete semantics
-- already flow through.
--
-- Composite unique (org_id, user_id, project_id, destination_id) lets a
-- user add multiple destinations for the same scope (DM + a channel),
-- while preventing duplicates. NULLS NOT DISTINCT means "project_id NULL"
-- collides with itself — i.e. one org-wide row per (user, destination).
-- =====================================================================

CREATE TABLE user_alert_routing_overrides (
  id              BIGSERIAL PRIMARY KEY,
  org_id          BIGINT NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
  user_id         UUID   NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  project_id      BIGINT NULL REFERENCES projects(id) ON DELETE CASCADE,
  destination_id  BIGINT NOT NULL REFERENCES alert_destinations(id) ON DELETE CASCADE,
  created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE NULLS NOT DISTINCT (org_id, user_id, project_id, destination_id)
);

-- Dispatcher hot path: given (org_id, assignee_user_id, project_id) look up
-- the matching + org-wide overrides in one shot. Index covers both lookups
-- (project_id and project_id IS NULL) for the same (org_id, user_id) prefix.
CREATE INDEX idx_user_alert_routing_overrides_lookup
  ON user_alert_routing_overrides(org_id, user_id, project_id);

-- "My routing settings" page on the dashboard reads by (user_id) directly.
CREATE INDEX idx_user_alert_routing_overrides_user
  ON user_alert_routing_overrides(user_id);

-- RLS: org-tenant isolation, same shape as alert_destinations / slack_workspaces.
-- The worker dispatcher reads without RLS (set_config not pinned) using the org_id
-- column directly; the API write/read path through OrgContext pins arguslog.org_id
-- before each query, mirroring JdbcAlertDestinationRepository.
ALTER TABLE user_alert_routing_overrides ENABLE ROW LEVEL SECURITY;

CREATE POLICY user_alert_routing_overrides_org_isolation ON user_alert_routing_overrides
  USING (org_id = current_setting('arguslog.org_id', true)::BIGINT);
