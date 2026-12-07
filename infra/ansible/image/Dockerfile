# Ansible control node in a container (ADR-011).
# Windows can't be an Ansible control node, and pinning the image gives everyone the same versions.
# Run it through scripts/ansible.sh, not directly.

# python:3.14.10-slim-trixie, multi-arch index digest (amd64 + arm64), checked on Docker Hub 2026-12-07.
FROM python:3.14.10-slim-trixie@sha256:f57c4c23b985d95deea5bc5249e2f9c8a512b4cc9d5d3fd31900cbd2f5f0a604

# PYTHONWARNINGS hides one message only: cryptography 51 deprecated DSA and ansible-core 2.22.1
# still imports it, so every command printed a CryptographyDeprecationWarning. Other warnings
# still show. Remove the filter once ansible-core stops importing DSA (docs/ops/known-warnings.md).
ENV PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONWARNINGS="ignore:DSA is deprecated"

# ssh client for the connection; nothing else from apt.
RUN apt-get update \
 && apt-get install -y --no-install-recommends openssh-client \
 && rm -rf /var/lib/apt/lists/*

COPY requirements.txt requirements.yml /tmp/ansible/

# --no-deps: install exactly the pinned list; pip check fails the build if the list is incomplete.
RUN pip install --no-deps -r /tmp/ansible/requirements.txt \
 && pip check \
 && ansible-galaxy collection install -r /tmp/ansible/requirements.yml -p /usr/share/ansible/collections \
 && rm -rf /tmp/ansible /root/.ansible

# Run as a normal user: the container never needs root on the laptop.
RUN useradd --create-home --uid 1000 --shell /bin/bash ansible
USER ansible
WORKDIR /work

CMD ["ansible", "--version"]
