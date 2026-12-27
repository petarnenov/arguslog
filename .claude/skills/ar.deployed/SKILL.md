---
name: ar.deployed
description: 'Show which arguslog deployables and branches are deployed on a QA namespace and save the answer as a Slack draft the user publishes under their own name: one project@branch line per repository with its commit and Sofia deploy time. Use for "/ar.deployed <namespace> <slack-channel>", "what is deployed on <namespace>", "which branches are on <namespace>" while working in this repository.'
argument-hint: '<qa-namespace> <slack-channel>'
---

LOOP: ar.deployed@2026-12-26.1

# AR Deployed — what runs on a QA namespace, as a Slack draft

Answer "which project and branch is on `<namespace>` right now" with a short English message and leave it
as a draft in Slack. `$ARGUMENTS` holds the request in any language and shape, for example
`<namespace> #<channel>` or `show what is deployed on <namespace> in #<channel>`.

The message is the user's to publish: the skill writes the draft and never sends, schedules or edits a
Slack message.

## Hosts

|             | Claude Code                                           | Codex CLI                                                                                           | Copilot CLI              |
| ----------- | ----------------------------------------------------- | --------------------------------------------------------------------------------------------------- | ------------------------ |
| invoke      | `/ar.deployed <request>`                              | `$ar.deployed <request>` (skill read through `.agents/skills/ar.deployed`)                          | `/ar.deployed <request>` |
| GitHub      | `gh` with `GH_HOST=github.com` (the script sets it)   | same                                                                                                | same                     |
| Slack draft | claude.ai Slack connector: `slack_send_message_draft` | a draft tool of a configured Slack MCP server; without one, print the message for the user to paste | same as Codex            |

Never claim a draft that was not created.

**Target status.** TODO(target): arguslog has no QA namespace; it deploys with the Helm chart through
`.github/workflows/helm-deploy.yml` (manual, into a GitHub environment). `REPOS` in `scripts/deployed.mjs` is
therefore empty and the script stops with exit code 3. Whether those deploys leave GitHub deployment records is not
verified, so the data source of this skill must be confirmed or redesigned before a repository is added.

## What the message says

The data comes only from the deployment records of the repositories of `petarnenov` on GitHub; the
catalog is `REPOS` in `scripts/deployed.mjs`. For each repository the script takes the newest deployment to the
namespace whose latest status is `success`, so a failed or still running deploy does not hide the one that is
actually there.

```
**Environment _<namespace>_ — deployed projects** (as of 27.11.2026, 22:30)
- **<repository>**@`<branch>` · `21d93e9` · 27.11, 21:52
- **<repository>**@`<branch>` · `fcce64f` · 27.11, 16:10
_Not deployed:_ <repository>, <repository>
```

Times are Europe/Sofia. The text is standard Markdown, which the draft tool turns into Slack formatting.

## Procedure

### 1. Read the request

Extract the namespace and the Slack channel or person. Both are required: ask for whichever is missing
(TODO(target): no team channel is established, so there is no default). Resolve a channel with
`slack_search_channels` and a person with `slack_search_users`.

### 2. Build the message (read-only)

```bash
node .claude/skills/ar.deployed/scripts/deployed.mjs --env <namespace>
```

- Exit `0`: stdout is the complete message.
- Exit `1`: at least one repository could not be read. The message names it under `_No data from GitHub:_`;
  the technical detail is on stderr. Tell the user which repositories are missing, in plain words, and create
  the draft only if they still want the incomplete message.
- Exit `2`: the namespace is not valid; ask for it again.
- Exit `3`: no repository is configured in `REPOS`; report the TODO(target) above and stop without a draft.

### 3. Save the draft

Call `slack_send_message_draft` with the channel id and the script's stdout, unchanged, as `message`.

- `attached_draft_exists`: the channel already holds a draft of the user. Leave it alone, say so, and show
  the message in the conversation so the user can paste it.
- `not_in_channel`, `channel_not_found`: say that the user cannot write in that channel and show the message.
- Any other failure: say that the draft was not created and show the message. Do not quote the tool's error.

### 4. Report

Show the message, name the channel and give the link the draft tool returned. Say that it is a draft waiting
in the user's _Drafts & Sent_ and that nothing was posted.

## Done when

- The message for the namespace is shown to the user and is saved as a draft in the chosen channel, or the user
  has been told why no draft exists.
