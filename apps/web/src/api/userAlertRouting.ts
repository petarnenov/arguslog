import { apiFetch } from './client';

export type UserAlertRoutingMode = 'additive' | 'replace';

export interface UserAlertRoutingOverride {
  id: number;
  orgId: number;
  userId: string;
  projectId: number | null;
  destinationId: number;
  mode: UserAlertRoutingMode;
  createdAt: string;
}

export interface UserAlertRoutingCreateBody {
  /** {@code null} = org-wide override (every project in this org). */
  projectId: number | null;
  destinationId: number;
  /** Defaults to {@code additive} on the api when omitted. */
  mode?: UserAlertRoutingMode;
}

export function listMyAlertRouting(orgId: number): Promise<UserAlertRoutingOverride[]> {
  return apiFetch<UserAlertRoutingOverride[]>(`/api/v1/orgs/${orgId}/me/alert-routing`);
}

export function createMyAlertRouting(
  orgId: number,
  body: UserAlertRoutingCreateBody,
): Promise<UserAlertRoutingOverride> {
  return apiFetch<UserAlertRoutingOverride>(`/api/v1/orgs/${orgId}/me/alert-routing`, {
    method: 'POST',
    body: JSON.stringify(body),
  });
}

/**
 * In-place edit by row id. 404 = row deleted underneath us, 409 = the new tuple collides with
 * another override the caller already owns.
 */
export function updateMyAlertRouting(
  orgId: number,
  id: number,
  body: UserAlertRoutingCreateBody,
): Promise<UserAlertRoutingOverride> {
  return apiFetch<UserAlertRoutingOverride>(`/api/v1/orgs/${orgId}/me/alert-routing/${id}`, {
    method: 'PATCH',
    body: JSON.stringify(body),
  });
}

export function deleteMyAlertRouting(orgId: number, id: number): Promise<void> {
  return apiFetch<void>(`/api/v1/orgs/${orgId}/me/alert-routing/${id}`, { method: 'DELETE' });
}
