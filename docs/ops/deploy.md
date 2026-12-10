# Deploy on the server

The Ansible `app` role builds and runs Travel-Plan on the OCI server with Docker Compose.
`https://travel.ayoubnachti.dev` goes through Caddy to the two gateways, then to the services.
Decisions: ADR-021 (images and Compose, amended in TP-25), ADR-016 (secrets, amended in TP-25),
ADR-011 (Ansible), ADR-003 (replicas).

## Explain it in the audit

1. Ansible checks out one commit on the server and builds the images there, tagged with that commit. There is no registry.
2. Compose runs 2 gateways, 2 replicas of each service, Eureka, PostgreSQL, Neo4j and RabbitMQ, all hardened (ADR-017). Nothing publishes a port: only Caddy is reachable from the internet.
3. Passwords live in Vault. Each service gets only its own Vault login (AppRole) and reads only its own secrets.
4. The databases are provisioned from Vault: one database and one user per service, and a user can't open another service's database.
5. A second run changes nothing (`changed=0`). The last task calls the public URL, so a run only passes if the app really answers.
6. Jenkins deploys every green build of `main` with the same playbook. Its Vault token can create login ids but can't read any secret.

## What runs

| What | Value |
|---|---|
| Playbooks | `deploy.yml` (app role only, used by Jenkins) and `site.yml` (whole server, tag `app`) |
| Code on the server | `/opt/travel-plan/src`: git checkout of `app_version` (default `main`) |
| Images | `travel-plan/<service>:<commit, 12 chars>`, built with `docker compose build`, only when missing |
| Compose file | `/opt/travel-plan/app/compose.yaml`, from `roles/app/templates/compose.yaml.j2`. Project `travel-plan` |
| Containers | `travel-plan-discovery-1`, `travel-plan-gateway-1/2`, `travel-plan-{user,travel,booking,payment}-1/2`, `travel-plan-{postgres,neo4j,rabbitmq}-1` |
| Networks | `travel-plan-edge` (Caddy + gateways, made by the caddy role), `travel-plan_app` (fixed subnet `10.250.25.0/24`), `travel-plan-data` (internal, made by the vault role), `travel-plan_obs` |
| Vault logins | `/opt/travel-plan/app/vault/<service>.env` (root only, `0600`): role_id + secret_id of that service only |
| Data store passwords | `/opt/travel-plan/app/secrets/{postgres_password,neo4j_auth}` (`0400`, owned by the container user), from Vault `secret/infra/*` |
| Volumes | `travel-plan_postgres-data`, `travel-plan_neo4j-data`, `travel-plan_neo4j-logs`, `travel-plan_rabbitmq-data` |

The gateway replica count is one variable, `gateway_replicas` in `inventories/prod/group_vars/oci.yml`.
The caddy role uses it for its upstreams and the app role for the replicas, so they can't disagree.

## What a run does

1. **Code and images:** clone or update the checkout, then build only the images this commit doesn't have yet.
2. **Host files:** write `compose.yaml`. Create a Vault login file for each service that has none (new secret_id). Create the password files if missing. Files that exist are never rewritten, so containers are not recreated for nothing.
3. **Data stores:** `docker compose up --wait` for PostgreSQL, Neo4j and RabbitMQ.
4. **Provisioning** (only with the root token, see below), the same as the dev scripts:
   - PostgreSQL: `<service>_db` owned by `<service>_svc`, password from `secret/<service>/db`; CONNECT revoked from PUBLIC; proof that each user opens its own database and is refused on the next one.
   - RabbitMQ: vhost `travel-plan`, `admin` (management UI), `user_svc` / `travel_svc` / `booking_svc` with no tags, `guest` deleted. Rights come from `app_rabbitmq_permissions`.
   - Neo4j: `neo4j/constraints.cypher` (every statement is `IF NOT EXISTS`), then a check of the 5 uniqueness constraints.
5. **Everything else:** `docker compose up --wait`. Only containers whose configuration changed are recreated.
6. **Check:** `GET https://travel.ayoubnachti.dev/api/users/ping` from the machine running Ansible, through the internet, Caddy and the gateways.

Each provisioning script checks first and prints `CHANGED ...` only when it fixes something. That is how a re-run reports `changed=0`.

## Vault on the services

Each service container gets these variables (Spring Cloud Vault properties). Services that don't use Spring Cloud Vault yet ignore them:

