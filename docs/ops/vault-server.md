# Vault on the server

Vault holds every production secret: database and RabbitMQ passwords, the JWT signing key, and later
the payment keys. Decision: ADR-016 (amended in TP-24). The Ansible `vault` role sets it up
(`infra/ansible/roles/vault`). Local development uses a separate dev-mode Vault: `docs/ops/dev-vault.md`.

## Explain it in the audit

1. **Sealed vs unsealed:** Vault encrypts all its data. After a start it is sealed: it has the data but not the key to read it. Unsealing rebuilds that key in memory.
2. **Shamir shares:** the key is split into 3 parts; any 2 rebuild it. One leaked part is useless alone, and losing one part is not fatal.
3. **AppRole:** each service logs in with its own role_id + secret_id and gets a short token (1 h, max 24 h), like a username and password made for machines.
4. **Policies:** each token can only read `secret/<its service>/*`. The role checks it: `user` reads its own secret and gets "permission denied" on `travel`'s.
5. **Why no dev mode:** dev mode keeps everything in memory, starts unsealed with a known root token and no TLS. Fine on a laptop with fake values, never for real secrets.

## What runs

| What | Value |
|---|---|
| Container | `travel-plan-vault`, image `hashicorp/vault:2.2.2`, server mode |
| Network | `travel-plan-data` only (internal, no internet). Services reach it as `https://vault:8200` |
| Storage | `file` storage on the Docker volume `travel-plan-vault-data` |
| TLS | One self-signed certificate made by Ansible: `/opt/travel-plan/vault/tls/vault.crt` (names `vault`, `localhost`, `127.0.0.1`, valid 3 years). Services trust this file |
| Config | `/opt/travel-plan/vault/config/vault.hcl` (from `roles/vault/templates/vault.hcl.j2`) |
| Unseal | 3 key parts, any 2 open Vault. All parts and the root token are in Ayoub's password manager, never on the server or in the repo |
| Jenkins | No Vault access. Creating a secret_id is the same as logging in as that service, so only root-token runs create service logins (ADR-016, amended in TP-25; [deploy.md](deploy.md), "Jenkins") |
| Login for services | One AppRole per service, policy `vault/policies/<service>.hcl` (read its own `secret/<service>/*` only). Token 1 h, max 24 h, secret_id without expiry (same as dev) |

KV v2 layout (same as dev): `secret/<service>/db` for user, travel, booking, payment (`vault_db_services`:
`catalog` has no database); `secret/<service>/rabbitmq` for user, travel, booking, catalog;
`secret/user/jwt` (RS256 keypair); `secret/user/admin` (login of the seeded ADMIN, username `admin`, TP-13);
`secret/infra/{postgres,neo4j,rabbitmq,grafana,elasticsearch}` (data store admins, no service policy reads
them); since TP-101 `secret/catalog/{elasticsearch,neo4j}` (copies, below) and `secret/payment/paypal`
(by hand, below). AppRoles (`vault_services`): user, travel, booking, payment, catalog.
Passwords and the JWT key are generated on the server by `openssl` and piped into Vault; they never
reach the laptop or the Ansible output. Existing secrets are never overwritten.

### Copied logins (TP-101)

`catalog` connects to Elasticsearch as `elastic` and to Neo4j as `neo4j`, the stores' own admin users,
but its policy only reads `secret/catalog/*`. So the seed copies them with the root token:

| Copy (read by catalog) | Source (generated once) |
|---|---|
| `secret/catalog/elasticsearch` | `secret/infra/elasticsearch` (username `elastic`) |
| `secret/catalog/neo4j` | `secret/infra/neo4j` (username `neo4j`) |

Each run compares username and password of copy and source on the server (it prints only `same`,
`missing` or `different`) and writes the copy only when it is missing or different, so a re-run
reports `changed=0`. **A rotation must update both paths:** change the source, run
`site.yml --tags vault` (it rewrites the copy), then restart `catalog`. The store itself keeps its old
password until it is changed inside it: the password file is read only on a first start with an empty volume.

### PayPal (TP-101)

`payment` imports `secret/payment/paypal` fail-fast, so without it every replica crash-loops. A
generator can't create PayPal keys, so the seed only checks that `client-id` and `client-secret` are
there and **stops the run** if not. Write the **sandbox** app (developer.paypal.com) by hand, once:

```bash
ssh ubuntu@oci-demo
docker exec -it travel-plan-vault sh
read -rs VAULT_TOKEN && export VAULT_TOKEN     # paste the root token (hidden), inside the container
vault kv put secret/payment/paypal client-id=<sandbox client id> client-secret=-
# paste the client secret, don't press Enter, then press Ctrl-D twice
exit
```

`client-secret=-` makes Vault read the value from stdin, so the secret is never on a command line
or in the shell history. The Vault CLI docs for `kv put` show it: "Or it can be read from stdin using
the "-" symbol: `echo "abcd1234" | vault kv put -mount=secret foo bar=-`". The value is everything up
to end of input, so a newline typed before Ctrl-D would be part of the secret: the first Ctrl-D ends
the pasted line, the second ends the input.

Then run `site.yml` again.

