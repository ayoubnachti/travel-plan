# Caddy (TLS and the public entry point)

Caddy is the only container that publishes ports (80 and 443, ADR-017). It gets the Let's Encrypt
certificate for `travel.ayoubnachti.dev`, redirects HTTP to HTTPS, adds HSTS and sends requests to
the gateway replicas. Decisions: ADR-016 (TLS), ADR-003 (two gateways), ADR-011 (Ansible).

## Who owns what

Caddy on the server is **shared host infrastructure**: the same container also serves buy-01, Jenkins
and SonarQube. Travel-Plan does not own it.

| Part | Owner | Where |
|---|---|---|
| Caddy container, image pin, ports, certificates (`/data`) | Shared host (manual) | `/home/ubuntu/infra/docker-compose.yml`, compose project `infra` (not a git repo) |
| Main Caddyfile, other sites (buy-01, Jenkins, Sonar, Nexus) | Shared host (manual) | `/home/ubuntu/infra/caddy/Caddyfile` |
| `travel.ayoubnachti.dev` site: issuer, headers, gateway upstreams | **Travel-Plan, Ansible `caddy` role** | `infra/ansible/roles/caddy` → `/home/ubuntu/infra/caddy/sites/travel-plan.caddy` |
| `travel-plan-edge` network | **Travel-Plan, Ansible `caddy` role** | created by the role; the app Compose file (TP-25) joins it as external |

Why: a Travel-Plan deploy must never be able to take down buy-01 or Jenkins, and their config
does not belong in this repo. If the server later gets its own Ansible repo, that repo takes over the
container and the main Caddyfile; our site file stays as it is.

## What the role does

`site.yml`, tag `caddy` (`scripts/ansible.sh ansible-playbook site.yml --check --diff --tags caddy`):

1. Creates the `travel-plan-edge` network (not internal: Caddy talks to the internet).
2. Stops with a clear message if the main Caddyfile has no `import sites/*.caddy` line or the
   `sites/` folder is missing (host setup below). Without them our file would never be loaded.
3. Writes `sites/travel-plan.caddy` from `templates/travel-plan.caddy.j2`.
4. **Only if the file changed:** validates the whole Caddy config (every site, not just ours), then
   runs `caddy reload`. A reload swaps the config in place: no restart, no downtime for other sites.
   If validation fails, the previous file is put back, Caddy is not reloaded and the run fails with
   Caddy's error.
5. Warns (does not fail) if the Caddy container is not on `travel-plan-edge`.

It never restarts, recreates or upgrades the Caddy container.

The site file:

| Setting | Value | Why |
|---|---|---|
| Issuer | `issuer acme` with `dir https://acme-v02.api.letsencrypt.org/directory` | Let's Encrypt only. Caddy's default can fall back to ZeroSSL; the brief names Let's Encrypt (ADR-016) |
| HTTP → HTTPS | Caddy's default (308) | |
| Headers | HSTS `max-age=31536000` (no preload), `X-Content-Type-Options nosniff`, `X-Frame-Options DENY`, `Referrer-Policy strict-origin-when-cross-origin`, `Server` removed | |
| Routes | `/api/*` → `travel-plan-gateway-1:8080`, `travel-plan-gateway-2:8080` (from `caddy_gateway_replicas`); everything else → `travel-plan-web-1:8080` (`caddy_web_upstream`) | Two gateways (ADR-003); the admin dashboard is a static container (ADR-019). Names follow Compose's `<project>-<service>-<n>`; the app role uses project `travel-plan` and the same `gateway_replicas`. Only `/api/*` reaches the gateway, so `/actuator` is not public |
| Load balancing | `round_robin`, `lb_try_duration 5s`, `fail_duration 30s` | A failed connection is retried on the other gateway for up to 5 s; a gateway that fails is skipped for 30 s |

## Host setup (done once by hand, 2026-12-09)

On the server as `ubuntu`. These touch the shared Caddy, so they are not in Ansible.

**1. Import line and sites folder** (no restart: validate, then reload).

```bash
cd /home/ubuntu/infra/caddy
cp -p Caddyfile "Caddyfile.bak-$(date +%F)"
mkdir -p sites && sudo chown 1001:1001 sites && chmod 775 sites
printf '\n# Site files managed elsewhere (travel-plan Ansible: sites/travel-plan.caddy)\nimport sites/*.caddy\n' >> Caddyfile
docker exec -w /etc/caddy caddy caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
docker exec -w /etc/caddy caddy caddy reload --config /etc/caddy/Caddyfile --adapter caddyfile
```

