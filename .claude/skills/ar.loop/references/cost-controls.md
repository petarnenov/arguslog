# Cost controls — ar.loop

Read when planning delegations, selecting a model or recording usage. Keep these controls outside routine implementation briefs; pass only selected routing and accounting requirements.

## Model routing

`ar-micronaut-writer` and `ar-micronaut-test-writer` default to the model declared in their canonical agent files for LOW/MEDIUM work; `ar-micronaut-reviewer` follows its declared reviewer model. Select a stronger supported model for HIGH-risk security, authorization, shared contract, schema, secret-handling or deployment work when the host permits it. After a substantive correctness failure, reuse the task and evidence with a stronger model; do not reset retries.

The agents are project-level (`.claude/agents/ar-*.md`), so model defaults in their frontmatter apply to everyone who clones the repo; override per delegation with the host's supported option rather than editing the shared file.

## Usage records

Record under `## Cost` of the run log: delegation count, maximum parallelism, per-agent tokens and duration as the host reports them, and whole-session usage when available. Missing counters are `unavailable`, never estimated. Count parent and children separately; never sum a parent total that already includes children. Inline work is never recorded as zero usage.

## Context and integrations

Briefs contain owned criteria, allowed files, base, components and exact root commands from `references/stack.md`, relevant findings and evidence paths. Give delegated workers the documented repository commands from `references/stack.md`, run from the repository root. Avoid full conversation forks when a focused context is supported. Group related tasks without merging ownership; reuse agents for follow-ups. One coherent review covers the settled change across components.

Ticket work uses the configured issue-tracker tools. Repository-host review or CI inspection uses the host CLI and remote configured for this checkout; do not assume a host, project key or board from another repository. Browser work only when the goal asks for it, with the available browser skill.

## Build ownership

One integrated build/test owner at a time per component. Task agents may inspect and edit their assigned files, but the main conversation coordinates repository-root builds and tests to avoid competing Turbo or Gradle processes. The test-writer's coverage run (`test:coverage` for TypeScript) counts as that project's integrated test and coverage gate while its tree fingerprint (stack.md) matches the settled tree; otherwise the main conversation runs it once on the settled change, never `test` and `test:coverage` both for the same project and tree. Read the coverage report the documented target writes rather than assuming its location.

## Canonical files

Everything ar.loop needs is inside this repository: `.claude/skills/ar.loop/**`, the target code/test rulebooks, `.claude/agents/ar-*.md` and `.claude/hooks/path-guard.py`. Codex and Copilot adapters live in `.agents/skills/`, `.codex/agents/`, `.codex/hooks.json`, `.github/agents/` and `.github/hooks/`; renderer-owned outputs must be regenerated from canonical files and reviewed. Run logs and lessons are shared through git. Preserve existing target history and merge rows when branches diverge.
