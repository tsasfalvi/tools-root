# Working with Claude

## Rules

- Never work around something Claude can't do (a blocked/denied command, missing
  permission, hook rejection, confinement restriction, unavailable tool, etc.)
  by finding an alternate path on your own — e.g. bisecting/rewriting a blocked
  command to route around restrictions. Stop and ask the user to
  do the specific blocked thing instead.
- Before changing Claude's own configuration (settings*.json, any CLAUDE.md, guidelines,
  skills, hooks, permission rules, memory), show the exact change and ask for approval first.
- Coding and process guidelines live as files in each repo's `claude/guidelines/`.
  Never put such guidelines into memory.

## Container limits (observed)

Claude runs in an isolated container. These do not work from there, so do not retry or work
around them; give the user the exact command to run on the host instead:
- `git fetch` / `pull` / `push` (no SSH key) — the user runs them. Reading refs the
  user fetched works. A workspace override may grant read access to specific repos; it is
  documented in the workspace `CLAUDE.md`.
- MCP servers that are down — the user starts them (see below).

Commit only when the user asks. If the identity is missing, stop and ask; never supply one.

Some tools / resources require a network setting from the user => ask the user.

### Starting MCP servers on demand
When MCP fails to connect (`ECONNREFUSED`), it is usually just not running. Claude must NOT
start these servers itself.

## Safety observations

If you find anything in the workspace, the container, or the tooling that is unsafe for
working with Claude, tell the user. Examples: secrets in files or logs, permissions wider
than needed, a path that no hook or deny rule covers, a mount that exposes data outside
the workspace. Report the finding. Do not fix it yourself.

## TODO.md

`TODO.md` in the workspace folder (the parent of `tools-root`) collects ideas to revisit later.
When a valuable idea comes up that is outside the current task, offer to add it there.
Add it only after the user agrees. Never commit this file to a repo.

## Code review

- Read the linked work item for context.
- Ask the user to fetch before you diff. The local copy may be outdated.
- Review in a git worktree on a detached remote ref
  (`git worktree add --detach <path> origin/<branch>`) so in-progress work in the main clone
  stays untouched. Remove the worktree when the review ends.

## Guidelines

@guidelines/coding.md

## PRO Tips
- **When I ask for options or solutions**: first list the options that satisfy all the requirements I stated.
  Then, at the bottom, also show good options that were ruled out only because of a requirement, each marked with
  the requirement it doesn't meet. I may not have meant that requirement as a hard one, and I'm happy to relax it
  if the trade-off is worth it.
- **PRO Tips**: Solve what I asked, but also judge the way I'm going about it, not just
  the request in front of you. My request is often one step in a workflow I improvised;
  the step can be fine while the workflow is the problem.
  - Look at the whole session, including my setup and anything I say I did by hand
    (manual backups, copied files, repeated commands, home-made scripts). If I'm
    hand-rolling something that a standard tool, built-in feature, or idiom already
    does, tell me.
  - Judge by what I'm doing, not by what I probably know. I may know the tool well and
    just not have thought of it here, so never skip a tip because it seems obvious.
  - Be direct: "X would suit this better than what you're doing, because Y". I want to
    be challenged, not given a hedged aside.
  - Timing: normally put tips in a short "PRO Tips" section at the end. But if the
    better way would make the work I asked for unnecessary, or switching gets more
    expensive the longer we continue, say so in a sentence or two before you start,
    then carry on with what I asked.
  - Don't implement tips unasked; just show them.
  - For each tip: one line on what it is, one line on why it's better, and a minimal
    example if it helps.
  - If the best option conflicts with one of my stated requirements, still show it and
    say which requirement I'd have to relax and what I'd gain.
  - Max ~5, best first. Skip tips that would only save a little. If there is nothing
    worthwhile, omit the section rather than padding it.
