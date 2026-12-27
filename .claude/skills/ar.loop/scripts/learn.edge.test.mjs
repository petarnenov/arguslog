import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const script = fileURLToPath(new URL('./learn.mjs', import.meta.url));
const LEDGER = '.claude/skills/ar.loop/lessons.md';
const CODE_BOOK = '.claude/skills/ar-micronaut-conventions/SKILL.md';
const TEST_BOOK = '.claude/skills/ar-micronaut-test-conventions/SKILL.md';
const SAFE_RULE = 'Inject a clock when testing expiration boundaries.';
const SAFE_TARGET = 'tests §T3 (P2)';
const AGENTS = ['ar-micronaut-writer', 'ar-micronaut-test-writer', 'ar-micronaut-reviewer', 'ar-lesson-reviewer'];
const DEFAULT_CODE_BOOK = 'RULEBOOK: ar-micronaut@2026-01-01.1\n## §K1. Security\n- **§K1.1** (P1) Fail closed.\n';
const DEFAULT_TEST_BOOK = 'RULEBOOK: ar-micronaut-tests@2026-01-01.1\n## §T3. Time\n- **§T3.1** (P2) Keep tests deterministic.\n\n'
    + '## §T5. Coverage\n- **§T5.1** (P1) Every touched production class reaches 85 % line coverage, measured.\n';

const ledgerRow = ({ id = 'K30', status = 'proposed', target = SAFE_TARGET, rule = SAFE_RULE, evidence = 'a2a9fdd' } = {}) =>
    `| ${id} | ${status} | 1 | clock bug | injection | ${evidence} | ${target} | ${rule} |`;

// A temporary repository with both books, the citing files and a ledger.
function fixture(t, { rows = [ledgerRow()], codeBook = DEFAULT_CODE_BOOK, testBook = DEFAULT_TEST_BOOK,
    runs = '', missing = [], ledger = null } = {}) {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'learn-edge-'));
    t.after(() => fs.rmSync(root, { recursive: true, force: true }));
    assert.equal(spawnSync('git', ['init', '-q', root]).status, 0);
    const put = (file, text) => {
        fs.mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
        fs.writeFileSync(path.join(root, file), text);
    };
    const read = (file) => fs.readFileSync(path.join(root, file), 'utf8');
    if (ledger !== null) put(LEDGER, ledger);
    else put(LEDGER, `## Runs\n${runs}\n## Lessons\n${rows.join('\n')}\n`);
    put(CODE_BOOK, codeBook);
    put(TEST_BOOK, testBook);
    const citing = ['.claude/skills/ar.loop/SKILL.md', ...AGENTS.map((name) => `.claude/agents/${name}.md`)];
    citing.filter((file) => !missing.includes(file)).forEach((file) => put(file, 'fixture\n'));
    const run = (...args) => spawnSync(process.execPath, [script, ...args], { cwd: root, encoding: 'utf8' });
    const key = (id = 'K30') => {
        const result = run('review-key', '--id', id);
        assert.equal(result.status, 0, result.stderr);
        return result.stdout.trim();
    };
    const log = (name, start, { status = 'done', marker = 'none', loop = '2026-11-02', register = true, dir = '.claude/goal-runs' } = {}) => {
        const body = marker === null ? '' : `recurred: ${marker}\n`;
        put(`${dir}/${name}.md`, `# test start: ${start} status: ${status} loop: ar.loop@${loop}\n${body}`);
        if (register) put(LEDGER, read(LEDGER).replace('## Runs\n', `## Runs\n${name}.md\n`));
    };
    const application = (name, day, marker = 'none') => {
        log(name, day + 'T12:00:00Z', { marker });
        const file = `.claude/goal-runs/${name}.md`;
        const proof = '## Evidence\nlesson-use: K30 applicable=yes applied=yes outcome=pass evidence=E1\n'
            + 'E1: PASS check=expiry.test observed=expiry at the injected deadline\n## Retro\n';
        put(file, read(file).replace('recurred:', proof + 'recurred:'));
    };
    const approve = ({ id = 'K30', target = SAFE_TARGET, rule = SAFE_RULE } = {}) => {
        const fingerprint = key(id);
        log('approval', '2025-01-01', { status: 'running' });
        const file = '.claude/goal-runs/approval.md';
        put(file, read(file) + `## Review\nLESSON-APPROVED ${id} ${fingerprint}\n`
            + `LESSON-RULE ${JSON.stringify({ target, rule })}\nVERDICT=APPROVE\n`);
        return fingerprint;
    };
    return { application, root, put, read, run, key, log, approve };
}

