# Load test

The audit asks: does the app stay up under high traffic, with every action under 5 seconds?
`scripts/load-test.sh` answers it with k6 (TP-109). Failover under load (a replica killed during
the run) is a separate test: [failover.md](failover.md).

## Explain it in the audit

1. **The load.** 50 virtual users at the same time: 35 travelers, 10 managers and 5 admins. Each
   one does an action about every second. Next to them, 1 login per second. Reads only: no
   booking, payment, feedback or republish, so the test changes no data.
2. **The result.** Two runs on the server, 4 min 30 s each (about 41.5 requests per second). **0
   failed requests in both runs.** Every action stayed far under 5 s: the slowest single request
   took 318 ms, a login p95 124 ms, every other action p95 38 ms or less.
3. **Why two runs.** We ran it before and after raising the Spring containers from 384M to 512M
   (ADR-021 amendment, TP-109).
4. **512M made the services more stable, not faster.** Under load, `user`, `travel`, `booking`,
   `payment` and `catalog` went from 90–96% of their memory limit to 70–81%. Response times were
   slightly higher in the "after" run. With one run each, we can't say if that is the change or
   normal variation.
5. **Disk writes went to 0.** The `travel` and `booking` containers wrote 165–195 MB each at 384M,
   and 0 at 512M. This points to swapping at 384M. It is not proven.
6. **Where k6 runs.** On the server itself, through the public HTTPS address
   (`https://travel.ayoubnachti.dev`), so the path goes through Caddy like a visitor's. It shares
   the server's CPU (k6 gets 1 CPU), and it leaves out the visitor's own network. Why not the
   laptop: a first run from the laptop had a burst of slow requests. k6 counted about 380 requests
   over 1 s, and the gateway's traces showed only 1 over 1 s in the same window. So almost all of
   that time was spent outside the app, between the laptop and the server.
7. **What it is not.** It is not a limit test. We don't know where the system breaks.

## How to run it

`scripts/load-test.sh` runs `loadtest/load.js` in the k6 container (`grafana/k6:2.4.0`). Defaults:
ramp to 50 users in 60 s, hold 180 s, ramp down in 30 s, 1 login per second. The run fails if any
request fails or takes 5 s or more, per action.

```bash
# Dev (stack up with scripts/dev-up.sh, demo data from scripts/demo-data.sh; passwords come from .env)
scripts/load-test.sh dev-load

# Server, k6 on the server (K6_HOST). Put the two passwords in your shell first, never on the
# command line: the admin password is secret/user/admin in Vault, then the demo users' password.
read -rs ADMIN_PASSWORD && read -rs DEMO_USER_PASSWORD && export ADMIN_PASSWORD DEMO_USER_PASSWORD
K6_HOST=ubuntu@oci-demo BASE_URL=https://travel.ayoubnachti.dev scripts/load-test.sh server-after-512m
```

With `K6_HOST`, the script is still started from the laptop. It copies `load.js` to a temporary
folder on the server over SSH, runs the same k6 image there (`sudo -n docker`, `--cpus 1`), copies
the results back and removes the folder and the container, also after a failure or Ctrl+C. The
passwords go over SSH stdin, never on a command line or in a file. In the middle of the hold it
saves `uptime`, `free -h` and `docker stats` from the server to `<name>-stats.txt`.

Results go to `loadtest/results/` (not committed): `<name>.txt` (per action: requests, failed,
p50, p95, p99, max), `<name>.summary.json` and the raw `<name>.json.gz`. Other variables: `VUS`,
`RAMP`, `HOLD`, `RAMP_DOWN`, `LOGIN_RATE` (the whole run must stay under 600 s: the tokens from
setup last 15 minutes). The full list is at the top of the script.

## Before and after 512M

Both runs: k6 on the server, same load, same script (commit `633db11`).

