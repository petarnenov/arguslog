---
name: ar.deploy
description: 'Deploy arguslog deployables to a QA namespace from given branches: plan the per-project GitHub Actions dispatches, always ask which namespace and which Slack channel, announce the deploy there, start the real deploy, watch it and post the results. Use for "/ar.deploy <env> <branch | project=branch ...>", "deploy <namespace> with <branch>", "redeploy <namespace>" while working in this repository.'
argument-hint: '<qa-namespace> <shared-branch | project=branch ...> [options]'
---

LOOP: ar.deploy@2026-12-26.1

# AR Deploy — QA deploys

Deploy one QA namespace with chosen projects and branches, tell the team in Slack, and start the real
deploy. `$ARGUMENTS` holds the request in any language and shape, for example
`<namespace> <branch>`, `<namespace> <project>=<branch> <project>=<branch>`, or
`redeploy <namespace> with <branch> only <project>`.

A deploy replaces what testers and other developers are using right now, so the team hears about it
before it starts, and nothing is dispatched until the user confirms the exact plan.

**Target status.** TODO(target): arguslog has no QA namespace, so the catalog is empty and `plan` and
`apply` stop with exit code 3; nothing is dispatched. The repository deploys with the Helm chart
`infra/helm/arguslog` instead: `.github/workflows/images.yml` publishes the images on a push to `main` or a `v*`
tag, and `.github/workflows/helm-deploy.yml` is manual (`workflow_dispatch`, inputs `environment`, `image-tag`
and `namespace`). It takes one image tag for the whole chart, a GitHub environment and a namespace, not a
namespace with a branch per project, so this skill must be redesigned before it can drive it. Never point it at a
guessed workflow.

## Hosts

|                   | Claude Code                                                                                                                                                         | Codex CLI                                                                                                          | Copilot CLI                                                |
| ----------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------ | ---------------------------------------------------------- |
| invoke            | `/ar.deploy <request>`                                                                                                                                              | `$ar.deploy <request>` (skill read through `.agents/skills/ar.deploy`)                                             | `/ar.deploy <request>`                                     |
| GitHub            | `gh` with `GH_HOST=github.com` (the script sets it)                                                                                                                 | same                                                                                                               | same                                                       |
| Slack             | claude.ai Slack connector: `slack_send_message` to the channel the user chose, resolved with `slack_search_channels` (TODO(target): no team channel is established) | Slack MCP server if one is configured; otherwise print the final message and wait until the user says it is posted | same as Codex                                              |
| confirmation tool | `AskUserQuestion` (_Deploy_ / _Edit_ / _Cancel_)                                                                                                                    | `request_user_input`                                                                                               | `ask_user`; when unavailable, plain-text question and wait |
| background watch  | Bash `run_in_background`                                                                                                                                            | background shell, or run `watch` in the foreground                                                                 | same as Codex                                              |

Never claim a Slack post or a dispatch that did not happen. If Slack cannot be reached, say so and let
the user decide whether to deploy without the announcement.

## Projects

The catalog lives in `scripts/deploy.mjs` (`PROJECTS`) and is empty (TODO(target)). Each entry, added
only from a verified workflow file, names:

| Field             | Meaning                                                                |
| ----------------- | ---------------------------------------------------------------------- |
| key and `aliases` | the project name used in requests, for example a service such as `api` |
| `repo`            | repository of `petarnenov` that owns the workflow                      |
| `workflow`        | the `workflow_dispatch` workflow file                                  |
| `envInput`        | the workflow input that carries the namespace                          |
| `inputs`          | fixed inputs a redeploy sends                                          |
| `explicitOnly`    | deploy only when named, never with a shared branch                     |

- A **shared branch** without named projects deploys every catalog project except `explicitOnly` ones.
- **Named projects** deploy only those; each takes its own branch (`project=branch`) or the shared one.
- Inputs change per run with `--set <project>.<INPUT>=<value>`.
- Libraries (`lib/`, `packages/`), SDKs, the CLI and the browser extension are not deployed; they are released
  through the tag-driven `release-*.yml` workflows. When a request names one, say so and leave it to the user.

## Script

`node .claude/skills/ar.deploy/scripts/deploy.mjs <command> ...` (Node and `gh` required):

- `plan --env <qa-namespace> [--branch <shared>] [--project <name>[=<branch>]]... [--set <project>.<INPUT>=<value>]...`
  checks the request and every branch read-only and prints the plan as JSON.
- `apply <same arguments as plan>` repeats the checks, dispatches one workflow per project and prints the
  runs as JSON.
- `watch --run <repo>:<run-id> [--run ...] [--interval <seconds>]` waits for every run and prints the
  conclusions as JSON.

