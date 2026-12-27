# ar.loop host wiring

The workflow in `SKILL.md` is shared across supported hosts. This file records repository-owned paths and wiring; host CLI behavior and available integrations may vary by installation, so verify them in the current host before relying on a hook or connector.

|                  | Claude Code                                                                                                                                | Codex CLI                                                               | GitHub Copilot CLI                                                          |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------- | --------------------------------------------------------------------------- |
| invoke           | `/ar.loop <goal>`                                                                                                                          | `$ar.loop <goal>`                                                       | `/ar.loop <goal>`                                                           |
| canonical skills | `.claude/skills/`                                                                                                                          | `.claude/skills/` through `.agents/skills/` symlinks                    | `.claude/skills/`                                                           |
| repo guidance    | `CLAUDE.md`, which imports `AGENTS.md`                                                                                                     | `AGENTS.md`                                                             | `AGENTS.md`                                                                 |
| canonical agents | `.claude/agents/*.md`                                                                                                                      | `.claude/agents/*.md`, rendered into `.codex/agents/`                   | `.claude/agents/*.md`, rendered into `.github/agents/`                      |
| renderer         | `.claude/skills/ar.loop/scripts/render-agents.mjs`                                                                                         | same renderer                                                           | same renderer                                                               |
| G1 hook config   | skill frontmatter and `.claude/skills/ar.loop/scripts/g1-spec-review-hook.mjs`                                                             | `.codex/hooks.json`                                                     | `.github/hooks/ar-loop.json`                                                |
| run close hook   | skill frontmatter (Stop) and `.claude/skills/ar.loop/scripts/run-close-hook.mjs`                                                           | `.codex/hooks.json` (Stop), trust once with `/hooks`                    | none (no Stop event); pre-flight reports the unclosed run at the next start |
| ADR gate         | checked once inside the step 7 review and step 8 fix confirmations; closing contract (`ADR-review: PASS`) via `run-close-hook.mjs` on Stop | same: review text and closing contract via `run-close-hook.mjs` on Stop | same: review text and closing contract via pre-flight (no Stop event)       |
| path guard       | `.claude/hooks/path-guard.py`                                                                                                              | role boundary in the agent prompt plus diff review                      | role boundary in the agent prompt plus diff review                          |
| run logs         | `.claude/goal-runs/` (ignored by the repository `.gitignore`)                                                                              | same                                                                    | same                                                                        |

All three hosts follow the lesson evidence format in `SKILL.md` (Durable state) and run the same
`sh .claude/skills/ar.loop/scripts/ar-node.sh learn.mjs validate` after preflight. The main conversation
records applicability, actual use, observed results and recurrence. No hook supplies or infers evidence.
Copilot uses the same step 10 and next-start audit even without a Stop event.

Run `node .claude/skills/ar.loop/scripts/preflight.mjs --hooks` to inspect the configured hooks.
The repository tracks no ADR register, so the ADR gate stays inactive until an `adr` directory is tracked.
ADR review remains part of step 7 and fix confirmation on every host. No separate per-writer hook is used.
Claude skill hooks report a fixed error when Node is unavailable. Codex and Copilot use their repository
registrations and require Node on PATH.

Canonical agents are maintained in `.claude/agents/`. The renderer writes `.codex/agents/`, `.codex/config.toml` and `.github/agents/`. After changing an agent, run the repository renderer from the root and review generated adapters. Do not edit rendered adapters by hand. Preserve existing host configuration when merging hook or agent registrations.

The project package contains Jira helpers, but the availability and authentication of issue-tracker tools are host-specific. Read helper instructions before any external write; comments and estimates require their documented confirmation gates. If a required read-only integration is unavailable, record that limitation and continue with repository evidence where possible.

The G1 and run close hooks look for run logs in the session's project directory. In a session whose project directory is not the task worktree they do not see the run, so its G1 and closing contracts are checked by hand (`SKILL.md`, Start and resume).

Do not claim a hook is active because its config file exists. Check the running host's hook/trust state. Where a hook is unavailable, the written G1 and role-boundary rules still apply.
