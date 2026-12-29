---
name: branch-naming
description: Generic naming convention for git branches, commit titles and PR titles. Use whenever creating a branch, worktree, commit or pull request (e.g. "create a branch for ticket 1234", "start work on this", "open a PR"). A repo or workspace convention in CLAUDE.md or `claude/guidelines/` overrides this skill.
---

# Branch, commit and PR naming

**Precedence:** If the workspace or repo `CLAUDE.md` (or an imported guideline) defines a branch,
commit or PR naming convention, follow that and ignore the defaults below.

## Branch

```
<type>/<ticket>-<short-desc>
```

- `<type>`: one of `feature`, `fix`, `hotfix`, `chore`.
  - `feature` — new behaviour or configuration
  - `fix` — non-urgent defect fix
  - `hotfix` — urgent production fix
  - `chore` — maintenance with no behaviour change (refactor, dependencies, tooling)
- `<ticket>`: the work item or issue id (e.g. `1234`). Omit it, with its `-`, if there is none.
- `<short-desc>`: lowercase, words joined by `-`, a few words.

Example: `feature/1234-add-order-export`

Validate a name with `git check-ref-format --branch "<name>"` before creating it.

## Commit message and PR title

Use [Conventional Commits](https://www.conventionalcommits.org/):

```
<type>(<optional scope>): <short description in lowercase imperative>
```

Example: `feat(export): add order export endpoint`

Types: `feat`, `fix`, `chore`, `refactor`, `docs`, `test`. Reference the ticket in the body or
footer (e.g. `Refs: #1234`).

## Work in a worktree

Create the branch in a git worktree off the **latest remote** base branch (usually `main` or
`develop`), not in the main checkout, which may hold unrelated uncommitted changes:

```
git fetch origin
git worktree add -b "<branch>" "<path>" origin/<base>
```

If `git fetch` fails (access or network), stop and ask the user to run it. Do not branch from a
stale local ref.
