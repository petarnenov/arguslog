import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const script = fileURLToPath(new URL('./g1-spec-review-hook.mjs', import.meta.url));

const header = ({ status = 'waiting-user', step = 4, start = '2026-11-20T10:00Z' } = {}) =>
    `# sample ticket: none tier: LOW start: ${start} status: ${status} step: ${step} loop: ar.loop@2026-11-20.1\n`;

// A temporary git checkout with run logs under .claude/goal-runs.
function checkout(t) {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'g1-hook-'));
    t.after(() => fs.rmSync(root, { recursive: true, force: true }));
    assert.equal(spawnSync('git', ['init', '-q', root]).status, 0);
    const log = (name, text) => {
        fs.mkdirSync(path.join(root, '.claude/goal-runs'), { recursive: true });
        fs.writeFileSync(path.join(root, '.claude/goal-runs', name), text);
        return path.join(root, '.claude/goal-runs', name);
    };
    const hook = (payload, { args = [], projectDir = root, cwd = os.tmpdir() } = {}) => {
        const { CLAUDE_PROJECT_DIR: _inherited, ...inherited } = process.env;
        const env = projectDir === null ? inherited : { ...inherited, CLAUDE_PROJECT_DIR: projectDir };
        const out = spawnSync(process.execPath, [script, ...args], {
            input: JSON.stringify(payload), encoding: 'utf8', env, cwd,
        });
        assert.equal(out.status, 0, out.stderr);
        return out.stdout ? JSON.parse(out.stdout) : null;
    };
    return { root, log, hook };
}

const claudeAsk = (question, toolName = 'AskUserQuestion') => ({
    hook_event_name: 'PreToolUse', tool_name: toolName, tool_input: question,
});

test('a G1 question is denied until the run log records the spec review', (t) => {
    const { log, hook } = checkout(t);
    const file = log('run.md', header({ status: 'running', step: 3 }));
    const denied = hook(claudeAsk({ questions: [{ header: 'G1', question: 'Approve the specs?' }] }));
    assert.equal(denied.hookSpecificOutput.hookEventName, 'PreToolUse');
    assert.equal(denied.hookSpecificOutput.permissionDecision, 'deny');
    assert.match(denied.hookSpecificOutput.permissionDecisionReason, /the proposed specs have not been reviewed yet/);
    assert.ok(denied.hookSpecificOutput.permissionDecisionReason.includes(file));
    fs.appendFileSync(file, '## Review\nG1-spec-review: PASS /reports/spec.md\n');
    assert.equal(hook(claudeAsk({ questions: [{ header: 'G1' }] })), null);
});

test('a recorded BLOCK verdict also opens the gate', (t) => {
    const { log, hook } = checkout(t);
    log('run.md', `${header()}G1-spec-review: BLOCK /reports/spec.md\n`);
    assert.equal(hook(claudeAsk({ header: 'g1' })), null);
});

test('questions that are not the G1 gate pass through', (t) => {
    const { log, hook } = checkout(t);
    log('run.md', header());
    assert.equal(hook(claudeAsk({ questions: [{ header: 'Scope' }] })), null);
    assert.equal(hook(claudeAsk({ questions: [] })), null);
    assert.equal(hook(claudeAsk({ header: 'Scope', message: 'G1 approval?' })), null);
    assert.equal(hook(claudeAsk({ header: 'G1' }, 'Bash')), null);
    assert.equal(hook({ hook_event_name: 'PreToolUse', tool_name: 'AskUserQuestion' }), null);
    assert.equal(hook({ hook_event_name: 'PostToolUse', tool_name: 'AskUserQuestion', tool_input: { header: 'G1' } }), null);
});

test('Codex user input requests with a G1 header are denied', (t) => {
    const { log, hook } = checkout(t);
    log('run.md', header());
    const denied = hook(claudeAsk({ questions: [{ header: 'G1' }] }, 'request_user_input'), { args: ['--host', 'codex'] });
    assert.equal(denied.hookSpecificOutput.permissionDecision, 'deny');
});

test('Copilot ask_user without a header is the gate when its text starts with G1', (t) => {
    const { log, hook } = checkout(t);
    log('run.md', header());
    const ask = (toolArgs) => ({ toolName: 'ask_user', toolArgs });
    const denied = hook(ask(JSON.stringify({ message: '  G1 - approve the specs?' })));
    assert.equal(denied.permissionDecision, 'deny');
    assert.match(denied.permissionDecisionReason, /G1-spec-review: PASS\|BLOCK/);
    assert.equal(denied.hookSpecificOutput, undefined);
    assert.equal(hook(ask({ question: 'G1 approval' })).permissionDecision, 'deny');
    assert.equal(hook(ask(JSON.stringify({ message: 'Which G1 stage?' }))), null);
    assert.equal(hook(ask('not json at all')), null);
});

