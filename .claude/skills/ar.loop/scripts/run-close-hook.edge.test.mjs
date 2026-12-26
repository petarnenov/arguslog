import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import { adrDirs, closingGaps, stopReason } from './run-close-hook.mjs';

const script = fileURLToPath(new URL('./run-close-hook.mjs', import.meta.url));
const LOG = '2026-11-20-sample.md';
const LEDGER = `## Runs\n| 2026-11-20 | .claude/goal-runs/${LOG} | LOW |\n\n## Lessons\n`;

function runLog({ status = 'done', step = 10, report = 'Changed one file.', retro = 'No friction.',
    recurred = ['recurred: none'] } = {}) {
    return [`# sample ticket: none tier: LOW start: 2026-11-20T10:00Z status: ${status} step: ${step} loop: ar.loop@2026-11-20.1`,
        '## Tasks', '- [x] T1 · done', '## Evidence', 'LESSONS=OK', '## Report', report, '## Retro', retro, ...recurred, ''].join('\n');
}

function plainDir(t, prefix) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
    t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
    return dir;
}

function withoutProjectDir(env = {}) {
    const { CLAUDE_PROJECT_DIR: _inherited, ...inherited } = process.env;
    return { ...inherited, ...env };
}

function runHook(input, { env = {}, cwd = os.tmpdir() } = {}) {
    return spawnSync(process.execPath, [script], { input, encoding: 'utf8', cwd, env: withoutProjectDir(env) });
}

function gitProject(t) {
    const root = plainDir(t, 'close-edge-');
    assert.equal(spawnSync('git', ['init', '-q', root]).status, 0);
    fs.mkdirSync(path.join(root, '.claude/goal-runs'), { recursive: true });
    fs.mkdirSync(path.join(root, '.claude/skills/ar.loop'), { recursive: true });
    fs.writeFileSync(path.join(root, '.claude/skills/ar.loop/lessons.md'), LEDGER);
    fs.writeFileSync(path.join(root, '.gitignore'), '.claude/goal-runs/*.closehook\n');
    return root;
}

test('adrDirs returns nothing outside a git checkout', (t) => {
    assert.deepEqual(adrDirs(plainDir(t, 'close-nogit-')), []);
});

test('a finished log without any section reports every closing gap', () => {
    const gaps = closingGaps(LOG, '# x status: escalated step: 3\n', '');
    assert.equal(gaps.length, 6);
    assert.match(gaps.join('\n'), /step: 10/);
    assert.match(gaps.join('\n'), /## Report/);
    assert.match(gaps.join('\n'), /## Retro/);
    assert.match(gaps.join('\n'), /found 0/);
    assert.match(gaps.join('\n'), /## Runs/);
    assert.match(gaps.join('\n'), /LESSONS=OK\|FAIL/);
});

test('a retro that only holds the recurred marker has no retro text', () => {
    assert.deepEqual(closingGaps(LOG, runLog({ retro: '' }), LEDGER), ['`## Retro` has no retro text (step 10.1)']);
});

test('two recurred markers are reported as a count of two', () => {
    const gaps = closingGaps(LOG, runLog({ recurred: ['recurred: none', 'recurred: K1, K2'] }), LEDGER);
    assert.match(gaps.join('\n'), /found 2/);
});

test('a log without a status is never judged or blocked', () => {
    assert.deepEqual(closingGaps(LOG, '# no status here\n', ''), []);
    assert.equal(stopReason(`/r/${LOG}`, '# no status here\n', ''), null);
});

test('a ledger without a Runs section lacks the run row', () => {
    assert.match(closingGaps(LOG, runLog(), '## Lessons\n').join('\n'), /## Runs/);
});

test('the Stop hook ignores non-Stop events', (t) => {
    const root = gitProject(t);
    fs.writeFileSync(path.join(root, '.claude/goal-runs', LOG), runLog({ report: '' }));
    const out = runHook(JSON.stringify({ hook_event_name: 'PreToolUse' }), { env: { CLAUDE_PROJECT_DIR: root } });
    assert.equal(out.status, 0, out.stderr);
    assert.equal(out.stdout, '');
});

test('the Stop hook treats empty input as a Stop event', (t) => {
    const root = gitProject(t);
    fs.writeFileSync(path.join(root, '.claude/goal-runs', LOG), runLog({ report: '' }));
    const out = runHook('', { env: { CLAUDE_PROJECT_DIR: root } });
    assert.equal(out.status, 0, out.stderr);
    assert.equal(JSON.parse(out.stdout).decision, 'block');
});

test('the Stop hook stays silent without a goal-runs directory or a run log', (t) => {
    const bare = plainDir(t, 'close-bare-');
    const env = { CLAUDE_PROJECT_DIR: bare };
    assert.equal(runHook(JSON.stringify({ cwd: bare }), { env }).stdout, '');
    fs.mkdirSync(path.join(bare, '.claude/goal-runs'), { recursive: true });
    assert.equal(runHook(JSON.stringify({ cwd: bare }), { env }).stdout, '');
    fs.writeFileSync(path.join(bare, '.claude/goal-runs/notes.txt'), 'not a run log');
    const out = runHook(JSON.stringify({ cwd: bare }), { env });
    assert.equal(out.status, 0, out.stderr);
    assert.equal(out.stdout, '');
});

test('the Stop hook falls back to the payload cwd and works without git or a ledger', (t) => {
    const bare = plainDir(t, 'close-cwd-');
    fs.mkdirSync(path.join(bare, '.claude/goal-runs'), { recursive: true });
    fs.writeFileSync(path.join(bare, '.claude/goal-runs', LOG), runLog({ status: 'running', step: 5 }));
    const out = runHook(JSON.stringify({ hook_event_name: 'Stop', cwd: bare }));
    assert.equal(out.status, 0, out.stderr);
    assert.match(JSON.parse(out.stdout).reason, /still `status: running`/);
});

test('the Stop hook falls back to its own working directory without a payload cwd', (t) => {
    const bare = plainDir(t, 'close-proc-cwd-');
    const out = runHook('{}', { cwd: bare });
    assert.equal(out.status, 0, out.stderr);
    assert.equal(out.stdout, '');
});

test('the hook module does not run its hook when imported by another script', () => {
    const importer = `import(${JSON.stringify(script)}).then((m) => console.log(typeof m.stopReason))`;
    const out = spawnSync(process.execPath, ['--input-type=module', '-e', importer], { encoding: 'utf8', input: '' });
    assert.equal(out.stdout.trim(), 'function');
});

test('the newest recent run log is the one judged', (t) => {
    const root = gitProject(t);
    const older = path.join(root, '.claude/goal-runs', '2026-11-19-old.md');
    fs.writeFileSync(older, runLog({ report: '' }));
    const past = new Date(Date.now() - 60 * 60 * 1000);
    fs.utimesSync(older, past, past);
    fs.writeFileSync(path.join(root, '.claude/goal-runs', LOG), runLog({ status: 'running', step: 5 }));
    const out = runHook(JSON.stringify({ cwd: root }), { env: { CLAUDE_PROJECT_DIR: root } });
    assert.match(JSON.parse(out.stdout).reason, /still `status: running`/);
});
