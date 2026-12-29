#!/usr/bin/env node
// ar.loop Stop hook: a finished run log keeps the turn open until its
// closing steps (SKILL.md, closing contract) are done; at most 3 blocks.
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { lessonDecisionGaps } from './lesson-decisions.mjs';

const MAX_STOP_BLOCKS = 3;
const RECENT_MS = 2 * 60 * 60 * 1000;
const FINAL_STATUSES = new Set(['done', 'escalated', 'stopped']);
const STATUS = /\bstatus: ([a-z-]+)/;
const LESSONS_EVIDENCE = /\bLESSONS=(?:OK|FAIL)\b/;
const LOOP_VERSION = /\bloop: ar\.loop@(\d{4}-\d{2}-\d{2})\.(\d+)/;
const G2_GATE_FROM = { date: '2026-12-20', minor: 1 };
const LESSON_DECISIONS_FROM = { date: '2026-12-29', minor: 1 };
const G2_GATE_LINE = /^\s*-?\s*G2: (?:approved|authorized)\b/m;
const OPEN_TASK = /^- \[ \] T\d+\b/m;
const ADR_VERDICT = /^ADR-review: (PASS|BLOCK)\b/gm;
const CODE_WRITER = 'ar-micronaut-writer';
const LISTED_DIRTY_PATHS = 5;

// Tracked `adr` directories (any case), sorted.
export function adrDirs(root) {
    const pathspecs = [':(icase)adr/**', ':(icase)**/adr/**'];
    const listed = spawnSync('git', ['-C', root, 'ls-files', '-z', '--', ...pathspecs], { encoding: 'utf8' });
    if (listed.status !== 0) {
        return [];
    }
    return [...new Set(listed.stdout.split('\0').filter(Boolean).map(adrDirOf))].sort();
}

function adrDirOf(file) {
    const parts = file.split('/');
    return parts.slice(0, parts.findIndex((part) => part.toLowerCase() === 'adr') + 1).join('/');
}

