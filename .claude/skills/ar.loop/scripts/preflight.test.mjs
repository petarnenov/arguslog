import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const script = fileURLToPath(new URL('./preflight.mjs', import.meta.url));
const AGENTS = ['ar-spring-writer', 'ar-spring-test-writer', 'ar-spring-reviewer', 'ar-lesson-reviewer'];
const BOOKS = ['ar-spring-conventions', 'ar-spring-test-conventions'];
const SKILLS = ['ar.loop', 'ar.merge', 'ar.commit', 'ar.jira.comment', 'ar.jira.retro', 'ar.jira.estimate.hh',
    'ar.deploy', 'ar.deployed', 'ar.sync', 'ar.incremental.review'];
const SUPPORT_FILES = ['ar.loop/lessons.md', 'ar.loop/references/cost-controls.md', 'ar.loop/references/stack.md',
    'ar.deploy/scripts/deploy.mjs', 'ar.deploy/scripts/deploy.test.mjs', 'ar.deployed/scripts/deployed.mjs',
    'ar.deployed/scripts/deployed.test.mjs', 'ar.sync/scripts/sync-ar.mjs', 'ar.sync/scripts/sync-ar.test.mjs',
    'ar.sync/assets/lessons.template.md'];
const HOOK_FILES = ['.claude/hooks/path-guard.py', '.claude/skills/ar.loop/scripts/g1-spec-review-hook.mjs',
    '.claude/skills/ar.loop/scripts/run-close-hook.mjs'];
const HOST_FILES = ['AGENTS.md', '.codex/config.toml', '.codex/hooks.json', '.github/hooks/ar-loop.json',
    ...AGENTS.map((name) => `.codex/agents/${name}.toml`), ...AGENTS.map((name) => `.github/agents/${name}.agent.md`),
    ...[...BOOKS, ...SKILLS].map((name) => `.agents/skills/${name}/SKILL.md`)];
const GRADLE_FILES = ['build.gradle.kts'];
const PROJECT_DIRS = {
    'services/ingest': GRADLE_FILES, 'services/api': GRADLE_FILES, 'services/worker': GRADLE_FILES, 'java-sdk': GRADLE_FILES,
    lib: ['crypto-aes-gcm', 'plan-tier', 'r2-config', 'service-operations'].map((name) => `${name}/build.gradle.kts`),
    'apps/web': ['package.json', 'vite.config.ts'], 'apps/landing': ['package.json', 'vite.config.ts'],
    'apps/browser-extension': ['package.json', 'wxt.config.ts'], 'packages/mcp-server': ['package.json'],
    cli: ['package.json'], e2e: ['package.json', 'playwright.config.ts'], 'python-sdk': ['pyproject.toml', 'uv.lock'], infra: [],
};
const LEARN = '.claude/skills/ar.loop/scripts/learn.mjs';
const RENDERER = '.claude/skills/ar.loop/scripts/render-agents.mjs';
const PASSING_TEST = "import test from 'node:test';\ntest('stub', () => {});\n";
const CLOSED_LOG = [
    '# sample ticket: none tier: LOW start: 2026-11-20T10:00Z status: done step: 10 loop: ar.loop@2026-11-20.1',
    '## Tasks', '- [x] T1 done', '## Evidence', 'LESSONS=OK', '## Report', 'Changed one file.', '## Retro', 'No friction.',
    'recurred: none', '',
].join('\n');