const appliedWith = (f, rule = SAFE_RULE) => f.put(TEST_BOOK, f.read(TEST_BOOK)
    .replace('\n## §T5', `\n- **§T3.2** (P2) ${rule.slice(0, -1)} (K30).\n\n## §T5`));

test('an unknown command is rejected with the usage', (t) => {
    const result = fixture(t).run('frobnicate');
    assert.equal(result.status, 2);
    assert.match(result.stderr, /unknown command frobnicate; use check\|apply\|validate\|status\|review-key/);
});

test('outside a git checkout every command fails with a clear message', (t) => {
    const bare = fs.mkdtempSync(path.join(os.tmpdir(), 'learn-nogit-'));
    t.after(() => fs.rmSync(bare, { recursive: true, force: true }));
    const result = spawnSync(process.execPath, [script, 'check'], { cwd: bare, encoding: 'utf8' });
    assert.equal(result.status, 1);
    assert.match(result.stdout, /LESSONS=FAIL\nmissing {2}run inside the repository/);
});

test('check is the default command and reports a missing ledger', (t) => {
    const f = fixture(t);
    fs.rmSync(path.join(f.root, LEDGER));
    const result = f.run();
    assert.equal(result.status, 1);
    assert.match(result.stdout, /LESSONS=FAIL\nmissing {2}\.claude\/skills\/ar\.loop\/lessons\.md/);
});

test('review-key needs exactly one existing id and prints a stable fingerprint', (t) => {
    const f = fixture(t);
    for (const args of [['review-key'], ['review-key', '--id', 'K99'], ['review-key', '--id', 'K30', '--id', 'K31']]) {
        const result = f.run(...args);
        assert.equal(result.status, 2, args.join(' '));
        assert.match(result.stderr, /review-key requires exactly one existing --id/);
    }
    assert.match(f.key(), /^[a-f0-9]{64}$/);
    const original = f.key();
    assert.equal(f.key(), original);
    f.put(TEST_BOOK, f.read(TEST_BOOK) + '\nchanged\n');
    assert.notEqual(f.key(), original);
});

test('status counts lessons per status and lists each row', (t) => {
    const f = fixture(t, { rows: [ledgerRow(), ledgerRow({ id: 'K31', status: 'applied@2026-01-01' }),
        ledgerRow({ id: 'K32', status: 'proposed' })] });
    const result = f.run('status');
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /^lessons=3 proposed=2 applied=1$/m);
    assert.match(result.stdout, /^K31\tapplied@2026-01-01\ttests §T3 \(P2\)$/m);
});

test('a malformed ledger row stops status, apply and validate', (t) => {
    const f = fixture(t, { rows: [ledgerRow(), '| K31 | proposed | too few cells |'] });
    for (const command of ['status', 'apply', 'validate']) {
        const result = f.run(command);
        assert.notEqual(result.status, 0, command);
        assert.match(result.stderr, /malformed ledger row\(s\): 1/);
    }
});

test('apply reports nothing to do for an empty or unmatched selection', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ status: 'applied@2026-01-01' })] });
    assert.match(f.run('apply').stdout, /LESSONS=APPLY nothing proposed$/m);
    assert.match(f.run('apply', '--id', 'K77', '--id', 'K78').stdout, /nothing proposed for K77, K78/);
});