test('the event and host flags override what the payload implies', (t) => {
    const { log, hook } = checkout(t);
    log('run.md', header());
    const payload = { toolName: 'ask_user', toolArgs: { message: 'G1?' } };
    assert.equal(hook(payload, { args: ['--event', 'Stop'] }).decision, 'block');
    assert.equal(hook(payload, { args: ['--host', 'claude'] }).hookSpecificOutput.permissionDecision, 'deny');
    assert.equal(hook(payload, { args: ['--event', 'PostToolUse'] }), null);
});

test('a turn ending at G1 is blocked twice, then released', (t) => {
    const { log, hook } = checkout(t);
    const file = log('run.md', header());
    const stop = { hook_event_name: 'Stop' };
    for (let i = 0; i < 2; i++) {
        const blocked = hook(stop);
        assert.equal(blocked.decision, 'block');
        assert.match(blocked.reason, /Record `G1-spec-review: PASS\|BLOCK <report path>` under ## Review in /);
    }
    assert.equal(hook(stop), null);
    assert.equal(fs.readFileSync(`${file}.g1hook`, 'utf8'), '2');
});

test('a Stop is not blocked outside the G1 wait or once the review is recorded', (t) => {
    const { log, hook } = checkout(t);
    const stop = { hook_event_name: 'Stop' };
    log('run.md', header({ status: 'running', step: 4 }));
    assert.equal(hook(stop), null);
    log('run.md', header({ step: 5 }));
    assert.equal(hook(stop), null);
    log('run.md', `${header()}G1-spec-review: PASS /r.md\n`);
    assert.equal(hook(stop), null);
});

test('an unreadable counter file counts as no blocks used', (t) => {
    const { log, hook } = checkout(t);
    const file = log('run.md', header());
    fs.writeFileSync(`${file}.g1hook`, 'garbage');
    assert.equal(hook({ hook_event_name: 'Stop' }).decision, 'block');
    assert.equal(fs.readFileSync(`${file}.g1hook`, 'utf8'), '1');
});

test('only the newest active run is judged and finished runs never gate', (t) => {
    const { log, hook } = checkout(t);
    log('older.md', header({ start: '2026-11-19T10:00Z' }));
    log('done.md', header({ status: 'done', step: 10, start: '2026-11-25T10:00Z' }));
    log('undated.md', '# sample status: running\n');
    log('notes.txt', header({ start: '2026-11-30T10:00Z' }));
    const ask = claudeAsk({ header: 'G1' });
    assert.equal(hook(ask).hookSpecificOutput.permissionDecision, 'deny');
    log('reviewed.md', `${header({ start: '2026-11-21T10:00Z' })}G1-spec-review: PASS /r.md\n`);
    assert.equal(hook(ask), null);
    log('latest.md', header({ start: '2026-11-22T10:00Z' }));
    assert.equal(hook(ask).hookSpecificOutput.permissionDecision, 'deny');
});

test('no run logs, or only finished ones, leave every question alone', (t) => {
    const { log, hook } = checkout(t);
    assert.equal(hook(claudeAsk({ header: 'G1' })), null);
    log('done.md', header({ status: 'escalated', step: 10 }));
    assert.equal(hook(claudeAsk({ header: 'G1' })), null);
});

test('the checkout root is found from the payload cwd or the process cwd', (t) => {
    const { root, log, hook } = checkout(t);
    log('run.md', header());
    const nested = path.join(root, 'services/api');
    fs.mkdirSync(nested, { recursive: true });
    const ask = claudeAsk({ header: 'G1' });
    assert.equal(hook({ ...ask, cwd: nested }, { projectDir: null }).hookSpecificOutput.permissionDecision, 'deny');
    assert.equal(hook(ask, { projectDir: null, cwd: nested }).hookSpecificOutput.permissionDecision, 'deny');
});

test('a project directory outside git is used as it is', (t) => {
    const plain = fs.mkdtempSync(path.join(os.tmpdir(), 'g1-hook-plain-'));
    t.after(() => fs.rmSync(plain, { recursive: true, force: true }));
    fs.mkdirSync(path.join(plain, '.claude/goal-runs'), { recursive: true });
    fs.writeFileSync(path.join(plain, '.claude/goal-runs/run.md'), header());
    const { hook } = checkout(t);
    const denied = hook(claudeAsk({ header: 'G1' }), { projectDir: plain });
    assert.equal(denied.hookSpecificOutput.permissionDecision, 'deny');
});
