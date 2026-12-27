#!/usr/bin/env node
// ar.loop pre-flight: agents, rulebooks, toolchain; usage in SKILL.md.
// First line PREFLIGHT=OK|MISSING|STALE; exit 0 only when OK.
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { hookMatrix, formatHookMatrix } from './hook-matrix.mjs';
import { closingGaps, requiresAdrReview } from './run-close-hook.mjs';

const AGENTS = ['ar-spring-writer', 'ar-spring-test-writer', 'ar-spring-reviewer', 'ar-lesson-reviewer'];
const BOOKS = ['ar-spring-conventions', 'ar-spring-test-conventions'];
const LOOP_FILES = ['ar.loop/SKILL.md', 'ar.loop/lessons.md', 'ar.loop/references/cost-controls.md',
    'ar.loop/references/stack.md', 'ar.merge/SKILL.md', 'ar.commit/SKILL.md',
    'ar.jira.comment/SKILL.md', 'ar.jira.retro/SKILL.md', 'ar.jira.estimate.hh/SKILL.md',
    'ar.deploy/SKILL.md', 'ar.deploy/scripts/deploy.mjs', 'ar.deploy/scripts/deploy.test.mjs',
    'ar.deployed/SKILL.md', 'ar.deployed/scripts/deployed.mjs', 'ar.deployed/scripts/deployed.test.mjs',
    'ar.sync/SKILL.md', 'ar.sync/scripts/sync-ar.mjs', 'ar.sync/scripts/sync-ar.test.mjs',
    'ar.sync/assets/lessons.template.md', 'ar.incremental.review/SKILL.md'];
const HOOK_FILES = ['.claude/hooks/path-guard.py', '.claude/skills/ar.loop/scripts/g1-spec-review-hook.mjs',
    '.claude/skills/ar.loop/scripts/run-close-hook.mjs'];
const RENDERER = '.claude/skills/ar.loop/scripts/render-agents.mjs';
const LEARN = '.claude/skills/ar.loop/scripts/learn.mjs';
const LOOP_TESTS = ['.claude/skills/ar.loop/scripts/learn.test.mjs', '.claude/skills/ar.loop/scripts/run-close-hook.test.mjs',
    '.claude/skills/ar.loop/scripts/g1-spec-review-hook.test.mjs',
    '.claude/skills/ar.loop/scripts/hook-wiring.test.mjs',
    '.claude/skills/ar.loop/scripts/hook-matrix.test.mjs',
    '.claude/skills/ar.loop/scripts/g1-hosts.test.mjs'];
const LEDGER = '.claude/skills/ar.loop/lessons.md';
const RUN_LOGS = '.claude/goal-runs';
// Runs from this loop version on carry the closing contract;
// older logs predate it and are not judged.
const CLOSING_CONTRACT_SINCE = '2026-11-20.1';
// Files each non-Claude host needs; rendered adapters are drift-checked.
const HOST_FILES = {
    codex: ['AGENTS.md', '.codex/config.toml', '.codex/hooks.json', ...AGENTS.map((a) => `.codex/agents/${a}.toml`),
        ...BOOKS.map((b) => `.agents/skills/${b}/SKILL.md`), '.agents/skills/ar.loop/SKILL.md',
        '.agents/skills/ar.merge/SKILL.md', '.agents/skills/ar.commit/SKILL.md', '.agents/skills/ar.jira.comment/SKILL.md',
        '.agents/skills/ar.jira.retro/SKILL.md', '.agents/skills/ar.jira.estimate.hh/SKILL.md', '.agents/skills/ar.deploy/SKILL.md',
        '.agents/skills/ar.deployed/SKILL.md', '.agents/skills/ar.sync/SKILL.md',
        '.agents/skills/ar.incremental.review/SKILL.md'],
    copilot: ['AGENTS.md', '.github/hooks/ar-loop.json', ...AGENTS.map((a) => `.github/agents/${a}.agent.md`)],
};
const GRADLE_FILES = ['build.gradle.kts'];
const PROJECTS = {
    ingest: { dir: 'services/ingest', files: GRADLE_FILES },
    api: { dir: 'services/api', files: GRADLE_FILES },
    worker: { dir: 'services/worker', files: GRADLE_FILES },
    'java-sdk': { dir: 'java-sdk', files: GRADLE_FILES },
    lib: {
        dir: 'lib',
        files: ['crypto-aes-gcm', 'plan-tier', 'r2-config', 'service-operations'].map((name) => `${name}/build.gradle.kts`),
    },
    web: { dir: 'apps/web', files: ['package.json', 'vite.config.ts'] },
    landing: { dir: 'apps/landing', files: ['package.json', 'vite.config.ts'] },
    'browser-extension': { dir: 'apps/browser-extension', files: ['package.json', 'wxt.config.ts'] },
    packages: { dir: 'packages', files: [] },
    'mcp-server': { dir: 'packages/mcp-server', files: ['package.json'] },
    cli: { dir: 'cli', files: ['package.json'] },
    e2e: { dir: 'e2e', files: ['package.json', 'playwright.config.ts'] },
    'python-sdk': { dir: 'python-sdk', files: ['pyproject.toml', 'uv.lock'] },
    infra: { dir: 'infra', files: [] },
};
const VERSION_CATALOG = 'gradle/libs.versions.toml';
const ROOT_FILES = ['package.json', 'pnpm-lock.yaml', 'pnpm-workspace.yaml', 'turbo.json', 'settings.gradle.kts',
    VERSION_CATALOG, 'gradlew'];
