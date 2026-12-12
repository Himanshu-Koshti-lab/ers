# Development

## Local

```bash
make kafka              # the shared Kafka (../hawkeye docker compose), localhost:19092/29092/39092
make backend DB=local   # :8098; PostgreSQL in Docker (container ers-postgres, localhost:15498)
make frontend           # :5176, proxies /api to :8098
```

- **`DB=local`:** a throwaway PostgreSQL 17 (the major version PGaas runs) with a named volume.
  `make local-db-down` stops it, `make local-db-reset` wipes it.
- **Without `DB`:** `make backend` uses ERS's own PGaas database from kind (`scripts/pgaas-db.sh`: it reads the
  Secret `ers-db` and port-forwards PGaas's PostgreSQL to localhost:15432), so `make deploy` must have run once.

Dev logins: `admin` / `admin-dev-password`, `user` / `user-dev-password`.

## Tests

```bash
make test
```

Needs Docker. The integration test runs the whole flow against a real Kafka and PostgreSQL in Testcontainers:

1. request,
2. approve,
3. key,
4. publish (bad events refused),
5. consume only the registered fields,
6. revoke,
7. report.

The UI is type-checked and linted.

## kind (product-dev)

ERS runs next to EDS in `product-dev` and gets its database from PGaas (`infra-dev`) through pgaas-agent:

1. **Registry entry:** PGaas's `registry/databases.json` must list
   `{"app": "ers", "env": "dev", "url": "http://ers-pgaas-agent.product-dev.svc.cluster.local:8080"}`
   (merged on PGaas main).
2. **App token:** a PGaas admin issues one for `ers/dev` (PGaas → Registry). Store it with `make pgaas-token`.
3. **Deploy:** `make deploy` checks that the dev Kafka (Strimzi, in `infra-dev`, from the Hawkeye repo) is
   ready, builds and loads the image, applies `deploy/overlays/dev` and waits for the database.
4. **Open it:** `make port-forward`, then http://localhost:8198.

`make status` and `make undeploy` work as in EDS. The namespace and the database in PGaas stay.

## Releasing

Same as the other platform apps:

1. **Release PR:** a `release/x.y.z` PR bumps `backend/pom.xml`, `frontend/package.json` (and the lock file),
   the image tag in `deploy/base/ers.yaml`, and `CHANGELOG.md`.
2. **Merge it.**
3. **Tag and release:** an annotated tag `vx.y.z` on the merge commit, then a GitHub release with
   `make build`'s jar.
