import { apiFetch } from './client';

/**
 * Dashboard view of one Slack workspace install. Mirrors `SlackWorkspaceDto` on the API side —
 * the bot install token is intentionally omitted from this shape because the response never
 * includes it.
 */
export interface SlackWorkspace {
  id: number;
  slackTeamId: string;
  slackTeamName: string;
  orgId: number;
  defaultProjectId: number | null;
  installedByUserId: string | null;
  installedAt: string;
  deactivatedAt: string | null;
  active: boolean;
  webhookChannel: string | null;
  hasWebhook: boolean;
}

export interface SlackAlertDestination {
  id: number;
  orgId: number;
  kind: string;
  name: string;
}

export function listSlackWorkspaces(orgId: number): Promise<SlackWorkspace[]> {
  return apiFetch<SlackWorkspace[]>(`/api/v1/orgs/${orgId}/integrations/slack/workspaces`);
}

export function deleteSlackWorkspace(orgId: number, id: number): Promise<void> {
  return apiFetch<void>(`/api/v1/orgs/${orgId}/integrations/slack/workspaces/${id}`, {
    method: 'DELETE',
  });
}

export function setSlackDefaultProject(
  orgId: number,
  id: number,
  defaultProjectId: number | null,
): Promise<SlackWorkspace> {
  return apiFetch<SlackWorkspace>(`/api/v1/orgs/${orgId}/integrations/slack/workspaces/${id}`, {
    method: 'PATCH',
    body: JSON.stringify({ defaultProjectId }),
  });
}

export interface SlackInstallStart {
  authorizeUrl: string;
}

/**
 * Body for the manual-connect POST. Mirrors {@code IntegrationsSlackController.ManualConnectBody}
 * on the api side. {@code webhookUrl}/{@code webhookChannel} optional; the rest required.
 */
export interface SlackManualConnectBody {
  slackTeamId: string;
  slackTeamName: string;
  botToken: string;
  webhookUrl?: string;
  webhookChannel?: string;
  defaultProjectId?: number | null;
}

/**
 * Manual connect — used when OAuth isn't set up (no client_id/secret on the server, or self-host
 * without a public callback URL). The user pastes the bot token + team_id + optional webhook URL
 * from their own Slack app and we encrypt + persist them server-side, exactly like the OAuth
 * callback path does.
 */
export function connectSlackWorkspaceManually(
  orgId: number,
  body: SlackManualConnectBody,
): Promise<SlackWorkspace> {
  return apiFetch<SlackWorkspace>(`/api/v1/orgs/${orgId}/integrations/slack/workspaces`, {
    method: 'POST',
    body: JSON.stringify(body),
  });
}

/**
 * Initiates a Slack OAuth install for the given org. The api returns Slack's authorize URL
 * (with a server-signed state token bound to the current user + org); the caller then does a
 * top-level navigation to that URL. We can't have the api itself 302 directly to Slack — the
 * dashboard and api live on different origins, so a link-click navigation would lose the JWT
 * and hit 401 before the controller could issue the redirect.
 */
export function startSlackInstall(orgId: number): Promise<SlackInstallStart> {
  return apiFetch<SlackInstallStart>(`/api/v1/orgs/${orgId}/integrations/slack/oauth/install`);
}

export interface SlackTestResult {
  ok: boolean;
  channel: string | null;
}

/**
 * Sends a "this is a test message" payload to the workspace's incoming webhook. Returns
 * {@code { ok: true, channel }} when Slack accepts it; otherwise the api raises a 422 (no
 * webhook captured) or 502 (Slack rejected the post) — caller surfaces the problem.detail.
 */
export function sendSlackTestMessage(orgId: number, workspaceId: number): Promise<SlackTestResult> {
  return apiFetch<SlackTestResult>(
    `/api/v1/orgs/${orgId}/integrations/slack/workspaces/${workspaceId}/test`,
    { method: 'POST' },
  );
}

/**
 * Creates an Alert Destination of kind SLACK pre-filled with the workspace's captured
 * incoming-webhook URL. Returns 422 if the workspace has no webhook (legacy row or installer
 * skipped the channel selector); caller should hide the button via {@code hasWebhook}.
 */
export function createSlackAlertDestination(
  orgId: number,
  workspaceId: number,
  name?: string,
): Promise<SlackAlertDestination> {
  return apiFetch<SlackAlertDestination>(
    `/api/v1/orgs/${orgId}/integrations/slack/workspaces/${workspaceId}/alert-destination`,
    {
      method: 'POST',
      body: JSON.stringify(name ? { name } : {}),
    },
  );
}
