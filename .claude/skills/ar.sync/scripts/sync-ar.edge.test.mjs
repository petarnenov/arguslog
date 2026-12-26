import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const SCRIPT = fileURLToPath(new URL('./sync-ar.mjs', import.meta.url));

function tempRoot(t) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ar-sync-edge-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  return root;
}

function write(root, relative, content) {
  const file = path.join(root, relative);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, content);
}

// A source with one package skill and an empty target named `targetName`.
function project(t, targetName = 'target') {
  const root = tempRoot(t);
  const source = path.join(root, 'source');
  const target = path.join(root, targetName);
  fs.mkdirSync(target, { recursive: true });
  write(source, '.claude/skills/ar.alpha/SKILL.md', 'alpha\n');
  return { root, source, target };
}

function sync(args, script = SCRIPT) {
  return spawnSync(process.execPath, [script, ...args], { encoding: 'utf8' });
}

const apply = (source, target) => sync(['--source', source, '--target', target, '--apply']);
const dryRun = (source, target) => sync(['--source', source, '--target', target]);

test('help prints the usage and exits successfully', () => {
  const result = sync(['--help']);
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /Usage: node sync-<prefix>\.mjs --target <project>/);
});

test('a missing target prints the usage and exits with 2', () => {
  const result = sync([]);
  assert.equal(result.status, 2);
  assert.match(result.stdout, /Dry-run is the default/);
});

test('the source defaults to the repository that holds the script', (t) => {
  const { target } = project(t);
  const result = sync(['--target', target]);
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /SYNC=DRY_RUN prefix=ta skills=\d+ /);
  assert.deepEqual(fs.readdirSync(target), []);
});

test('a source without package skills is rejected', (t) => {
  const { source, target } = project(t);
  fs.rmSync(path.join(source, '.claude/skills/ar.alpha'), { recursive: true });
  write(source, '.claude/skills/other/SKILL.md', 'x\n');
  const result = dryRun(source, target);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /no ar skills found/);
});

test('a source without a skills root is rejected', (t) => {
  const { root, target } = project(t);
  fs.mkdirSync(path.join(root, 'empty-source'));
  const result = dryRun(path.join(root, 'empty-source'), target);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /source skills root is not a directory/);
});

test('a missing target directory is rejected', (t) => {
  const { root, source } = project(t);
  const result = dryRun(source, path.join(root, 'absent'));
  assert.equal(result.status, 1);
  assert.match(result.stderr, /SYNC=ERROR/);
});

test('a target that is a file is rejected', (t) => {
  const { root, source } = project(t);
  write(root, 'plain-file', 'x');
  const result = dryRun(source, path.join(root, 'plain-file'));
  assert.equal(result.status, 1);
  assert.match(result.stderr, /target is not a directory/);
});

test('a target name without letters or digits cannot give a prefix', (t) => {
  const { source, target } = project(t, '---');
  const result = dryRun(source, target);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /cannot derive a prefix from target project name/);
});

test('a target name that starts with a digit gives an invalid prefix', (t) => {
  const { source, target } = project(t, '9lives');
  const result = dryRun(source, target);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /derived prefix "9l" is invalid/);
});

test('a script name that is not a valid prefix cannot run', (t) => {
  const { source, target, root } = project(t);
  const odd = path.join(root, 'scripts', 'sync-Bad.mjs');
  write(root, 'scripts/sync-Bad.mjs', fs.readFileSync(SCRIPT));
  const result = sync(['--source', source, '--target', target], odd);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /cannot derive source prefix/);
});

test('a script outside a sync skill takes its prefix from its own name', (t) => {
  const { source, target, root } = project(t);
  write(root, 'scripts/sync-ar.mjs', fs.readFileSync(SCRIPT));
  const result = sync(['--source', source, '--target', target], path.join(root, 'scripts/sync-ar.mjs'));
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /SYNC=DRY_RUN prefix=ta skills=1 /);
});

