import assert from 'node:assert/strict';
import test from 'node:test';

import {
    buildPlan, CatalogError, checkBranches, dispatchArgs, dispatchStep, main, parseRequest, PROJECTS,
    resolveProject, UsageError, watchRuns,
} from './deploy.mjs';

// A fictional catalog: the real one stays empty until a deploy workflow exists.
const CATALOG = {
    alpha: {
        repo: 'example-alpha', workflow: 'build-and-deploy.yml', envInput: 'environment',
        inputs: { redeploy_all: 'true' }, aliases: ['a'],
    },
    beta: {
        repo: 'example-beta', workflow: 'deploy-qa.yml', envInput: 'target', inputs: {}, aliases: ['b'],
    },
    gamma: {
        repo: 'example-gamma', workflow: 'deploy-qa.yml', envInput: 'QA_TARGET_ENVIRONMENT',
        inputs: { DEPLOY_COMPONENTS: 'App only' }, aliases: ['g'],
    },
    edge: {
        repo: 'example-edge', workflow: 'deploy-edge.yml', envInput: 'environment', inputs: {},
        aliases: ['e'], explicitOnly: true,
    },
};

const noSleep = async () => {};
const ok = (stdout = '') => ({ status: 0, stdout, stderr: '' });
const fail = (stderr) => ({ status: 1, stdout: '', stderr });

const planFor = (...argv) => buildPlan(parseRequest(argv, CATALOG), CATALOG);
const run = (argv, deps = {}) => main(argv, { sleep: noSleep, print: () => {}, catalog: CATALOG, ...deps });

test('the shipped catalog is empty until the target has a deploy workflow', () => {
    assert.deepEqual(PROJECTS, {});
    assert.throws(() => buildPlan(parseRequest(['--env', 'qademo1'])), CatalogError);
});

test('plan and apply refuse to run without a configured catalog', async () => {
    const gh = assert.fail;

    await assert.rejects(main(['plan', '--env', 'qademo1', '--branch', 'b'], { gh }), CatalogError);
    await assert.rejects(main(['apply', '--env', 'qademo1', '--project', 'x=b'], { gh }), CatalogError);
});

test('a shared branch deploys every project except the explicit-only ones', () => {
    const plan = planFor('--env', 'qademo1', '--branch', 'feature/x');

    assert.deepEqual(plan.steps.map((step) => step.project), ['alpha', 'beta', 'gamma']);
    assert.ok(plan.steps.every((step) => step.ref === 'feature/x'));
});

test('each project carries its own namespace input and fixed redeploy inputs', () => {
    const plan = planFor('--env', 'qademo2', '--branch', 'b');
    const inputsOf = (project) => plan.steps.find((step) => step.project === project).inputs;

    assert.deepEqual(inputsOf('alpha'), { environment: 'qademo2', redeploy_all: 'true' });
    assert.deepEqual(inputsOf('gamma'), { QA_TARGET_ENVIRONMENT: 'qademo2', DEPLOY_COMPONENTS: 'App only' });
    assert.deepEqual(inputsOf('beta'), { target: 'qademo2' });
});

test('per-project branches override the shared branch and limit the deploy', () => {
    const plan = planFor('--env', 'qademo1', '--branch', 'shared', '--project', 'a=feature/own', '--project', 'b');

    assert.deepEqual(plan.steps.map((step) => [step.project, step.ref]),
        [['alpha', 'feature/own'], ['beta', 'shared']]);
});

test('an explicit-only project deploys only when named', () => {
    const plan = planFor('--env', 'qademo1', '--project', 'edge=main');

    assert.deepEqual(plan.steps.map((step) => [step.repo, step.workflow]), [['example-edge', 'deploy-edge.yml']]);
});

test('--set overrides an input of a planned project', () => {
    const plan = planFor('--env', 'qademo1', '--project', 'g=b', '--set', 'gamma.DEPLOY_COMPONENTS=App + Web');

    assert.equal(plan.steps[0].inputs.DEPLOY_COMPONENTS, 'App + Web');
});

test('invalid requests are rejected before any call', () => {
    assert.throws(() => planFor('--env', 'production', '--branch', 'b'), UsageError);
    assert.throws(() => planFor('--env', 'uat', '--branch', 'b'), UsageError);
    assert.throws(() => planFor('--env', 'qademo1'), /--branch/);
    assert.throws(() => planFor('--env', 'qademo1', '--project', 'beta'), /No branch for beta/);
    assert.throws(() => planFor('--env', 'qademo1', '--project', 'a=b', '--set', 'beta.target=x'), /not part/);
    assert.throws(() => planFor('--env', 'qademo1', '--set', 'beta'), /--set expects/);
    assert.throws(() => parseRequest(['--env']), /Missing value/);
    assert.throws(() => parseRequest(['--bogus', 'x']), /Unknown option/);
    assert.throws(() => parseRequest(['--run', 'beta:abc']), /--run expects/);
    assert.throws(() => resolveProject('nope', CATALOG), /Unknown project/);
});