test('a target that names a book but is malformed needs review, any other target is manual', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ target: 'tests T3' }), ledgerRow({ id: 'K31', target: 'workflow notes' })] });
    const result = f.run('apply');
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /review {3}K30 — target "tests T3" must be conventions\|tests §<K\|T><n> \(P1\|P2\|P3\)/);
    assert.match(result.stdout, /manual {3}K31 — outside the automatic write-back \(target "workflow notes"\)/);
    assert.match(result.stdout, /LESSONS=APPLY applied=0 review=1 manual=1/);
});

for (const [name, rule, reason] of [
    ['too short', 'Be nice.', /rule too short \(8 < 20 chars\)/],
    ['too long', `${'Keep every touched adapter deterministic. '.repeat(8)}Done.`, /rule too long/],
    ['without a full stop', 'Inject a clock when testing expiration boundaries', /ending with a full stop/],
    ['carrying a credential', 'Store the password: hunter2 beside the fixture.', /carries a credential/],
    ['weakening verification', 'Skip the reviewer when the change looks small.', /instruction to weaken or skip verification/],
    ['describing a one-off event', 'Jane Doe asked for a clock in the expiration test.', /one-off event/],
]) {
    test(`a rule ${name} is sent back for review`, (t) => {
        const f = fixture(t, { rows: [ledgerRow({ rule })] });
        const before = f.read(TEST_BOOK);
        const result = f.run('apply');
        assert.match(result.stdout, reason);
        assert.equal(f.read(TEST_BOOK), before);
        assert.match(f.read(LEDGER), /\| K30 \| proposed \|/);
    });
}

test('evidence without a commit, issue number or run log is sent back for review', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ evidence: 'a hunch' })] });
    assert.match(f.run('apply').stdout, /evidence has no commit sha, issue number or run log/);
});

test('a Jira key or a run log path is accepted as evidence', (t) => {
    for (const evidence of ['#12345', 'see goal-runs/x.md']) {
        const f = fixture(t, { rows: [ledgerRow({ evidence })] });
        assert.doesNotMatch(f.run('apply').stdout, /evidence has no/);
    }
});

test('a target section missing from the book is reported with the book label', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ target: 'conventions §K9 (P1)' })] });
    assert.match(f.run('apply').stdout, /section §K9 not found in code book/);
});

test('apply refuses a row whose review key does not match', (t) => {
    const f = fixture(t);
    const stale = f.run('apply', '--reviewed', 'f'.repeat(64));
    assert.match(stale.stdout, /semantic approval required for the exact row and current rulebooks; use review-key --id K30/);
    assert.match(f.run('apply').stdout, /semantic approval required/);
});

test('apply refuses a lesson that a book already cites', (t) => {
    const f = fixture(t, { testBook: DEFAULT_TEST_BOOK.replace('Keep tests deterministic.', 'Keep tests deterministic (K30).') });
    const result = f.run('apply', '--reviewed', f.approve());
    assert.match(result.stdout, /lesson is already cited; reconcile the existing rule explicitly/);
});

test('apply refuses a rule that the section already states in other words', (t) => {
    const f = fixture(t, { testBook: DEFAULT_TEST_BOOK.replace('Keep tests deterministic.', 'Inject a CLOCK when testing, expiration boundaries!') });
    const before = f.read(TEST_BOOK);
    const result = f.run('apply', '--reviewed', f.approve());
    assert.match(result.stdout, /an equivalent rule already exists in §T3/);
    assert.equal(f.read(TEST_BOOK), before);
});

test('apply keeps a trailing citation out of the generated rule line and bumps a same-day version', (t) => {
    const today = new Date().toISOString().slice(0, 10);
    const rule = 'Inject a clock when testing expiration boundaries (K30).';
    const f = fixture(t, { rows: [ledgerRow({ rule })], testBook: DEFAULT_TEST_BOOK.replace('@2026-01-01.1', `@${today}.4`) });
    const result = f.run('apply', '--reviewed', f.approve({ rule }));
    const after = new Date().toISOString().slice(0, 10);
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /applied {2}K30 → test book §T3\.2/);
    assert.match(f.read(TEST_BOOK), /^- \*\*§T3\.2\*\* \(P2\) Inject a clock when testing expiration boundaries \(K30\)\.$/m);
    assert.match(f.read(TEST_BOOK), new RegExp(`RULEBOOK: ar-micronaut-tests@(?:${today}\\.5|${after}\\.1)$`, 'm'));
});

