#!/usr/bin/env bash
# Unseal the server Vault after a reboot or a Vault restart (docs/ops/vault-server.md).
# Run it on the laptop (Git Bash, Linux, macOS). It asks for 2 of the 3 unseal keys without
# showing them, and sends each one over Tailscale SSH on stdin: a key never appears on a
# command line, in a file or in the shell history.
#
#   ssh ubuntu@oci-demo true        # refresh the Tailscale SSH check first (browser, every 12 h)
#   scripts/vault-unseal.sh
set -euo pipefail

host="${VAULT_SSH_HOST:-ubuntu@oci-demo}"
container=travel-plan-vault
threshold=2

die() { printf 'vault-unseal: ERROR: %s\n' "$*" >&2; exit 1; }
log() { printf '==> %s\n' "$*"; }

# vault status: 0 = unsealed, 2 = sealed, anything else = not reachable.
vault_status() {
  local rc=0
  ssh "$host" docker exec "$container" vault status >/dev/null 2>&1 || rc=$?
  printf '%s' "$rc"
}

log "Checking Vault on $host"
case "$(vault_status)" in
  0) log "Vault is already unsealed. Nothing to do."; exit 0 ;;
  2) ;;
  *) die "Vault not reachable: is the container running? (ssh $host docker ps --filter name=$container)" ;;
esac

for i in $(seq 1 "$threshold"); do
  read -rsp "Unseal key $i of $threshold (hidden): " key
  echo
  # A key is 44 base64 characters; refuse anything else before sending it.
  [[ "$key" =~ ^[A-Za-z0-9+/=]{40,}$ ]] || { unset key; die "that does not look like an unseal key"; }
  printf '%s' "$key" \
    | ssh "$host" docker exec -i "$container" vault write sys/unseal key=- >/dev/null \
    || { unset key; die "Vault refused key $i"; }
  unset key
done

[ "$(vault_status)" = 0 ] || die "Vault is still sealed: were the 2 keys different parts of the same set?"
log "Vault is unsealed."