// Return null for missing sections. Keep gaps around hidden examples.
// An approval must occupy three consecutive lines.
export function visibleLines(text) {
    let fence = null;
    let comment = false;
    return text.split(/\r?\n/).map(line => {
        const delimiter = line.match(/^\s*(`{3,}|~{3,})(.*)$/);
        if (fence) {
            if (delimiter && delimiter[1][0] === fence[0] && delimiter[1].length >= fence.length
                && !delimiter[2].trim()) fence = null;
            return '';
        }
        if (!comment && delimiter) {
            fence = delimiter[1];
            return '';
        }
        // Another block may open on the same line.
        let cursor = 0;
        const hidden = comment || line.includes('<!--');
        while (cursor < line.length) {
            const token = comment ? '-->' : '<!--';
            const index = line.indexOf(token, cursor);
            if (index < 0) break;
            comment = !comment;
            cursor = index + token.length;
        }
        return hidden ? '' : line;
    });
}

// Stop, preflight and learning share marker parsing.
export function lessonSections(lines) {
    const evidence = [];
    const retro = [];
    const markers = [];
    let evidenceSections = 0;
    let retroSections = 0;
    let section = null;
    let markerSection = null;
    for (const line of lines) {
        if (/^#{1,2}\s/.test(line)) {
            section = line.trimEnd();
            if (section === '## Evidence') evidenceSections++;
            if (section === '## Retro') retroSections++;
        } else if (section === '## Evidence') {
            evidence.push(line);
        } else if (section === '## Retro' && line.trim()) {
            retro.push(line);
        }
        if (/^\s*recurred\s*:/.test(line)) {
            markerSection = section;
            markers.push(line.match(/^recurred: (none|K\d{2}(?:,\s*K\d{2})*)\s*$/)?.[1] ?? null);
        }
    }
    const inRetro = retroSections === 1 && markerSection === '## Retro';
    return {
        evidence: evidenceSections === 1 ? evidence : [],
        retro,
        markers: markers.length,
        // Only validation accepts historical logs without a Retro.
        recurred: markers.length === 1 && (section === null || inRetro) ? markers[0] : null,
    };
}

function sectionLines(text, name) {
    const lines = text.split('\n');
    const start = lines.findIndex((line) => line.trim() === `## ${name}`);
    if (start === -1) {
        return null;
    }
    const end = lines.findIndex((line, index) => index > start && line.startsWith('## '));
    return lines.slice(start + 1, end === -1 ? lines.length : end).filter((line) => line.trim() !== '');
}

const runsSection = (ledger) => (sectionLines(ledger, 'Runs') ?? []).join('\n');

// A final ADR review is due when ADRs are tracked and a code writer ran.
export function requiresAdrReview(root, text) {
    return (sectionLines(text, 'Delegations') ?? []).join('\n').includes(CODE_WRITER) && adrDirs(root).length > 0;
}

const NAME_CHAR = '[\\p{L}\\p{N}_.-]';

// Allow a trailing sentence period after the full run-log name.
export const mentionsLogName = (text, logName) => {
    const escaped = logName.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    return new RegExp(`(?<!${NAME_CHAR})${escaped}(?![\\p{L}\\p{N}_-])(?!\\.${NAME_CHAR})`, 'u').test(text);
};

// Numeric compare on the date, then on the minor.
function loopVersionAtLeast(header, from) {
    const match = header.match(LOOP_VERSION);
    if (!match) {
        return false;
    }
    const [, date, minor] = match;
    return date !== from.date ? date > from.date : Number(minor) >= from.minor;
}

// Check G2 presence only. Approval still needs independent review.
const needsG2Line = (header, status) => status === 'done' && /\btier: HIGH\b/.test(header)
    && loopVersionAtLeast(header, G2_GATE_FROM);

// Older logs carry no machine-readable findings and are not judged.
export const needsLessonDecisions = (header) => loopVersionAtLeast(header, LESSON_DECISIONS_FROM);

const lastAdrVerdict = (text) => [...text.matchAll(ADR_VERDICT)].map((match) => match[1]).pop();

// Closing steps a finished run still misses; options: adrRequired,
// dirtyPaths (from `git status`). Empty when closed or not finished.
export function closingGaps(logName, text, ledger, { adrRequired = false, dirtyPaths = [] } = {}) {
    const header = text.split('\n', 1)[0];
    const status = (header.match(STATUS) || [])[1];
    if (!FINAL_STATUSES.has(status)) {
        return [];
    }
    const gaps = [];
    if (!/\bstep: 10\b/.test(header)) {
        gaps.push('header is not at `step: 10`');
    }
    if (!(sectionLines(text, 'Report') ?? []).length) {
        gaps.push('`## Report` is missing or empty (step 9)');
    }
    const visible = visibleLines(text).slice(1);
    const { retro, markers, recurred } = lessonSections(visible);
    if (!retro.some((line) => !/^\s*(?:recurred:|(?:- )?lesson-decision:)/.test(line))) {
        gaps.push('`## Retro` has no retro text (step 10.1)');
    }
    if (markers !== 1) {
        gaps.push(`expected exactly one \`recurred: none|K..\` line, found ${markers} (step 10.1)`);
    } else if (recurred === null) {
        gaps.push('expected a valid `recurred:` line in a single `## Retro` section (step 10.1)');
    }
    if (needsLessonDecisions(header)) {
        gaps.push(...lessonDecisionGaps(visible, ledger));
    }
    if (!mentionsLogName(runsSection(ledger), logName)) {
        gaps.push('no row under `## Runs` in lessons.md (step 10.2)');
    }
    if (!LESSONS_EVIDENCE.test((sectionLines(text, 'Evidence') ?? []).join('\n'))) {
        gaps.push('no `LESSONS=OK|FAIL` line under `## Evidence` (step 10.5)');
    }
    if (adrRequired && lastAdrVerdict(text) !== 'PASS') {
        gaps.push('the last `ADR-review:` line is not `PASS` (code writer used in a repository with ADRs)');
    }
    if (needsG2Line(header, status) && !G2_GATE_LINE.test((sectionLines(text, 'Gates') ?? []).join('\n'))) {
        gaps.push('`tier: HIGH` run without a `G2: approved|authorized` line under `## Gates` (step 9)');
    }
    if (status === 'done' && OPEN_TASK.test((sectionLines(text, 'Tasks') ?? []).join('\n'))) {
        gaps.push('`status: done` with an unticked task (step 9)');
    }
    if (dirtyPaths.length) {
        gaps.push(`working tree is not clean (${describePaths(dirtyPaths)}): commit everything the run changed (step 10.8)`);
    }
    return gaps;
}

function describePaths(paths) {
    const listed = paths.slice(0, LISTED_DIRTY_PATHS);
    const rest = paths.length - listed.length;
    return `${paths.length} paths: ${listed.join(', ')}${rest ? `, +${rest} more` : ''}`;
}

// Why the turn must not end yet, or null; options go to closingGaps.
export function stopReason(logPath, text, ledger, options = {}) {
    const status = (text.split('\n', 1)[0].match(STATUS) || [])[1];
    if (status === 'running') {
        return `ar.loop close hook: ${logPath} is still \`status: running\`. Continue the run; if it now waits for `
            + 'the user set `status: waiting-user`; if it is finished, blocked or stopped set `done`, `escalated` '
            + 'or `stopped` and complete steps 9 and 10 (report and retro) before ending the turn.';
    }
    const gaps = closingGaps(path.basename(logPath), text, ledger, options);
    if (!gaps.length) {
        return null;
    }
    return `ar.loop close hook: ${logPath} is \`status: ${status}\` but its closing steps are incomplete: `
        + gaps.join('; ') + '. Finish steps 9 and 10 of SKILL.md now (an escalated or stopped run also gets its '
        + 'report and retro), then end the turn.';
}

function repoRoot(cwd) {
    const project = process.env.CLAUDE_PROJECT_DIR || cwd || process.cwd();
    const top = spawnSync('git', ['-C', project, 'rev-parse', '--show-toplevel'], { encoding: 'utf8' });
    return top.status === 0 ? top.stdout.trim() : project;
}

// Changed or untracked paths; empty when git cannot tell.
function dirtyPaths(root) {
    const status = spawnSync('git', ['-C', root, 'status', '--porcelain=v1', '-uall'], { encoding: 'utf8' });
    return status.status === 0 ? status.stdout.split('\n').filter(Boolean).map((line) => line.slice(3)) : [];
}

// The run log modified last, if modified within RECENT_MS.
function currentRunLog(root, now) {
    const dir = path.join(root, '.claude/goal-runs');
    if (!fs.existsSync(dir)) {
        return null;
    }
    const newest = fs.readdirSync(dir)
        .filter((name) => name.endsWith('.md'))
        .map((name) => path.join(dir, name))
        .map((log) => ({ log, mtime: fs.statSync(log).mtimeMs }))
        .sort((a, b) => b.mtime - a.mtime)[0];
    return newest && now - newest.mtime <= RECENT_MS ? newest.log : null;
}

// True while this run log has blocks left; counts the block it grants.
function takeStopBlock(log) {
    const counter = log + '.closehook';
    const used = fs.existsSync(counter) ? Number(fs.readFileSync(counter, 'utf8')) || 0 : 0;
    if (used >= MAX_STOP_BLOCKS) {
        return false;
    }
    fs.writeFileSync(counter, String(used + 1));
    return true;
}

function main() {
    const raw = JSON.parse(fs.readFileSync(0, 'utf8') || '{}');
    if ((raw.hook_event_name ?? 'Stop') !== 'Stop') {
        return;
    }
    const root = repoRoot(raw.cwd);
    const log = currentRunLog(root, Date.now());
    if (!log) {
        return;
    }
    const ledgerFile = path.join(root, '.claude/skills/ar.loop/lessons.md');
    const ledger = fs.existsSync(ledgerFile) ? fs.readFileSync(ledgerFile, 'utf8') : '';
    const text = fs.readFileSync(log, 'utf8');
    const reason = stopReason(log, text, ledger, { adrRequired: requiresAdrReview(root, text), dirtyPaths: dirtyPaths(root) });
    if (reason && takeStopBlock(log)) {
        console.log(JSON.stringify({ decision: 'block', reason }));
    }
}

if (process.argv[1] && fs.realpathSync(process.argv[1]) === fs.realpathSync(fileURLToPath(import.meta.url))) {
    main();
}