const VERSION_LINE = /^(?:RULEBOOK|LOOP|SYNC): (\S+)$/m;
const REQUIRED_NODE_MAJOR = 18;
const MAJOR = /(\d+)/;

const isFile = (file) => fs.existsSync(file) && fs.statSync(file).isFile();
const isDir = (dir) => fs.existsSync(dir) && fs.statSync(dir).isDirectory();
const majorOf = (text) => Number((String(text).match(MAJOR) || [])[1]);
const versionOf = (file) => (fs.readFileSync(file, 'utf8').match(VERSION_LINE) || [])[1] ?? null;

// The `skills:` list of a Claude agent's frontmatter.
function frontmatterSkills(agentFile) {
    const skills = [];
    let inList = false;
    for (const line of fs.readFileSync(agentFile, 'utf8').split('---')[1].split(/\r?\n/)) {
        if (line.startsWith('skills:')) {
            inList = true;
        } else if (inList && line.trimStart().startsWith('- ')) {
            skills.push(line.split('- ')[1].trim());
        } else {
            inList = false;
        }
    }
    return skills;
}

class Report {
    constructor(root) {
        this.root = root;
        this.missing = [];
        this.stale = [];
        this.checks = [];
    }

    require(file) {
        if (isFile(file)) {
            return true;
        }
        this.missing.push('missing  ' + path.relative(this.root, file));
        return false;
    }
}

function checkBooks(root, report) {
    for (const book of BOOKS) {
        const file = path.join(root, '.claude/skills', book, 'SKILL.md');
        if (report.require(file) && versionOf(file) === null) {
            report.missing.push('missing  RULEBOOK line in ' + path.relative(root, file));
        }
    }
    for (const name of LOOP_FILES) {
        const file = path.join(root, '.claude/skills', name);
        if (report.require(file) && name.endsWith('SKILL.md') && versionOf(file) === null) {
            report.missing.push('missing  RULEBOOK/LOOP/SYNC version line in ' + path.relative(root, file));
        }
    }
}

function checkAgents(root, report) {
    for (const agent of AGENTS) {
        const agentFile = path.join(root, '.claude/agents', agent + '.md');
        if (!report.require(agentFile)) {
            continue;
        }
        const skills = frontmatterSkills(agentFile);
        if (!skills.length) {
            report.stale.push(`stale    ${agent}.md has no skills: list (rulebooks are not preloaded)`);
        }
        for (const skill of skills) {
            report.require(path.join(root, '.claude/skills', skill, 'SKILL.md'));
        }
    }
    HOOK_FILES.forEach((file) => report.require(path.join(root, file)));
}

