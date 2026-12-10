# Vault policy for the travel service (AppRole "travel").
# Read-only access to its own secrets under the KV v2 mount "secret/".
# Used by scripts/vault-seed-dev.sh (dev) and the Ansible vault role (server).

path "secret/travel/*" {
  capabilities = ["read"]
}

path "secret/data/travel/*" {
  capabilities = ["read"]
}