The container follows ADR-017's five rules: user `100:1000` (not root), `cap_drop: ALL`,
`no-new-privileges`, read-only file system with an in-memory `/tmp`, 256 MB memory limit.

## First install (done once)

```bash
ssh ubuntu@oci-demo true                                                  # refresh the Tailscale check
scripts/ansible.sh ansible-playbook site.yml --check --diff               # dry run
scripts/ansible.sh ansible-playbook site.yml --diff                       # real run: NOT piped into a file
```

On the real run, Vault is initialised and the play **stops and shows the 3 unseal keys and the root
token once**. Put them in the password manager, press Enter, then `clear` the terminal. The play then
unseals Vault with 2 keys and writes the policies, AppRoles and secrets.

## Unseal after a reboot

Vault starts **sealed** after every server reboot or container restart: it is running, but it cannot
read its own data. `docker ps` shows it as `unhealthy` (its health check is `vault status`, which
answers "sealed"). Services can't log in until it is unsealed.

```bash
ssh ubuntu@oci-demo true          # Tailscale check (browser, every 12 h)
scripts/vault-unseal.sh           # asks for 2 of the 3 keys (hidden), from the password manager
```

The script sends each key over SSH on stdin, so a key never appears on a command line or in a file.
It ends with `Vault is unsealed.` Then re-run `deploy.yml` to bring back any service that gave up ([deploy.md](deploy.md)).

## Re-run site.yml

The seed tasks need an admin token. Use the root token from the password manager, for this run only:

```bash
ssh ubuntu@oci-demo true
read -rsp 'Vault root token: ' VAULT_TOKEN && export VAULT_TOKEN && echo
scripts/ansible.sh ansible-playbook site.yml --check --diff
scripts/ansible.sh ansible-playbook site.yml --diff
unset VAULT_TOKEN
```

Without `VAULT_TOKEN` the role still checks the container and the certificate, prints
`Vault seed SKIPPED`, and changes nothing in Vault. `--skip-tags vault` leaves the role out.
`-e vault_no_log=false` shows hidden task output for debugging: it prints tokens, so never keep that output.

## Admin commands by hand

```bash
ssh ubuntu@oci-demo
docker exec -it travel-plan-vault sh
read -rs VAULT_TOKEN && export VAULT_TOKEN     # paste the root token (hidden), inside the container
vault status
vault policy list
vault kv get -field=password secret/user/admin   # seeded ADMIN password (admin dashboard login)
exit
```

## Proof (TP-24)

Two runs of `site.yml`, one after the other:

```
run 1 (2026-12-08, init + seed):              ok=55 changed=15 unreachable=0 failed=0 skipped=3
run 2 (2026-12-08, with VAULT_TOKEN, re-run): ok=42 changed=0  unreachable=0 failed=0 skipped=16
```

Least-privilege lines from run 2:

```
user: own secret/user/db read ok | secret/travel/db denied
travel: own secret/travel/db read ok | secret/booking/db denied
booking: own secret/booking/db read ok | secret/payment/db denied
payment: own secret/payment/db read ok | secret/user/db denied
```

Unseal tested the same day: `docker restart travel-plan-vault` → `Sealed true` →
`scripts/vault-unseal.sh` with 2 keys → `Vault is unsealed.` No other container restarted
(buy-01, Jenkins, SonarQube and Caddy uptimes unchanged).

The role ends with a least-privilege check: each service logs in with a one-use secret_id, reads its
own `secret/<service>/db`, and gets "permission denied" on the next service's path. Since TP-101 the
ring has 5 services; `catalog` has no database, so its path is `secret/catalog/elasticsearch`
(`vault_proof_paths`, same as `proof_path` in the dev seed): `payment` must be denied on it, and
`catalog` must be denied on `secret/user/db`. Passed on the server on 2027-01-01 (the role stops
the run if it fails).

## Exceptions to ADR-017

- **No memory locking** (`disable_mlock = true`). Locking memory needs the `IPC_LOCK` capability, and
  the container drops all of them. Vault's docs ask for an explicit value. Risk: secrets in Vault's
  memory could be written to swap. The server has swap (`/swapfile`, 4 GiB, checked 2026-12-08), so
  this risk is real and accepted for now: only root can read the swap file.
- **The image's entrypoint script is skipped** (`entrypoint: vault`). It changes file owners and
  capabilities, which a hardened container can't do. The volume already belongs to the vault user.

## Known limits (simple on purpose, for the deadline)

- One Vault server, `file` storage: no high availability. If Vault is down, services can't start.
- Manual unseal: after a reboot, nothing works until someone unseals Vault.
- Self-signed certificate, 3 years, no rotation. Renewing it = delete `vault.crt`, re-run `site.yml`,
  restart Vault (sealed again) and the services.
- The root token is kept offline, not revoked (Vault's docs recommend revoking it and creating a new
  one with `vault operator generate-root` when needed).
- All 3 key parts are held by one person. Losing 2 of them means losing every secret.
- No Vault audit log and no backup of the Vault volume yet.
- The TLS key file belongs to uid 100 on the host too (the container's vault user).
- Memory locking is off and the server has swap (see Exceptions).
