// Report declared gate wiring. Verify hook trust in each live host.
import fs from 'node:fs';
import path from 'node:path';

export const HOSTS = ['claude', 'codex', 'copilot'];
const SKILL = '.claude/skills/ar.loop/SKILL.md';
const AGENTS = ['ar-micronaut-writer', 'ar-micronaut-test-writer', 'ar-micronaut-reviewer', 'ar-lesson-reviewer'];

// Each host lists required files and text. Null means no hook by design.
export const GATES = {
    'g1-spec-review': {
        claude: [[SKILL, 'g1-spec-review-hook.mjs']],
        codex: [['.codex/hooks.json', 'g1-spec-review-hook.mjs']],
        copilot: [['.github/hooks/ar-loop.json', 'g1-spec-review-hook.mjs']],
    },
    'run-close': {
        claude: [[SKILL, 'run-close-hook.mjs']],
        codex: [['.codex/hooks.json', 'run-close-hook.mjs']],
        copilot: [['.github/hooks/ar-loop.json', 'run-close-hook.mjs']],
    },
    adr: {
        claude: null,
        codex: null,
        copilot: null,
    },
    'path-guard': {
        claude: AGENTS.map((agent) => [`.claude/agents/${agent}.md`, 'path-guard.py']),
        codex: null,
        copilot: null,
    },
};

const contains = (root, file, text) => {
    const full = path.join(root, file);
    return fs.existsSync(full) && fs.statSync(full).isFile() && fs.readFileSync(full, 'utf8').includes(text);
};

// Report wiring and missing files for each gate and host.
export function hookMatrix(root) {
    return Object.entries(GATES).map(([gate, hosts]) => ({
        gate,
        cells: Object.fromEntries(HOSTS.map((host) => {
            if (hosts[host] === null) {
                return [host, { state: 'none', missing: [] }];
            }
            const missing = hosts[host].filter(([file, text]) => !contains(root, file, text)).map(([file]) => file);
            return [host, { state: missing.length ? 'missing' : 'wired', missing }];
        })),
    }));
}

// Print the overall status, gate matrix and missing requirements.
export function formatHookMatrix(matrix) {
    const ok = matrix.every(({ cells }) => HOSTS.every((host) => cells[host].state !== 'missing'));
    const row = (cols) => cols.map((col, index) => (index === 0 ? col.padEnd(16) : col.padEnd(9))).join('').trimEnd();
    const lines = [`HOOKS=${ok ? 'OK' : 'MISSING'}`, row(['gate', ...HOSTS])];
    for (const { gate, cells } of matrix) {
        lines.push(row([gate, ...HOSTS.map((host) => cells[host].state)]));
    }
    for (const { gate, cells } of matrix) {
        for (const host of HOSTS) {
            for (const file of cells[host].missing) {
                lines.push(`missing  ${gate} on ${host}: ${file}`);
            }
        }
    }
    return { ok, lines };
}