test('a target whose prefix equals the source prefix keeps the text unchanged', (t) => {
  const { source, target } = project(t, 'a-r');
  write(source, '.claude/skills/ar.alpha/NOTES.md', 'ar.loop stays ar.loop\n');
  const result = apply(source, target);
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /SYNC=OK prefix=ar skills=1 /);
  assert.equal(fs.readFileSync(path.join(target, '.claude/skills/ar.alpha/NOTES.md'), 'utf8'), 'ar.loop stays ar.loop\n');
});

test('binary files are copied byte for byte and keep their mode', (t) => {
  const { source, target } = project(t);
  const bytes = Buffer.from([0x61, 0x61, 0x62, 0x2e, 0x00, 0xff]);
  write(source, '.claude/skills/ar.alpha/scripts/tool.bin', bytes);
  fs.chmodSync(path.join(source, '.claude/skills/ar.alpha/scripts/tool.bin'), 0o755);
  const result = apply(source, target);
  assert.equal(result.status, 0, result.stderr);
  const copied = path.join(target, '.claude/skills/ta.alpha/scripts/tool.bin');
  assert.deepEqual(fs.readFileSync(copied), bytes);
  assert.equal(fs.statSync(copied).mode & 0o777, 0o755);
});

test('a symlink inside the package is rejected', (t) => {
  const { root, source, target } = project(t);
  fs.symlinkSync(path.join(root, 'target'), path.join(source, '.claude/skills/ar.alpha/link'));
  const result = dryRun(source, target);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /unsupported symlink in canonical package/);
});

test('the loop skill needs the lessons template', (t) => {
  const { source, target } = project(t);
  write(source, '.claude/skills/ar.loop/SKILL.md', 'loop\n');
  const result = dryRun(source, target);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /missing lessons template/);
});

test('a destination ancestor that is a file is rejected', (t) => {
  const { source, target } = project(t);
  write(target, '.claude', 'not a directory');
  const result = dryRun(source, target);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /destination ancestor is not a directory: \.claude/);
});

test('a directory in place of a package file is a conflict', (t) => {
  const { source, target } = project(t);
  fs.mkdirSync(path.join(target, '.claude/skills/ta.alpha/SKILL.md'), { recursive: true });
  const result = dryRun(source, target);
  assert.equal(result.status, 2);
  assert.match(result.stdout, /conflict {2}\.claude\/skills\/ta\.alpha\/SKILL\.md/);
});

test('a wrong or foreign skill link is a conflict and a correct link is unchanged', (t) => {
  const { source, target } = project(t);
  fs.mkdirSync(path.join(target, '.agents/skills/ta.alpha'), { recursive: true });
  const conflict = dryRun(source, target);
  assert.equal(conflict.status, 2);
  assert.match(conflict.stdout, /conflict {2}\.agents\/skills\/ta\.alpha/);
  assert.match(conflict.stdout, /conflicts=1/);
  fs.rmSync(path.join(target, '.agents'), { recursive: true });
  assert.equal(apply(source, target).status, 0);
  assert.match(dryRun(source, target).stdout, /unchanged {1}\.agents\/skills\/ta\.alpha/);
  fs.rmSync(path.join(target, '.agents/skills/ta.alpha'));
  fs.symlinkSync('../../elsewhere', path.join(target, '.agents/skills/ta.alpha'));
  assert.match(dryRun(source, target).stdout, /conflict {2}\.agents\/skills\/ta\.alpha/);
});

test('an unreadable destination ancestor surfaces as an error', { skip: process.getuid?.() === 0 }, (t) => {
  const { source, target } = project(t);
  const locked = path.join(target, '.claude');
  fs.mkdirSync(path.join(locked, 'skills'), { recursive: true });
  fs.chmodSync(locked, 0o000);
  let result;
  try {
    result = dryRun(source, target);
  } finally {
    fs.chmodSync(locked, 0o755);
  }
  assert.equal(result.status, 1);
  assert.match(result.stderr, /SYNC=ERROR .*EACCES/);
});
