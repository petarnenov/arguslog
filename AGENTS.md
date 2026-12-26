# Arguslog — instructions for coding agents

Read [CONTRIBUTING.md](CONTRIBUTING.md) for the branch model, quality gates, coding conventions and commit style, and
[.github/copilot-instructions.md](.github/copilot-instructions.md) for the build commands, architecture and key
conventions. Both apply to every agent, whichever tool runs it. This file adds only how the `ar` delivery package works.

## Delivery package (ar)

- Invocation: `/ar.loop <goal or issue number>` in Claude Code and Copilot CLI, `$ar.loop` in Codex. Also
  `ar.commit`, `ar.merge`, `ar.incremental.review`, `ar.sync`, `ar.deploy`, `ar.deployed`, `ar.jira.comment`,
  `ar.jira.estimate.hh` and `ar.jira.retro`.
- Not usable yet: `ar.deploy` and `ar.deployed` expect QA namespaces, which this project does not have, and stop with
  exit code 3. The Jira skills need a Jira issue or board supplied by the user; this project tracks work in GitHub Issues.
- Canonical files: `.claude/skills/ar*`, `.claude/agents/ar-*.md` and `.claude/hooks/path-guard.py`.
- Generated or linked, never edited by hand: `.agents/skills/ar*` (links for Codex), `.codex/agents/`,
  `.codex/config.toml` and `.github/agents/`. After changing a canonical agent, run
  `node .claude/skills/ar.loop/scripts/render-agents.mjs`.
- Rulebooks: `.claude/skills/ar-spring-conventions/SKILL.md` for code and
  `.claude/skills/ar-spring-test-conventions/SKILL.md` for tests. They cover the Java, TypeScript and Python parts.
- Verified commands, gates and coverage policy: `.claude/skills/ar.loop/references/stack.md`.
- Codex runs the hooks in `.codex/hooks.json` only after they are trusted through `/hooks`.

## Boundaries

- Commit, push, open a Pull Request, deploy, tag or release only when the user asks for it.
- Do not lower a coverage threshold or skip a gate or git hook to make a change pass.
- Do not add AI attribution to commits, Pull Requests or comments.
- Keep secrets, tokens, real DSNs and customer event data out of code, tests, fixtures and logs.
