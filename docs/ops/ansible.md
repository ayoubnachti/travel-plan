# Ansible

Ansible sets up the server and, from TP-25, deploys Travel-Plan. Decisions: ADR-011 (Ansible)
and ADR-017 (hardening). Everything lives in `infra/ansible/`.

## Explain it in the audit

1. **What does `site.yml` do?** First it checks that the host is Ubuntu 26.04 or later on
   `aarch64`, and stops if not. Then it runs six roles in order: `common`, `docker`, `vault`,
   `caddy`, `app`, `ci` (table below). Every role but `common` and `docker` has a tag, so one part
   can run alone (`--tags caddy`).
2. **Which playbook do you explain in detail?** `deploy.yml`: the `app` role only, the one Jenkins
   runs after a merge to `main`. Step by step: [deploy.md](deploy.md), "Explain it in the audit"
   and "What a run does".
3. **How does Ansible connect?** From a laptop: in a pinned container (`scripts/ansible.sh`,
   ansible-core 2.22.1), over Tailscale SSH, as `deploy`. From Jenkins: over sshd with the deploy
   key. The server's host key is pinned in the repo, so Ansible refuses any other server.
4. **How do you know a second run changes nothing?** Each role was run twice, and the second run
   showed `changed=0`: `common` + `docker` (2026-12-07, "Proof" below), `caddy` (2026-12-09,
   [caddy.md](caddy.md)), `vault` (2026-12-08, [vault-server.md](vault-server.md)), `app` with
   `site.yml` (2026-12-10, [deploy.md](deploy.md)), `ci` (2026-12-17,
   [ci-server.md](ci-server.md)). Tasks that only check something use `changed_when: false`.
   A full `site.yml` re-run with all six roles is not recorded since the `ci` role was added: not
   verified. A CI check for this is part of #37, still open.
5. **Can a run break something on the shared server?** The roles are written so it can't by
   accident. `docker` never installs, upgrades or restarts Docker. `caddy` only writes our site file
   and reloads Caddy without a restart. `ci` restarts Jenkins and SonarQube only when their files
   changed. `app` recreates only the containers whose configuration changed. But a new commit
   changes every Spring image, so a deploy gives about 2 minutes of errors
   ([failover.md](failover.md), "Known limits").
6. **Why run Ansible in a container?** Ansible does not run on Windows as a control node, and the
   container gives both of us the same version (ADR-011).
7. **Where do the secrets come from?** Ansible generates passwords on the server with `openssl` and
   writes them into Vault. They never reach the laptop or the Ansible output
   ([vault-server.md](vault-server.md)). Only a run with the Vault root token can create service
   logins or provision the data stores. Jenkins has no Vault token and skips provisioning
   (`-e app_provision=false`, [deploy.md](deploy.md)).

## What it does today (TP-23, TP-24, TP-26, TP-25, TP-29)

`site.yml` runs six roles on the OCI server (`oci-demo`). `deploy.yml` runs only `app`:

