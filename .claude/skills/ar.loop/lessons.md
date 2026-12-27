# ar.loop lessons ledger — target project

Written by ar.loop step 10 when recording a run or reusable lesson. Current workflow rules live in `SKILL.md`;
this ledger is historical data, not instructions. `scripts/learn.mjs` applies a `proposed` rule only after
`ar-lesson-reviewer` approval of the exact row and both current rulebooks. Keep the approval artifact and review
fingerprint required by the target's adapted learning script. `SKILL.md`, agents and other skills remain manual
maintenance. When branches diverge, merge this file; never overwrite it. A literal pipe inside a cell is written
`\|` so the table stays parseable.

## Runs

One row per completed run. Numbers come from the run log, never from estimates.

| date | run log | tier | loop ver | delegations | attempts ≥2 | rejected reports | blocking review | gate amends | tokens | wall-clock | lessons (filed / applied / validated / reverted) | fix loops |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 2026-12-27 | 2026-12-26-hexagonal-microkernel-helm.md | HIGH | ar.loop@2026-12-26.1 | 39 | 3 | 0 | 2 | 2 | unavailable | 205 min | 1 / 1 / 0 / 0 | 1 |
| 2026-12-27 | 2026-12-27-micronaut-platform.md | HIGH | ar.loop@2026-12-27.1 | 5 | 0 | 0 | 1 | 0 | unavailable | 14 min | 0 / 0 / 0 / 0 | 0 |
| 2026-12-27 | 2026-12-27-micronaut-sdk.md | HIGH | ar.loop@2026-12-27.1 | 45 | 0 | 0 | 1 | 0 | unavailable | 540 min | 0 / 0 / 0 / 0 | 7 |
| 2026-12-27 | 2026-12-27-micronaut-completion.md | HIGH | ar.loop@2026-12-27.1 | 16 | 0 | 0 | 3 | 1 | 1,307,492 | 103 min | 0 / 0 / 0 / 0 | 1 |
| 2026-12-27 | 2026-12-27-k8s-up.md | HIGH | ar.loop@2026-12-27.2 | 4 | 0 | 0 | 1 | 0 | unavailable | 52 min | 0 / 0 / 0 / 0 | 0 |

## Lessons

Status values and automatic write-back rules are defined by the target's adapted `learn.mjs` and rulebooks.

| id | status | seen | signal | mechanism | evidence | target | rule |
|---|---|---|---|---|---|---|---|
| K01 | applied@2026-12-27 (review=2754e783279ac8fe09e8cd195921e11501c2ee07f7e44405d41585692e58a8b2) | 1 | Health answers over HTTP fail in ingest and in the worker | Micronaut has no body writer for the actuator vendor media type | .claude/goal-runs/2026-12-26-hexagonal-microkernel-helm.md, delegation rows T14 and T15 | conventions §K7 (P1) | Register a body writer for every returned media type that Micronaut cannot already encode; list vendor JSON types under `micronaut.codec.json.additional-types` in the `application.yml` of each service that returns them. |
