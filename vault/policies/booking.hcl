# Vault policy for the booking service (AppRole "booking").
# Read-only access to its own secrets under the KV v2 mount "secret/".
# KV v2 stores data under secret/data/..., so policies use that path.
# Used by scripts/vault-seed-dev.sh (dev) and the Ansible vault role (server).
path "secret/data/booking/*" {
  capabilities = ["read"]
}