| Variable | Value |
|---|---|
| `SPRING_CLOUD_VAULT_URI` | `https://vault:8200` |
| `SPRING_CLOUD_VAULT_AUTHENTICATION` | `APPROLE` |
| `SPRING_CLOUD_VAULT_APPROLE_ROLEID` / `_SECRETID` | from `vault/<service>.env` |
| `SPRING_CLOUD_VAULT_SSL_TRUSTSTORE` | `file:/etc/travel-plan/vault-ca.crt` (Vault's self-signed certificate, mounted read-only) |
| `SPRING_CLOUD_VAULT_SSL_TRUSTSTORETYPE` | `PEM` |

The data store admin passwords are in `secret/infra/{postgres,neo4j,rabbitmq}`. No service policy can read `secret/infra/*`.

## First deploy (done 2026-12-10)

Needs the root token: it creates the missing secrets and provisions the data stores.

```bash
ssh ubuntu@oci-demo true                                            # Tailscale check
read -rsp 'Vault root token: ' VAULT_TOKEN && export VAULT_TOKEN && echo
scripts/ansible.sh ansible-playbook site.yml --check --diff         # dry run
scripts/ansible.sh ansible-playbook site.yml --diff                 # real run
scripts/ansible.sh ansible-playbook site.yml --diff 2>&1 | tail -n 45   # second run: changed=0
unset VAULT_TOKEN
```

On a first deploy the dry run says *"Compose can't be checked now"*: the checkout, images and secret
files don't exist yet, so there is nothing to compare. Use `site.yml` (not `deploy.yml`) the first time:
the vault role must create `secret/infra/*` before the app role reads them.

## Deploy another commit by hand

```bash
ssh ubuntu@oci-demo true
scripts/ansible.sh ansible-playbook deploy.yml --check --diff -e app_version=<commit or branch>
scripts/ansible.sh ansible-playbook deploy.yml --diff -e app_version=<commit or branch>
```

Without `VAULT_TOKEN`, provisioning is skipped and nothing reads a secret. That is enough when the
secrets and data stores already exist. A new commit rebuilds the 6 images (a few minutes, the Maven
cache is kept) and recreates the Spring containers.

## Jenkins

The `Deploy` stage in the `Jenkinsfile` runs only on `main`, after every other stage is green.
It calls `scripts/ci-deploy.sh`, which runs `deploy.yml` in the same pinned Ansible image as `scripts/ansible.sh`:

| | Laptop (`scripts/ansible.sh`) | Jenkins (`scripts/ci-deploy.sh`) |
|---|---|---|
| Way in | Tailscale SSH to `oci-demo` | Host OpenSSH as `deploy`, at the Docker host gateway (`host.docker.internal`). Jenkins is not on Tailscale |
| SSH key | none (Tailscale) | Jenkins credential `travel-plan-deploy-ssh` |
| Host key | `known_hosts`, checked as `oci-demo` | same file, `HostKeyAlias=oci-demo` |
| Files | repo mounted into the container | `infra/ansible` + key sent on stdin (`tar`): the agent's workspace is in a Docker volume the host can't mount by path |
| Vault token | root token, only when needed | credential `travel-plan-vault-deploy`, policy `jenkins-deploy` |
| Provisioning | yes (with the root token) | no (`-e app_provision=false`) |
| Commit | `main` or `-e app_version=...` | the commit Jenkins built |

`vault/policies/jenkins-deploy.hcl` allows exactly two things: read a service's role_id and create a
secret_id. Jenkins only needs it when a service's login file is missing (new service). Reading
`secret/...` is denied.

### One-time setup (done 2026-12-10)

1. Write the `jenkins-deploy` policy: `site.yml --tags vault` with the root token (dry run first).
2. Create the token inside the Vault container (root token), and check it:
   ```bash
   ssh ubuntu@oci-demo
   docker exec -it travel-plan-vault sh
   read -rs VAULT_TOKEN && export VAULT_TOKEN                  # root token (hidden)
   vault token create -policy=jenkins-deploy -orphan -ttl=768h -display-name=jenkins-deploy -field=token
   read -rs JT                                                 # paste the new token (hidden)
   VAULT_TOKEN=$JT vault read -field=role_id auth/approle/role/user/role-id >/dev/null && echo "role-id: ok"
   VAULT_TOKEN=$JT vault kv get secret/user/db                 # must say: permission denied
   unset VAULT_TOKEN JT; exit
   ```
3. Jenkins → job `travel-plan` → Credentials → store **Travel Plan CI** (the job's own store, listed under "Stores scoped to Travel Plan CI", so other jobs can't use them) → Global:
   - `travel-plan-deploy-ssh`: SSH Username with private key, username `deploy`, key = `~/.ssh/travel-plan-deploy`.
   - `travel-plan-vault-deploy`: Secret text, the token from step 2.

The token lives 32 days (768 h, Vault's default maximum). Before it expires, repeat step 2 and
update the credential.

## After a server reboot

Vault starts sealed. Services that need Vault fail until it is unsealed:

```bash
scripts/vault-unseal.sh
scripts/ansible.sh ansible-playbook deploy.yml --diff     # brings back anything that gave up
```

## Admin UIs (SSH tunnel)

Nothing publishes a port. To reach the RabbitMQ UI or Neo4j Browser, tunnel to the container address:

```bash
ssh ubuntu@oci-demo "docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' travel-plan-rabbitmq-1"
MSYS_NO_PATHCONV=1 ssh -L 15672:<address>:15672 ubuntu@oci-demo     # then http://127.0.0.1:15672, user admin
```

The `admin` password is in Vault at `secret/infra/rabbitmq` (read it inside the Vault container with the root token).

## Proof (2026-12-10, commit `1540478`)

Dry run: `ok=59 changed=3 failed=0` (folders, checkout, Compose file; containers not checked yet).

```
run 1: oci-demo : ok=76   changed=12   unreachable=0    failed=0    skipped=20   rescued=0    ignored=0
run 2: oci-demo : ok=70   changed=0    unreachable=0    failed=0    skipped=26   rescued=0    ignored=0
```

Run 1 created the 3 `secret/infra/*` passwords, 4 Vault login files, 2 password files, built 6 images,
started the data stores, provisioned them and started everything. Vault least privilege (4/4) and the
provisioning proof:

```
user: user_db ok | travel_db denied
travel: travel_db ok | booking_db denied
booking: booking_db ok | payment_db denied
payment: payment_db ok | user_db denied
RabbitMQ: vhost travel-plan, admin + 3 service users, no guest
Neo4j: 5 uniqueness constraints
```

The URL check needed 4 retries (~20 s) on the first start: the gateways were up before `user` had
registered in Eureka. Run 2 answered at once.

Through Caddy, both `user` replicas answer:

```
$ for i in 1 2 3 4; do curl -s https://travel.ayoubnachti.dev/api/users/ping; echo; done
{"service":"user","instance":"user:2fd79fc6-e068-424d-a1e3-86076010348f"}
{"instance":"user:86c41225-f862-455e-ad9c-e57eaae944a0","service":"user"}
{"instance":"user:86c41225-f862-455e-ad9c-e57eaae944a0","service":"user"}
{"service":"user","instance":"user:2fd79fc6-e068-424d-a1e3-86076010348f"}
```

Headers (TP-26 re-check: HSTS present, no `Server` header):

```
HTTP/1.1 200 OK
Referrer-Policy: strict-origin-when-cross-origin
Strict-Transport-Security: max-age=31536000
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
```

`docker ps`: 17 `travel-plan-*` containers, all healthy. buy-01 (2 weeks), Jenkins (2 days),
SonarQube (7 weeks), Caddy (2 months) and Vault (41 hours) kept their uptime: nothing else was restarted.

## Known limits

- **Two Compose files.** The server file is a template in the role; the repo's `compose.yaml` is for dev. The hardening is written twice. A change to one must be copied to the other.
- **Images are built on the server.** No registry, so a build uses the shared server's CPU, and old images stay until pruned by hand (`docker image prune` for `travel-plan/*`).
- **Short outage on a new commit.** All Spring containers are recreated at once (no rolling update).
- **The secret_id is visible in `docker inspect`** (environment variable). Only root and the `docker` group can run it, and both are already root-equivalent (ADR-017).
- **secret_ids never expire** (same lifetimes as dev, TP-24). Rotate one by deleting `vault/<service>.env` and re-running with the root token.
- **Data store admin passwords are used only on an empty volume.** Changing them in Vault doesn't change the running databases.
- **`/actuator/health` is reachable through Caddy** until TP-15 restricts the gateway routes.
- **The Jenkins agent is root-equivalent on the host.** It has the Docker socket (shared with buy-01). The SSH path and the narrow Vault token keep the deploy auditable, not isolated.
- **A collaborator could read the deploy credentials** by changing the `Jenkinsfile` in a PR (PR builds of origin branches run the PR's `Jenkinsfile`). Only people with write access are trusted.
- **The Jenkins Vault token expires after 32 days** and is replaced by hand (Jenkins section).

## Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `Missing on the server: [...]. Run from the laptop with the root token` | A secret file is missing and no `VAULT_TOKEN` | First deploy steps above |
| `Check Vault is unsealed` fails | Vault sealed (reboot or restart) | `scripts/vault-unseal.sh`, then re-run |
| `Check the app answers through Caddy` fails after 12 tries | A service did not register in Eureka, or Caddy can't reach the gateways | `docker ps` (all healthy?), `docker logs travel-plan-gateway-1`, `docker network inspect travel-plan-edge` (Caddy listed?) |
| Provisioning `FAIL ...` lines | The proof found a problem | Re-run with `-e app_no_log=false` to see the error. That prints passwords: never keep that output |
| Dry run: "Compose can't be checked now" | New commit, image or secret file | Expected; the real run builds and starts it |
| Jenkins Deploy: `Host key verification failed` | Server key changed, or `HostKeyAlias` missing | See ansible.md, "The server's host key" |
| Jenkins Deploy: `Permission denied (publickey)` | Wrong key or username in `travel-plan-deploy-ssh` | Username must be `deploy`, key `travel-plan-deploy` |
| Jenkins Deploy: `permission denied` from Vault | Token expired (32 days) | Jenkins section, step 2 |