// A complete temporary repository that preflight accepts everywhere.
function repository(t) {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'preflight-'));
    const home = fs.mkdtempSync(path.join(os.tmpdir(), 'preflight-home-'));
    const bin = fs.mkdtempSync(path.join(os.tmpdir(), 'preflight-bin-'));
    t.after(() => [root, home, bin].forEach((dir) => fs.rmSync(dir, { recursive: true, force: true })));
    assert.equal(spawnSync('git', ['init', '-q', root]).status, 0);
    const put = (file, text = 'fixture\n', mode = 0o644) => {
        fs.mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
        fs.writeFileSync(path.join(root, file), text);
        fs.chmodSync(path.join(root, file), mode);
    };
    const remove = (file) => fs.rmSync(path.join(root, file), { recursive: true, force: true });
    const read = (file) => fs.readFileSync(path.join(root, file), 'utf8');
    const tool = (name, body) => {
        fs.writeFileSync(path.join(bin, name), `#!/bin/sh\n${body}\n`);
        fs.chmodSync(path.join(bin, name), 0o755);
    };
    BOOKS.forEach((book) => put(`.claude/skills/${book}/SKILL.md`, 'RULEBOOK: ar-spring@2026-01-01.1\n'));
    SKILLS.forEach((skill) => put(`.claude/skills/${skill}/SKILL.md`, 'LOOP: 2026-11-20.1\n'));
    SUPPORT_FILES.forEach((file) => put(`.claude/skills/${file}`));
    AGENTS.forEach((agent) => put(`.claude/agents/${agent}.md`, `---\nname: ${agent}\nskills:\n${BOOKS.map((book) => `  - ${book}`).join('\n')}\nmodel: sonnet\n---\nbody\n`));
    [...HOOK_FILES, ...HOST_FILES].forEach((file) => put(file));
    put(LEARN, 'console.log("LESSONS=OK");\n');
    put(RENDERER, 'console.log("RENDER=OK");\n');
    put('.claude/skills/ar.loop/scripts/learn.test.mjs', PASSING_TEST);
    put('.claude/skills/ar.loop/scripts/run-close-hook.test.mjs', PASSING_TEST);
    put('.claude/skills/ar.loop/scripts/g1-spec-review-hook.test.mjs', PASSING_TEST);
    put('.claude/skills/ar.loop/scripts/hook-wiring.test.mjs', PASSING_TEST);
    put('.claude/skills/ar.loop/scripts/hook-matrix.test.mjs', PASSING_TEST);
    put('.claude/skills/ar.loop/scripts/g1-hosts.test.mjs', PASSING_TEST);
    ['pnpm-lock.yaml', 'pnpm-workspace.yaml', 'turbo.json', 'settings.gradle.kts'].forEach((file) => put(file));
    put('package.json', '{ "packageManager": "pnpm@10.2.0", "engines": { "node": ">=20" } }\n');
    put('gradle/libs.versions.toml', '[versions]\njava = "21"\n');
    put('gradlew', '#!/bin/sh\n', 0o755);
    for (const [dir, files] of Object.entries(PROJECT_DIRS)) {
        fs.mkdirSync(path.join(root, dir), { recursive: true });
        files.forEach((file) => put(`${dir}/${file}`));
    }
    tool('node', 'echo v22.1.0');
    tool('pnpm', 'echo 10.2.0');
    tool('java', 'echo \'openjdk version "21.0.1"\' >&2');
    const preflight = (args = [], { env = {}, cwd = root } = {}) => {
        // A nested `node --test` inside the runner would not report failures.
        const { LEARN_SCRIPT: _leak, NODE_TEST_CONTEXT: _context, ...inherited } = process.env;
        return spawnSync(process.execPath, [script, ...args], {
            cwd, encoding: 'utf8', env: { ...inherited, PATH: `${bin}:${process.env.PATH}`, HOME: home, ...env },
        });
    };
    return { root, home, put, remove, read, tool, preflight };
}

const firstLine = (result) => result.stdout.split('\n')[0];

test('a complete repository passes for every module on the claude host', (t) => {
    const { preflight } = repository(t);
    const result = preflight();
    assert.equal(result.status, 0, result.stdout + result.stderr);
    assert.equal(firstLine(result), 'PREFLIGHT=OK module=all host=claude');
    assert.match(result.stdout, /^TESTS=OK learn\.test\.mjs$/m);
    assert.match(result.stdout, /^TESTS=OK run-close-hook\.test\.mjs$/m);
});

test('a complete repository passes for the codex, copilot and all hosts', (t) => {
    const { preflight } = repository(t);
    for (const host of ['codex', 'copilot', 'all']) {
        const result = preflight(['--host', host, '--module', 'api']);
        assert.equal(result.status, 0, `${host}: ${result.stdout}`);
        assert.equal(firstLine(result), `PREFLIGHT=OK module=api host=${host}`);
    }
});

