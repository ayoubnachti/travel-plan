#!/usr/bin/env bash
# Run Ansible from the pinned control container (ADR-011). Works from Git Bash on Windows,
# Linux and macOS: Windows can't be an Ansible control node, and the image pins every version.
#
#   scripts/ansible.sh ansible --version
#   scripts/ansible.sh ansible-playbook site.yml --check --diff
#   scripts/ansible.sh ansible-galaxy collection list
#
# The repo is mounted at /work and commands run in /work/infra/ansible.
# Connection: Tailscale SSH (ADR-011). Its policy is in "check" mode, so first run
#   ssh ubuntu@oci-demo true
# from Git Bash and confirm in the browser if asked: the container can't open a browser.
# The image is rebuilt automatically when infra/ansible/image/ changes (its tag is a hash of that folder).
set -euo pipefail

cd "$(dirname "$0")/.."

die() { printf 'ansible.sh: ERROR: %s\n' "$*" >&2; exit 1; }

command -v docker >/dev/null    || die "docker not found"
docker info >/dev/null 2>&1     || die "Docker daemon not running: start Docker Desktop and retry"
[ "$#" -gt 0 ]                  || die "usage: scripts/ansible.sh <ansible|ansible-playbook|ansible-galaxy|...> [args]"

image_dir=infra/ansible/image
hash=$(cat "$image_dir"/Dockerfile "$image_dir"/requirements.txt "$image_dir"/requirements.yml \
         | tr -d '\r' | sha256sum | cut -c1-12)
image="travel-plan-ansible:2.22.1-$hash"

if ! docker image inspect "$image" >/dev/null 2>&1; then
  printf '==> Building %s\n' "$image"
  docker build -t "$image" "$image_dir"
fi

# Docker Desktop on Windows wants C:/... paths; pwd -W gives that in Git Bash.
repo=$(pwd -W 2>/dev/null || pwd)

# A repo mounted from Windows looks world-writable, and Ansible then ignores ./ansible.cfg
# (security rule). ANSIBLE_CONFIG names the file explicitly so it is always used.
cfg=()
[ -f infra/ansible/ansible.cfg ] && cfg=(-e ANSIBLE_CONFIG=/work/infra/ansible/ansible.cfg)

tty=()
[ -t 0 ] && [ -t 1 ] && tty=(-t)

# Vault admin token for the vault role's seed tasks (docs/ops/vault-server.md), passed only if
# set on the laptop. "-e NAME" without a value copies it from this shell: it never appears in
# the docker command line.
vault=()
[ -n "${VAULT_TOKEN:-}" ] && vault=(-e VAULT_TOKEN)

MSYS_NO_PATHCONV=1 exec docker run --rm -i "${tty[@]}" \
  -v "$repo:/work" -w /work/infra/ansible \
  "${cfg[@]}" "${vault[@]}" \
  "$image" "$@"
