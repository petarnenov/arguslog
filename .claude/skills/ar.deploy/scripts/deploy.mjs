#!/usr/bin/env node
// ar.deploy: plan, dispatch and watch QA deploys via GitHub Actions.
// Commands, arguments and exit codes are documented in ../SKILL.md.
import { spawnSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

export const ORG = 'petarnenov';
export const GH_HOST = 'github.com';

// Entry shape: { repo, workflow, envInput, inputs, aliases[, explicitOnly] }.
// TODO(target): empty while no QA namespace exists (SKILL.md).
export const PROJECTS = {};

// UAT and production have their own release process; only QA is allowed.
// TODO(target): confirm the QA namespace naming once environments exist.
const QA_NAMESPACE = /^qa[a-z]+\d*$/;

export class UsageError extends Error {}

export class CatalogError extends Error {}

export function requireCatalog(catalog) {
    if (Object.keys(catalog).length === 0) {
        throw new CatalogError('No deployable project is configured in PROJECTS (TODO(target)).');
    }
}

export function resolveProject(name, catalog = PROJECTS) {
    const wanted = name.trim().toLowerCase();
    const match = Object.entries(catalog).find(([key, project]) => key === wanted || project.aliases.includes(wanted));
    if (!match) {
        throw new UsageError(`Unknown project "${name}". Known: ${Object.keys(catalog).join(', ')}`);
    }
    return match[0];
}

export function parseRequest(argv, catalog = PROJECTS) {
    const request = { env: null, branch: null, projects: new Map(), overrides: [], runs: [], interval: 30 };
    for (let i = 0; i < argv.length; i += 1) {
        const flag = argv[i];
        const value = argv[i + 1];
        if (value === undefined || value.startsWith('--')) {
            throw new UsageError(`Missing value for ${flag}`);
        }
        i += 1;
        switch (flag) {
            case '--env': request.env = value; break;
            case '--branch': request.branch = value; break;
            case '--project': addProject(request, value, catalog); break;
            case '--set': request.overrides.push(parseOverride(value, catalog)); break;
            case '--run': request.runs.push(parseRun(value)); break;
            case '--interval': request.interval = Number(value); break;
            default: throw new UsageError(`Unknown option ${flag}`);
        }
    }
    return request;
}

function addProject(request, value, catalog) {
    const [name, branch] = splitOnce(value, '=');
    request.projects.set(resolveProject(name, catalog), branch || null);
}

function parseOverride(value, catalog) {
    const [target, inputValue] = splitOnce(value, '=');
    const [project, input] = splitOnce(target, '.');
    if (!input || inputValue === undefined) {
        throw new UsageError(`--set expects <project>.<INPUT>=<value>, got "${value}"`);
    }
    return { project: resolveProject(project, catalog), input, value: inputValue };
}

function parseRun(value) {
    const [repo, id] = splitOnce(value, ':');
    if (!repo || !/^\d+$/.test(id ?? '')) {
        throw new UsageError(`--run expects <repo>:<run-id>, got "${value}"`);
    }
    return { repo, id };
}

function splitOnce(text, separator) {
    const at = text.indexOf(separator);
    return at < 0 ? [text, undefined] : [text.slice(0, at), text.slice(at + 1)];
}

// One step per project: repository, workflow, branch and every -f input.
export function buildPlan(request, catalog = PROJECTS) {
    requireCatalog(catalog);
    if (!request.env || !QA_NAMESPACE.test(request.env)) {
        throw new UsageError(`--env must be a QA namespace (qa...), got "${request.env ?? ''}"`);
    }
    const selected = request.projects.size > 0
        ? [...request.projects.keys()]
        : Object.keys(catalog).filter((key) => !catalog[key].explicitOnly);
    if (request.projects.size === 0 && !request.branch) {
        throw new UsageError('Give --branch for every project, or --project <name>=<branch> for each project.');
    }
    const steps = selected.map((key) => planStep(catalog[key], key, request));
    for (const override of request.overrides) {
        const step = steps.find((candidate) => candidate.project === override.project);
        if (!step) {
            throw new UsageError(`--set targets ${override.project}, which is not part of this deploy`);
        }
        step.inputs[override.input] = override.value;
    }
    return { env: request.env, steps };
}

function planStep(project, key, request) {
    const ref = request.projects.get(key) || request.branch;
    if (!ref) {
        throw new UsageError(`No branch for ${key}: give --project ${key}=<branch> or a shared --branch`);
    }
    return {
        project: key,
        repo: project.repo,
        workflow: project.workflow,
        ref,
        inputs: { [project.envInput]: request.env, ...project.inputs },
    };
}

export function dispatchArgs(step) {
    const fields = Object.entries(step.inputs).flatMap(([key, value]) => ['-f', `${key}=${value}`]);
    return ['workflow', 'run', step.workflow, '--repo', `${ORG}/${step.repo}`, '--ref', step.ref, ...fields];
}

// Read-only: every branch must exist before any dispatch, so a typo never
// leaves a half-done deploy.
export function checkBranches(plan, gh) {
    const problems = [];
    for (const step of plan.steps) {
        const result = gh(['api', `repos/${ORG}/${step.repo}/branches/${encodeURIComponent(step.ref)}`, '--jq', '.name']);
        if (result.status !== 0) {
            problems.push(`${step.project}: branch "${step.ref}" not found in ${ORG}/${step.repo}`);
        }
    }
    return problems;
}

function dispatchedRunIds(step, gh) {
    const result = gh(['run', 'list', '--repo', `${ORG}/${step.repo}`, '--workflow', step.workflow,
        '--branch', step.ref, '--event', 'workflow_dispatch', '--limit', '20', '--json', 'databaseId',
        '--jq', '.[].databaseId']);
    return result.status === 0 ? result.stdout.split(/\s+/).filter(Boolean) : [];
}

// gh workflow run does not report the run it created, so the new run is the
// one absent before the dispatch.
export async function dispatchStep(step, gh, sleep, attempts = 36) {
    const before = new Set(dispatchedRunIds(step, gh));
    const result = gh(dispatchArgs(step));
    if (result.status !== 0) {
        return { ...step, status: 'dispatch-failed', error: result.stderr.trim() };
    }
    for (let attempt = 0; attempt < attempts; attempt += 1) {
        const created = dispatchedRunIds(step, gh).filter((id) => !before.has(id));
        if (created.length > 0) {
            const id = created.map(Number).sort((a, b) => b - a)[0];
            return { ...step, status: 'dispatched', id: String(id), url: runUrl(step.repo, id) };
        }
        await sleep(5);
    }
    return { ...step, status: 'run-not-found', error: 'Dispatched, but the new run did not appear within 3 minutes' };
}

export async function watchRuns(runs, gh, sleep, interval) {
    const results = [];
    for (const run of runs) {
        let view = viewRun(run, gh);
        while (view.status !== 'completed') {
            await sleep(interval);
            view = viewRun(run, gh);
        }
        results.push({ repo: run.repo, id: run.id, conclusion: view.conclusion, url: runUrl(run.repo, run.id) });
    }
    return results;
}

function viewRun(run, gh) {
    const result = gh(['run', 'view', run.id, '--repo', `${ORG}/${run.repo}`, '--json', 'status,conclusion']);
    if (result.status !== 0) {
        return { status: 'completed', conclusion: `unreadable: ${result.stderr.trim()}` };
    }
    return JSON.parse(result.stdout);
}

export function runUrl(repo, id) {
    return `https://${GH_HOST}/${ORG}/${repo}/actions/runs/${id}`;
}

function realGh(args) {
    const result = spawnSync('gh', args, { encoding: 'utf8', env: { ...process.env, GH_HOST } });
    return { status: result.status ?? 1, stdout: result.stdout ?? '', stderr: result.stderr ?? String(result.error ?? '') };
}

const realSleep = (seconds) => new Promise((resolve) => setTimeout(resolve, seconds * 1000));

export async function main(argv, { gh = realGh, sleep = realSleep, print = console.log, catalog = PROJECTS } = {}) {
    const [command, ...rest] = argv;
    if (command === 'plan' || command === 'apply') {
        requireCatalog(catalog);
    }
    const request = parseRequest(rest, catalog);
    if (command === 'watch') {
        if (request.runs.length === 0) {
            throw new UsageError('watch needs at least one --run <repo>:<run-id>');
        }
        const results = await watchRuns(request.runs, gh, sleep, request.interval);
        print(JSON.stringify({ results }, null, 2));
        return results.every((run) => run.conclusion === 'success') ? 0 : 1;
    }
    if (command !== 'plan' && command !== 'apply') {
        throw new UsageError('Command must be plan, apply or watch');
    }
    const plan = buildPlan(request, catalog);
    const problems = checkBranches(plan, gh);
    if (problems.length > 0 || command === 'plan') {
        const commands = plan.steps.map((step) => `gh ${dispatchArgs(step).map(quote).join(' ')}`);
        print(JSON.stringify({ ...plan, problems, commands }, null, 2));
        return problems.length > 0 ? 1 : 0;
    }
    const runs = [];
    for (const step of plan.steps) {
        runs.push(await dispatchStep(step, gh, sleep));
    }
    print(JSON.stringify({ env: plan.env, runs }, null, 2));
    return runs.every((run) => run.status === 'dispatched') ? 0 : 1;
}

function exitCodeOf(error) {
    if (error instanceof UsageError) {
        return 2;
    }
    return error instanceof CatalogError ? 3 : 1;
}

function quote(arg) {
    return /^[\w./:=@-]+$/.test(arg) ? arg : `'${arg.replace(/'/g, `'\\''`)}'`;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
    main(process.argv.slice(2)).then((code) => process.exit(code), (error) => {
        console.error(error.message);
        process.exit(exitCodeOf(error));
    });
}