test('an unknown module or host prints the usage and exits with 2', (t) => {
    const { preflight } = repository(t);
    for (const args of [['--module', 'nope'], ['--host', 'vim']]) {
        const result = preflight(args);
        assert.equal(result.status, 2);
        assert.match(result.stderr, /usage: preflight\.mjs \[--module all\|ingest\|api\|.*python-sdk\|infra\] \[--host claude\|all\|codex\|copilot\]/);
        assert.equal(result.stdout, '');
    }
});

test('outside a git checkout the report is MISSING and names the checkout', (t) => {
    const bare = fs.mkdtempSync(path.join(os.tmpdir(), 'preflight-nogit-'));
    t.after(() => fs.rmSync(bare, { recursive: true, force: true }));
    const { preflight } = repository(t);
    const result = preflight([], { cwd: bare });
    assert.equal(result.status, 1);
    assert.equal(result.stdout, 'PREFLIGHT=MISSING module=all host=claude\nmissing  git checkout (run inside the repo)\n');
});

test('an empty repository lists the missing books, agents, hooks and project files', (t) => {
    const empty = fs.mkdtempSync(path.join(os.tmpdir(), 'preflight-empty-'));
    t.after(() => fs.rmSync(empty, { recursive: true, force: true }));
    assert.equal(spawnSync('git', ['init', '-q', empty]).status, 0);
    const { preflight } = repository(t);
    const result = preflight([], { cwd: empty });
    assert.equal(result.status, 1);
    assert.equal(firstLine(result), 'PREFLIGHT=MISSING module=all host=claude');
    for (const line of ['missing  .claude/skills/ar-spring-conventions/SKILL.md', 'missing  .claude/agents/ar-spring-writer.md',
        'missing  .claude/hooks/path-guard.py', 'missing  .claude/skills/ar.loop/scripts/learn.mjs',
        'missing  .claude/skills/ar.loop/scripts/learn.test.mjs', 'missing  package.json', 'missing  services/api/',
        'missing  infra/']) {
        assert.ok(result.stdout.includes(line + '\n'), line);
    }
});

test('a rulebook or skill without its version line is reported', (t) => {
    const { put, preflight } = repository(t);
    put('.claude/skills/ar-spring-conventions/SKILL.md', 'no version here\n');
    put('.claude/skills/ar.merge/SKILL.md', 'no version here either\n');
    const result = preflight();
    assert.equal(result.status, 1);
    assert.equal(firstLine(result), 'PREFLIGHT=MISSING module=all host=claude');
    assert.match(result.stdout, /^missing {2}RULEBOOK line in \.claude\/skills\/ar-spring-conventions\/SKILL\.md$/m);
    assert.match(result.stdout, /^missing {2}RULEBOOK\/LOOP\/SYNC version line in \.claude\/skills\/ar\.merge\/SKILL\.md$/m);
});

test('an agent without a skills list is stale and a skill it names must exist', (t) => {
    const { put, remove, preflight } = repository(t);
    put('.claude/agents/ar-spring-reviewer.md', '---\nname: ar-spring-reviewer\nmodel: sonnet\n---\nbody\n');
    put('.claude/agents/ar-spring-writer.md', '---\nname: ar-spring-writer\nskills:\n  - ar-spring-conventions\n  - ghost-book\nmodel: sonnet\n---\n');
    const result = preflight();
    assert.equal(result.status, 1);
    assert.match(result.stdout, /^missing {2}\.claude\/skills\/ghost-book\/SKILL\.md$/m);
    assert.match(result.stdout, /^stale {4}ar-spring-reviewer\.md has no skills: list \(rulebooks are not preloaded\)$/m);
    remove('.claude/agents/ar-spring-test-writer.md');
    assert.match(preflight().stdout, /^missing {2}\.claude\/agents\/ar-spring-test-writer\.md$/m);
});

test('a personal agent of the same name is reported as shadowing', (t) => {
    const { home, preflight } = repository(t);
    fs.mkdirSync(path.join(home, '.claude/agents'), { recursive: true });
    fs.writeFileSync(path.join(home, '.claude/agents/ar-spring-writer.md'), 'personal\n');
    const result = preflight();
    assert.equal(result.status, 1);
    assert.equal(firstLine(result), 'PREFLIGHT=STALE module=all host=claude');
    assert.match(result.stdout, /^stale {4}~\/\.claude\/agents\/ar-spring-writer\.md shadows the project agent; remove or align it$/m);
});

