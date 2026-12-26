#!/usr/bin/env node
// ar.deployed: read-only Slack-ready summary of a namespace's deployments.
// Usage, output and exit codes are documented in ../SKILL.md.
import { spawnSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

export const ORG = 'petarnenov';
export const GH_HOST = 'github.com';

// Repositories with GitHub deployments to QA, in message order.
// TODO(target): empty while no QA namespace exists (SKILL.md).
export const REPOS = [];

const NAMESPACE = /^[a-z][a-z0-9-]*$/;
// How far back to look; when all of these failed, the repo is not deployed.
const RECENT_DEPLOYMENTS = 20;
const SHORT_SHA_LENGTH = 7;

export class UsageError extends Error {}

export class CatalogError extends Error {}

class GitHubError extends Error {}

export function parseRequest(argv) {
    const [flag, env, ...rest] = argv;
    if (flag !== '--env' || rest.length > 0 || !NAMESPACE.test(env ?? '')) {
        throw new UsageError('Usage: deployed.mjs --env <namespace>');
    }
    return { env };
}

function readJson(gh, path) {
    const result = gh(['api', '-X', 'GET', path]);
    if (result.status !== 0) {
        throw new GitHubError(`${path}: ${result.stderr.trim()}`);
    }
    try {
        return JSON.parse(result.stdout);
    } catch {
        throw new GitHubError(`${path}: response is not JSON`);
    }
}

function latestStatusState(repo, deploymentId, gh) {
    const [latest] = readJson(gh, `repos/${ORG}/${repo}/deployments/${deploymentId}/statuses?per_page=1`);
    return latest?.state;
}

// Newest deployment whose latest status is success, or undefined.
// GitHub lists deployments newest first.
export function latestSuccessfulDeployment(repo, env, gh) {
    const recent = readJson(gh,
        `repos/${ORG}/${repo}/deployments?environment=${env}&per_page=${RECENT_DEPLOYMENTS}`);
    const successful = recent.find((deployment) => latestStatusState(repo, deployment.id, gh) === 'success');
    return successful && {
        repo,
        ref: successful.ref,
        sha: successful.sha.slice(0, SHORT_SHA_LENGTH),
        deployedAt: new Date(successful.created_at),
    };
}

// Every repository lands in exactly one list: deployed, notDeployed or
// unreadable (GitHub did not answer).
export function collectSnapshot(env, gh, repos = REPOS) {
    if (repos.length === 0) {
        throw new CatalogError('No repository is configured in REPOS (TODO(target)).');
    }
    const snapshot = { env, deployed: [], notDeployed: [], unreadable: [] };
    for (const repo of repos) {
        try {
            const deployment = latestSuccessfulDeployment(repo, env, gh);
            if (deployment) {
                snapshot.deployed.push(deployment);
            } else {
                snapshot.notDeployed.push(repo);
            }
        } catch (error) {
            if (!(error instanceof GitHubError)) {
                throw error;
            }
            snapshot.unreadable.push({ repo, detail: error.message });
        }
    }
    return snapshot;
}

const SOFIA_CLOCK = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Europe/Sofia', day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit',
    hourCycle: 'h23',
});

function sofiaParts(date) {
    return Object.fromEntries(SOFIA_CLOCK.formatToParts(date).map(({ type, value }) => [type, value]));
}

export function sofiaDateTime(date) {
    const { day, month, year, hour, minute } = sofiaParts(date);
    return `${day}.${month}.${year}, ${hour}:${minute}`;
}

export function sofiaDayTime(date) {
    const { day, month, hour, minute } = sofiaParts(date);
    return `${day}.${month}, ${hour}:${minute}`;
}

// The year is shown only when it differs from the message's own year.
function deploymentLine({ repo, ref, sha, deployedAt }, now) {
    const sameYear = sofiaParts(deployedAt).year === sofiaParts(now).year;
    const when = sameYear ? sofiaDayTime(deployedAt) : sofiaDateTime(deployedAt);
    return `- **${repo}**@\`${ref}\` · \`${sha}\` · ${when}`;
}

export function renderMessage(snapshot, now) {
    const lines = [`**Environment _${snapshot.env}_ — deployed projects** (as of ${sofiaDateTime(now)})`];
    lines.push(...snapshot.deployed.map((deployment) => deploymentLine(deployment, now)));
    if (snapshot.notDeployed.length > 0) {
        lines.push(`_Not deployed:_ ${snapshot.notDeployed.join(', ')}`);
    }
    if (snapshot.unreadable.length > 0) {
        lines.push(`_No data from GitHub:_ ${snapshot.unreadable.map(({ repo }) => repo).join(', ')}`);
    }
    return lines.join('\n');
}

function realGh(args) {
    const result = spawnSync('gh', args, { encoding: 'utf8', env: { ...process.env, GH_HOST } });
    return {
        status: result.status ?? 1,
        stdout: result.stdout ?? '',
        stderr: result.stderr ?? String(result.error ?? ''),
    };
}

export function main(argv, {
    gh = realGh, now = new Date(), print = console.log, warn = console.error, repos = REPOS,
} = {}) {
    const { env } = parseRequest(argv);
    const snapshot = collectSnapshot(env, gh, repos);
    snapshot.unreadable.forEach(({ detail }) => warn(detail));
    print(renderMessage(snapshot, now));
    return snapshot.unreadable.length > 0 ? 1 : 0;
}

function exitCodeOf(error) {
    if (error instanceof UsageError) {
        return 2;
    }
    return error instanceof CatalogError ? 3 : 1;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
    try {
        process.exit(main(process.argv.slice(2)));
    } catch (error) {
        console.error(error.message);
        process.exit(exitCodeOf(error));
    }
}