// A personal agent of the same name would shadow the project one.
function checkShadowing(report) {
    const home = process.env.HOME || '';
    for (const agent of AGENTS) {
        const personal = path.join(home, '.claude/agents', agent + '.md');
        if (isFile(personal)) {
            report.stale.push(`stale    ~/.claude/agents/${agent}.md shadows the project agent; remove or align it`);
        }
    }
}

// Host hooks need a supported Node executable on PATH.
function checkNode(report) {
    const major = Number((process.versions.node.match(/^(\d+)/) || [])[1]);
    if (major < REQUIRED_NODE_MAJOR) {
        report.stale.push(`stale    node ${process.versions.node} on PATH; the G1 hook needs node >= ${REQUIRED_NODE_MAJOR}`);
    }
}

// Major version a tool prints for `<command> <args>`; null when it cannot run.
function toolMajor(command, args) {
    const run = spawnSync(command, args, { encoding: 'utf8', timeout: 30000 });
    return run.status === 0 ? majorOf(run.stdout + run.stderr) : null;
}

function requireMajor(report, tool, actual, wanted, hint) {
    if (actual === null) {
        report.missing.push(`missing  ${tool} on PATH (project needs ${wanted}; ${hint})`);
    } else if (actual < wanted) {
        report.stale.push(`stale    ${tool} ${actual} on PATH, project needs ${wanted} (${hint})`);
    }
}

