import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const script = fileURLToPath(new URL('./render-agents.mjs', import.meta.url));
const AGENTS = ['ar-micronaut-writer', 'ar-micronaut-test-writer', 'ar-micronaut-reviewer', 'ar-lesson-reviewer'];

const claudeAgent = (name, { model = 'sonnet', tools = 'Read, Grep, Glob, Edit, Write, Bash', eol = '\n' } = {}) => [
    '---',
    `name: ${name}`,
    `description: "Reviews \\"${name}\\" work"`,
    `tools: ${tools}`,
    `model: ${model}`,
    '---',
    `Body of ${name}.`,
    '',
].join(eol);

// A temporary repository holding the four canonical Claude agents.
function repository(t, overrides = {}) {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'render-agents-'));
    t.after(() => fs.rmSync(root, { recursive: true, force: true }));
    assert.equal(spawnSync('git', ['init', '-q', root]).status, 0);
    fs.mkdirSync(path.join(root, '.claude/agents'), { recursive: true });
    for (const name of AGENTS) {
        fs.writeFileSync(path.join(root, '.claude/agents', `${name}.md`), overrides[name] ?? claudeAgent(name));
    }
    const render = (...args) => spawnSync(process.execPath, [script, ...args], { cwd: root, encoding: 'utf8' });
    const read = (file) => fs.readFileSync(path.join(root, file), 'utf8');
    return { root, render, read };
}

test('rendering writes the Codex config, Codex agents and Copilot agents', (t) => {
    const { render, read, root } = repository(t);
    const result = render();
    assert.equal(result.status, 0, result.stderr);
    assert.equal(result.stdout.trim().split('\n').length, 9);
    assert.match(result.stdout, /^rendered \.codex\/config\.toml$/m);
    const codex = read('.codex/agents/ar-micronaut-writer.toml');
    assert.match(codex, /^# do not edit: rendered from \.claude\/agents\/ar-micronaut-writer\.md$/m);
    assert.match(codex, /^model = "gpt-6-luna"$/m);
    assert.match(codex, /^model_reasoning_effort = "low"$/m);
    assert.match(codex, /^description = "Reviews \\"ar-micronaut-writer\\" work"$/m);
    assert.match(codex, /developer_instructions = '''\nThis host neither preloads the rulebooks[\s\S]*Body of ar-micronaut-writer\.\n'''\n$/);
    const copilot = read('.github/agents/ar-micronaut-writer.agent.md');
    assert.match(copilot, /^tools: \["read","grep","glob","edit","execute"\]$/m);
    assert.match(copilot, /^model: gpt-6-luna$/m);
    assert.match(copilot, /^reasoningEffort: low$/m);
    const config = read('.codex/config.toml');
    assert.match(config, /^default_subagent_model = "gpt-6-luna"$/m);
    for (const name of AGENTS) {
        assert.match(config, new RegExp(`^\\[agents\\.${name}\\]\\n.*\\nconfig_file = "agents/${name}\\.toml"$`, 'm'));
    }
    assert.equal(fs.existsSync(path.join(root, '.claude/agents/ar-micronaut-writer.md')), true);
});

test('a single-quoted description renders as plain text', (t) => {
    const name = 'ar-micronaut-writer';
    const agent = claudeAgent(name).replace(/^description: .*$/m, "description: 'Writes the user''s \"code\"'");
    const { render, read } = repository(t, { [name]: agent });
    assert.equal(render().status, 0);
    assert.match(read(`.codex/agents/${name}.toml`), /^description = "Writes the user's \\"code\\""$/m);
});

test('a second render changes nothing', (t) => {
    const { render } = repository(t);
    assert.equal(render().status, 0);
    const again = render();
    assert.equal(again.status, 0, again.stderr);
    assert.equal(again.stdout, '');
});

test('--check lists every missing adapter as drift and renders nothing', (t) => {
    const { render, root } = repository(t);
    const result = render('--check');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /^RENDER=DRIFT$/m);
    assert.equal(result.stdout.split('\n').filter((line) => line.startsWith('drift    ')).length, 9);
    assert.equal(fs.existsSync(path.join(root, '.codex')), false);
});

