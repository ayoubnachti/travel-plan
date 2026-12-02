# ADR-010: CI home and tool access

- **Status:** Accepted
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
- The buy-01 jobs still run on the same Jenkins. The Ansible `ci` role must not break them.