// Wanted versions: package.json and the Gradle version catalog.
function checkToolchain(root, report) {
    if (!ROOT_FILES.every((name) => report.require(path.join(root, name)))) {
        return;
    }
    const read = (name) => fs.readFileSync(path.join(root, name), 'utf8');
    const node = (read('package.json').match(/"node":\s*"[^\d"]*(\d+)/) || [])[1];
    const pnpm = (read('package.json').match(/"packageManager":\s*"pnpm@(\d+)/) || [])[1];
    const java = (read(VERSION_CATALOG).match(/^java = "(\d+)/m) || [])[1];
    requireMajor(report, 'node', toolMajor('node', ['--version']), Number(node), 'nvm use');
    requireMajor(report, 'pnpm', toolMajor('pnpm', ['--version']), Number(pnpm), 'corepack enable');
    requireMajor(report, 'java', toolMajor('java', ['-version']), Number(java), 'make doctor');
    try {
        fs.accessSync(path.join(root, 'gradlew'), fs.constants.X_OK);
    } catch {
        report.stale.push('stale    ./gradlew is not executable (chmod +x gradlew)');
    }
}

function checkProjects(root, projects, report) {
    for (const { dir, files } of projects) {
        if (!isDir(path.join(root, dir))) {
            report.missing.push('missing  ' + dir + '/');
            continue;
        }
        files.forEach((name) => report.require(path.join(root, dir, name)));
    }
}

// The ledger must match the books and run logs, or learning stops.
function checkLessons(root, report) {
    const script = path.join(root, LEARN);
    if (!report.require(script)) {
        return;
    }
    const run = spawnSync(process.execPath, [script, 'check'], { encoding: 'utf8', cwd: root });
    const text = (run.stdout || run.stderr || '').trim();
    if (run.status !== 0) {
        const problems = text.split('\n').filter((line) => line.startsWith('error')).slice(0, 3);
        report.stale.push('stale    lessons ledger: ' + (problems.join('; ') || text.split('\n')[0] || 'check failed'));
    }
}

// Runs on every host; the tests use temporary repositories only.
// Never inherit the test-only LEARN_SCRIPT override from the caller.
function checkLoopTests(root, report) {
    const env = { ...process.env };
    delete env.LEARN_SCRIPT;
    for (const test of LOOP_TESTS.map((file) => path.join(root, file))) {
        if (!report.require(test)) continue;
        const result = spawnSync(process.execPath, ['--test', test], {
            cwd: root, encoding: 'utf8', env, timeout: 60000,
        });
        if (result.status !== 0) {
            const detail = (result.stderr || result.stdout || result.error?.message || 'test process failed').trim();
            report.stale.push(`stale    loop regression tests failed (${path.basename(test)}): `
                + detail.split('\n').slice(0, 3).join(' '));
        } else {
            report.checks.push(`TESTS=OK ${path.basename(test)}`);
        }
    }
}

const loopVersion = (header) => (header.match(/\bloop: ar\.loop@(\S+)/) || [])[1];
const atLeast = (version, since) => version.localeCompare(since, 'en', { numeric: true }) >= 0;

// A finished run without its closing steps is unfinished work; this
// catches it on every host, including Copilot, which has no Stop hook.
function checkRunClosing(root, report) {
    const dir = path.join(root, RUN_LOGS);
    const ledgerFile = path.join(root, LEDGER);
    if (!fs.existsSync(dir) || !isFile(ledgerFile)) return;
    const ledger = fs.readFileSync(ledgerFile, 'utf8');
    for (const name of fs.readdirSync(dir).filter((file) => file.endsWith('.md')).sort()) {
        const text = fs.readFileSync(path.join(dir, name), 'utf8');
        const version = loopVersion(text.split('\n', 1)[0]);
        if (!version || !atLeast(version, CLOSING_CONTRACT_SINCE)) continue;
        const gaps = closingGaps(name, text, ledger, { adrRequired: requiresAdrReview(root, text) });
        if (gaps.length) {
            report.stale.push(`stale    run ${name} is not closed (finish steps 9-10): ${gaps.join('; ')}`);
        }
    }
}

function checkHosts(root, host, report) {
    const hosts = host === 'all' ? Object.keys(HOST_FILES) : host === 'claude' ? [] : [host];
    for (const name of hosts) {
        HOST_FILES[name].forEach((file) => report.require(path.join(root, file)));
    }
    if (!hosts.length) {
        return;
    }
    const render = spawnSync(process.execPath, [path.join(root, RENDERER), '--check'], { encoding: 'utf8' });
    if (render.status !== 0) {
        report.stale.push('stale    rendered agent adapters differ from .claude/agents (run render-agents.mjs): '
            + (render.stdout || render.stderr).trim().split('\n').slice(1).join(', '));
    }
}

function main() {
    const { values: args } = parseArgs({
        options: { hooks: { type: 'boolean', default: false }, module: { type: 'string', default: 'all' }, host: { type: 'string', default: 'claude' } },
    });
    const known = ['all', ...Object.keys(PROJECTS)];
    const knownHosts = ['claude', 'all', ...Object.keys(HOST_FILES)];
    if (!known.includes(args.module) || !knownHosts.includes(args.host)) {
        console.error('usage: preflight.mjs [--module ' + known.join('|') + '] [--host ' + knownHosts.join('|') + ']');
        return 2;
    }
    const heading = `module=${args.module} host=${args.host}`;
    const top = spawnSync('git', ['rev-parse', '--show-toplevel'], { encoding: 'utf8' });
    if (top.status !== 0) {
        console.log(`PREFLIGHT=MISSING ${heading}\nmissing  git checkout (run inside the repo)`);
        return 1;
    }
    const root = top.stdout.trim();
    if (args.hooks) {
        const { ok, lines } = formatHookMatrix(hookMatrix(root));
        lines.forEach((line) => console.log(line));
        return ok ? 0 : 1;
    }
    const projects = args.module === 'all' ? Object.values(PROJECTS) : [PROJECTS[args.module]];
    const report = new Report(root);
    checkBooks(root, report);
    checkAgents(root, report);
    checkLessons(root, report);
    checkLoopTests(root, report);
    checkRunClosing(root, report);
    checkShadowing(report);
    checkNode(report);
    checkHosts(root, args.host, report);
    checkToolchain(root, report);
    checkProjects(root, projects, report);
    const status = report.missing.length ? 'MISSING' : report.stale.length ? 'STALE' : 'OK';
    console.log(`PREFLIGHT=${status} ${heading}`);
    [...report.missing, ...report.stale, ...report.checks].forEach((line) => console.log(line));
    return status === 'OK' ? 0 : 1;
}

process.exitCode = main();
