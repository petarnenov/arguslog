import assert from 'node:assert/strict';
import test from 'node:test';

import {
    CatalogError, collectSnapshot, latestSuccessfulDeployment, main, parseRequest, renderMessage, REPOS,
    sofiaDateTime, sofiaDayTime, UsageError,
} from './deployed.mjs';

const ok = (body) => ({ status: 0, stdout: JSON.stringify(body), stderr: '' });
const fail = (stderr) => ({ status: 1, stdout: '', stderr });
const NOW = new Date('2026-11-27T20:30:00Z');
const RAW_GITHUB_ERROR = 'gh: HTTP 502: Bad gateway (https://github.com/api/v3/repos/petarnenov/example-web/deployments)';

// A fictional catalog: the real one stays empty until a deploy workflow exists.
const CATALOG = ['example-api', 'example-worker', 'example-chat', 'example-dashboard', 'example-gamma',
    'example-web', 'example-model', 'example-infra'];

// A fake GitHub: per repository the deployments newest first, each with the
// state of its latest status.
function githubWith(deploymentsByRepo, calls = []) {
    return ([, , , path]) => {
        calls.push(path);
        const [, repo, id] = path.match(/^repos\/petarnenov\/([^/]+)\/deployments(?:\/(\d+)\/statuses)?/);
        const deployments = deploymentsByRepo[repo] ?? [];
        if (id === undefined) {
            return ok(deployments.map(({ state, ...deployment }) => deployment));
        }
        const { state } = deployments.find((deployment) => String(deployment.id) === id);
        return ok(state ? [{ state }] : []);
    };
}

const deployment = (id, ref, sha, createdAt, state) => ({ id, ref, sha, created_at: createdAt, state });

const QADEMO1 = {
    'example-api': [
        deployment(4, 'dev', '21d93e9417ee7844ee6d397ee5bf5b84a7004cc2', '2026-11-27T19:52:08Z', 'success'),
        deployment(3, 'dev', '3d5657578be105b7610dfff2c6e655f25f5bbb1b', '2026-11-27T18:15:41Z', 'failure'),
    ],
    'example-worker': [
        deployment(8, 'change/example-feature', 'fcce64f54c76985d011b4c9c826945f15bb01f4b', '2026-11-27T14:10:41Z',
            'success'),
    ],
    'example-chat': [
        deployment(6, 'feature/shared', '6013c65aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', '2026-11-25T15:43:40Z', 'success'),
    ],
    'example-dashboard': [
        deployment(5, 'feature/shared', 'f24f8b4bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', '2026-11-25T15:11:53Z', 'success'),
    ],
    'example-infra': [
        deployment(9, 'release/2026-07', 'f9706e6780c692f1a9b455d5e729ffd39c8d4f0a', '2026-11-27T19:59:06Z', 'success'),
    ],
};

test('the request is one --env with a plain namespace name', () => {
    assert.deepEqual(parseRequest(['--env', 'qademo1']), { env: 'qademo1' });
    assert.throws(() => parseRequest([]), UsageError);
    assert.throws(() => parseRequest(['--env']), UsageError);
    assert.throws(() => parseRequest(['--env', 'qademo1&per_page=100']), UsageError);
    assert.throws(() => parseRequest(['--env', 'qademo1', '--repo', 'example-web']), UsageError);
    assert.throws(() => parseRequest(['--namespace', 'qademo1']), UsageError);
});

test('a failed newest deployment is skipped for the latest successful one', () => {
    const gh = githubWith({
        'example-web': [
            deployment(30, 'feature/new', 'aaaaaaa1111111111111111111111111111111111', '2026-11-27T10:00:00Z', 'failure'),
            deployment(20, 'feature/shared', 'bbbbbbb2222222222222222222222222222222222', '2026-11-26T09:00:00Z', 'success'),
            deployment(10, 'old', 'ccccccc3333333333333333333333333333333333', '2026-11-25T09:00:00Z', 'success'),
        ],
    });

    assert.deepEqual(latestSuccessfulDeployment('example-web', 'qademo1', gh),
        { repo: 'example-web', ref: 'feature/shared', sha: 'bbbbbbb', deployedAt: new Date('2026-11-26T09:00:00Z') });
});

test('a repository with no deployment, only failures or no status has no successful deployment', () => {
    const gh = githubWith({
        'example-web': [deployment(1, 'b', 'a'.repeat(40), '2026-11-27T10:00:00Z', 'failure')],
        'example-model': [deployment(2, 'b', 'a'.repeat(40), '2026-11-27T10:00:00Z', undefined)],
    });

    assert.equal(latestSuccessfulDeployment('example-gamma', 'qademo1', gh), undefined);
    assert.equal(latestSuccessfulDeployment('example-web', 'qademo1', gh), undefined);
    assert.equal(latestSuccessfulDeployment('example-model', 'qademo1', gh), undefined);
});

test('deployments are read for the requested environment and statuses only until the first success', () => {
    const calls = [];
    const gh = githubWith(QADEMO1, calls);

    latestSuccessfulDeployment('example-api', 'qademo1', gh);

    assert.deepEqual(calls, [
        'repos/petarnenov/example-api/deployments?environment=qademo1&per_page=20',
        'repos/petarnenov/example-api/deployments/4/statuses?per_page=1',
    ]);
});

