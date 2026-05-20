import { keepPreviousData, useQuery } from '@tanstack/react-query';

import { getAdminStats, listAdminAudit, listAdminOrgs, listAdminUsers } from './admin';
import { listAlertDestinations, listAlertRules } from './alerts';
import {
  getIssue,
  listIssueEvents,
  listIssues,
  type ListIssueEventsParams,
  type ListIssuesParams,
} from './issues';
import { listDsns } from './keys';
import { getMe } from './me';
import { listOrgMembers } from './members';
import { listMyOrgs } from './orgs';
import { listPlatforms } from './platforms';
import { listGitBranches, listProjects } from './projects';
import { getRelease, listIssuesIntroducedInRelease, listReleases } from './releases';
import { listSlackWorkspaces } from './slackIntegrations';
import { listSourceMaps } from './sourcemaps';
import { listMyTokens } from './tokens';
import { listMyAlertRouting } from './userAlertRouting';

export const queryKeys = {
  myOrgs: () => ['orgs', 'mine'] as const,
  projects: (orgId: number) => ['projects', orgId] as const,
  issues: (params: ListIssuesParams) => ['issues', params] as const,
  issue: (projectId: number, issueId: number) => ['issues', projectId, issueId] as const,
  issueEvents: (params: ListIssueEventsParams) => ['issueEvents', params] as const,
  alertRules: (projectId: number) => ['alert-rules', projectId] as const,
  alertDestinations: (orgId: number) => ['alert-destinations', orgId] as const,
  myTokens: () => ['tokens', 'mine'] as const,
  orgMembers: (orgId: number) => ['org-members', orgId] as const,
  platforms: () => ['platforms'] as const,
  releases: (projectId: number) => ['releases', projectId] as const,
  release: (projectId: number, releaseId: number) => ['release', projectId, releaseId] as const,
  sourceMaps: (projectId: number, releaseId: number) =>
    ['sourcemaps', projectId, releaseId] as const,
  releaseIssues: (projectId: number, releaseId: number) =>
    ['release-issues', projectId, releaseId] as const,
  dsns: (projectId: number, includeRevoked = false) => ['dsns', projectId, includeRevoked] as const,
  me: () => ['me'] as const,
  adminStats: () => ['admin', 'stats'] as const,
  adminUsers: (q: string, offset: number, limit: number) =>
    ['admin', 'users', q, offset, limit] as const,
  adminOrgs: (q: string, offset: number, limit: number) =>
    ['admin', 'orgs', q, offset, limit] as const,
  adminAudit: (offset: number, limit: number) => ['admin', 'audit', offset, limit] as const,
  slackWorkspaces: (orgId: number) => ['slack-workspaces', orgId] as const,
  gitBranches: (orgId: number, projectId: number) => ['git-branches', orgId, projectId] as const,
  myAlertRouting: (orgId: number) => ['my-alert-routing', orgId] as const,
};

export function useSlackWorkspaces(orgId: number | undefined, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.slackWorkspaces(orgId ?? -1),
    queryFn: () => listSlackWorkspaces(orgId as number),
    enabled: (options.enabled ?? true) && orgId != null,
    staleTime: 30_000,
  });
}

export function useMyOrgs(options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.myOrgs(),
    queryFn: listMyOrgs,
    enabled: options.enabled ?? true,
    staleTime: 60_000,
  });
}

export function useProjects(orgId: number | undefined, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.projects(orgId ?? -1),
    queryFn: () => listProjects(orgId as number),
    enabled: (options.enabled ?? true) && orgId != null,
    staleTime: 30_000,
  });
}

/**
 * Branch dropdown source for the "Create release" form. Disabled by default — callers should
 * pass `enabled: true` only when the project actually has a Git repo configured (otherwise the
 * server returns 422 and we'd waste a request per modal open). Short staleTime keeps recent
 * branch creations visible without spamming the unauthenticated rate budget.
 */
export function useGitBranches(
  orgId: number | undefined,
  projectId: number | undefined,
  options: { enabled?: boolean } = {},
) {
  return useQuery({
    queryKey: queryKeys.gitBranches(orgId ?? -1, projectId ?? -1),
    queryFn: () => listGitBranches(orgId as number, projectId as number),
    enabled: (options.enabled ?? true) && orgId != null && projectId != null,
    staleTime: 30_000,
    // Don't retry on 4xx — those are deterministic (missing repo, rate limit) and the user
    // needs to act, not wait. 5xx may be transient; one retry is plenty.
    retry: (failureCount, err) => {
      const status =
        typeof err === 'object' && err !== null && 'problem' in err
          ? ((err as { problem: { status?: number } }).problem.status ?? 0)
          : 0;
      if (status >= 400 && status < 500) return false;
      return failureCount < 1;
    },
  });
}

export function useIssues(params: ListIssuesParams, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.issues(params),
    queryFn: () => listIssues(params),
    enabled: options.enabled ?? true,
    // keepPreviousData stops the table from clearing while the next page loads —
    // matters for cursor pagination where the user expects continuity.
    placeholderData: keepPreviousData,
    staleTime: 15_000,
  });
}

export function useIssue(projectId: number, issueId: number, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.issue(projectId, issueId),
    queryFn: () => getIssue(projectId, issueId),
    enabled: options.enabled ?? true,
  });
}

export function useIssueEvents(params: ListIssueEventsParams, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.issueEvents(params),
    queryFn: () => listIssueEvents(params),
    enabled: options.enabled ?? true,
    placeholderData: keepPreviousData,
    staleTime: 15_000,
  });
}