test('--check passes after a render and names only the adapter that was edited', (t) => {
    const { render, root } = repository(t);
    render();
    assert.equal(render('--check').stdout.trim(), 'RENDER=OK');
    fs.appendFileSync(path.join(root, '.github/agents/ar-lesson-reviewer.agent.md'), 'hand edit\n');
    const drift = render('--check');
    assert.equal(drift.status, 1);
    assert.equal(drift.stdout.trim(), 'RENDER=DRIFT\ndrift    .github/agents/ar-lesson-reviewer.agent.md');
    assert.equal(render().stdout, 'rendered .github/agents/ar-lesson-reviewer.agent.md\n');
    assert.equal(render('--check').status, 0);
});

test('an unknown model passes through and unknown tools are dropped without duplicates', (t) => {
    const { render, read } = repository(t, {
        'ar-micronaut-reviewer': claudeAgent('ar-micronaut-reviewer', { model: 'custom-model', tools: 'Read, WebFetch, Write, Edit' }),
        'ar-lesson-reviewer': claudeAgent('ar-lesson-reviewer', { model: 'opus', eol: '\r\n' }),
        'ar-micronaut-test-writer': claudeAgent('ar-micronaut-test-writer', { model: 'haiku', tools: '' }),
    });
    assert.equal(render().status, 0);
    assert.match(read('.codex/agents/ar-micronaut-reviewer.toml'), /^model = "custom-model"$/m);
    assert.match(read('.github/agents/ar-micronaut-reviewer.agent.md'), /^tools: \["read","edit"\]$/m);
    assert.match(read('.codex/agents/ar-lesson-reviewer.toml'), /^model = "gpt-6\.1-sol"$/m);
    assert.match(read('.codex/agents/ar-lesson-reviewer.toml'), /Body of ar-lesson-reviewer\.\n'''\n$/);
    assert.match(read('.github/agents/ar-micronaut-test-writer.agent.md'), /^tools: \[\]$/m);
    assert.match(read('.github/agents/ar-micronaut-test-writer.agent.md'), /^model: gpt-6-luna$/m);
});

test('an agent without a model or tools line renders empty values', (t) => {
    const bare = '---\nname: ar-micronaut-writer\n---\nOnly a body.\n';
    const { render, read } = repository(t, { 'ar-micronaut-writer': bare });
    assert.equal(render().status, 0);
    assert.match(read('.codex/agents/ar-micronaut-writer.toml'), /^description = ""$/m);
    assert.match(read('.codex/agents/ar-micronaut-writer.toml'), /^model = ""$/m);
    assert.match(read('.github/agents/ar-micronaut-writer.agent.md'), /^tools: \[\]$/m);
});

test('an agent file without frontmatter stops the render and writes nothing', (t) => {
    const { render, root } = repository(t, { 'ar-micronaut-writer': 'no frontmatter here\n' });
    const result = render();
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /no frontmatter in .*ar-micronaut-writer\.md/);
    assert.equal(fs.existsSync(path.join(root, '.codex')), false);
});

test('a body that holds a TOML literal delimiter is refused', (t) => {
    const hostile = claudeAgent('ar-micronaut-writer').replace('Body of', "Body with ''' inside, body of");
    const { render } = repository(t, { 'ar-micronaut-writer': hostile });
    const result = render();
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /ar-micronaut-writer: body contains ''' which cannot be embedded/);
});

test('outside a git checkout the render stops', (t) => {
    const bare = fs.mkdtempSync(path.join(os.tmpdir(), 'render-nogit-'));
    t.after(() => fs.rmSync(bare, { recursive: true, force: true }));
    const result = spawnSync(process.execPath, [script], { cwd: bare, encoding: 'utf8' });
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /run inside the repository/);
});