| | Before | After |
|---|---|---|
| Result file | `server-before-384m.txt` | `server-after-512m.txt` |
| Ended (UTC) | 2027-01-01 17:08:57 | 2027-01-02 11:49:02 |
| Server runs | `df4c232`, Spring containers 384M | `633db11`, Spring containers 512M |
| Requests | 11,476 | 11,442 |
| Failed | **0** | **0** |
| Requests per second | 41.7 | 41.5 |

### Per action

Milliseconds, "before / after".

| Action | Who | Requests (before / after) | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|
| upcoming travels | traveler | 1,313 / 1,310 | 16 / 20 | 25 / 33 | 32 / 47 | 95 / 304 |
| travel details | traveler | 1,313 / 1,310 | 6 / 9 | 11 / 17 | 16 / 24 | 31 / 226 |
| search | traveler | 1,313 / 1,310 | 9 / 11 | 13 / 20 | 18 / 29 | 85 / 49 |
| autocomplete | traveler | 1,313 / 1,310 | 9 / 11 | 13 / 19 | 21 / 27 | 100 / 51 |
| recommendations | traveler | 1,313 / 1,310 | 10 / 14 | 16 / 26 | 22 / 35 | 86 / 258 |
| My trips | traveler | 1,313 / 1,310 | 5 / 7 | 9 / 13 | 12 / 19 | 33 / 246 |
| own travels | manager | 1,108 / 1,103 | 18 / 21 | 28 / 38 | 35 / 61 | 62 / 318 |
| manager statistics | manager | 1,108 / 1,103 | 6 / 8 | 9 / 14 | 12 / 20 | 15 / 36 |
| users | admin | 553 / 550 | 7 / 11 | 12 / 20 | 16 / 27 | 23 / 48 |
| admin statistics | admin | 553 / 550 | 7 / 9 | 11 / 16 | 14 / 28 | 21 / 234 |
| login | 1 per second | 271 / 271 | 96 / 100 | 108 / 124 | 133 / 144 | 153 / 172 |
| **all** (with setup) | | 11,476 / 11,442 | 9 / 12 | 23 / 31 | 97 / 102 | 153 / 318 |

### Memory under load

`docker stats` in the middle of the hold (`server-before-384m-stats.txt`, `server-after-512m-stats.txt`).
Percent of each container's limit, both replicas.

| Service | 384M (before) | 512M (after) |
|---|---|---|
| `user` | 95%, 96% | 81%, 81% |
| `travel` | 96%, 96% | 77%, 80% |
| `booking` | 95%, 95% | 79%, 79% |
| `payment` | 90%, 95% | 72%, 70% |
| `catalog` | 95%, 95% | 75%, 75% |
| `gateway` | 83%, 81% | 65%, 63% |
| `discovery` | 74%, 78% | 62%, 61% |

Disk writes (`BLOCK I/O`, written) of `travel` and `booking`: 175, 195, 165 and 166 MB before, 0 B
after. Host: 2.4 of 4 GiB swap used before, 2.1 GiB after. Full tables:
[server-baseline.md](server-baseline.md#measured-2027-01-02-under-load-after-512m-tp-109).

## Known limits

- **One run each.** The small differences in response time may be normal variation. We can't say
  512M made anything faster or slower.
- **The disk writes are a hint, not a proof of swapping.** `docker stats` counts them since the
  container started, and the "before" containers had run longer than the "after" ones.
- **k6 shares the server.** It gets 1 of the 4 CPUs the app uses, and it doesn't measure the
  visitor's own network. The numbers are the server's time plus Caddy, not what a visitor far away
  sees.
- **Reads only.** Bookings, payments, feedback and republish are not in the load. A write under
  load is not measured.
- **Not a limit test.** 50 users is our choice for "high traffic", not the most the system takes.
  We don't know where it breaks.
- **Few accounts, small data.** All 35 travelers use one demo account, all 10 managers another,
  and the logins a third. The data is the demo data from `scripts/demo-data.sh`.