test('a failing lessons check is stale and quotes at most three error lines', (t) => {
    const { put, preflight } = repository(t);
    put(LEARN, 'console.log("LESSONS=FAIL");for (const n of [1, 2, 3, 4]) console.log(`error    problem ${n}`);process.exitCode = 1;\n');
    const result = preflight();
    assert.equal(result.status, 1);
    assert.match(result.stdout, /^stale {4}lessons ledger: error {4}problem 1; error {4}problem 2; error {4}problem 3$/m);
    assert.doesNotMatch(result.stdout, /problem 4/);
});

test('a failing lessons check without error lines falls back to its first line or a default', (t) => {
    const { put, preflight } = repository(t);
    put(LEARN, 'console.log("LESSONS=FAIL\\nmissing  ledger");process.exitCode = 1;\n');
    assert.match(preflight().stdout, /^stale {4}lessons ledger: LESSONS=FAIL$/m);
    put(LEARN, 'process.exitCode = 1;\n');
    assert.match(preflight().stdout, /^stale {4}lessons ledger: check failed$/m);
});

test('a failing loop regression test is stale with its first output lines', (t) => {
    const { put, preflight } = repository(t);
    put('.claude/skills/ar.loop/scripts/learn.test.mjs', "import test from 'node:test';\ntest('broken', () => { throw new Error('boom'); });\n");
    const result = preflight();
    assert.equal(result.status, 1);
    assert.match(result.stdout, /^stale {4}loop regression tests failed \(learn\.test\.mjs\): /m);
    assert.match(result.stdout, /^TESTS=OK run-close-hook\.test\.mjs$/m);
    assert.doesNotMatch(result.stdout, /TESTS=OK learn\.test\.mjs/);
});

test('the loop tests never inherit the LEARN_SCRIPT override of the caller', (t) => {
    const { put, preflight } = repository(t);
    put('.claude/skills/ar.loop/scripts/learn.test.mjs',
        "import test from 'node:test';\nimport assert from 'node:assert/strict';\n"
        + "test('no override', () => assert.equal(process.env.LEARN_SCRIPT, undefined));\n");
    const overridden = preflight(['--module', 'infra'], { env: { LEARN_SCRIPT: '/elsewhere/learn.mjs' } });
    assert.equal(overridden.status, 0, overridden.stdout);
});