An empty `sites/` folder is fine: Caddy warns `No files matching import glob pattern` and goes on.

**2. Join the edge network** (no restart now; the compose edit keeps it after the next recreate).
The same edit pins the image, which only takes effect at the next recreate.

```bash
cd /home/ubuntu/infra
cp -p docker-compose.yml "docker-compose.yml.bak-$(date +%F)"
docker pull caddy:2.11.9-alpine
sed -i '/^  caddy:/,/^  [a-z]/ s|^    image: caddy:2$|    image: caddy:2.11.9-alpine|' docker-compose.yml
sed -i '/^  caddy:/,/^  [a-z]/ s|^    networks: \[web, ecommerce\]$|    networks: [web, ecommerce, travel-plan-edge]|' docker-compose.yml
sed -i '/^    name: ecommerce-network$/a\  travel-plan-edge:\n    external: true' docker-compose.yml
docker compose config --quiet && echo "compose OK"
docker network connect travel-plan-edge caddy
```

The `travel-plan-edge` network must exist first (role step 1). Run the role before this step on a
new server.

**3. Recreate on the pinned image** (pending: quiet window, no build running; a few seconds of
downtime for every site; certificates are kept in the `infra_caddy_data` volume).

```bash
cd /home/ubuntu/infra && docker compose up -d caddy
docker exec caddy caddy version          # v2.11.9
for h in jenkins shop sonar travel; do printf '%s ' "$h"; curl -s -o /dev/null -w '%{http_code}\n' "https://$h.ayoubnachti.dev"; done
```

**Rollback.** Caddyfile: copy the backup back, then the same reload. Compose: copy the backup back,
then `docker compose up -d caddy`. Our site file alone: delete `sites/travel-plan.caddy`, then reload.

## Proof (TP-26, 2026-12-09)

```
# dry run (--check --diff --tags caddy)
ok=8  changed=2 unreachable=0 failed=0 skipped=3   # network + site file; validate/reload skipped in check mode

# run 1 (--diff --tags caddy), ~17:01 UTC
ok=10 changed=3 unreachable=0 failed=0 skipped=1   # network, site file, reload; validation passed

# run 2, after Caddy joined travel-plan-edge
ok=7  changed=0 unreachable=0 failed=0 skipped=4   # no edge-network warning
```

- Caddy kept its uptime ("Up 2 months"): reloaded, not restarted.
- Caddy log: `certificate obtained successfully`, identifier `travel.ayoubnachti.dev`, issuer
  `acme-v02.api.letsencrypt.org-directory`, about 5 s after the reload.
- `openssl s_client`: `issuer=C=US, O=Let's Encrypt, CN=YE1`, valid Dec 9 2026 to Mar 9 2027
  (Caddy renews on its own).
- `curl -sI http://travel.ayoubnachti.dev`: `308 Permanent Redirect`, `Location: https://travel.ayoubnachti.dev/`.
- `curl -sI https://travel.ayoubnachti.dev`: `502` (no gateway until TP-25). This error page,
  made by Caddy itself, shows `Server: Caddy` and no HSTS.
- Re-checked after TP-25 (2026-12-10), with the gateways answering: `200`, `Strict-Transport-Security:
  max-age=31536000`, `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, no `Server` header
  ([deploy.md](deploy.md), Proof).
- Other sites unchanged: jenkins 403 (anonymous has no rights), shop 200, sonar 200, nexus 502 (stopped in TP-3).

## Known limits

- The Caddy container, its image pin and the main Caddyfile are managed by hand, outside any repo
  (`/home/ubuntu/infra` is not a git repo). The backups next to the files are the only history.
- Caddy runs 2.11.4 until the recreate in host setup step 3.
- One Caddy: if it stops, every site on the server is down (ADR-003).
- No content security policy header yet (the SPA's needs are not known until the screens exist).

## Explain it in the audit

1. Caddy is the only way in: ports 80 and 443, everything else stays on internal Docker networks.
2. Our site file is written by Ansible, so it is reviewed in a PR and the same on every run (`changed=0`).
3. The certificate comes from Let's Encrypt only: the issuer is pinned in the file, and `openssl` shows `O=Let's Encrypt`.
4. HTTP is redirected to HTTPS, and HSTS tells browsers to never use HTTP for this site again.
5. Caddy sends `/api/*` to two gateways in turn and skips one that fails, so one gateway can die without errors. Every other path goes to the admin dashboard container.