test('dispatch arguments name the repository, branch and every input', () => {
    const [step] = planFor('--env', 'qademo1', '--project', 'beta=feature/x').steps;

    assert.deepEqual(dispatchArgs(step),
        ['workflow', 'run', 'deploy-qa.yml', '--repo', 'petarnenov/example-beta', '--ref', 'feature/x',
            '-f', 'target=qademo1']);
});

test('missing branches are reported per project', () => {
    const plan = planFor('--env', 'qademo1', '--project', 'beta=gone', '--project', 'a=here');
    const gh = (args) => (args[1].endsWith('/gone') ? fail('Not Found') : ok('here'));

    assert.deepEqual(checkBranches(plan, gh), ['beta: branch "gone" not found in petarnenov/example-beta']);
});

test('dispatchStep returns the run that did not exist before the dispatch', async () => {
    const [step] = planFor('--env', 'qademo1', '--project', 'beta=b').steps;
    let listed = 0;
    const gh = (args) => {
        if (args[1] === 'list') {
            listed += 1;
            return ok(listed === 1 ? '100\n90' : listed === 2 ? '100 90' : '101\n100\n90');
        }
        return ok();
    };

    const dispatched = await dispatchStep(step, gh, noSleep);

    assert.equal(dispatched.status, 'dispatched');
    assert.equal(dispatched.id, '101');
    assert.equal(dispatched.url, 'https://github.com/petarnenov/example-beta/actions/runs/101');
});

test('dispatchStep reports a rejected dispatch and a run that never appears', async () => {
    const [step] = planFor('--env', 'qademo1', '--project', 'beta=b').steps;

    const rejected = await dispatchStep(step, (args) => (args[1] === 'run' ? fail('HTTP 422 ') : ok()), noSleep);
    const missing = await dispatchStep(step, () => ok('1'), noSleep, 2);

    assert.deepEqual([rejected.status, rejected.error], ['dispatch-failed', 'HTTP 422']);
    assert.equal(missing.status, 'run-not-found');
});

test('watchRuns waits for completion and keeps every conclusion', async () => {
    const states = { 1: ['in_progress', 'completed'], 2: ['completed'] };
    const conclusions = { 1: 'success', 2: 'failure' };
    const gh = (args) => {
        const id = args[2];
        if (id === '3') {
            return fail('gone');
        }
        const status = states[id].shift();
        return ok(JSON.stringify({ status, conclusion: status === 'completed' ? conclusions[id] : '' }));
    };

    const results = await watchRuns(
        [{ repo: 'example-beta', id: '1' }, { repo: 'example-gamma', id: '2' }, { repo: 'x', id: '3' }],
        gh, noSleep, 1);

    assert.deepEqual(results.map((result) => result.conclusion), ['success', 'failure', 'unreadable: gone']);
});

test('main plan prints the commands without dispatching', async () => {
    const calls = [];
    const output = [];
    const gh = (args) => { calls.push(args); return ok('b'); };

    const code = await run(['plan', '--env', 'qademo1', '--project', 'g=b', '--set',
        'gamma.DEPLOY_COMPONENTS=App + Web'], { gh, print: (line) => output.push(line) });

    const printed = JSON.parse(output[0]);
    assert.equal(code, 0);
    assert.ok(calls.every((args) => args[0] === 'api'));
    assert.match(printed.commands[0], /-f 'DEPLOY_COMPONENTS=App \+ Web'/);
});

test('main apply stops before dispatching when a branch is missing', async () => {
    const calls = [];
    const gh = (args) => { calls.push(args); return fail('Not Found'); };

    const code = await run(['apply', '--env', 'qademo1', '--project', 'beta=gone'], { gh });

    assert.equal(code, 1);
    assert.ok(calls.every((args) => args[0] === 'api'));
});

test('main apply dispatches every step and main watch reports a failed run', async () => {
    let listCalls = 0;
    const output = [];
    const applyGh = (args) => {
        if (args[0] === 'run' && args[1] === 'list') {
            listCalls += 1;
            return ok(listCalls % 2 === 1 ? '' : String(listCalls));
        }
        return ok('b');
    };
    const applyCode = await run(['apply', '--env', 'qademo1', '--project', 'beta=b', '--project', 'a=b'],
        { gh: applyGh, print: (line) => output.push(line) });
    const watchCode = await main(['watch', '--run', 'example-beta:2'], {
        gh: () => ok(JSON.stringify({ status: 'completed', conclusion: 'failure' })), sleep: noSleep,
        print: () => {},
    });

    assert.equal(applyCode, 0);
    assert.deepEqual(JSON.parse(output[0]).runs.map((dispatched) => dispatched.id), ['2', '4']);
    assert.equal(watchCode, 1);
});

test('main rejects unknown commands and an empty watch', async () => {
    await assert.rejects(main(['deploy']), UsageError);
    await assert.rejects(main(['watch']), UsageError);
});
