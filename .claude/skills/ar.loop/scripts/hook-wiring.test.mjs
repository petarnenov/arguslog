import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const root = fileURLToPath(new URL('../../../../', import.meta.url));
const read = (file) => fs.readFileSync(path.join(root, file), 'utf8');
const NODE_MISSING = 'ar.loop hook not run: node is not on PATH';

const frontmatterCommands = (file) => [...read(file).split('\n---\n')[0].matchAll(/^ +command: '(.*)'$/gm)].map((m) => m[1]);
const jsonCommands = (file, key) => {
    const found = [];
    JSON.stringify(JSON.parse(read(file)), (name, value) => {
        if (name === key) found.push(value);
        return value;
    });
    return found;
};

const HOOK_SCRIPTS = ['g1-spec-review-hook.mjs', 'run-close-hook.mjs'];

function checkout(t, hookBody) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'hook-wiring-test-'));
    t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
    assert.equal(spawnSync('git', ['init', '-q', dir]).status, 0);
    if (hookBody !== undefined) {
        const scripts = path.join(dir, '.claude/skills/ar.loop/scripts');
        fs.mkdirSync(scripts, { recursive: true });
        for (const name of HOOK_SCRIPTS) fs.writeFileSync(path.join(scripts, name), hookBody);
    }
    return dir;
}

function binDir(t, tools) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'hook-wiring-bin-'));
    t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
    for (const [name, target] of Object.entries(tools)) fs.symlinkSync(target, path.join(dir, name));
    return dir;
}

const which = (tool) => spawnSync('sh', ['-c', `command -v ${tool}`], { encoding: 'utf8' }).stdout.trim();
const run = (command, projectDir, bin) => spawnSync('/bin/sh', ['-c', command], {
    cwd: projectDir, input: '{}', encoding: 'utf8', env: { PATH: bin, HOME: process.env.HOME ?? os.homedir(), CLAUDE_PROJECT_DIR: projectDir },
});

const skillCommands = () => frontmatterCommands('.claude/skills/ar.loop/SKILL.md');

const everyHookCommand = () => [
    ...skillCommands(),
    ...jsonCommands('.codex/hooks.json', 'command'),
    ...jsonCommands('.github/hooks/ar-loop.json', 'bash'),
];

test('every Claude skill hook reports a missing node instead of passing silently', () => {
    const commands = skillCommands();
    assert.equal(commands.length, 3);
    for (const command of commands) {
        assert.ok(command.includes(`{ echo "${NODE_MISSING}" >&2; exit 1; }`), command);
        assert.ok(!command.includes('! command -v node >/dev/null ||'), command);
    }
});

test('without node every Claude skill hook command exits 1 with the fixed line on stderr', (t) => {
    const bin = binDir(t, { git: which('git') });
    for (const command of skillCommands()) {
        const out = run(command, checkout(t, 'process.exit(0);\n'), bin);
        assert.equal(out.status, 1, command);
        assert.equal(out.stderr.trim(), NODE_MISSING, command);
        assert.equal(out.stdout, '', command);
    }
});

test('a checkout without the hook scripts lets every hook command pass silently', (t) => {
    const bin = binDir(t, { git: which('git') });
    for (const command of everyHookCommand()) {
        const out = run(command, checkout(t), bin);
        assert.equal(out.status, 0, command);
        assert.equal(out.stderr, '', command);
    }
});

test('with node every hook command runs its script with the payload, and a blocking exit code reaches the host', (t) => {
    const body = "let input = ''; process.stdin.on('data', (chunk) => { input += chunk; });\n"
        + "process.stdin.on('end', () => { console.error(input); process.exit(2); });\n";
    const bin = binDir(t, { git: which('git'), node: process.execPath });
    for (const command of everyHookCommand()) {
        const out = run(command, checkout(t, body), bin);
        assert.equal(out.status, 2, command);
        assert.equal(out.stderr.trim(), '{}', command);
    }
});
