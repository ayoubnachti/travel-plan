# ADR-018: Git workflow

- **Status:** Accepted (amended 2026-12-18 in TP-38: required check added, admin bypass, see the end)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks that:

- every change comes through a pull request (PR);
- every PR is reviewed;
- every PR is approved and validated before it is merged into `main`;
- Jenkins builds and tests every PR.

The audit checks PR naming and code consistency.

## Decision

### Tickets and branches

- Every change starts with a GitHub issue. Ticket `TP-<n>` is issue `#<n>`.
- The GitHub Project board tracks the tickets.
- One branch per ticket, from an up-to-date `main`: `feat/TP-<n>-<desc>`, also `fix/`, `docs/`, `chore/`.
- Nobody pushes to `main` directly.

### Pull requests

- PR title: `type(scope): TP-<n> description`, for example `feat(travel): TP-14 travel CRUD`. Jenkins fails the build if the title does not match.
- Commit messages follow the same convention (Conventional Commits).
- The PR body starts with `Closes #<n>`, so the issue closes when the PR is merged.
- `CODEOWNERS` asks both of us to review every PR.
- Docs change in the same PR as the code they describe.

### Rules on `main` (GitHub ruleset)

- A PR is required.
- 1 approval is required.
- A new push cancels old approvals.
- All review comments must be resolved.
- Merge commits only (no squash, no rebase).
- No force push, no branch deletion.
- Nobody can bypass these rules, not even the owner.

**Required CI check: added in TP-7.** TP-7 sets up the Jenkins PR build and fixes the name of its check. Requiring a check before Jenkins sends it would block every merge. So once TP-7 is done, we add that check as required, with "branch must be up to date".

### Code style

Spotless (Java) and ESLint (frontend) check formatting in CI (ADR-009).

## Not adopted

- **Squash merges or a linear history.** Merge commits keep each PR's commits and make the PR history easy to show in the audit.
- **A PR template and a CONTRIBUTING file.** The rules here and the Jenkins title check are enough for two people.
- **A fixed review time limit.** We review as soon as we can. A rule would not change that.

## Consequences

- Every change on `main` has an issue, a reviewed PR and a green build (once TP-7 is done).
- Until TP-7, nothing stops a PR from being merged with a failing build. We check builds by hand until then.
- With 1 required approval and two people, each of us depends on the other to merge.

## Amendment (TP-38, 2026-12-18): rules on `main` as set

Read with `gh api repos/ayoubnachti/travel-plan/rulesets/28531126` on 2026-12-18.

- **Required CI check: added.** `continuous-integration/jenkins/pr-merge` (the Jenkins GitHub App), with "branch must be up to date". The two consequences "once TP-7 is done" and "until TP-7 …" no longer apply.
- **The owner can bypass the rules in a PR.** The ruleset has one bypass actor: the repository role Admin, in `pull_request` mode. An admin can merge a PR that does not meet the rules. Direct pushes to `main` are still blocked. So "Nobody can bypass these rules, not even the owner" is not true as set. Known gap.
- **`CODEOWNERS` requests a review; it does not require one** (`require_code_owner_review: false`, `.github/CODEOWNERS`). The one required approval can come from either of us.
- As written above: 1 approval, a new push cancels old approvals, review threads must be resolved, merge commits only, no force push, no branch deletion.
