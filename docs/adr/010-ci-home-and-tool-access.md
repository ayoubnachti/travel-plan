# ADR-010: CI home and tool access

- **Status:** Accepted (amended 2026-12-17 in TP-29: buy-01 dropped, job as code)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

Jenkins and SonarQube already run on our server for another project (buy-01). We reuse them (ADR-009).

Today their setup lives in that other project and partly in the web UIs. Nobody can review it, and it cannot be rebuilt from scratch.

The brief asks for least privilege across all tools. Two people work on this project:

- Ayoub owns the server, Ansible and deployment.
- Youssef works on the pipeline.

## Decision

**The CI config lives in this repo.** Jenkins config (Configuration as Code, plugin list) and SonarQube setup are files in this repo. An Ansible `ci` role applies them to the server. Changes go through a PR like any other code (ADR-018). Nobody changes settings in the web UI.

**Jenkins access:**

- Local Jenkins users, with matrix-based permissions.
- Ayoub is admin.
- Youssef can view and run jobs and read logs. He cannot change the Jenkins setup in the UI. He changes the pipeline through PRs (the `Jenkinsfile` and the config files).

**SonarQube access:**

- A permission template gives the same rights on every Travel-Plan project.
- Jenkins uses its own token, `jenkins-ci`. It can only run analyses.

**Server access:** only Ayoub has SSH access by default. Youssef gets it only if a task really needs it.

## Not adopted

- **A new Jenkins and SonarQube just for this project.** They would use about 5 GiB more memory on a server that is already shared.
- **Setting things up in the web UI.** Not reviewed, not in git, and lost if the server is rebuilt.
- **Admin rights or SSH for everyone.** More access than the work needs.

## Consequences

- The CI setup can be rebuilt from the repo with one Ansible run.
- Every CI change has a PR, a review and a history.
- Youssef needs Ayoub for anything that needs admin rights or the server.
- The buy-01 jobs still run on the same Jenkins. The Ansible `ci` role must not break them. *(Changed in TP-29, see below.)*

## Amendment (TP-29, 2026-12-17)

The decision above is now built. Three things changed.

**buy-01 is no longer part of the CI.** Its CI was already frozen: its builds need Nexus, which was stopped in TP-3. Its jobs are disabled, not deleted. Its SonarQube projects stay, read-only. Its credentials are removed from the config. They would not belong in this public repo anyway.

**The Travel-Plan job is code too.** The Job DSL plugin creates the job from `casc.yaml` on every start. A new, empty Jenkins gets the job with no clicks. The job keeps its source id, so its branches and build history stay.

**The deploy key moved to the global credential store.** Job DSL rewrites the job, so the job's own store would be wiped. Only the Travel-Plan job runs on this Jenkins, and a pull request could already use the key from the job's store. So the risk does not grow.

What is not adopted:

- **An exported `config.xml` for the job.** Hard to read, and it breaks when plugins change.
- **CI secrets in Vault now.** A bigger change. The secrets stay in a root-only `.env` on the server, and the `ci` role checks that every key is set.

How it works: `infra/ci/`, the `ci` role, and the runbook `docs/ops/ci-server.md`.
