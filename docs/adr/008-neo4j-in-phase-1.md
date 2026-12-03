# ADR-008: Neo4j in phase 1

- **Status:** Accepted (known risk: the "must use Neo4j" constraint)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief says we must set up PostgreSQL and Neo4j, both in containers. The audit asks us to explain the schema of both.

But no phase 1 feature needs a graph. The admin CRUD fits PostgreSQL (ADR-007). Neo4j is used for recommendations, which come in phase 2 (ADR-001).

## Decision

**Neo4j is set up, but holds no data in phase 1.**

- It runs in a container (`neo4j:2026.10.2-community`, ADR-006).
- It is only on the internal `data` network. It publishes no port (ADR-017).
- Its password lives in Vault (ADR-016).
- A Cypher script creates the constraints and indexes. Every statement uses `IF NOT EXISTS`, so the script can run on every deploy without errors.
- The planned graph model (nodes, relationships, properties) is documented in `docs/schema.md`.

**One owner later.** In phase 2, a recommendation service becomes the only service that writes to and reads from Neo4j. It gets its data from events (ADR-005).

**How we show it in the audit:** we open an SSH tunnel and run `SHOW CONSTRAINTS` and `SHOW INDEXES`. Then we walk through the graph model in `docs/schema.md`.

## Not adopted

- **A recommendation service in phase 1.** It is a phase 2 feature and takes time from what the audit checks.
- **Copying data into Neo4j now, with nothing reading it.** It adds an event consumer and sync bugs for no feature.

## Consequences

- An auditor may say Neo4j is "set up but not used". We accept this risk. The answer is the schema, the constraints and the plan for phase 2.
- Neo4j still uses memory on the server (about 0.8 GiB) for no phase 1 feature.
- Phase 2 starts with Neo4j already deployed, secured and in the Ansible playbooks.
- Community edition runs as one instance. No cluster, same as PostgreSQL.