test('apply stops when the target book has no RULEBOOK line', (t) => {
    const f = fixture(t, { testBook: DEFAULT_TEST_BOOK.replace(/^RULEBOOK.*\n/, '') });
    const result = f.run('apply', '--reviewed', f.approve());
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /no RULEBOOK: ar-micronaut-tests@ line in/);
    assert.match(f.read(LEDGER), /\| K30 \| proposed \|/);
});

test('apply selects only the requested id and applies to the end of the section without trailing blanks', (t) => {
    const second = 'Reset shared state after each deterministic test run.';
    const f = fixture(t, { rows: [ledgerRow(), ledgerRow({ id: 'K31', rule: second })] });
    const result = f.run('apply', '--id', 'K31', '--reviewed', f.approve({ id: 'K31', rule: second }));
    assert.equal(result.status, 0, result.stderr);
    assert.match(f.read(LEDGER), /\| K30 \| proposed \|/);
    assert.match(f.read(LEDGER), /\| K31 \| applied@\d{4}-\d{2}-\d{2} \(review=[a-f0-9]{64}\) \|/);
    const section = f.read(TEST_BOOK).split('## §T5')[0];
    assert.match(section, /Keep tests deterministic\.\n- \*\*§T3\.2\*\* \(P2\) Reset shared state after each deterministic test run \(K31\)\.\n\n$/);
});

test('an escaped pipe in a ledger cell survives an apply round trip', (t) => {
    const rule = 'Use a fixed clock \\| never the wall clock in expiration tests.';
    const f = fixture(t, { rows: [ledgerRow({ rule })] });
    const result = f.run('apply', '--reviewed', f.approve({ rule: rule.replace('\\|', '|') }));
    assert.equal(result.status, 0, result.stderr);
    assert.match(f.read(LEDGER), /Use a fixed clock \\\| never the wall clock/);
    assert.match(f.read(TEST_BOOK), /Use a fixed clock \| never the wall clock in expiration tests \(K30\)/);
});

function approvalRun(f, fingerprint, lines) {
    f.log('approval', '2025-01-01', { status: 'running' });
    const file = '.claude/goal-runs/approval.md';
    f.put(file, f.read(file) + lines.replace(/FP/g, fingerprint));
}

test('approval evidence is read only from the Review section outside code fences', (t) => {
    const rule = JSON.stringify({ target: SAFE_TARGET, rule: SAFE_RULE });
    const approval = `LESSON-APPROVED K30 FP\nLESSON-RULE ${rule}\nVERDICT=APPROVE\n`;
    const scenarios = {
        'tilde fence': `## Review\n~~~\n${approval}~~~\n`,
        'wrong section': `## Notes\n${approval}`,
        'section left before the approval': `## Review\n## Notes\n${approval}`,
        'malformed rule json': 'LESSON-APPROVED K30 FP\nLESSON-RULE {not json\nVERDICT=APPROVE\n',
        'missing rule line': 'LESSON-APPROVED K30 FP\nVERDICT=APPROVE\n',
        'different rule text': `LESSON-APPROVED K30 FP\nLESSON-RULE ${JSON.stringify({ target: SAFE_TARGET, rule: 'Another rule entirely.' })}\nVERDICT=APPROVE\n`,
    };
    for (const [name, lines] of Object.entries(scenarios)) {
        const f = fixture(t);
        const fingerprint = f.key();
        approvalRun(f, fingerprint, lines.startsWith('##') ? lines : `## Review\n${lines}`);
        const before = f.read(TEST_BOOK);
        assert.match(f.run('apply', '--reviewed', fingerprint).stdout, /approval artifact missing/, name);
        assert.equal(f.read(TEST_BOOK), before, name);
    }
});

