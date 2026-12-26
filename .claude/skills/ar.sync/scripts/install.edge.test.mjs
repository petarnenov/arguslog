import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const installer = fileURLToPath(new URL('./install.mjs', import.meta.url));
const SERVERS = ['atlassian', 'zeplin', 'chrome-devtools'];
const TEST_TOKEN = 'test-value';

// One fake CLI per host: `mcp get` reads a state file, `mcp add` records
// its arguments. Shell builtins only: PATH holds just the fake CLIs.
const FAKE_HOST = `#!/bin/sh
host=\${0##*/}
if [ "$1" = "--version" ]; then exit 0; fi
if [ "$1" = "mcp" ] && [ "$2" = "get" ]; then
  [ -f "$FAKE_MCP_STATE/$host-$3" ] || exit 1
  while IFS= read -r line; do printf '%s\\n' "$line"; done < "$FAKE_MCP_STATE/$host-$3"
  exit 0
fi
if [ "$1" = "mcp" ] && [ "$2" = "add" ]; then
  for arg in "$@"; do
    case "$arg" in atlassian|zeplin|chrome-devtools) name="$arg";; esac
  done
  printf '%s\\n' "$*" > "$FAKE_MCP_STATE/$host-args-$name"
  [ -z "$FAKE_FAIL_ADD" ] || exit 1
  printf 'configured\\n' > "$FAKE_MCP_STATE/$host-$name"
  exit 0
fi
exit 2
`;

function installBin(bin, name, body) {
  fs.writeFileSync(path.join(bin, name), body);
  fs.chmodSync(path.join(bin, name), 0o755);
}

// A sandbox whose PATH holds only the fake CLIs named in `tools`.
function sandbox(t, tools) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ar-install-edge-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  const bin = path.join(root, 'bin');
  const state = path.join(root, 'state');
  const target = path.join(root, 'sample-project');
  [bin, state, target].forEach((dir) => fs.mkdirSync(dir));
  for (const tool of tools) {
    installBin(bin, tool, tool === 'npx' ? '#!/bin/sh\nexit 0\n' : FAKE_HOST);
  }
  const { ZEPLIN_ACCESS_TOKEN: _inherited, PATH: _path, ...inherited } = process.env;
  const env = { ...inherited, PATH: bin, FAKE_MCP_STATE: state };
  const configure = (host, name, content = 'configured\n') => fs.writeFileSync(path.join(state, `${host}-${name}`), content);
  const configureAll = (host) => SERVERS.forEach((name) => configure(host, name));
  const run = (args, extraEnv = {}) => spawnSync(process.execPath, [installer, ...args], {
    encoding: 'utf8', env: { ...env, ...extraEnv },
  });
  const recorded = (host, name) => fs.readFileSync(path.join(state, `${host}-args-${name}`), 'utf8').trim();
  return { root, target, state, run, configure, configureAll, recorded };
}

test('help prints the usage and a missing target exits with 2', (t) => {
  const { run } = sandbox(t, []);
  const help = run(['--help']);
  assert.equal(help.status, 0, help.stderr);
  assert.match(help.stdout, /Usage: node install\.mjs --target <project>/);
  const missing = run([]);
  assert.equal(missing.status, 2);
  assert.match(missing.stdout, /read-only dependency preview/);
});

test('a target that is not a directory is reported as an install error', (t) => {
  const { root, run } = sandbox(t, []);
  const file = path.join(root, 'plain-file');
  fs.writeFileSync(file, 'x');
  const result = run(['--target', file, '--hosts', 'copilot']);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /INSTALL=ERROR target is not a directory/);
});

test('an unknown host name is rejected before any command runs', (t) => {
  const { target, run } = sandbox(t, ['copilot']);
  const result = run(['--target', target, '--hosts', 'copilot,vim']);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /INSTALL=ERROR select at least one host/);
});

test('without installed host CLIs there is nothing to select', (t) => {
  const { target, run } = sandbox(t, []);
  const result = run(['--target', target]);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /select at least one host/);
});

test('a requested host whose CLI is missing needs setup', (t) => {
  const { target, run } = sandbox(t, ['copilot']);
  const result = run(['--target', target, '--hosts', 'codex']);
  assert.equal(result.status, 3);
  assert.match(result.stderr, /SETUP_REQUIRED codex: CLI unavailable\. Install\/authenticate Codex CLI/);
  assert.equal(fs.existsSync(path.join(target, '.claude')), false);
});

test('the installed hosts are detected when --hosts is omitted', (t) => {
  const { target, run, configureAll } = sandbox(t, ['codex']);
  configureAll('codex');
  const result = run(['--target', target]);
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /MCP=present host=codex server=atlassian/);
  assert.match(result.stdout, /SYNC=DRY_RUN prefix=sp /);
  assert.deepEqual(fs.readdirSync(target), []);
});

test('an Atlassian v1 configuration needs migration and is not reported as present', (t) => {
  const { target, run, configureAll, configure } = sandbox(t, ['copilot']);
  configureAll('copilot');
  configure('copilot', 'atlassian', 'url: https://mcp.atlassian.com/v1/sse\n');
  const result = run(['--target', target, '--hosts', 'copilot']);
  assert.equal(result.status, 3);
  assert.match(result.stderr, /SETUP_REQUIRED copilot\/atlassian: v1 configuration found/);
  assert.doesNotMatch(result.stdout, /server=atlassian/);
  assert.match(result.stdout, /MCP=present host=copilot server=zeplin/);
});