test('a finished run of the closing-contract loop version must be closed', (t) => {
    const { put, preflight } = repository(t);
    put('.claude/skills/ar.loop/lessons.md', '## Runs\n| 2026-11-20 | .claude/goal-runs/closed.md | LOW |\n\n## Lessons\n');
    put('.claude/goal-runs/closed.md', CLOSED_LOG);
    assert.equal(preflight().status, 0);
    put('.claude/goal-runs/open.md', CLOSED_LOG.replace('## Report\nChanged one file.\n', '## Report\n'));
    const result = preflight();
    assert.equal(result.status, 1);
    assert.match(result.stdout, /^stale {4}run open\.md is not closed \(finish steps 9-10\): .*## Report.*; no row under `## Runs`/m);
    assert.doesNotMatch(result.stdout, /run closed\.md/);
});

test('run logs from an older loop, without a loop version, or without a ledger are not judged', (t) => {
    const { put, remove, preflight } = repository(t);
    const open = CLOSED_LOG.replace('## Report\nChanged one file.\n', '## Report\n');
    put('.claude/goal-runs/older.md', open.replace('ar.loop@2026-11-20.1', 'ar.loop@2026-11-01.1'));
    put('.claude/goal-runs/unversioned.md', open.replace('loop: ar.loop@2026-11-20.1', ''));
    put('.claude/goal-runs/notes.txt', open);
    assert.equal(preflight().status, 0);
    put('.claude/goal-runs/current.md', open);
    remove('.claude/skills/ar.loop/lessons.md');
    const result = preflight();
    assert.doesNotMatch(result.stdout, /is not closed/);
    assert.match(result.stdout, /^missing {2}\.claude\/skills\/ar\.loop\/lessons\.md$/m);
});

test('host files are required per host and not for claude', (t) => {
    const { remove, preflight } = repository(t);
    remove('.codex/config.toml');
    remove('.github/hooks/ar-loop.json');
    assert.equal(preflight(['--host', 'claude']).status, 0);
    const codex = preflight(['--host', 'codex']);
    assert.match(codex.stdout, /^missing {2}\.codex\/config\.toml$/m);
    assert.doesNotMatch(codex.stdout, /ar-loop\.json/);
    const copilot = preflight(['--host', 'copilot']);
    assert.match(copilot.stdout, /^missing {2}\.github\/hooks\/ar-loop\.json$/m);
    assert.doesNotMatch(copilot.stdout, /config\.toml/);
    const all = preflight(['--host', 'all']);
    assert.match(all.stdout, /config\.toml/);
    assert.match(all.stdout, /ar-loop\.json/);
});

test('rendered adapters that drift from the agents make a non-claude host stale', (t) => {
    const { put, preflight } = repository(t);
    put(RENDERER, 'console.log("RENDER=DRIFT\\ndrift    .codex/config.toml\\ndrift    .github/agents/x.agent.md");process.exitCode = 1;\n');
    assert.equal(preflight(['--host', 'claude']).status, 0);
    const result = preflight(['--host', 'codex']);
    assert.equal(result.status, 1);
    assert.match(result.stdout, /^stale {4}rendered agent adapters differ from \.claude\/agents \(run render-agents\.mjs\): drift {4}\.codex\/config\.toml, drift {4}\.github\/agents\/x\.agent\.md$/m);
});

test('the toolchain must match package.json and the Gradle version catalog', (t) => {
    const { root, tool, preflight } = repository(t);
    tool('node', 'echo v16.0.0');
    tool('pnpm', 'echo 8.1.0');
    tool('java', 'echo \'openjdk version "17.0.2"\' >&2');
    fs.chmodSync(path.join(root, 'gradlew'), 0o644);
    const result = preflight();
    assert.equal(result.status, 1);
    assert.match(result.stdout, /^stale {4}node 16 on PATH, project needs 20 \(nvm use\)$/m);
    assert.match(result.stdout, /^stale {4}pnpm 8 on PATH, project needs 10 \(corepack enable\)$/m);
    assert.match(result.stdout, /^stale {4}java 17 on PATH, project needs 21 \(make doctor\)$/m);
    assert.match(result.stdout, /^stale {4}\.\/gradlew is not executable \(chmod \+x gradlew\)$/m);
});

test('a tool that cannot run is missing from the PATH', (t) => {
    const { tool, preflight } = repository(t);
    tool('pnpm', 'exit 127');
    tool('java', 'exit 1');
    const result = preflight();
    assert.equal(firstLine(result), 'PREFLIGHT=MISSING module=all host=claude');
    assert.match(result.stdout, /^missing {2}pnpm on PATH \(project needs 10; corepack enable\)$/m);
    assert.match(result.stdout, /^missing {2}java on PATH \(project needs 21; make doctor\)$/m);
});

test('the toolchain check is skipped when a root file is missing', (t) => {
    const { remove, tool, preflight } = repository(t);
    remove('turbo.json');
    tool('pnpm', 'exit 127');
    const result = preflight();
    assert.match(result.stdout, /^missing {2}turbo\.json$/m);
    assert.doesNotMatch(result.stdout, /pnpm on PATH/);
});

test('a single module checks only its own directory and files', (t) => {
    const { remove, preflight } = repository(t);
    remove('services/api/build.gradle.kts');
    remove('apps/web');
    const all = preflight();
    assert.match(all.stdout, /^missing {2}services\/api\/build\.gradle\.kts$/m);
    assert.match(all.stdout, /^missing {2}apps\/web\/$/m);
    assert.equal(preflight(['--module', 'ingest']).status, 0);
    assert.equal(preflight(['--module', 'infra']).status, 0);
    const chat = preflight(['--module', 'web']);
    assert.equal(chat.status, 1);
    assert.match(chat.stdout, /^PREFLIGHT=MISSING module=web host=claude\n/);
    assert.doesNotMatch(chat.stdout, /services\/api/);
});