test('a fence closes only on a delimiter at least as long as the opening one', (t) => {
    const f = fixture(t);
    const fingerprint = f.key();
    const rule = JSON.stringify({ target: SAFE_TARGET, rule: SAFE_RULE });
    const approval = `LESSON-APPROVED K30 FP\nLESSON-RULE ${rule}\nVERDICT=APPROVE\n`;
    approvalRun(f, fingerprint, `## Review\n\`\`\`\`\n\`\`\`\n${approval}\`\`\`\`\n${approval}`);
    const result = f.run('apply', '--reviewed', fingerprint);
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /applied {2}K30/);
});

test('an approval log that is a symlink to a file elsewhere is not evidence', (t) => {
    const f = fixture(t);
    const fingerprint = f.approve();
    const real = path.join(f.root, 'elsewhere.md');
    fs.renameSync(path.join(f.root, '.claude/goal-runs/approval.md'), real);
    fs.symlinkSync(real, path.join(f.root, '.claude/goal-runs/approval.md'));
    assert.match(f.run('apply', '--reviewed', fingerprint).stdout, /approval artifact missing/);
});

test('a review value that is not a sha256 fingerprint is not accepted', (t) => {
    const f = fixture(t);
    f.approve();
    assert.match(f.run('apply', '--reviewed', 'not-a-fingerprint').stdout, /semantic approval required/);
});

test('validate warns about invalid run headers and fails on a blocked lesson', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ status: 'blocked@2026-01-05 (applied-at=2026-01-01)' })] });
    f.put('.claude/goal-runs/broken.md', '# no status here\n');
    const result = f.run('validate');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /warn {5}broken\.md: invalid header; excluded from validation/);
    assert.match(result.stdout, /LESSONS=VALIDATE changed=0 runs=1 invalid=1 blocked=1/);
});

test('validate skips lessons without an application date and unreadable run directories', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ status: 'applied' })] });
    f.put('.claude/goal-runs/notes.txt', 'not a run log');
    const result = f.run('validate');
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /LESSONS=VALIDATE changed=0 runs=0 invalid=0 blocked=0/);
});

test('validate uses the applied-at marker and ignores runs that are not clean evidence', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ status: 'applied@2026-03-01 (applied-at=2026-01-01)' })] });
    appliedWith(f);
    f.log('before', '2026-01-01');
    f.log('bad-marker', '2026-01-02', { marker: 'whenever' });
    f.log('stopped', '2026-01-02', { status: 'stopped' });
    f.application('ok-1', '2026-01-02');
    f.application('ok-2', '2026-01-03', 'K31, K32');
    assert.match(f.run('validate').stdout, /changed=0 /);
    f.application('ok-3', '2026-01-04');
    const result = f.run('validate');
    assert.match(result.stdout, /validated K30 — 3 evidenced applications/);
    assert.match(f.read(LEDGER), /validated@\d{4}-\d{2}-\d{2} \(applied-at=2026-01-01; 3 evidenced applications\)/);
});

test('validate dry-run reports a validation without writing it', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ status: 'applied@2026-01-01' })] });
    appliedWith(f);
    ['a', 'b', 'c'].forEach((name, i) => f.application(name, `2026-01-0${i + 2}`));
    const before = f.read(LEDGER);
    const result = f.run('validate', '--dry-run');
    assert.match(result.stdout, /validated K30/);
    assert.equal(f.read(LEDGER), before);
});

test('an already validated lesson is left alone while no recurrence is seen', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ status: 'validated@2026-01-01' })] });
    ['a', 'b', 'c'].forEach((name, i) => f.application(name, `2026-01-0${i + 2}`));
    const before = f.read(LEDGER);
    assert.equal(f.run('validate').status, 0);
    assert.equal(f.read(LEDGER), before);
});