Exit codes: `0` OK, `1` a check or a run failed, `2` invalid arguments, `3` no deployable project is
configured in `PROJECTS`.

## Fixed rules

- **Always ask for the namespace and the Slack channel.** Both are asked on every run, before the plan,
  even when the request names them; never take them from an earlier deploy, memory, the current branch or a
  default. The plan, the post and the dispatch use only the answers.
- **QA only.** The script refuses any namespace that is not `qa…` (TODO(target): confirm the naming if QA
  environments are ever added). Staging follows `main` and production is a manual maintainer action; never
  deploy either from this skill.
- **One confirmation covers the Slack post and the dispatch,** and it is given on the exact plan and message.
  Silence, an earlier approval or a different deploy is not a yes. Any change → show it again.
- **Destructive options need their own yes.** Any input that resets or replaces environment data (a database,
  a vector or graph store, an object store) is asked about separately, naming the data that is lost.
- **Never dispatch on another skill's or agent's behalf.** Only a direct request from the user in this
  conversation authorizes a deploy. `ar.loop`, `ar.merge` and the `ar-spring-*` agents never deploy.
- **No secrets in Slack or chat:** no tokens, client secrets, cookie secrets, database credentials, internal
  URLs or customer data. Namespace, branch, ticket and run links are fine.

## Procedure

### 1. Read the request

Extract the namespace, the projects and their branches, and any input overrides. Map names through the
catalog aliases; "all", "the whole stack" or no project list with one branch means the shared-branch form.
An empty catalog → stop here and report the TODO(target) above.

Then ask, in one question call, before anything else runs:

- **Namespace** — options: the one the request named (if any) first; free text allowed. Do not offer
  namespace names that are not verified for this repository.
- **Slack channel** — options: the one the request named (if any) first, and _No announcement_ (deploy
  without a post); free text allowed.

No answer → stop; do not plan. Also ask for a branch a named project is missing; never guess a branch from the
current checkout without confirming it. Note the issue number and a short purpose if the user
gave them (or the branch carries one) — the Slack message uses them.

### 2. Plan (read-only)

```bash
node .claude/skills/ar.deploy/scripts/deploy.mjs plan --env <ns> [--branch <shared>] \
  [--project <name>[=<branch>]]... [--set <project>.<INPUT>=<value>]...
```

The script validates the namespace, resolves the projects and checks that every branch exists in its
repository. It prints JSON with `steps`, `problems` and the exact `gh` commands. Any problem → report it and
stop; fix the request with the user and plan again.

### 3. Draft the Slack message

English, for the chosen channel, one message:

```
We will redeploy environment _<ns>_ with branch `<shared-branch>` (<KEY>, <purpose>) on these projects:
• <project>
• <project> — branch `<own-branch>`
I will post here when it finishes.
```

With per-project branches only, drop the shared branch from the first line and list each branch after its
project. Leave out the ticket part when there is none. Keep any extra context to one short line.

### 4. Confirm

Show the namespace, the Slack channel, the plan as a table (project, repository, branch, inputs) and the exact
Slack text, then ask once:
_Deploy_ (post and dispatch) / _Edit_ / _Cancel_.

### 5. Announce, then deploy

1. Post the message to the chosen channel; keep its `ts` and permalink.
2. Dispatch with the same arguments:
   ```bash
   node .claude/skills/ar.deploy/scripts/deploy.mjs apply <same arguments as plan>
   ```
   It re-checks the branches, dispatches one workflow per project, identifies each new run and prints JSON
   `runs[]` with `status` (`dispatched`, `dispatch-failed`, `run-not-found`), `id` and `url`.
3. Tell the user the run links. A `dispatch-failed` step usually means a namespace the workflow does not offer
   or a missing GitHub Environment; quote the error, do not retry blindly.

### 6. Watch and report

Start the watch in the background with every dispatched run:

```bash
node .claude/skills/ar.deploy/scripts/deploy.mjs watch --run <repo>:<id> [--run <repo>:<id>]...
```

When it finishes, reply in the announcement's thread (`thread_ts`) in English:
`The deploy on _<ns>_ finished:` followed by one line per project — `✅ <project>` or `❌ <project> (<conclusion>)` —
with its run link, plus any step that never started. Then give the user the same summary. A failed run is
reported as failed; never call the deploy done while a run is red.

## Done when

- The announcement is in the channel the user chose (or the user chose to skip it), every planned project has a run
  link or a reported dispatch error, and the thread reply carries the final result of every run.
- Or, while the catalog is empty, the user has been told that no deploy is configured and nothing was posted
  or dispatched.
