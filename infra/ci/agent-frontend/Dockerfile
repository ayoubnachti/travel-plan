# Frontend build agent: Node only. Vitest runs in Node with jsdom,
# so no browser is needed. Every stage is multi-arch (amd64 + arm64). All tags pinned (TP-29).

# Source of the Node runtime. Node 26 LTS (ADR-006: Angular 22 supports ^26.0.0).
# Same major as local development.
FROM node:26.15.0-bookworm-slim AS node

# Same agent base as agent-backend.
FROM jenkins/ssh-agent:9.9.0-jdk21

# Node 25 and later Linux binaries are linked against libatomic, which the base image
# doesn't ship. `node -v` fails the build if the binary can't start.
RUN apt-get update \
  && apt-get install -y --no-install-recommends libatomic1 \
  && rm -rf /var/lib/apt/lists/*

COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
  && ln -s ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx \
  && install -d -o jenkins -g jenkins /home/jenkins/.npm \
  && node -v && npm -v
