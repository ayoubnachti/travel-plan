#!/usr/bin/env bash
# Jenkins "Deploy" stage (TP-25): run infra/ansible/deploy.yml for the commit Jenkins just built.
# Same pinned Ansible image as scripts/ansible.sh, with three differences (docs/ops/deploy.md, "Jenkins"):
# - Jenkins is not on Tailscale: Ansible logs in to the host's OpenSSH as deploy, through the
#   Docker host gateway, with the deploy key from a Jenkins credential. The host key is still
#   checked against inventories/prod/known_hosts (HostKeyAlias=oci-demo).
# - The agent's workspace is in a Docker volume the host daemon can't mount by path, so the
#   playbooks and the key go into the container on stdin (tar). Nothing is written on the host.
# - Its Vault token (policy jenkins-deploy) can create login ids but read no secret, so the data
#   store provisioning is off (app_provision=false).
#
# Needs: DEPLOY_KEY (path of the private key file) and VAULT_TOKEN, both from withCredentials.
set -euo pipefail

cd "$(dirname "$0")/.."

die() { printf 'ci-deploy.sh: ERROR: %s\n' "$*" >&2; exit 1; }

[ -n "${DEPLOY_KEY:-}" ] && [ -f "$DEPLOY_KEY" ] || die "DEPLOY_KEY must point to the deploy key file"
[ -n "${VAULT_TOKEN:-}" ]                       || die "VAULT_TOKEN is not set"
command -v docker >/dev/null                    || die "docker CLI not found on this agent"

commit=$(git rev-parse HEAD)

# Same image tag rule as scripts/ansible.sh (hash of the image folder).
image_dir=infra/ansible/image
hash=$(cat "$image_dir"/Dockerfile "$image_dir"/requirements.txt "$image_dir"/requirements.yml \
         | tr -d '\r' | sha256sum | cut -c1-12)
image="travel-plan-ansible:2.22.1-$hash"
if ! docker image inspect "$image" >/dev/null 2>&1; then
  printf '==> Building %s\n' "$image"
  docker build -t "$image" "$image_dir"
fi

# Copy the key next to nothing else, so tar can add it under a fixed name.
key_dir=$(mktemp -d)
trap 'rm -rf "$key_dir"' EXIT
cp "$DEPLOY_KEY" "$key_dir/deploy_key"
chmod 600 "$key_dir/deploy_key"

printf '==> Deploying commit %s\n' "$commit"
# "-e VAULT_TOKEN" without a value copies it from this shell: it never appears on a command line.
tar -cf - infra/ansible -C "$key_dir" deploy_key \
  | docker run --rm -i \
      --add-host host.docker.internal:host-gateway \
      -e VAULT_TOKEN \
      -e APP_VERSION="$commit" \
      -e ANSIBLE_CONFIG=/tmp/w/infra/ansible/ansible.cfg \
      --entrypoint bash \
      "$image" -c '
        set -euo pipefail
        mkdir -p /tmp/w && tar -xf - -C /tmp/w && chmod 600 /tmp/w/deploy_key
        cd /tmp/w/infra/ansible
        exec ansible-playbook deploy.yml --diff \
          -e ansible_host=host.docker.internal \
          -e ansible_ssh_private_key_file=/tmp/w/deploy_key \
          -e app_version="$APP_VERSION" \
          -e app_provision=false'