test('missing npx blocks the npx based servers with their install hints', (t) => {
  const { target, run, configure } = sandbox(t, ['claude']);
  configure('claude', 'atlassian');
  const result = run(['--target', target, '--hosts', 'claude'], { ZEPLIN_ACCESS_TOKEN: TEST_TOKEN });
  assert.equal(result.status, 3);
  assert.match(result.stderr, /claude\/zeplin: npx unavailable\. For claude: install Node\.js 20\+/);
  assert.match(result.stderr, /claude\/chrome-devtools: npx unavailable\. For claude: install Node\.js LTS/);
  assert.doesNotMatch(result.stdout + result.stderr, new RegExp(TEST_TOKEN));
});

test('a missing Zeplin token blocks setup with a hint that never shows a token', (t) => {
  const { target, run } = sandbox(t, ['codex', 'npx']);
  const result = run(['--target', target, '--hosts', 'codex']);
  assert.equal(result.status, 3);
  assert.match(result.stderr, /codex\/zeplin: token unavailable\. For codex: .*export ZEPLIN_ACCESS_TOKEN/);
});

test('the preview lists missing servers and adds nothing', (t) => {
  const { target, state, run } = sandbox(t, ['copilot', 'npx']);
  const result = run(['--target', target, '--hosts', 'copilot'], { ZEPLIN_ACCESS_TOKEN: TEST_TOKEN });
  assert.equal(result.status, 0, result.stderr);
  for (const name of SERVERS) {
    assert.match(result.stdout, new RegExp(`MCP=missing host=copilot server=${name}`));
  }
  assert.deepEqual(fs.readdirSync(state), []);
  assert.match(result.stdout, /SYNC=DRY_RUN /);
  assert.match(result.stdout, /MCP_AUTH=VERIFY_REQUIRED/);
  assert.deepEqual(fs.readdirSync(target), []);
});

test('codex and claude get their own add commands and the token stays out of the output', (t) => {
  const { target, run, recorded } = sandbox(t, ['codex', 'claude', 'npx']);
  const result = run(['--target', target, '--hosts', 'codex, claude', '--apply'], { ZEPLIN_ACCESS_TOKEN: TEST_TOKEN });
  assert.equal(result.status, 0, result.stderr);
  for (const host of ['codex', 'claude']) {
    for (const name of SERVERS) {
      assert.match(result.stdout, new RegExp(`MCP=added host=${host} server=${name}`));
    }
  }
  assert.match(recorded('codex', 'atlassian'), /^mcp add atlassian --url https:\/\/mcp\.atlassian\.com\/v2\/mcp$/);
  assert.match(recorded('claude', 'atlassian'), /^mcp add --transport http --scope user atlassian https:\/\/mcp\.atlassian\.com\/v2\/mcp$/);
  assert.match(recorded('codex', 'zeplin'), new RegExp(`^mcp add zeplin --env ZEPLIN_ACCESS_TOKEN=${TEST_TOKEN} -- npx -y @zeplin/mcp-server@latest$`));
  assert.match(recorded('claude', 'zeplin'), new RegExp(`^mcp add zeplin --scope user --env ZEPLIN_ACCESS_TOKEN=${TEST_TOKEN} -- npx -y @zeplin/mcp-server@latest$`));
  assert.match(recorded('codex', 'chrome-devtools'), /^mcp add chrome-devtools -- npx -y chrome-devtools-mcp@latest$/);
  assert.match(recorded('claude', 'chrome-devtools'), /^mcp add chrome-devtools --scope user -- npx -y chrome-devtools-mcp@latest$/);
  assert.doesNotMatch(result.stdout + result.stderr, new RegExp(TEST_TOKEN));
  assert.equal(fs.existsSync(path.join(target, '.claude/skills/sp.sync/SKILL.md')), true);
});

test('a failing add command stops before the package is copied', (t) => {
  const { target, run } = sandbox(t, ['copilot', 'npx']);
  const result = run(['--target', target, '--hosts', 'copilot', '--apply'], {
    ZEPLIN_ACCESS_TOKEN: TEST_TOKEN, FAKE_FAIL_ADD: '1',
  });
  assert.equal(result.status, 3);
  assert.match(result.stderr, /SETUP_REQUIRED copilot\/atlassian: setup failed \(exit 1\)\. For copilot: configure Atlassian MCP v2/);
  assert.match(result.stderr, /copilot\/chrome-devtools: setup failed \(exit 1\)/);
  assert.doesNotMatch(result.stdout + result.stderr, new RegExp(TEST_TOKEN));
  assert.deepEqual(fs.readdirSync(target), []);
});

test('a failing package sync is passed through with its exit code and message', (t) => {
  const { target, run, configureAll } = sandbox(t, ['copilot']);
  configureAll('copilot');
  fs.writeFileSync(path.join(target, '.claude'), 'not a directory');
  const result = run(['--target', target, '--hosts', 'copilot', '--apply']);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /SYNC=ERROR destination ancestor is not a directory: \.claude/);
  assert.doesNotMatch(result.stdout, /MCP_AUTH/);
});