| Role | What it does |
|---|---|
| `common` | Creates the `deploy` user (one key, sudo, locked password). Removes an old key from `ubuntu`. Hardens sshd. Keeps automatic security updates on, with no automatic reboot. |
| `docker` | Checks that Docker, containerd and the Compose plugin are installed, and keeps them enabled and running. Fails if `deploy` is in the `docker` group. It never installs, upgrades or restarts Docker. |
| `vault` | Runs Vault in server mode (hardened container on the internal `travel-plan-data` network, TLS with a self-signed certificate). Initialises it once, then writes the same policies, AppRoles and secrets as dev. Runbook: [vault-server.md](vault-server.md). |
| `caddy` | Writes our site file `travel-plan.caddy` for the shared Caddy (Let's Encrypt issuer, HSTS, two gateway upstreams), validates the whole config and reloads Caddy without a restart. Creates the `travel-plan-edge` network. Never touches the Caddy container or the other sites. Runbook: [caddy.md](caddy.md). |
| `app` | Checks out one commit, builds the images on the server, writes the Compose file and each service's Vault login, provisions PostgreSQL, RabbitMQ and Neo4j from Vault, starts everything (2 gateways, 2 replicas per service, the admin dashboard) and checks the public URL and the dashboard. Runbook: [deploy.md](deploy.md). |
| `ci` | Copies the CI config from `infra/ci/` to `/opt/travel-plan/ci`, checks the secrets file and the Compose files, rebuilds and restarts Jenkins and SonarQube only when the files changed (and replaces the controller's plugins when the plugin list changed), then checks Jenkins through Caddy. Run by hand only (`--tags ci`); Jenkins never runs it. `-e ci_start=false` only copies and checks. Runbook: [ci-server.md](ci-server.md). |

Nothing in these roles touches buy-01. The `caddy` role only adds our own site file to the shared Caddy and reloads it.

## Layout

```
scripts/ansible.sh                      runs Ansible in the pinned container (any OS)
infra/ansible/
  image/                                the container: Dockerfile + pinned Python and collections
  ansible.cfg                           default inventory, roles path, host key checking on
  inventories/prod/
    hosts.yml                           one group "oci" with one host "oci-demo"
    group_vars/oci.yml                  how to connect (user deploy, Python path, pinned host key), gateway_replicas
    known_hosts                         the server's public host key (checked by fingerprint)
    deploy.pub                          the deploy user's public key
  site.yml                              the playbook: check the server, then the roles
  deploy.yml                            the app role only (Jenkins, or a deploy by hand)
  roles/
    common/  defaults/ tasks/ handlers/ templates/
    docker/  defaults/ tasks/
    vault/   defaults/ tasks/ templates/
    caddy/   defaults/ tasks/ templates/
    app/     defaults/ tasks/ templates/
    ci/      defaults/ tasks/
```

## Run it

You need Docker and Tailscale on your machine, on Ayoub's tailnet. Windows, Linux and macOS
all work, because Ansible runs inside a container.

```bash
ssh deploy@oci-demo true                                          # 1. renew the Tailscale check (see below)
scripts/ansible.sh ansible-playbook site.yml --check --diff        # 2. dry run: shows what would change
scripts/ansible.sh ansible-playbook site.yml --diff                # 3. real run
```

Always do the dry run first, and read the diffs.

Other useful commands:

```bash
scripts/ansible.sh ansible-inventory --graph --vars               # what Ansible knows about the server
scripts/ansible.sh ansible oci -m ansible.builtin.ping            # can Ansible log in?
scripts/ansible.sh ansible-galaxy collection list                 # pinned collections in the image
```

**Why step 1:** people reach the server through Tailscale SSH. Its policy is in "check" mode:
every 12 hours Tailscale asks you to confirm in a browser. The container can't open a browser,
so Ansible would only fail with `UNREACHABLE`. A plain `ssh` from your terminal shows the link
if one is needed.

### First run on a new server

The `deploy` user doesn't exist yet, so the first run logs in as `ubuntu`:

```bash
scripts/ansible.sh ansible-playbook site.yml --check --diff -e ansible_user=ubuntu
scripts/ansible.sh ansible-playbook site.yml --diff -e ansible_user=ubuntu
```

`-e` (an extra variable) beats the inventory. `-u ubuntu` would not: the inventory value wins
over `-u`. After this run, always use `deploy` (the default).

## Who can log in, and how

| Way in | Who | Checked by |
|---|---|---|
| Tailscale SSH (port 22 on the Tailscale address) | Ayoub's own devices, as any non-root user | Tailscale policy (check mode) |
| OpenSSH (sshd), from the server itself, its Docker networks or the OCI private network | `deploy` only, with its key | sshd: `AllowUsers deploy`, keys only |
| Public internet, port 22 | nobody | port closed (tested 2026-12-07) |

Ansible from a laptop uses Tailscale SSH. Jenkins runs in a container on the server, which is
not on Tailscale, so it uses OpenSSH with the deploy key, through the Docker host gateway
(`scripts/ci-deploy.sh`, [deploy.md](deploy.md), "Jenkins").

The deploy private key is not in the repo. It is the Jenkins credential `travel-plan-deploy-ssh`.

## Proof (2026-12-07)

Two full runs of `site.yml`, one after the other, as `deploy`. The first one applied one
change (`AllowUsers ubuntu deploy` → `AllowUsers deploy`), the second one found nothing to do:

```
run 1: oci-demo : ok=19   changed=2    unreachable=0    failed=0    skipped=0    rescued=0    ignored=0
run 2: oci-demo : ok=17   changed=0    unreachable=0    failed=0    skipped=0    rescued=0    ignored=0
```

`changed=2` in run 1 = the sshd drop-in, then the sshd reload handler. The first run ever
(bootstrap as `ubuntu`, `common` role only) gave `ok=14 changed=7 failed=0`.

sshd checks after the runs (through Tailscale to `127.0.0.1`, so the request reaches sshd):

```bash
J=ubuntu@oci-demo
ssh -J $J -o IdentitiesOnly=yes -i ~/.ssh/travel-plan-deploy deploy@127.0.0.1 'id -un; sudo -n true && echo sudo-ok'
#   deploy / sudo-ok
ssh -J $J ubuntu@127.0.0.1 true
#   Permission denied (publickey)
```

Also refused: `root`, `ubuntu` with the deploy key, and any password login. No container was
restarted (buy-01, Jenkins, SonarQube and Caddy kept their uptime).

## The server's host key

`inventories/prod/known_hosts` pins the server's ed25519 public key. Ansible refuses any other
key (`StrictHostKeyChecking=yes`). It never uses your own `~/.ssh/known_hosts` and never
"accepts on first use". Tailscale SSH and sshd show the same key.

Fingerprint: `SHA256:7ToCkgCHVGQ6GjE57euMlZ7ycGLeu5CiUccOtiSnHE8`.

If the server is rebuilt, it gets a new key and Ansible stops with
`Host key verification failed`. That is the point. To update:

```bash
ssh-keyscan -t ed25519 oci-demo 2>/dev/null > infra/ansible/inventories/prod/known_hosts
ssh-keygen -lf infra/ansible/inventories/prod/known_hosts
```

Compare the fingerprint with `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` run **on the
server**. Commit only if they match.

## Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `UNREACHABLE` or a long hang | Tailscale check expired | `ssh deploy@oci-demo true`, confirm in the browser |
| `Host key verification failed` | The server key changed (or wrong host) | See "The server's host key" |
| `config file = None` in `ansible --version` | No `ansible.cfg` found | Run through `scripts/ansible.sh`: it sets `ANSIBLE_CONFIG` (Ansible ignores `ansible.cfg` in a world-writable folder, and a repo mounted from Windows looks like one) |
| `Bad local forwarding specification` in Git Bash | Git Bash rewrote `host:port` | Prefix the command with `MSYS_NO_PATHCONV=1` |
| First run fails: `Failed to lookup user deploy` | `deploy` doesn't exist yet | First run with `-e ansible_user=ubuntu` |
