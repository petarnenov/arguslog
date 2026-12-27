#!/usr/bin/env node
// Renders .codex/agents, .codex/config.toml and .github/agents from
// .claude/agents (see references/hosts.md); --check lists drift only.
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const AGENTS = ['ar-micronaut-writer', 'ar-micronaut-test-writer', 'ar-micronaut-reviewer', 'ar-lesson-reviewer'];
// Claude model alias to the model id the other hosts run on this team.
const MODEL = { sonnet: 'gpt-6-luna', opus: 'gpt-6.1-sol', haiku: 'gpt-6-luna' };
const REASONING_EFFORT = 'low';
// Claude tool → Copilot CLI tool group (docs: read, grep, glob, edit, execute).
const COPILOT_TOOL = { Read: 'read', Grep: 'grep', Glob: 'glob', Edit: 'edit', Write: 'edit', Bash: 'execute' };
const GENERATED = 'do not edit: rendered from .claude/agents/%s.md';
const HOST_NOTE = 'This host neither preloads the rulebooks nor runs the Claude path-guard hook: read the books named below '
    + 'when their `RULEBOOK:` lines are not in your context, and treat the file boundary and allowed commands as binding '
    + 'even though nothing enforces them.';

function repoRoot() {
    const top = spawnSync('git', ['rev-parse', '--show-toplevel'], { encoding: 'utf8' });
    if (top.status !== 0) {
        throw new Error('run inside the repository');
    }
    return top.stdout.trim();
}

function parseClaudeAgent(file) {
    const text = fs.readFileSync(file, 'utf8');
    const match = text.match(/^---\r?\n([\s\S]*?)\r?\n---\r?\n([\s\S]*)$/);
    if (!match) {
        throw new Error(`no frontmatter in ${file}`);
    }
    const [, frontmatter, body] = match;
    const scalar = (key) => (frontmatter.match(new RegExp(`^${key}: (.*)$`, 'm')) || [])[1]?.trim() ?? '';
    const unquote = (value) => value.startsWith("'")
        ? value.replace(/^'([\s\S]*)'$/, '$1').replace(/''/g, "'")
        : value.replace(/^"([\s\S]*)"$/, '$1').replace(/\\"/g, '"');
    return {
        name: scalar('name'),
        description: unquote(scalar('description')),
        tools: scalar('tools').split(',').map((t) => t.trim()).filter(Boolean),
        model: scalar('model'),
        body: body.trim() + '\n',
    };
}

function withHostNote(body) {
    return HOST_NOTE + '\n\n' + body;
}

function tomlString(value) {
    return JSON.stringify(value);
}

function renderCodex(agent) {
    if (agent.body.includes("'''")) {
        throw new Error(`${agent.name}: body contains ''' which cannot be embedded in a TOML literal string`);
    }
    return [
        `# ${GENERATED.replace('%s', agent.name)}`,
        `name = ${tomlString(agent.name)}`,
        `description = ${tomlString(agent.description)}`,
        `model = ${tomlString(MODEL[agent.model] ?? agent.model)}`,
        `model_reasoning_effort = ${tomlString(REASONING_EFFORT)}`,
        `developer_instructions = '''`,
        withHostNote(agent.body) + `'''`,
        '',
    ].join('\n');
}

function renderCopilot(agent) {
    const tools = [...new Set(agent.tools.map((t) => COPILOT_TOOL[t]).filter(Boolean))];
    return [
        '---',
        `# ${GENERATED.replace('%s', agent.name)}`,
        `name: ${agent.name}`,
        `description: ${JSON.stringify(agent.description)}`,
        `tools: ${JSON.stringify(tools)}`,
        `model: ${MODEL[agent.model] ?? agent.model}`,
        `reasoningEffort: ${REASONING_EFFORT}`,
        '---',
        '',
        withHostNote(agent.body),
    ].join('\n');
}

function renderCodexConfig(agents) {
    const registrations = agents.map((agent) => [
        `[agents.${agent.name}]`,
        `description = ${tomlString(agent.description)}`,
        `config_file = ${tomlString('agents/' + agent.name + '.toml')}`,
    ].join('\n'));
    return [
        `# ${GENERATED.replace('%s', '{agents}')}`,
        '# Project layer for Codex CLI; loads once this checkout is a trusted project.',
        `model_reasoning_effort = ${tomlString(REASONING_EFFORT)}`,
        '',
        '[agents]',
        `default_subagent_model = ${tomlString(MODEL.sonnet)}`,
        `default_subagent_reasoning_effort = ${tomlString(REASONING_EFFORT)}`,
        '',
        ...registrations.map((r) => r + '\n'),
    ].join('\n');
}

function main() {
    const check = process.argv.includes('--check');
    const root = repoRoot();
    const drift = [];
    const agents = AGENTS.map((name) => parseClaudeAgent(path.join(root, '.claude/agents', name + '.md')));
    const outputs = { [path.join(root, '.codex/config.toml')]: renderCodexConfig(agents) };
    for (const agent of agents) {
        outputs[path.join(root, '.codex/agents', agent.name + '.toml')] = renderCodex(agent);
        outputs[path.join(root, '.github/agents', agent.name + '.agent.md')] = renderCopilot(agent);
    }
    {
        for (const [file, content] of Object.entries(outputs)) {
            const current = fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : null;
            if (current === content) {
                continue;
            }
            if (check) {
                drift.push(path.relative(root, file));
            } else {
                fs.mkdirSync(path.dirname(file), { recursive: true });
                fs.writeFileSync(file, content);
                console.log('rendered ' + path.relative(root, file));
            }
        }
    }
    if (check) {
        console.log(drift.length ? 'RENDER=DRIFT\n' + drift.map((f) => 'drift    ' + f).join('\n') : 'RENDER=OK');
        return drift.length ? 1 : 0;
    }
    return 0;
}

process.exitCode = main();
