# Arguslog — instructions for coding agents

Read [CONTRIBUTING.md](CONTRIBUTING.md) for the branch model, quality gates, coding conventions and commit style, and
[.github/copilot-instructions.md](.github/copilot-instructions.md) for the build commands, architecture and key
conventions. Both apply to every agent, whichever tool runs it. This file adds the worktree rule, how the `ar` delivery
package works and the boundaries.

## Worktree (mandatory for every change)

- Make every change to this repository, of any size, in a separate git worktree on its own branch. Never edit files,
  switch branches or stash in the main checkout: the user runs the dev stack (`make`) from it.
- Before the first edit run `git rev-parse --path-format=absolute --git-dir --git-common-dir`. Two equal paths mean the
  main checkout: stop and create the worktree first.
- Create it next to the main checkout from the current remote `main`, whatever branch the main checkout is on:
  `git fetch origin`, then `git worktree add --no-track -b <branch> ../arguslog-<task> origin/main`.
- Give subagents the absolute worktree path and forbid edits outside it.
- After the branch is merged successfully, delete its worktree. Confirm the merge first (the Pull Request is merged, or
  `git merge-base --is-ancestor <branch> origin/main` succeeds after `git fetch`) and that `git status` in the worktree is
  clean, then run `git worktree remove <path>` and `git branch -d <branch>`. Never force either command: if one refuses,
  stop and tell the user why.
- Only an explicit request of the user for that task allows work in the main checkout.

## Delivery package (ar)

- Invocation: `/ar.loop <goal or issue number>` in Claude Code and Copilot CLI, `$ar.loop` in Codex. Also
  `ar.commit`, `ar.merge`, `ar.incremental.review`, `ar.sync`, `ar.jira.comment`, `ar.jira.estimate.hh` and `ar.jira.retro`.
- The Jira skills need a Jira issue or board supplied by the user; this project tracks work in GitHub Issues.
- Canonical files: `.claude/skills/ar*`, `.claude/agents/ar-*.md` and `.claude/hooks/path-guard.py`.
- Generated or linked, never edited by hand: `.agents/skills/ar*` (links for Codex), `.codex/agents/`,
  `.codex/config.toml` and `.github/agents/`. After changing a canonical agent, run
  `node .claude/skills/ar.loop/scripts/render-agents.mjs`.
- Rulebooks: `.claude/skills/ar-micronaut-conventions/SKILL.md` for code and
  `.claude/skills/ar-micronaut-test-conventions/SKILL.md` for tests. They cover the Java, TypeScript and Python parts.
- Verified commands, gates and coverage policy: `.claude/skills/ar.loop/references/stack.md`.
- Codex runs the hooks in `.codex/hooks.json` only after they are trusted through `/hooks`.

## Boundaries

- Commit, push, open a Pull Request, tag or release only when the user asks for it.
- Do not lower a coverage threshold or skip a gate or git hook to make a change pass.
- Do not add AI attribution to commits, Pull Requests or comments.
- Keep secrets, tokens, real DSNs and customer event data out of code, tests, fixtures and logs.
