#!/usr/bin/env python3
"""PreToolUse hook: confine Claude Code to a set of safe working roots, block a
small floor of always-sensitive files even inside those roots, and block
destructive shell commands everywhere. Exits 2 to deny.

Model:
  * Confinement  - any path outside the allowed roots is denied. This is the
                   primary boundary: Claude works inside the safe zone you keep
                   clean, and cannot read/write/shell-touch anything else.
  * Relaxed      - inside the allowed roots the old sensitive-pattern denylist
                   (.env, application*.yaml, keystores, /resources/, /secrets/)
                   no longer applies. You own the contents of the safe zone.
  * Hard secrets - a short list stays blocked even inside an allowed root,
                   chiefly ~/.claude/.credentials which lives under an
                   operational root.
  * Destructive  - a set of dangerous shell commands is blocked everywhere.
"""
import os
import sys
import json
import re
import time

HOME = os.path.expanduser("~")
AUDIT_LOG = os.path.join(HOME, ".claude/hooks/logs/deny.log")


def normalize_path(raw: str, base: str = None) -> str:
    if not raw:
        return raw
    expanded = os.path.expanduser(os.path.expandvars(raw))
    if base and not os.path.isabs(expanded):
        expanded = os.path.join(base, expanded)
    try:
        if os.path.exists(expanded):
            return os.path.realpath(expanded)
        return os.path.abspath(expanded)
    except OSError:
        return expanded


# Roots Claude may touch. Everything else is denied.
#   SAFE_ROOTS         - the working area you keep clean for Claude.
#   OPERATIONAL_ROOTS  - dirs Claude Code itself needs to function.
SAFE_ROOTS = [
    normalize_path("~/tsasfalvi_claude"),
]
OPERATIONAL_ROOTS = [
    normalize_path("~/.claude"),  # memory, plans, todos, session state
    normalize_path("/tmp"),
    normalize_path("/var/tmp"),
]
ALLOWED_ROOTS = SAFE_ROOTS + OPERATIONAL_ROOTS

# Blocked even inside an allowed root. Matched against normalized absolute paths.
# Chiefly guards ~/.claude/.credentials (which sits under an operational root);
# the rest live outside the roots and are already covered by confinement, but
# are listed for defense in depth.
HARD_SECRET_PATTERNS = [
    re.compile(r"/\.claude/\.credentials"),
    re.compile(r"/\.ssh/"),
    re.compile(r"/\.aws/"),
    re.compile(r"/\.gnupg/"),
    re.compile(r"/\.config/gcloud/"),
    re.compile(r"/\.netrc$"),
    re.compile(r"/\.docker/config\.json$"),
    re.compile(r"/\.kube/config$"),
    re.compile(r"/\.git-credentials$"),
    re.compile(r"/\.(bash|zsh|sh|fish)_history$"),
    re.compile(r"^/etc/(passwd|shadow)$"),
]

# Loose, unanchored variants for scanning a Bash command string, so embedded
# references (e.g. inside quotes/parens like open('~/.ssh/id_rsa')) are caught
# even when they are not standalone path tokens.
BASH_HARD_SECRET_PATTERNS = [
    re.compile(r"(?<![\w.])\.ssh/"),
    re.compile(r"(?<![\w.])\.aws/"),
    re.compile(r"(?<![\w.])\.gnupg/"),
    re.compile(r"\.config/gcloud/"),
    re.compile(r"\.claude/\.credentials"),
    re.compile(r"(?<![\w.])\.netrc\b"),
    re.compile(r"\.docker/config\.json\b"),
    re.compile(r"(?<![\w.])\.kube/config\b"),
    re.compile(r"(?<![\w.])\.git-credentials\b"),
    re.compile(r"(?<![\w.])\.(bash|zsh|sh|fish)_history\b"),
    re.compile(r"(?<![\w/])/etc/(passwd|shadow)\b"),
]