export function useAlertRules(projectId: number | undefined, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.alertRules(projectId ?? -1),
    queryFn: () => listAlertRules(projectId as number),
    enabled: (options.enabled ?? true) && projectId != null,
    staleTime: 30_000,
  });
}

export function useAlertDestinations(
  orgId: number | undefined,
  options: { enabled?: boolean } = {},
) {
  return useQuery({
    queryKey: queryKeys.alertDestinations(orgId ?? -1),
    queryFn: () => listAlertDestinations(orgId as number),
    enabled: (options.enabled ?? true) && orgId != null,
    staleTime: 30_000,
  });
}

export function useMyAlertRouting(orgId: number | undefined, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.myAlertRouting(orgId ?? -1),
    queryFn: () => listMyAlertRouting(orgId as number),
    enabled: (options.enabled ?? true) && orgId != null,
    staleTime: 30_000,
  });
}

export function useMyTokens(options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.myTokens(),
    queryFn: listMyTokens,
    enabled: options.enabled ?? true,
    staleTime: 30_000,
  });
}

export function usePlatforms(options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.platforms(),
    queryFn: listPlatforms,
    enabled: options.enabled ?? true,
    // Catalog is essentially static — refetch sparingly. Updated via DB UPDATE on new SDK release.
    staleTime: 5 * 60_000,
  });
}

export function useOrgMembers(orgId: number | undefined, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.orgMembers(orgId ?? -1),
    queryFn: () => listOrgMembers(orgId as number),
    enabled: (options.enabled ?? true) && orgId != null,
    // One fetch per visit to the Members page: staleTime=0 forces a refetch on every mount,
    // and focus/interval refetches are off so the list never reloads behind the user's back.
    // Owners refresh the page (or re-enter Members) to pick up new pending→bound transitions.
    staleTime: 0,
    refetchOnWindowFocus: false,
  });
}

export function useReleases(projectId: number | undefined, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.releases(projectId ?? -1),
    queryFn: () => listReleases(projectId as number),
    enabled: (options.enabled ?? true) && projectId != null,
    staleTime: 30_000,
  });
}

export function useRelease(
  projectId: number | undefined,
  releaseId: number | undefined,
  options: { enabled?: boolean } = {},
) {
  return useQuery({
    queryKey: queryKeys.release(projectId ?? -1, releaseId ?? -1),
    queryFn: () => getRelease(projectId as number, releaseId as number),
    enabled: (options.enabled ?? true) && projectId != null && releaseId != null,
    staleTime: 30_000,
  });
}

export function useSourceMaps(
  projectId: number | undefined,
  releaseId: number | undefined,
  options: { enabled?: boolean } = {},
) {
  return useQuery({
    queryKey: queryKeys.sourceMaps(projectId ?? -1, releaseId ?? -1),
    queryFn: () => listSourceMaps(projectId as number, releaseId as number),
    enabled: (options.enabled ?? true) && projectId != null && releaseId != null,
    staleTime: 30_000,
  });
}

export function useReleaseIssues(
  projectId: number | undefined,
  releaseId: number | undefined,
  options: { enabled?: boolean } = {},
) {
  return useQuery({
    queryKey: queryKeys.releaseIssues(projectId ?? -1, releaseId ?? -1),
    queryFn: () => listIssuesIntroducedInRelease(projectId as number, releaseId as number),
    enabled: (options.enabled ?? true) && projectId != null && releaseId != null,
    staleTime: 30_000,
  });
}

export function useDsns(
  projectId: number | undefined,
  options: { enabled?: boolean; includeRevoked?: boolean } = {},
) {
  const includeRevoked = options.includeRevoked ?? false;
  return useQuery({
    queryKey: queryKeys.dsns(projectId ?? -1, includeRevoked),
    queryFn: () => listDsns(projectId as number, { includeRevoked }),
    enabled: (options.enabled ?? true) && projectId != null,
    staleTime: 30_000,
  });
}

export function useMe() {
  return useQuery({
    queryKey: queryKeys.me(),
    queryFn: getMe,
    // Identity rarely changes within a session; one fetch on app load is plenty.
    staleTime: 5 * 60_000,
    retry: false,
  });
}

export function useAdminStats(options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.adminStats(),
    queryFn: getAdminStats,
    enabled: options.enabled ?? true,
    staleTime: 30_000,
  });
}

export function useAdminUsers(
  q: string,
  offset: number,
  limit: number,
  options: { enabled?: boolean } = {},
) {
  return useQuery({
    queryKey: queryKeys.adminUsers(q, offset, limit),
    queryFn: () => listAdminUsers({ q, offset, limit }),
    enabled: options.enabled ?? true,
    placeholderData: keepPreviousData,
    staleTime: 30_000,
  });
}

export function useAdminOrgs(
  q: string,
  offset: number,
  limit: number,
  options: { enabled?: boolean } = {},
) {
  return useQuery({
    queryKey: queryKeys.adminOrgs(q, offset, limit),
    queryFn: () => listAdminOrgs({ q, offset, limit }),
    enabled: options.enabled ?? true,
    placeholderData: keepPreviousData,
    staleTime: 30_000,
  });
}

export function useAdminAudit(offset: number, limit: number, options: { enabled?: boolean } = {}) {
  return useQuery({
    queryKey: queryKeys.adminAudit(offset, limit),
    queryFn: () => listAdminAudit({ offset, limit }),
    enabled: options.enabled ?? true,
    placeholderData: keepPreviousData,
    staleTime: 30_000,
  });
}
