import { execFileSync } from 'node:child_process';
import { copyFileSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

const COMMON_SH = fileURLToPath(new URL('../infra/kind/common.sh', import.meta.url));

describe('install_release', () => {
  let repoRoot;
  let chart;

  beforeEach(() => {
    repoRoot = mkdtempSync(join(tmpdir(), 'arguslog-kind-'));
    chart = join(repoRoot, 'infra/helm/arguslog');
    mkdirSync(join(repoRoot, 'infra/kind'), { recursive: true });
    mkdirSync(chart, { recursive: true });
    copyFileSync(COMMON_SH, join(repoRoot, 'infra/kind/common.sh'));
  });

  afterEach(() => {
    rmSync(repoRoot, { recursive: true });
  });

  /** The names of the values files, in the order in which install_release gives them to helm. */
  const valuesFiles = () => {
    const script = `
      set -euo pipefail
      source "$1/infra/kind/common.sh"
      helm() { printf '%s\\n' "$@"; }
      install_release
    `;
    const helmArguments = execFileSync('bash', ['-c', script, 'bash', repoRoot], {
      encoding: 'utf8',
    }).split('\n');
    return helmArguments
      .filter((_, index) => helmArguments[index - 1] === '--values')
      .map((path) => path.split('/').at(-1));
  };

  it('uses only values-dev.yaml without a local file', () => {
    expect(valuesFiles()).toEqual(['values-dev.yaml']);
  });

  it('puts values-local.yaml last, so it overrides values-dev.yaml', () => {
    writeFileSync(join(chart, 'values-local.yaml'), 'web: {}\n');

    expect(valuesFiles()).toEqual(['values-dev.yaml', 'values-local.yaml']);
  });
});
