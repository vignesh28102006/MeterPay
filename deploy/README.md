# Optional single-host deployment

These files do not create resources. No hosting account, DNS record or certificate was provisioned. Use synthetic data only. This is a single-instance demonstration with in-memory sessions and signing keys.

1. On a host you control with Docker Compose, check out the release and place a private .env beside compose.yaml. Set four distinct random passwords and DOMAIN to a DNS name pointing at the host. Restrict file permissions.
2. Make ports 80 and 443 available to the gateway. Keep PostgreSQL, Redis and the application port private. Terminate HTTPS at Caddy. Use a restricted demo environment with access controls before sharing credentials.
3. Validate the merged configuration without printing secrets using `docker compose -f compose.yaml -f compose.host.yaml config --quiet`.
4. If deployment is authorized, run `docker compose -f compose.yaml -f compose.host.yaml up --build -d`. Check the HTTPS login, sign in as viewer and verify live updates when an administrator records usage.
5. Stop with `docker compose -f compose.yaml -f compose.host.yaml down`. Preserve volumes and back up PostgreSQL before migrations. Rehearse recovery on a separate database before upgrading. Stopping containers does not stop infrastructure costs.

The default local Compose file works independently. The hosted override and real DNS/TLS flow have not been tested on a remote host.