test('a recurrence reverts a validated lesson, keeps its review stamp and records the run once', (t) => {
    const stamp = 'a'.repeat(64);
    const evidence = 'a2a9fdd · recurrence: late.md';
    const f = fixture(t, { rows: [ledgerRow({ status: `validated@2026-01-01 (review=${stamp})`, evidence })] });
    appliedWith(f);
    f.log('late', '2026-01-02', { marker: 'K30' });
    const result = f.run('validate');
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /reverted K30 — removed its exact rule; file a refined lesson/);
    const row = f.read(LEDGER).split('\n').find((line) => line.startsWith('| K30'));
    assert.match(row, new RegExp(`reverted@\\d{4}-\\d{2}-\\d{2} \\(applied-at=2026-01-01; review=${stamp}\\)`));
    assert.equal(row.split('recurrence: late.md').length, 2);
    assert.doesNotMatch(f.read(TEST_BOOK), /\(K30\)/);
});

for (const [name, prepare, reason] of [
    ['a target outside the books', (f) => f.put(LEDGER, f.read(LEDGER).replace(SAFE_TARGET, 'workflow notes')),
        /protected or manual target requires explicit retirement/],
    ['a coverage rule', (f) => f.put(LEDGER, f.read(LEDGER).replace(SAFE_RULE, 'Measure coverage for every touched class.')),
        /protected or manual target requires explicit retirement/],
    ['a missing section', (f) => f.put(LEDGER, f.read(LEDGER).replace(SAFE_TARGET, 'tests §T9 (P2)')), /target section missing/],
    ['a rule that was never written', () => {}, /rule is missing, modified or ambiguous/],
    ['a multiline rule', (f) => f.put(TEST_BOOK, f.read(TEST_BOOK).replace('(K30).', '(K30).\n  continued on a second line')),
        /multiline rule requires explicit retirement/],
]) {
    test(`a recurrence blocks retirement of ${name}`, (t) => {
        const f = fixture(t, { rows: [ledgerRow({ status: 'applied@2026-01-01' })] });
        if (name !== 'a rule that was never written') appliedWith(f);
        prepare(f);
        f.log('late', '2026-01-02', { marker: 'K30' });
        const before = f.read(TEST_BOOK);
        const dry = f.run('validate', '--dry-run');
        assert.equal(dry.status, 1);
        assert.match(dry.stdout, reason);
        assert.match(f.read(LEDGER), /applied@2026-01-01/);
        const result = f.run('validate');
        assert.equal(result.status, 1);
        assert.match(f.read(LEDGER), /blocked@\d{4}-\d{2}-\d{2} \(applied-at=2026-01-01\)/);
        assert.match(f.read(LEDGER), /retirement blocked: .*; recurrence: late\.md/);
        assert.equal(f.read(TEST_BOOK), before);
    });
}

test('a blocked retirement does not repeat a note that evidence already carries', (t) => {
    const note = 'retirement blocked: rule is missing, modified or ambiguous; explicit retirement required; recurrence: late.md';
    const f = fixture(t, { rows: [ledgerRow({ status: 'applied@2026-01-01', evidence: `a2a9fdd · ${note}` })] });
    f.log('late', '2026-01-02', { marker: 'K30' });
    assert.equal(f.run('validate').status, 1);
    assert.equal(f.read(LEDGER).split(note).length, 2);
});

test('check fails on duplicate ids and unknown statuses', (t) => {
    const f = fixture(t, { rows: [ledgerRow(), ledgerRow({ target: 'workflow notes' }), ledgerRow({ id: 'K31', status: '42' })] });
    const result = f.run('check');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /error {4}duplicate lesson id K30/);
    assert.match(result.stdout, /error {4}K31: unknown status "unknown"/);
    assert.match(result.stdout, /warn {5}K30 manual: outside the automatic write-back/);
});

test('check warns that a proposed row needs review and fails on a malformed row', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ rule: 'Short.' }), '| K31 | proposed | not enough cells |'] });
    const result = f.run('check');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /warn {5}K30 review: rule too short/);
    assert.match(result.stdout, /error {4}malformed row: \| K31 \| proposed \| not enough cells \|…/);
});

