# Observability runtime verification

TP-32 provides trace export to Tempo, ECS JSON logs and internal Grafana access. Runtime verification
must use real application traffic and real trace IDs; no screenshots or IDs should be fabricated.

## Start the stack

```bash
cd ~/project_zone/travel-plan
docker compose -f compose.yaml -f compose.dev.yaml up -d --wait
```

Grafana is available locally on `http://127.0.0.1:3000`. Use the Grafana admin password prepared by
`scripts/dev-up.sh` and stored in Vault as `secret/infra/grafana` for server deployments.

## Proof A: Gateway to service

1. Start the stack and log in to obtain an admin JWT.
2. Execute a real read or create operation through the gateway.
3. Copy the HTTP trace ID from the ECS JSON log or a Tempo result.
4. Open Grafana through the SSH tunnel and query Tempo.
5. Confirm the gateway's server and client spans and the target service's server span belong to the
   same trace. There are no database spans: JDBC calls are not traced (ADR-023).

Example:

```bash
curl -i -H "Authorization: Bearer $ADMIN" \
  http://127.0.0.1:8080/api/travels
```

Record the exact trace ID and screenshots after verification.

## Proof B: Travel delete through RabbitMQ to Booking

1. Create a real travel as ADMIN.
2. Delete the travel through `/api/travels/{id}`.
3. Confirm Travel publishes `travel.deleted` to the Outbox and RabbitMQ.
4. Confirm Booking consumes the event and deletes the associated bookings.
5. Find the original HTTP trace in Tempo and verify the Travel publisher and Booking consumer spans.
6. Compare the trace ID in Travel, RabbitMQ consumer and Booking ECS logs.

Record the exact trace ID and screenshots after verification.

## SSH tunnel

On the server Grafana publishes no port (same as the RabbitMQ UI, docs/ops/deploy.md). Tunnel to the
container address on the `obs` network:

```bash
ssh ubuntu@oci-demo "docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' travel-plan-grafana-1"
MSYS_NO_PATHCONV=1 ssh -N -L 3000:<address>:3000 ubuntu@oci-demo     # then http://127.0.0.1:3000, user admin
```

The address changes when the container is recreated: look it up again after a deploy. The `admin`
password is in Vault at `secret/infra/grafana` (read it inside the Vault container with the root token).

## Runtime status

Runtime traces and screenshots must not be claimed until the services, Docker stack and Tempo
storage are running and the two proofs above are executed. Missing infrastructure or a validation
blocker must be documented with the exact command and error.
