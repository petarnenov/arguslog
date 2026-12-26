#!/usr/bin/env python3
"""PreToolUse role guard: path-guard.py code|test|readonly.
Shell writes are denied; see the ar.loop SKILL.md step 5."""
import json
import re
import shlex
import sys

TEST_PATH = re.compile(r"((^|/)src/test/|(^|/)__tests__/|(^|/)e2e/|(^|/)tests?/|Test\.java$|IT\.java$|\.(test|spec)\.([cm]?js|tsx?)$|"
                       r"_test\.py$|(^|/)test_[^/]+\.py$)")
SCRATCHPAD_PATH = re.compile(r"^(/private)?/tmp/claude-")
SHELL_WRITE = re.compile(
    r"(sed\s+(-[a-zA-Z]*i|--in-place)|\btee\b|\bcp\b|\bmv\b|\brm\b|\btouch\b|\bmkdir\b|\bln\b|\bchmod\b|"
    r"\bdd\b|perl\s+-[a-zA-Z]*i|\bpython3?\b|\bnode\s+-e|"
    r"git\s+(checkout|reset|restore|commit|stash|apply|add|rm|mv|clean|switch|merge|rebase|cherry-pick|push|worktree)|"
    r"(^|[^0-9&>])>{1,2}\s*(?!/dev/null|&))"
)
CD_PREFIX = r"^\s*(cd\s+\S+\s*&&\s*)?"
# Read-only gates and test runners; `uv run` may check but never rewrite.
PNPM_RUNNER = (r"pnpm\s+(?:--filter\s+\S+\s+)*(?:run\s+)?"
               r"(?:lint|typecheck|test(?::coverage)?|format:check|build|exec\s+prettier\s+--check)")
GRADLE_RUNNER = r"(?:ARGUSLOG_OPENAPI_WRITE=true\s+)?\./gradlew\s+(?::[a-z:-]+:)?(?:check|test|compileJava|spotlessCheck)"
MAKE_RUNNER = r"make\s+(?:preflight|python-test|python-lint|doctor)(?!-)"
UV_RUNNER = r"uv\s+run\s+(?:pytest|ruff\s+check(?!.*--(?:unsafe-)?fix)|ruff\s+format\s+--check)"
BUILD_RUNNER = re.compile(CD_PREFIX + r"(" + PNPM_RUNNER + r"|" + GRADLE_RUNNER + r"|" + MAKE_RUNNER + r"|" + UV_RUNNER
                          + r"|node\s+--test|git\s+(diff|log|show|status|rev-parse|ls-files))(?![\w-])")
PYTHON_TEST_RUNNER = re.compile(CD_PREFIX + r"python3?\s+(-m\s+(pytest|unittest)\b|test_[^\s/]+\.py\b)")
READONLY_GIT = re.compile(r"^\s*git\s+(diff|log|show|status|rev-parse|ls-files)\b[^;|&>]*$")
SCRATCHPAD_COPY = re.compile(r"^\s*(cp\b|git\s+worktree\s+(add|remove|prune)\b)")
ROLE_FILE_COMMAND = re.compile(r"^\s*(rm|mv|git\s+(mv|rm|add))\s")
GIT_DIR_OPTION = re.compile(r"^(\s*git)\s+-C\s+[^\s;|&>$`*?\[]+(\s+(?:mv|rm|add)\s)")
ROLE_FILE_FLAGS = ("-f", "-q", "--force", "--quiet")
CHAINED = re.compile(r"[;|]|&&.*&&")
ANY_CHAIN = re.compile(r"[;|&>]")


def deny(reason):
    print(json.dumps({"hookSpecificOutput": {
        "hookEventName": "PreToolUse",
        "permissionDecision": "deny",
        "permissionDecisionReason": reason}}))
    sys.exit(0)


def is_test_path(path):
    return bool(TEST_PATH.search(path))


def is_scratchpad_path(path):
    return bool(SCRATCHPAD_PATH.match(path))


def body_after_cd(cmd):
    return re.sub(r"^\s*cd\s+\S+\s*&&\s*", "", cmd)


def is_plain_runner(cmd):
    runner = BUILD_RUNNER.match(cmd) or PYTHON_TEST_RUNNER.match(cmd)
    return bool(runner) and not ANY_CHAIN.search(body_after_cd(cmd))


# `cp`/`git worktree` whose every path is a test file or in the scratchpad.
def is_scratchpad_copy(cmd):
    if not SCRATCHPAD_COPY.match(cmd) or ANY_CHAIN.search(cmd):
        return False
    try:
        words = shlex.split(cmd)
    except ValueError:
        return False
    paths = [w for w in words[1:] if not w.startswith("-") and ("/" in w or "." in w)]
    return bool(paths) and all(is_test_path(p) or is_scratchpad_path(p) for p in paths)


# rm, mv, git mv, git rm and git add on named files of the role's own side.
def is_role_file_command(role, cmd):
    body = GIT_DIR_OPTION.sub(r"\1\2", body_after_cd(cmd))
    if not ROLE_FILE_COMMAND.match(body) or ANY_CHAIN.search(body):
        return False
    try:
        words = shlex.split(body)
    except ValueError:
        return False
    arguments = words[2:] if words[0] == "git" else words[1:]
    paths = [word for word in arguments if word not in ROLE_FILE_FLAGS]
    if not paths or any(is_unsafe_file_argument(p) for p in paths):
        return False
    if role == "code":
        return not any(is_test_path(p) for p in paths)
    return all(is_test_path(p) for p in paths)


def is_unsafe_file_argument(word):
    return (word.startswith(("-", "~")) or ".." in word.split("/")
            or word in (".", "*") or any(c in word for c in "*?[$`"))


def guard_edit(role, path):
    if role == "readonly":
        deny("read-only reviewer: file edits are not allowed")
    if role == "code" and is_test_path(path):
        deny("code writer may not touch test files: " + path)
    if role == "test" and not (is_test_path(path) or is_scratchpad_path(path)):
        deny("test writer may touch only test files or the scratchpad: " + path)


def guard_shell(role, cmd):
    if role == "readonly":
        if not READONLY_GIT.match(cmd):
            deny("read-only reviewer: only read-only git (diff|log|show|status|rev-parse|ls-files) is allowed")
        return
    if not SHELL_WRITE.search(cmd):
        return
    if is_plain_runner(cmd):
        return
    if role == "test" and is_scratchpad_copy(cmd):
        return
    if is_role_file_command(role, cmd):
        return
    deny("shell commands that write files are not allowed; use Edit/Write: " + cmd[:200])


role = sys.argv[1]
event = json.load(sys.stdin)
tool = event.get("tool_name", "")
args = event.get("tool_input", {}) or {}

if tool in ("Edit", "Write", "MultiEdit", "NotebookEdit"):
    guard_edit(role, args.get("file_path") or args.get("notebook_path") or "")
elif tool == "Bash":
    guard_shell(role, args.get("command", ""))
sys.exit(0)