# Destructive command patterns (blocked everywhere).
BASH_DESTRUCTIVE_PATTERNS = [
    re.compile(r"rm\s+-rf"),
    re.compile(r"curl\s+.*\|\s*(bash|sh|python3?|node)"),
    re.compile(r"wget\s+.*\|\s*(bash|sh|python3?|node)"),
    re.compile(r"base64\s+-d.*\|\s*(bash|sh|python3?|node)"),
    re.compile(r"eval\s*[\$(`]"),
    re.compile(r"(^|;|&&|\|\|)\s*sudo\s+"),
    re.compile(r"git\s+push\s+--force"),
    re.compile(r"chmod\s+777"),
    re.compile(r">\s*/etc/"),
    re.compile(r"dd\s+.*of=/dev/"),
    re.compile(r"mkfs"),
    re.compile(r">\s*/dev/sd[a-z]"),
    re.compile(r"\b(shutdown|reboot|halt|poweroff)\b"),
    re.compile(r"crontab\s+-r"),
    re.compile(r"history\s+-[cw]"),
    re.compile(r"iptables\s+-F"),
]

PATH_TOOLS = {"Read", "Glob", "Grep", "Edit", "Write"}


def under_allowed_root(path: str) -> bool:
    if not path:
        return False
    for root in ALLOWED_ROOTS:
        if path == root or path.startswith(root + os.sep):
            return True
    return False


def is_hard_secret(path: str) -> bool:
    return any(p.search(path) for p in HARD_SECRET_PATTERNS)


def path_denied(path: str):
    """Return a reason string if this normalized path must be denied, else None."""
    if not path:
        return None  # cwd-relative op with no explicit target; allow.
    if is_hard_secret(path):
        return "hard-secret"
    if not under_allowed_root(path):
        return "outside-safe-roots"
    return None


def looks_like_path(tok: str) -> bool:
    return tok.startswith(("/", "~", "$HOME", "${HOME}"))


def bash_path_candidates(command: str):
    """Yield explicit-path tokens from a Bash command: tokens that begin with
    /, ~, or $HOME, plus the value half of key=value tokens (e.g. of=/dev/sda).
    Bare words, relative paths, URLs and flags are intentionally skipped."""
    for raw_tok in command.split():
        tok = raw_tok.strip("\"'`()<>;|&")
        parts = [tok]
        if "=" in tok:
            parts.append(tok.split("=", 1)[1])
        for part in parts:
            if part and looks_like_path(part):
                yield part


def audit(tool: str, target: str, pattern: str) -> None:
    # Append-only JSONL; never log raw command text (may contain secrets).
    try:
        os.makedirs(os.path.dirname(AUDIT_LOG), exist_ok=True)
        with open(AUDIT_LOG, "a") as f:
            f.write(json.dumps({
                "ts": int(time.time()),
                "tool": tool,
                "target": target[:256],
                "pattern": pattern,
            }) + "\n")
    except OSError:
        pass


try:
    data = json.load(sys.stdin)
except Exception:
    # Fail closed on malformed input.
    print("Hook error: invalid JSON on stdin", file=sys.stderr)
    sys.exit(2)

tool = data.get("tool_name", "")
tool_input = data.get("tool_input", {}) or {}
cwd = data.get("cwd") or os.getcwd()

matched_pattern = None
target_for_log = ""

if tool in PATH_TOOLS:
    if tool == "Grep":
        raw = tool_input.get("path", "")
    elif tool == "Glob":
        raw = tool_input.get("path", "") or tool_input.get("pattern", "")
    else:
        raw = tool_input.get("file_path", "")
    if raw:
        path = normalize_path(raw, base=cwd)
        target_for_log = path
        reason = path_denied(path)
        if reason:
            matched_pattern = reason
elif tool == "Bash":
    command = tool_input.get("command", "")
    target_for_log = "<bash>"
    # 1. Destructive commands.
    for pattern in BASH_DESTRUCTIVE_PATTERNS:
        if pattern.search(command):
            matched_pattern = pattern.pattern
            break
    # 2. Embedded hard-secret references.
    if not matched_pattern:
        for pattern in BASH_HARD_SECRET_PATTERNS:
            if pattern.search(command):
                matched_pattern = pattern.pattern
                break
    # 3. Explicit path tokens outside the allowed roots.
    if not matched_pattern:
        for cand in bash_path_candidates(command):
            reason = path_denied(normalize_path(cand, base=cwd))
            if reason:
                matched_pattern = reason
                break

if matched_pattern:
    audit(tool, target_for_log, matched_pattern)
    print(f"Blocked by pattern: {matched_pattern}", file=sys.stderr)
    sys.exit(2)
