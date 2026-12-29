---
name: analyze
description: Produce a requirement-analysis document for an Azure DevOps ticket before any implementation. Use when the user asks to analyze a ticket or abstract requirement (e.g. "analyze ADO-113204", "do the analysis for AB#112761", "what would ticket 112761 involve"). Also use for refinement passes when the user brings back answers to open questions from an earlier analysis.
---

# Requirement Analysis

Turn an abstract ticket into an evidence-grounded analysis document at
`./claude_tmp/ADO-<id>-analysis.md`, ending in numbered open questions.

This is an **analysis-only** task: no implementation, no code changes, no commits.

## Input

The argument is a ticket reference (`ADO-113204`, `AB#113204`, or a bare number).
If none was given and none is clear from the conversation, ask for it.

## Steps

1. **Session name** — if the session isn't named yet, rename it to `analyze ADO-<id>`.
2. **Refinement check** — if `./claude_tmp/ADO-<id>-analysis.md` already exists, this
   is a refinement pass: record the user's answers in the decision log, flip the
   affected *(assumed)* markers to confirmed, update impacted sections, and re-report
   the remaining open questions. Do not start a new doc.
3. **Gather ticket context** — fetch the work item, its comments, and parent/linked
   work items via the azure-devops MCP tools. Quote the requirement verbatim.
4. **Ground in code** — explore the affected repos (use Explore agents for breadth;
   see the workspace `CLAUDE.md` for the repo map and cross-repo flows). Every claim
   about current behavior needs a `file:line`, class, or table reference. Cover the
   data side (schema, where the data originates, legacy/edge rows) when relevant.
5. **Write the doc** using the template below.
6. **Report back in chat** — the summary, the open questions, and rough sizing.
   Offer to post the product questions as a ticket comment, but only do so when the
   user confirms.

## Document template

```markdown
# ADO-<id> — <title>

## 1. Summary
2–4 sentences: requirement as stated, my interpretation in one sentence,
size verdict (S/M/L) and repos touched.

## 2. Requirement & interpretation
Verbatim ticket text, then the unpacked version including implicit parts.
Every unconfirmed assumption marked *(assumed)*.

## 3. Current state
How the system behaves today in the affected area, with file/class/table
references. Include the data side where relevant.

## 4. Affected components & flow
Repos/services/jobs/endpoints in the blast radius; the relevant end-to-end
flow; cross-repo contracts that must stay in sync.

## 5. Open questions
### Product (paste-able into the ticket)
Q1. <self-contained question> — *if yes: <consequence>; if no: <consequence>*
### Technical
Q2. <question> — **recommendation:** <option, one-line why>

## 6. Proposed approach
High-level shape only (5–10 lines); alternatives considered and why rejected.
Detailed file-level planning happens later, in plan mode.

## 7. Operational scenarios
Step-by-step runbooks; every step names the responsible team/person
(*(owner TBD)* if unknown — and add an open question for it):
- **Deploy to production** — ordered rollout steps incl. migrations, config,
  feature flags; who executes and who verifies each step.
- **Disaster recovery / rollback** — how failure is detected, how to back out
  (incl. data rollback if any), who acts.
- **Common scenarios** — recurring operational cases this change introduces or
  touches (data fixes, reprocessing, support requests), each step-by-step.

## 8. Risks & edge cases
What could break; data edge cases; migration/rollback; performance concerns.
**Multi-team handling is always reported here**: every scenario or step from
section 7 that involves more than one team gets a risk entry naming the teams
and the handover point.

## 9. Out of scope
What this ticket deliberately does not cover; follow-up ticket candidates
discovered along the way.

## 10. Effort & dependencies
Rough sizing per repo; ordering constraints (e.g. Liquibase changeset before
service change); dependencies on other teams or environments.

## Decision log
| Date | Question | Answer | Decided by |
```

## Rules

- Number questions continuously (Q1, Q2, …) across both buckets so answers can be
  given tersely ("Q1 yes, Q3 option b").
- Product questions must be self-contained and carry the consequence of each answer;
  technical questions must carry a recommendation so answering is approve/reject.
- Don't skimp on sections 2–5 — they are the point of the doc. Other sections may be brief.
- Keep section 6 high-level; resist designing before the questions are answered.
- Scenario steps in section 7 always name an owner; an unknown owner is marked
  *(owner TBD)* and becomes an open question in section 5.
- Cross-team involvement is never left implicit in a scenario: it is mirrored as a
  risk entry in section 8 (teams involved + handover point).

## Document Style & Tone

- **Professional, factual:** No opinions, assumptions, or hedging language. Every claim must reference code (`file:line`), config, or schema.
- **No duplication:** Consolidate overlapping content (e.g., narrative flow + diagram live in one place, not two). Merge redundant Q&A.
- **Cross-references:** Use pattern from CLAUDE.md: `[FILENAME]:[LINE_NUMBER]` (e.g., OrderHandler:67).
- **Deferred work:** Mark clearly: *"Deferred to ADO-#XXXXX — reason (open questions requiring another team’s input)"*
- **Result:** Clean handoff document ready for implementation; no re-explaining or back-and-forth needed.

## Deferred Work Pattern

When a ticket depends on another ticket:

1. **Identify dependencies** — List in section 10 as "Blocking" vs. "Can proceed in parallel"
2. **Mark in ticket description** — Add: "Blocker: ADO-#XXXXX must complete before prod deployment"
3. **Record in relations** — Parent/Related links on the ticket
4. **Update ADO-#XXXXX** — If deferred questions belong in the blocking ticket, add them to that ticket's description/AC
5. **Clarify scope** — State explicitly what THIS ticket does vs. what goes to #XXXXX (avoid scope creep)

## Ticket QA Checklist (Before Handing Off)

Before reporting back to the user, verify:

- [ ] **No truncated AC text** — All acceptance criteria are complete sentences; no mid-sentence cutoffs
- [ ] **Effort consistent** — Sizing matches your scale definition (S=1–2d, M=2–5d, L=5+d; not "S (2-3d)")
- [ ] **File references complete** — All code references include line numbers: `file:start–end` or `file:line`
- [ ] **Blockers explicit** — Blocking dependencies in description + relations section
- [ ] **No duplicate sections** — Flow descriptions, Q&A, and risks are not repeated across sections
- [ ] **Questions are clear** — Each Q carries "if yes/no" consequences; technical Q has a recommendation
- [ ] **Assumptions marked** — Unconfirmed assumptions tagged with *(assumed)*
