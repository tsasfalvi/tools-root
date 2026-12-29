---
name: retro
description: Session retrospective and wrap-up review. Use when the user asks for a session review/retro/wrap-up before ending a session (e.g. "session review", "retro", "let's wrap up"). Offline by default (no new tool calls); "retro deep" allows re-reading touched files. Never auto-applies rule changes.
---

# Session Retro

Review **the current session only**, from what is already in the conversation.

- **Offline:** no new tool calls. Audit only what is still in context.
- **Deep:** re-read files (read-only) to make the Section 2 audit real. Still no edits.
- **Choosing the mode:**
  - If the user says "retro deep", use deep. If the user says "retro offline", use offline.
  - Otherwise, use deep when any of these is true:
    1. The session changed code or config.
    2. You read a file only in part, or it left the context, and you would still make a claim about it.
    3. You gave a factual answer from files you only skimmed, and the user may act on it
       (customer data and secrets count most).
    4. The session was long or compacted.
  - Otherwise, use offline.
  - In deep mode, re-read only the files that carry a claim you would otherwise mark
    "unverified". Do not re-read every file touched.
  - Start the output with one line: `Mode: deep|offline, <reason>`.
- If the session has no real work in it (nothing inspected or changed), say so and stop. Do not
  invent content. Do not pick a mode in this case.
- If the context was compacted/summarized, say so up front and scope the audit to what is
  actually visible.
- Any section with nothing to report: write "none". Keep the whole output tight.

## 1. Changes
- Final outcome only; omit intermediate steps, dead ends and reverted attempts.
- For each change state its status: verified (tested/built/run), committed/pushed, or unverified.
- List anything left uncommitted or unpushed.

## 2. Improvements
- Unaddressed bugs, fragility, edge cases, performance bottlenecks, DX/UX polish spotted in files
  inspected during the session and left untouched.
- Code & comment audit of the inspected files: logic errors, copy-paste bugs, loop/variable
  mismatches, broken example snippets.
- Cite `file:line` as seen in this session. If the file is no longer in context, mark the item
  "unverified (not in context)"; never assert it from memory.
- Rank by severity, cap at ~5 items, ingore the "minor" list.
- Follow-ups worth tracking: phrase them as ready-to-paste `TODO.md` lines (brief description +
  ADO ticket id if known).

## 3. Claude Code workflow improvements
- Propose workflow / CLAUDE.md / settings.json / knowledge base (kb directory) / plugin improvements.
- Ask for review and approval before update.
