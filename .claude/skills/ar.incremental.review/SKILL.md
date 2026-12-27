---
name: ar.incremental.review
description: 'Review a claim, an analysis, written code or a similar work product, address every finding, and repeat review → findings → fixes until a review finds nothing. Each round uses a fresh, independent, read-only reviewer that also confirms the previous round''s fixes. Use for "/ar.incremental.review <target>", "$ar.incremental.review <target>", "review and address the findings until nothing remains", "review until clean", or when a change must be reviewed repeatedly until no finding remains.'
argument-hint: '<what to review: uncommitted diff (default), a commit range, file paths, or a claim/analysis in the conversation> [focus or criteria]'
---

LOOP: ar.incremental.review@2026-12-12.1

# Incremental review — review, address, repeat until clean

Bump `LOOP:` on every edit of this skill.

Conversation with the operator is in Bulgarian; identifiers, paths, code and quoted text stay as they are. Durable
artifacts (code, comments, commit messages, documents written to the repository) stay in English unless the
target itself is in another language.

## 1. Fix the target and the yardstick

- **Target.** Resolve what is reviewed and snapshot it in the scratch directory (the host's session scratchpad,
  otherwise `mktemp -d`):
  - code or documents in a repository: `git diff` of the working tree by default, or the commit range or paths
    the operator names, saved as `round-<n>.patch`;
  - a claim, an analysis or a plan from the conversation: its exact text, saved as `round-<n>.md`.
- **Yardstick.** Copy verbatim what the target must satisfy: the operator's request, acceptance criteria, the
  question an analysis answers, and the rule sources that apply (root and project-level `AGENTS.md`, cookbooks, rule files
  such as `.claude/skills/ar-micronaut-conventions/SKILL.md`, `.claude/skills/ar-micronaut-test-conventions/SKILL.md`
  and `.claude/skills/ar.loop/references/stack.md`, a skill's own hard rules). Do not invent extra criteria.
- **Scope.** Only what the target adds or changes is reviewed. Pre-existing issues outside it and proposals that
  widen the task are not findings; list them separately at the end.

## 2. Review round (fresh reviewer each round)

Delegate each round to a **new** read-only reviewer subagent; never reuse the previous round's reviewer, so no
round is anchored on an earlier verdict. For Java production or test code of this repository use `ar-micronaut-reviewer`;
otherwise a general-purpose agent. The delegation tool per host is in
`.claude/skills/ar.loop/references/hosts.md`.

The brief contains: the snapshot path, the yardstick verbatim, the scope rule, the round number and, from round 2
on, the log of earlier findings with what was done to each (fixed, how; or declined, why). The reviewer must:

- not edit anything; read files and run read-only commands only;
- verify every factual statement of the target against its source (code `file:line`, a document, command
  output) instead of trusting the wording;
- check that the target fully and faithfully meets the yardstick, is internally consistent, and that
  cross-references resolve;
- confirm each earlier fix and look for anything the fixes introduced;
- for a declined finding, accept the reason or re-raise it with new evidence;
- report first line `VERDICT=PASS|BLOCK FINDINGS=<n>`, then each finding as
  `id · severity (Must fix|Should fix|Suggestion) · location · problem · concrete correction`, then the checks
  that passed.

Save the report as `review-<n>.md` in the scratch directory.

## 3. Address the findings

- `FINDINGS=0` ends the loop (step 4).
- Otherwise address **every** finding, suggestions included: the loop ends only when a review finds nothing.
  Before changing anything, check the finding against the source yourself; a reviewer's claim is not proof.
- A finding that is wrong, out of scope or contradicts the operator's instruction is **declined**, with the
  evidence, and passed to the next round, never silently dropped.
- Keep each fix to the smallest change that resolves the finding; do not refactor around it.
- After the fixes, run the cheap checks the target has (compile, unit tests, linters, renderers, preflight) and
  record their result. A failing check is fixed before the next round.
- Append to the round log: finding id, severity, decision (fixed or declined), what changed or why not.
- Tell the operator in one line per round: round number, verdict, finding count, what was addressed.

Then start the next round with a new snapshot (step 2).

## 4. Stop conditions and report

- **Clean:** a round returns `FINDINGS=0`. Run the target's checks once more on the final state.
- **Stuck:** the same finding comes back after it was fixed or declined twice, or two rounds alternate between
  opposite corrections. Stop and ask the operator to decide that finding, with both positions and their evidence.
- **Long:** after ten rounds without a clean review, stop and ask the operator whether to continue.

Report in Bulgarian: a table of rounds (round, verdict, findings, what was addressed or declined), the final
verdict, the checks run on the final state with their results, declined findings with reasons, out-of-scope
observations, and the scratch paths of the reviews. Do not commit or push unless the operator asks.