test('every catalog repository lands in exactly one list, in catalog order', () => {
    const snapshot = collectSnapshot('qademo1', githubWith(QADEMO1), CATALOG);

    assert.deepEqual(snapshot.deployed.map(({ repo }) => repo),
        ['example-api', 'example-worker', 'example-chat', 'example-dashboard', 'example-infra']);
    assert.deepEqual(snapshot.notDeployed, ['example-gamma', 'example-web', 'example-model']);
    assert.deepEqual(snapshot.unreadable, []);
    assert.equal(snapshot.deployed.length + snapshot.notDeployed.length, CATALOG.length);
});

test('the message lists project@branch, short commit and Sofia time, then what is not deployed', () => {
    const message = renderMessage(collectSnapshot('qademo1', githubWith(QADEMO1), CATALOG), NOW);

    assert.equal(message, [
        '**Environment _qademo1_ — deployed projects** (as of 27.11.2026, 22:30)',
        '- **example-api**@`dev` · `21d93e9` · 27.11, 21:52',
        '- **example-worker**@`change/example-feature` · `fcce64f` · 27.11, 16:10',
        '- **example-chat**@`feature/shared` · `6013c65` · 25.11, 17:43',
        '- **example-dashboard**@`feature/shared` · `f24f8b4` · 25.11, 17:11',
        '- **example-infra**@`release/2026-07` · `f9706e6` · 27.11, 21:59',
        '_Not deployed:_ example-gamma, example-web, example-model',
    ].join('\n'));
});

test('an environment where everything is deployed has no "not deployed" line', () => {
    const everywhere = Object.fromEntries(CATALOG.map((repo, index) =>
        [repo, [deployment(index + 1, 'main', 'd'.repeat(40), '2026-11-27T10:00:00Z', 'success')]]));

    const message = renderMessage(collectSnapshot('qademo2', githubWith(everywhere), CATALOG), NOW);

    assert.equal(message.split('\n').length, 1 + CATALOG.length);
    assert.doesNotMatch(message, /Not deployed|No data/);
});

test('times are Europe/Sofia wall-clock time in winter and in summer, across midnight', () => {
    assert.equal(sofiaDateTime(new Date('2026-11-27T19:52:08Z')), '27.11.2026, 21:52');
    assert.equal(sofiaDateTime(new Date('2026-07-15T19:52:08Z')), '15.07.2026, 22:52');
    assert.equal(sofiaDayTime(new Date('2026-11-27T22:30:00Z')), '28.11, 00:30');
});

test('a deployment from another year shows its year', () => {
    const gh = githubWith({ 'example-web': [deployment(1, 'main', 'e'.repeat(40), '2025-12-31T21:59:00Z', 'success')] });

    const message = renderMessage(collectSnapshot('qademo1', gh, CATALOG), NOW);

    assert.match(message, /^- \*\*example-web\*\*@`main` · `eeeeeee` · 31\.12\.2025, 23:59$/m);
});

test('a GitHub failure is named with a fixed text and its raw error stays out of the message', () => {
    const printed = [];
    const warned = [];
    const answering = githubWith(QADEMO1);
    const gh = (args) => (args[3].startsWith('repos/petarnenov/example-web/') ? fail(RAW_GITHUB_ERROR) : answering(args));

    const code = main(['--env', 'qademo1'],
        { gh, now: NOW, print: (line) => printed.push(line), warn: (line) => warned.push(line), repos: CATALOG });

    assert.equal(code, 1);
    assert.match(printed[0], /\n_No data from GitHub:_ example-web$/);
    assert.match(printed[0], /_Not deployed:_ example-gamma, example-model\n/);
    assert.doesNotMatch(printed[0], /502|Bad gateway|api\/v3|gh:/);
    assert.deepEqual(warned, [`repos/petarnenov/example-web/deployments?environment=qademo1&per_page=20: ${RAW_GITHUB_ERROR}`]);
});

test('a response that is not JSON counts as unreadable, without its content in the message', () => {
    const answering = githubWith(QADEMO1);
    const gh = (args) => (args[3].includes('/example-dashboard/')
        ? { status: 0, stdout: '<html>502 Bad Gateway</html>', stderr: '' } : answering(args));

    const snapshot = collectSnapshot('qademo1', gh, CATALOG);

    assert.deepEqual(snapshot.unreadable.map(({ repo }) => repo), ['example-dashboard']);
    assert.doesNotMatch(renderMessage(snapshot, NOW), /html|Bad Gateway/);
});

test('a defect in the script is not reported as a GitHub failure', () => {
    const gh = () => ok([{ id: 1, ref: 'main', created_at: '2026-11-27T10:00:00Z' }, null]);

    assert.throws(() => collectSnapshot('qademo1', gh, CATALOG), TypeError);
});

test('main prints the message and succeeds when every repository answered', () => {
    const printed = [];

    const code = main(['--env', 'qademo1'],
        { gh: githubWith(QADEMO1), now: NOW, print: (line) => printed.push(line), warn: assert.fail, repos: CATALOG });

    assert.equal(code, 0);
    assert.equal(printed.length, 1);
    assert.match(printed[0], /^\*\*Environment _qademo1_ — deployed projects\*\* \(as of 27\.11\.2026, 22:30\)\n/);
});

test('the shipped catalog is empty and refuses to report before calling GitHub', () => {
    assert.deepEqual(REPOS, []);
    assert.throws(() => collectSnapshot('qademo1', assert.fail), CatalogError);
    assert.throws(() => main(['--env', 'qademo1'], { gh: assert.fail, print: assert.fail }), CatalogError);
});

test('main rejects an invalid request before calling GitHub', () => {
    assert.throws(() => main(['--env', 'QA DEMO1'], { gh: assert.fail }), UsageError);
});
