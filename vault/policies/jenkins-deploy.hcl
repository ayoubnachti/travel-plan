# Vault policy for the Jenkins deploy token (TP-25, ADR-016).
# Jenkins can create the login ids the services need, and nothing else:
# read a service's role_id, create a new secret_id. It cannot read any secret.
# Used by the Ansible vault role (server only; dev has no Jenkins).
path "auth/approle/role/+/role-id" {
  capabilities = ["read"]
}

path "auth/approle/role/+/secret-id" {
  capabilities = ["create", "update"]
}