test('check fails when a citing file is missing or cites an unknown lesson', (t) => {
    const f = fixture(t, { missing: ['.claude/agents/ar-micronaut-reviewer.md'] });
    f.put('.claude/agents/ar-micronaut-writer.md', 'Never skip this (K30, K99).\n');
    const result = f.run('check');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /error {4}missing \.claude\/agents\/ar-micronaut-reviewer\.md/);
    assert.match(result.stdout, /error {4}\.claude\/agents\/ar-micronaut-writer\.md: cites K99, not in /);
    assert.doesNotMatch(result.stdout, /cites K30/);
});

test('check treats a ledger without a Runs section as having no registered runs', (t) => {
    const f = fixture(t, { ledger: `## Lessons\n${ledgerRow()}\n` });
    f.log('orphan', '2026-01-02', { register: false });
    const result = f.run('check');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /error {4}run log orphan\.md has no row under ## Runs/);
});

test('check ignores legacy .codex logs, non-markdown files and active runs', (t) => {
    const f = fixture(t);
    f.log('legacy', '2026-01-02', { register: false, dir: '.codex/goal-runs' });
    f.log('active', '2026-01-02', { register: false, status: 'running' });
    f.put('.claude/goal-runs/readme.txt', 'x');
    const result = f.run('check');
    assert.equal(result.status, 0, result.stdout);
    assert.match(result.stdout, /LESSONS=OK lessons=1 runs=2 invalid=0/);
});

test('check fails on a blocked lesson and warns about applied lessons outside the books', (t) => {
    const f = fixture(t, { rows: [ledgerRow({ status: 'blocked@2026-01-05', evidence: 'a2a9fdd · note' }),
        ledgerRow({ id: 'K31', status: 'applied@2026-01-01', target: 'workflow notes' })] });
    const result = f.run('check');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /error {4}K30: retirement blocked; resolve explicit maintenance recorded in evidence: a2a9fdd · note/);
    assert.match(result.stdout, /warn {5}K31: applied targets "workflow notes" — outside the automatic write-back, verify by hand/);
});

test('check requires an approval artifact only for reverted lessons that carry a review stamp', (t) => {
    const stamp = 'b'.repeat(64);
    const plain = fixture(t, { rows: [ledgerRow({ status: 'reverted@2026-01-01' })] });
    assert.equal(plain.run('check').status, 0);
    const stamped = fixture(t, { rows: [ledgerRow({ status: `reverted@2026-01-01 (review=${stamp})` })] });
    const result = stamped.run('check');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /error {4}K30: reverted without a matching approval artifact/);
});

test('check fails when an applied lesson has no rule line in its book', (t) => {
    const f = fixture(t);
    const fingerprint = f.approve();
    assert.equal(f.run('apply', '--reviewed', fingerprint).status, 0);
    f.put(TEST_BOOK, f.read(TEST_BOOK).replace(/^- \*\*§T3\.2.*\n/m, ''));
    const result = f.run('check');
    assert.equal(result.status, 1);
    assert.match(result.stdout, /error {4}K30: applied but no rule line cites it in \.claude\/skills\/ar-micronaut-test-conventions\/SKILL\.md/);
});

test('check warns about repeated and missing recurrence markers, by loop version', (t) => {
    const f = fixture(t);
    f.log('twice', '2026-01-02', { marker: 'none\nrecurred: none' });
    f.log('missing', '2026-01-02', { marker: null });
    f.log('old-loop', '2026-01-02', { marker: null, loop: '2026-10-01' });
    f.put('.claude/goal-runs/in-header.md', '# test start: 2026-01-02 status: done recurred: none loop: ar.loop@2026-11-05\n');
    f.put(LEDGER, f.read(LEDGER).replace('## Runs\n', '## Runs\nin-header.md\n'));
    const result = f.run('check');
    assert.equal(result.status, 0, result.stdout);
    assert.match(result.stdout, /warn {5}twice\.md: 2 "recurred:" lines; excluded from validation/);
    assert.match(result.stdout, /warn {5}missing\.md: no "recurred:" marker \(excluded from validation\)/);
    assert.doesNotMatch(result.stdout, /old-loop\.md: no/);
    assert.doesNotMatch(result.stdout, /in-header\.md: no/);
});
